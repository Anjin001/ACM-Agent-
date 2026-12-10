package cn.xunlian;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static cn.xunlian.Models.*;
import static cn.xunlian.SessionSupport.bad;

@Service
public class HintService {
    private static final List<String> TITLES = List.of("题意与边界", "思路切入点", "关键性质与状态", "伪代码骨架");
    private static final Pattern SOURCE_CODE = Pattern.compile(
            "(?i)\\bmain(?:\\s|/\\*[^*]*\\*/)*\\(|#\\s*include\\b|\\busing\\s+namespace\\s+std\\b"
                    + "|```[ \\t]*(?:c\\+\\+|cpp|cxx|cc|c)(?![\\w+])");
    private static final int MAX_LEVEL = TITLES.size();

    public record HintRequest(String problemId, String taskId, Integer level) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HintLevel(int level, String title, String content, String unlockedAt) {}
    public record HintState(String problemId, String problemTitle, int maxLevelUnlocked, List<HintLevel> levels,
                            String outcomeCap, String engine) {}
    record Delivery(HintState state, HintLevel hint) {}
    private record Progress(int maxLevel, List<HintLevel> unlocked, String engine) {}

    private final CoachStore store;
    private final TopicService topics;
    private final CoachMemory memory;
    private final AiCoach ai;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ObjectMapper json;

    public HintService(CoachStore store, TopicService topics, CoachMemory memory, AiCoach ai, JdbcTemplate db,
                       TransactionTemplate tx, ObjectMapper json) {
        this.store = store;
        this.topics = topics;
        this.memory = memory;
        this.ai = ai;
        this.db = db;
        this.tx = tx;
        this.json = json;
    }

    Problem problem(String problemId) {
        if (problemId == null || problemId.isBlank() || problemId.length() > 64) bad("请提供有效的题目编号");
        Problem problem = store.problem(problemId);
        if (problem == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "题库中没有这道题");
        return problem;
    }

    public HintState get(long userId, String problemId) {
        Problem problem = problem(problemId);
        return state(problem, progress(userId, problemId));
    }

    int maxLevel(long userId, String problemId) {
        return db.queryForList("SELECT max_level FROM problem_hints WHERE user_id=? AND problem_id=?",
                Integer.class, userId, problemId).stream().findFirst().orElse(0);
    }

    Delivery unlock(Account account, Problem problem, String taskId, Integer requestedLevel, boolean stream) {
        if (taskId != null && taskId.length() > 64) bad("任务编号最多 64 个字符");
        Progress before = progress(account.id(), problem.id);
        int next = Math.min(MAX_LEVEL, before.maxLevel + 1);
        int level = requestedLevel == null ? next : requestedLevel;
        if (level < 1 || level > next) bad("请按顺序解锁第 1～4 级提示");
        if (level <= before.maxLevel) return delivery(problem, before, level);

        Topic topic = topic(problem);
        List<String> mistakes = memory.active(account.id()).stream()
                .filter(item -> List.of("error_pattern", "code_issue").contains(item.kind))
                .sorted(Comparator.<Observation, Boolean>comparing(item ->
                                problem.tags.stream().noneMatch(item.statement::contains))
                        .thenComparing(Comparator.comparingDouble((Observation item) -> item.weight).reversed()))
                .limit(2).map(item -> item.statement).toList();
        String title = TITLES.get(level - 1);
        String model = ai.socraticHint(account, Map.of("problem", problem, "level", level, "title", title,
                "topic", topic, "earlierHints", before.unlocked, "recentMistakes", mistakes), stream).strip();
        boolean accepted = !model.isBlank() && model.length() <= 2400 && !SOURCE_CODE.matcher(model).find();
        String content = accepted ? model : ruleHint(problem, topic, level, mistakes);
        String engine = accepted ? "model" : "rules";
        return tx.execute(status -> {
            // Feedback and demo cleanup use the same workspace row to serialize account writes.
            store.lockWorkspace(account.id());
            Progress current = progress(account.id(), problem.id);
            if (level <= current.maxLevel) return delivery(problem, current, level);
            String now = Instant.now().toString();
            List<HintLevel> unlocked = new ArrayList<>(current.unlocked);
            unlocked.add(new HintLevel(level, title, content, now));
            String payload = encode(unlocked);
            if (current.maxLevel == 0) {
                db.update("""
                        INSERT INTO problem_hints(user_id,problem_id,max_level,hints_json,engine,updated_at)
                        VALUES(?,?,?,?,?,?)
                        """, account.id(), problem.id, level, payload, engine, now);
            } else {
                db.update("""
                        UPDATE problem_hints SET max_level=?,hints_json=?,engine=?,updated_at=? WHERE user_id=? AND problem_id=?
                        """, level, payload, engine, now, account.id(), problem.id);
            }
            String task = taskId == null || taskId.isBlank() ? "" : "（任务 " + taskId + "）";
            memory.event(account.id(), "hint", "解锁 " + problem.title + " 第 " + level + " 级提示：" + title + task);
            return delivery(problem, new Progress(level, unlocked, engine), level);
        });
    }

    private Progress progress(long userId, String problemId) {
        return db.query("""
                SELECT max_level,hints_json,engine FROM problem_hints WHERE user_id=? AND problem_id=?
                """, (rs, row) -> new Progress(rs.getInt("max_level"), decode(rs.getString("hints_json")), rs.getString("engine")),
                userId, problemId).stream().findFirst().orElseGet(() -> new Progress(0, List.of(), "rules"));
    }

