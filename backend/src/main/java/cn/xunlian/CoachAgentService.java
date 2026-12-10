package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Pattern;

import static cn.xunlian.Models.*;
import static cn.xunlian.SessionSupport.bad;

@Service
public class CoachAgentService {
    private static final int MAX_TOOLS = 3;
    private static final String PROFILE = "get_profile_overview";
    private static final String REVIEWS = "get_due_reviews";
    private static final String PLAN = "inspect_current_plan";
    private static final String SEARCH = "search_candidate_problems";
    private static final String CONTESTS = "get_contest_and_judge_recent";
    private static final Set<String> TOOLS = Set.of(PROFILE, REVIEWS, PLAN, SEARCH, CONTESTS);
    private static final Map<String, String> TOPIC_ALIASES = Map.of(
            "binary search", "二分", "breadth-first", "搜索", "bfs", "搜索", "dfs", "搜索",
            "graph", "图论", "dynamic programming", "动态规划", "dp", "动态规划",
            "greedy", "贪心", "two pointers", "双指针", "geometry", "计算几何");
    private static final Pattern RATING_BAND = Pattern.compile("(?<![0-9])([0-9]{3,4})\\s*[-–—~～至到]\\s*([0-9]{3,4})(?![0-9])");
    private final CoachStore store;
    private final ProfileModeler profiles;
    private final UtilityModeler utility;
    private final CoachMemory memory;
    private final ReviewScheduleService reviews;
    private final Planner planner;
    private final TopicService topics;
    private final LocalJudgeService judge;
    private final VirtualContestService contests;
    private final AiCoach ai;
    private final PromptTemplates prompts;
    private final ObjectMapper json;

    public CoachAgentService(CoachStore store, ProfileModeler profiles, UtilityModeler utility, CoachMemory memory,
                             ReviewScheduleService reviews, Planner planner, TopicService topics, LocalJudgeService judge,
                             VirtualContestService contests, AiCoach ai, PromptTemplates prompts, ObjectMapper json) {
        this.store = store;
        this.profiles = profiles;
        this.utility = utility;
        this.memory = memory;
        this.reviews = reviews;
        this.planner = planner;
        this.topics = topics;
        this.judge = judge;
        this.contests = contests;
        this.ai = ai;
        this.prompts = prompts;
        this.json = json;
    }

    public record Message(String role, String content) {}
    public record Ask(String message, List<Message> history) {}
    public record ToolCall(String tool, String reason, String summary) {}
    public record Reply(String answer, String engine, List<ToolCall> toolCalls, List<Problem> suggestedProblems,
                        List<String> suggestedActions) {}
    private record ToolResult(Object data, String summary, String action, List<Problem> problems) {
        ToolResult(Object data, String summary, String action) { this(data, summary, action, List.of()); }
    }
    private record Execution(ToolCall call, ToolResult result) {}
    private record DayBudget(int day, int budget, int scheduled, int remaining) {}
    private record PlanTask(String id, String problemId, String title, int day, int minutes, String status) {}

    public Reply coach(Account account, Ask request) {
        String message = Objects.toString(request.message(), "").strip();
        if (message.isEmpty() || message.length() > 1500) bad("请输入 1～1500 个字符的训练问题");
        List<Message> history = request.history() == null ? List.of() : request.history();
        if (history.size() > 20 || history.stream().anyMatch(item -> item == null
                || !Set.of("user", "assistant").contains(Objects.toString(item.role(), ""))
                || item.content() == null || item.content().isBlank() || item.content().length() > 1500)) {
            bad("请提供至多 20 条有效的对话记录，每条不超过 1500 个字符");
        }

        long userId = account.id();
        Workspace workspace = store.snapshot(userId).workspace();
        Map<String, Execution> executed = new LinkedHashMap<>();
        for (int turn = 0; turn <= MAX_TOOLS; turn++) {
            boolean allowTools = turn < MAX_TOOLS;
            List<Map<String, Object>> evidence = executed.values().stream().map(item ->
                    Map.of("tool", item.call().tool(), "result", item.result().data())).toList();
            JsonNode response = ai.featureCompletion(account, prompts.coachAgent,
                    Map.of("message", message, "history", history, "toolResults", evidence, "allowTools", allowTools));
            String answer = response.path("answer").asText("").strip();
            if (response.path("answer").isTextual() && !answer.isEmpty() && !executed.isEmpty()) {
                return reply(clip(answer, 3000), "model", executed, actions(response.path("suggestedActions")));
            }
            String tool = response.path("tool").asText("");
            JsonNode args = response.path("args");
            if (!allowTools || !TOOLS.contains(tool) || executed.containsKey(tool) || !(args.isObject() || args.isMissingNode())) break;
            String reason = clip(response.path("reason").asText("").strip(), 160);
            run(executed, userId, workspace, tool, args, reason.isEmpty() ? "根据对话查询训练数据" : reason);
        }

        String intent = (history.stream().filter(item -> "user".equals(item.role())).reduce((first, last) -> last)
                .map(Message::content).orElse("") + " " + message).toLowerCase(Locale.ROOT);
        List<String> routed = route(message.toLowerCase(Locale.ROOT));
        if (routed.equals(List.of(PROFILE, PLAN)) && message.length() <= 40) routed = route(intent);
        JsonNode args = searchArguments(message.toLowerCase(Locale.ROOT), intent);
        for (String tool : routed) {
            if (executed.size() >= MAX_TOOLS) break;
            if (!executed.containsKey(tool)) run(executed, userId, workspace, tool, args, reason(tool));
        }
        List<Execution> ordered = new ArrayList<>();
        routed.stream().map(executed::get).filter(Objects::nonNull).forEach(ordered::add);
        if (ordered.isEmpty()) ordered.addAll(executed.values());
        String answer = String.join("\n\n", ordered.stream().map(item -> item.result().summary()).toList());
        List<String> actions = ordered.stream().map(item -> item.result().action()).filter(action -> !action.isBlank()).distinct().toList();
        if (!actions.isEmpty()) answer += "\n\n建议先做：" + actions.get(0);
        return reply(answer, "rules", executed, actions);
    }

    private JsonNode searchArguments(String message, String withHistory) {
        var args = json.createObjectNode();
        String topic = findTopic(message).or(() -> findTopic(withHistory)).orElse("");
        if (!topic.isEmpty()) args.put("topic", topic);
        var matcher = RATING_BAND.matcher(message);
        if (matcher.find()) {
            args.put("minRating", Integer.parseInt(matcher.group(1)));
            args.put("maxRating", Integer.parseInt(matcher.group(2)));
        }
        return args;
    }