    private Delivery delivery(Problem problem, Progress progress, int level) {
        return new Delivery(state(problem, progress), progress.unlocked.get(level - 1));
    }

    private HintState state(Problem problem, Progress progress) {
        List<HintLevel> levels = new ArrayList<>(progress.unlocked);
        for (int i = progress.maxLevel; i < MAX_LEVEL; i++) {
            levels.add(new HintLevel(i + 1, TITLES.get(i), "", null));
        }
        return new HintState(problem.id, problem.title, progress.maxLevel, levels,
                progress.maxLevel >= 3 ? "editorial" : "independent", progress.engine);
    }

    private Topic topic(Problem problem) {
        List<Topic> catalog = topics.topics();
        return catalog.stream()
                .filter(topic -> problem.tags.contains(topic.name))
                .max(Comparator.comparingInt(topic -> topic.prerequisites.size()))
                .or(() -> catalog.stream().filter(topic -> topics.matches(problem, topic.name)).findFirst())
                .orElseGet(() -> catalog.get(0));
    }

    private String ruleHint(Problem problem, Topic topic, int level, List<String> mistakes) {
        String content = switch (level) {
            case 1 -> {
                String difficulty = problem.difficulty == null || problem.difficulty.isBlank()
                        ? "" : "（题库难度：" + problem.difficulty + "）";
                yield "先用一句话复述《" + problem.title + "》要输出什么" + difficulty + "。"
                        + "对照题面把输入列成三栏：测试组数、每组读入的项、各项取值上下限。哪些限制是单组的，哪些是所有组的总和？\n"
                        + "手算题面允许的最小规模，再检查重复值、零或负数、最大值是否允许。特别核对下标起点、区间是否含端点和输出顺序。";
            }
            case 2 -> {
                String tags = problem.tags.isEmpty() ? topic.name : String.join("、", problem.tags);
                String prerequisites = topic.prerequisites.isEmpty() ? "" : "可先回顾前置专题 " + String.join("、", topic.prerequisites) + "。";
                yield "题库标注「" + tags + "」。先试着用「" + topic.name + "」描述一个小样例：" + topic.summary
                        + prerequisites + "\n从「" + firstStep(topic) + "」入手。如果去掉一个重复计算，你至少需要保留哪些信息？"
                        + "把这个问题写成一句能用样例验证的判断。";
            }
            case 3 -> "尝试用「" + topic.name + "」写出每一步处理前后应保持的性质。"
                    + property(topic) + "\n用题面的最大输入核对时间和空间预算，并用最小样例验证初始化与结束条件。";
            default -> {
                List<String> steps = new ArrayList<>();
                steps.add("按题面读入一组数据，确认下标和各项范围。");
                steps.add("初始化「" + topic.name + "」需要的状态。");
                steps.addAll(topic.steps);
                steps.add("根据处理后的状态生成题目要求的答案，按格式输出。");
                StringBuilder skeleton = new StringBuilder("伪代码骨架（把每一步中的状态和条件替换成题面变量）\n");
                for (int i = 0; i < steps.size(); i++) skeleton.append(i + 1).append(". ").append(steps.get(i)).append('\n');
                yield skeleton + "边界检查：最小合法输入、重复值、首尾下标、运算位宽，以及多组数据间的状态清理。";
            }
        };
        if (mistakes.isEmpty()) return content;
        return content + "\n近期错因自查：" + String.join("；", mistakes) + "。选一个相关边界手算一次。";
    }

    private String property(Topic topic) {
        return switch (topic.name) {
            case "二分", "二分答案" -> "明确判定在什么方向保持单调，以及哪一侧一定包含边界。目标是 O(log n) 次缩区间；二分答案再乘每次判定的成本。";
            case "前缀和与差分" -> "定义前缀记录前 i 个元素的累计量，从两个前缀的关系推导区间结果。若每次查询都是常数个前缀，目标 O(n+q)。";
            case "广度优先搜索" -> "同一层的状态经过同样多步，首次入队时标记。显式无权图的遍历目标 O(V+E)。";
            case "最短路", "Dijkstra" -> "先检查权重是否允许负数。非负权时，确认取出的当前最短距离何时可定值，并分析堆版本 O((V+E) log V) 能否通过。";
            case "贪心" -> "找出交换当前选择后仍可行且目标不会变差的条件。若主要开销是排序，检查 O(n log n) 加一次线性扫描是否足够。";
            case "动态规划", "线性DP", "背包DP", "区间DP", "树形DP", "状压DP", "数位DP", "概率与期望DP" ->
                    "给状态写出已处理范围和保存的量，列出合法前驱并确定计算顺序。目标操作次数是可达状态数乘每个状态的转移成本。";
            default -> "围绕「" + firstStep(topic) + "」写出更新前的条件与更新后的保证。"
                    + "尝试把重复枚举缩到一次遍历或一次预处理加若干查询，再按状态数和单次操作成本计算复杂度目标。";
        };
    }

    private String firstStep(Topic topic) {
        return topic.steps.isEmpty() ? "明确状态及其输入" : topic.steps.get(0);
    }

    private List<HintLevel> decode(String payload) {
        try {
            return json.readValue(payload, new TypeReference<>() {});
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("提示进度读取失败", ex);
        }
    }

    private String encode(List<HintLevel> hints) {
        try {
            return json.writeValueAsString(hints);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("提示进度保存失败", ex);
        }
    }
}