    private Optional<String> findTopic(String text) {
        Optional<String> name = topics.names().stream().filter(text::contains)
                .sorted(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder())).findFirst();
        return name.or(() -> TOPIC_ALIASES.entrySet().stream()
                .filter(entry -> Pattern.compile("\\b" + Pattern.quote(entry.getKey()) + "\\b").matcher(text).find())
                .sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).findFirst());
    }

    private List<String> route(String message) {
        Set<String> result = new LinkedHashSet<>();
        if (contains(message, "虚拟赛", "比赛", "罚时", "判题", "对拍", "contest", "judge")) result.add(CONTESTS);
        if (contains(message, "错题", "复习", "错因", "忘", "到期", "review", "mistake")) result.add(REVIEWS);
        if (contains(message, "计划", "安排", "时间预算", "今天", "plan", "budget")) result.add(PLAN);
        if (contains(message, "推荐", "找题", "选题", "练什么", "刷题", "recommend", "problem", "practice")
                || findTopic(message).isPresent()) result.add(SEARCH);
        if (contains(message, "水平", "效用", "薄弱", "总体", "能力", "level", "utility", "profile", "progress")) result.add(PROFILE);
        if (result.isEmpty()) return List.of(PROFILE, PLAN);
        if (result.equals(Set.of(SEARCH))) result.add(PROFILE);
        return result.stream().limit(MAX_TOOLS).toList();
    }

    private static boolean contains(String message, String... terms) {
        return Arrays.stream(terms).anyMatch(message::contains);
    }

    private static String reason(String tool) {
        return switch (tool) {
            case REVIEWS -> "核对到期复习与反复出现的错因";
            case PLAN -> "核对待做任务和每天剩余时间";
            case SEARCH -> "按专题和当前难度带查找可练题目";
            case CONTESTS -> "查看最近比赛和判题记录";
            default -> "核对训练等级、强弱项和训练效用";
        };
    }

    private void run(Map<String, Execution> executed, long userId, Workspace workspace, String tool, JsonNode args, String reason) {
        ToolResult result = switch (tool) {
            case PROFILE -> profile(userId, workspace);
            case REVIEWS -> review(userId);
            case PLAN -> plan(workspace);
            case SEARCH -> search(userId, workspace, args);
            case CONTESTS -> contests(userId);
            default -> throw new IllegalArgumentException("Unknown coach tool");
        };
        executed.put(tool, new Execution(new ToolCall(tool, reason, result.summary()), result));
    }

    private ToolResult profile(long userId, Workspace workspace) {
        int level = Planner.trainingLevel(workspace);
        ProfileModel profile = profiles.build(workspace, store.problems());
        UtilitySummary summary = utility.build(workspace, store.problems(), level);
        List<String> statements = memory.activeStatements(userId, 3);
        String overview = "当前训练等级 " + level + "，已记录 " + profile.samples + " 次训练反馈，独立完成率 "
                + Math.round(profile.independentRate * 100) + "%。" + summary.receipt;
        if (!profile.strengths.isEmpty()) overview += "优势：" + profile.strengths.get(0) + "。";
        if (!profile.weaknesses.isEmpty()) overview += "薄弱项：" + profile.weaknesses.get(0) + "。";
        if (!statements.isEmpty()) overview += "已有训练记忆：" + statements.get(0) + "。";
        return new ToolResult(Map.of("trainingLevel", level, "strengths", profile.strengths, "weaknesses", profile.weaknesses,
                "independentRate", profile.independentRate, "utility", Map.of("total", summary.totalUtility, "average", summary.avgUtility,
                        "samples", summary.samples, "trend", summary.trend.stream().skip(Math.max(0, summary.trend.size() - 6)).toList(),
                        "receipt", summary.receipt), "memory", statements), overview,
                profile.weaknesses.isEmpty() ? "完成一道限时练习并记录独立程度与实际用时。"
                        : "选一道「" + profile.weaknesses.get(0).split("：", 2)[0] + "」基础题，限时作答后写下卡点。");
    }

    private ToolResult review(long userId) {
        ReviewScheduleService.Due due = reviews.due(userId);
        ReviewScheduleService.Mistakes mistakes = reviews.mistakes(userId, "all", "active");
        List<ReviewScheduleService.Item> items = due.dueItems().stream().limit(5).toList();
        List<String> common = mistakes.causeCounts().entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(3).map(entry -> entry.getKey() + "（" + entry.getValue() + " 道）").toList();
        String summary = "复习队列有 " + due.dueCount() + " 道到期题、" + due.upcomingCount() + " 道即将复习、"
                + due.masteredCount() + " 道已掌握。";
        if (!items.isEmpty()) summary += "优先处理 " + items.get(0).problem().title + "（已逾期 "
                + items.get(0).overdueDays() + " 天）。";
        if (!common.isEmpty()) summary += "常见错因：" + String.join("、", common) + "。";
        return new ToolResult(Map.of("dueCount", due.dueCount(), "upcomingCount", due.upcomingCount(),
                "masteredCount", due.masteredCount(), "dueItems", items, "causeCounts", mistakes.causeCounts()), summary,
                items.isEmpty() ? "查看下一道复习的到期时间，并在下一次训练留出 15 分钟。"
                        : "先闭卷写出「" + items.get(0).problem().title + "」的解法和边界，再提交复习结果。");
    }

    private ToolResult plan(Workspace workspace) {
        Plan plan = workspace.plan;
        if (plan == null) return new ToolResult(Map.of("dailyMinutes", workspace.profile.dailyMinutes, "hasPlan", false),
                "当前还没有训练计划。个人设置的周训练时间预算为 " + workspace.profile.dailyMinutes.stream()
                        .mapToInt(Integer::intValue).sum() + " 分钟。",
                "生成本周计划，先完成一项与目标专题匹配的任务。");
        List<PlanTask> pending = new ArrayList<>();
        List<PlanTask> complete = new ArrayList<>();
        int[] scheduled = new int[7];
        for (Task task : plan.tasks) {
            if (task.day >= 0 && task.day < scheduled.length) scheduled[task.day] += task.minutes;
            Problem problem = store.problem(task.problemId);
            PlanTask item = new PlanTask(task.id, task.problemId, problem == null ? task.problemId : problem.title,
                    task.day, task.minutes, task.status);
            ("todo".equals(task.status) ? pending : complete).add(item);
        }
        List<DayBudget> budgets = new ArrayList<>();
        for (int day = 0; day < scheduled.length; day++) {
            int budget = (plan.dailyMinutes.size() == 7 ? plan.dailyMinutes : workspace.profile.dailyMinutes).get(day);
            budgets.add(new DayBudget(day, budget, scheduled[day], budget - scheduled[day]));
        }
        int remaining = budgets.stream().mapToInt(day -> Math.max(0, day.remaining())).sum();
        String summary = "本周计划有 " + pending.size() + " 项待做、" + complete.size() + " 项已处理，共剩余 "
                + remaining + " 分钟可安排。";
        List<String> overloaded = budgets.stream().filter(day -> day.remaining() < 0).map(day -> "周" + (day.day() + 1)
                + "超出 " + -day.remaining() + " 分钟").toList();
        if (!overloaded.isEmpty()) summary += String.join("，", overloaded) + "。";
        if (!pending.isEmpty()) summary += "首项待做是「" + pending.get(0).title() + "」，预计 " + pending.get(0).minutes() + " 分钟。";
        String action = overloaded.isEmpty()
                ? pending.isEmpty() ? "复查本周完成的任务，记录独立完成率和时间偏差。" : "按现有预算完成首项待做任务，避免额外挤占复盘时间。"
                : "把超出当天预算的待做任务移动到有余量的一天。";
        return new ToolResult(Map.of("hasPlan", true, "dailyBudgets", budgets, "pending", pending, "completed", complete,
                "weekStart", Objects.toString(plan.weekStart, "")), summary, action);
    }

    private ToolResult search(long userId, Workspace workspace, JsonNode args) {
        String topic = args.path("topic").asText("").strip();
        int min = args.path("minRating").asInt(0);
        int max = args.path("maxRating").asInt(0);
        if ((!topic.isEmpty() && !topics.names().contains(topic)) || min < 0 || max < 0 || min > 3500 || max > 3500
                || (min > 0 && max > 0 && min > max)) {
            return new ToolResult(Map.of("problems", List.of(), "error", "专题或难度范围无效"), "专题或难度范围无效。", "请明确题库里的专题和评分范围。");
        }
        int level = Planner.trainingLevel(workspace);
        if (!topic.isEmpty()) {
            Workspace scoped = new Workspace();
            scoped.profile = store.copy(workspace.profile, Profile.class);
            scoped.profile.topics = List.of(topic);
            scoped.assessment = workspace.assessment;
            scoped.assessmentHistory = workspace.assessmentHistory;
            scoped.feedback = workspace.feedback;
            scoped.sync = workspace.sync;
            workspace = scoped;
        }
        List<Problem> candidates = planner.candidates(userId, workspace).stream()
                .filter(problem -> min == 0 || problem.rating != null && problem.rating >= min)
                .filter(problem -> max == 0 || problem.rating != null && problem.rating <= max)
                .sorted(Comparator.comparingInt((Problem problem) -> problem.rating == null ? 900 : Math.abs(problem.rating - level))
                        .thenComparingInt(problem -> problem.minutes).thenComparing(problem -> problem.id))
                .limit(4).toList();
        String scope = topic.isEmpty() ? "当前训练专题" : "「" + topic + "」";
        String summary = candidates.isEmpty() ? scope + "下未找到符合当前难度带和指定评分范围的未完成题目。"
                : "按训练等级 " + level + " 在" + scope + "筛到：" + String.join("、", candidates.stream()
                .map(problem -> problem.title + "（" + problem.code + (problem.rating == null ? "" : "，" + problem.rating + " 分")
                        + "，约 " + problem.minutes + " 分钟）").toList()) + "。";
        String action = candidates.isEmpty() ? "在当前训练等级附近放宽评分范围后重新选题。"
                : "先做「" + candidates.get(0).title + "」，给自己 " + candidates.get(0).minutes + " 分钟并记录用时。";
        return new ToolResult(Map.of("topic", topic, "minRating", min, "maxRating", max, "problems", candidates), summary, action, candidates);
    }

    private ToolResult contests(long userId) {
        List<LocalJudgeService.HistoryEntry> runs = judge.history(userId).stream().limit(5).toList();
        var recent = contests.list(userId).history().stream().limit(3).toList();
        List<Map<String, Object>> evidence = recent.stream().map(contest -> Map.<String, Object>of("title", contest.title,
                "solvedCount", contest.solvedCount, "problemCount", contest.problems.size(), "penaltyMinutes", contest.totalPenaltyMinutes,
                "bottlenecks", contest.bottlenecks, "followUpTopics", contest.followUpTopics)).toList();
        String summary = runs.isEmpty() ? "暂无本地判题记录。" : "最近一次本地判题结果为 " + runs.get(0).verdict() + "。";
        if (recent.isEmpty()) {
            return new ToolResult(Map.of("judgeRuns", runs, "contests", evidence), summary + "暂无已结束的虚拟赛。",
                    "完成一次限时虚拟赛，记录每次错交和通过时间。");
        }
        var last = recent.get(0);
        summary += "最近的「" + last.title + "」通过 " + last.solvedCount + "/" + last.problems.size() + " 道题，罚时 "
                + last.totalPenaltyMinutes + " 分钟。";
        if (!last.bottlenecks.isEmpty()) summary += "首个复盘点：" + last.bottlenecks.get(0) + "。";
        return new ToolResult(Map.of("judgeRuns", runs, "contests", evidence), summary,
                last.followUpTopics.isEmpty() ? "重看比赛用时分布，选一题复现赛时思路。"
                        : "针对「" + last.followUpTopics.get(0) + "」重做本场一道错题。");
    }

    private static List<String> actions(JsonNode node) {
        List<String> actions = new ArrayList<>();
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (item.isTextual() && !item.asText().isBlank()) actions.add(clip(item.asText().strip(), 200));
                if (actions.size() == 5) break;
            }
        }
        return actions;
    }

    private static Reply reply(String answer, String engine, Map<String, Execution> executed, List<String> actions) {
        List<ToolCall> calls = executed.values().stream().map(Execution::call).toList();
        List<Problem> problems = executed.values().stream().flatMap(item -> item.result().problems().stream()).toList();
        return new Reply(answer, engine, calls, problems, actions);
    }

    private static String clip(String value, int limit) {
        return value.substring(0, Math.min(value.length(), limit));
    }
}
