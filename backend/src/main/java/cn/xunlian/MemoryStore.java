package cn.xunlian;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.*;

import static cn.xunlian.Models.*;

/** SQLite 里的教练记忆：观察（有出处的判断）与训练事件。 */
@Repository
@DependsOnDatabaseInitialization
public class MemoryStore {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final String upsertSql;

    public MemoryStore(JdbcTemplate db, ObjectMapper json,
                       @Value("${spring.datasource.driver-class-name:org.sqlite.JDBC}") String driver) {
        this.db = db;
        this.json = json;
        this.upsertSql = upsertSql(driver == null || !driver.toLowerCase().contains("mysql"));
    }

    /** SQLite 用 ON CONFLICT，MySQL 用 ON DUPLICATE KEY UPDATE，两者语义一致但语法不通用。 */
    private static String upsertSql(boolean sqlite) {
        String insert = """
                INSERT INTO observations(id,user_id,kind,statement,detail,source_type,source_id,weight,active,created_at,updated_at)
                VALUES(?,?,?,?,?,?,?,?,1,?,?)
                """;
        if (sqlite) {
            return insert + """
                    ON CONFLICT(user_id,kind,statement) DO UPDATE SET
                      weight = excluded.weight,
                      detail = COALESCE(excluded.detail, observations.detail),
                      source_type = excluded.source_type,
                      source_id = excluded.source_id,
                      updated_at = excluded.updated_at
                    """;
        }
        return insert + """
                ON DUPLICATE KEY UPDATE
                  weight = VALUES(weight),
                  detail = COALESCE(VALUES(detail), detail),
                  source_type = VALUES(source_type),
                  source_id = VALUES(source_id),
                  updated_at = VALUES(updated_at)
                """;
    }

    public List<Observation> list(long userId, boolean activeOnly) {
        String sql = """
                SELECT o.*, c.topic AS claim_topic, c.cause AS claim_cause
                  FROM observations o LEFT JOIN coach_claims c ON c.user_id=o.user_id AND c.observation_id=o.id
                 WHERE o.user_id=?
                """ + (activeOnly ? " AND o.active=1" : "") + " ORDER BY o.updated_at DESC, o.id";
        Map<String, List<MemoryEvidence>> sources = new HashMap<>();
        db.query("SELECT * FROM coach_evidence WHERE user_id=? ORDER BY occurred_at,feedback_id", rs -> {
            sources.computeIfAbsent(rs.getString("observation_id"), ignored -> new ArrayList<>()).add(
                    new MemoryEvidence(rs.getString("feedback_id"), rs.getString("problem_id"), rs.getString("code"),
                            rs.getString("occurred_at"), rs.getString("evidence_role"), rs.getString("detail")));
        }, userId);
        var rows = db.query(sql, (rs, row) -> {
            Observation item = new Observation();
            item.id = rs.getString("id");
            item.kind = rs.getString("kind");
            item.statement = rs.getString("statement");
            item.detail = rs.getString("detail");
            item.sourceType = rs.getString("source_type");
            item.sourceId = rs.getString("source_id");
            item.weight = rs.getDouble("weight");
            item.active = rs.getBoolean("active");
            item.createdAt = rs.getString("created_at");
            item.updatedAt = rs.getString("updated_at");
            item.topic = Objects.toString(rs.getString("claim_topic"), "");
            item.cause = Objects.toString(rs.getString("claim_cause"), "");
            item.evidence = sources.getOrDefault(item.id, List.of());
            if ("feedback".equals(item.sourceType)) summarize(item, LocalDate.now(Nlp.ZONE));
            if ("code_folder".equals(item.sourceType) && "strength".equals(item.kind)) item.kind = "exposure";
            return item;
        }, userId);
        return rows.stream().filter(o -> !"retired".equals(o.status))
                .filter(o -> !activeOnly || (o.active && !"stable".equals(o.status)))
                .sorted(Comparator.comparing((Observation o) -> !o.active)
                        .thenComparing(o -> !o.due).thenComparing(o -> !"error_pattern".equals(o.kind))).toList();
    }

    /** Derive current state from dated, distinct sources. Replacing a review also removes its past contribution. */
    static void summarize(Observation o, LocalDate today) {
        Set<String> affected = new HashSet<>(), checked = new HashSet<>();
        LocalDate next = null;
        MemoryEvidence latest = null;
        for (var e : o.evidence) {
            LocalDate when;
            try { when = Instant.parse(e.createdAt()).atZone(Nlp.ZONE).toLocalDate(); }
            catch (DateTimeException ex) { continue; }
            if ("example".equals(e.role())) {
                affected.add(e.problemId());
                o.practiceCount++;
                latest = e;
                checked.clear();
                next = when.plusDays(3);
            } else if (next != null && !when.isBefore(next) && checked.size() < 2) {
                if ("verified".equals(e.role()) && !affected.contains(e.problemId()) && checked.add(e.problemId())) {
                    next = when.plusDays(4);
                } else if ("assisted".equals(e.role())) {
                    next = when.plusDays(1);
                }
            }
        }
        if (latest == null) { o.status = "retired"; o.active = false; return; }
        o.sourceId = latest.feedbackId();
        o.detail = latest.detail();
        o.problemCount = affected.size();
        o.weight = o.problemCount;
        if (!"error_pattern".equals(o.kind)) return;
        o.validations = checked.size();
        String action = "\n下次检查 · ";
        o.reminder = o.sourceId != null && o.sourceId.startsWith("diag-") && o.detail != null && o.detail.contains(action)
                ? o.detail.substring(o.detail.lastIndexOf(action) + action.length())
                : checkFor(o.topic, o.cause, o.detail);
        if (o.validations >= 2) { o.status = "stable"; return; }
        o.dueOn = next.toString();
        o.due = o.active && !next.isAfter(today);
        o.status = o.validations > 0 ? "improving" : o.problemCount >= 2 ? "recurring" : "observing";
    }

    static String checkFor(String topic, String cause, String detail) {
        if ("实现".equals(cause) && detail != null && detail.matches("(?s).*(过期|失效|旧)的?(堆|节点|结点|状态|距离|元素).*"))
            return "让同一节点先以 10、再以 3 入堆。弹出旧值 10 时，检查是否跳过了重复扩展。";
        if ("边界".equals(cause) && detail != null && (detail.contains("upper_bound") || detail.contains("lower_bound")
                || detail.contains("等于预算")))
            return "在 [2, 3, 3, 5] 中查 3。小于 3 的有 1 个，不大于 3 的有 3 个，核对题目需要哪一个。";
        if ("实现".equals(cause) && detail != null && detail.matches("(?s).*(溢出|long long|爆 int|整数范围).*"))
            return "先算最坏中间值，再检查乘法之前是否已转为足够宽的类型。";
        if (detail != null && (detail.contains("数组越界") || detail.contains("下标越界")))
            return "列出合法下标区间，分别试空输入、首项和最后一项。";
        if ("算法".equals(cause) || "边界".equals(cause) || "审题".equals(cause)) {
            String specific = switch (topic) {
                case "二分", "二分答案" -> "列出左右端的含义，用重复值、全不满足、全满足各推一次。";
                case "计算几何", "凸包" -> "核对向量顺序，分别试一次共线、左转和右转。";
                case "字符串", "KMP", "AC自动机" -> "试全相同字符与重叠匹配，手推最后一次失配。";
                case "前缀和与差分", "线段树", "树状数组" -> "用单点区间和从首项开始的区间，核对两个端点。";
                case "背包DP" -> "只留一件物品，把容量设为两倍，检查转移有没有重复取。";
                case "并查集" -> "合并已经连通的两点，检查连通块数是否保持不变。";
                case "最短路", "Dijkstra" -> "先查边权和不可达点，再考虑节点什么时候能定型。";
                case "组合计数" -> "先写出每一类的可选数量和重数，再核对选满、选不够和恰好卡在端点的情况。";
                case "多项式与FFT", "NTT" -> "先算卷积结果的项数，核对恰为 2 的幂和多一项时的补零长度。";
                case "构造" -> "写出构造后一定成立的条件，再找一个最小的失败输入。";
                default -> "";
            };
            if (!specific.isEmpty()) return specific;
        }
        return switch(cause) {
            case "边界" -> "手推最小输入、重复值和最后一个位置。";
            case "实现" -> "连跑两组数据，检查初始化、数组长度和整数范围。";
            case "审题" -> "圈出比较符号、输入组数和数据范围。";
            case "复杂度" -> "把最大数据代入循环次数，核对时间上限。";
            case "时间" -> "先定换题时间，再写出能拿到的部分分。";
            default -> "先写状态与不变量，再用一个小样例验证。";
        };
    }

    boolean beginImport(long user) {
        if (db.queryForObject("SELECT COUNT(*) FROM memory_imports WHERE user_id=?", Integer.class, user) > 0) return false;
        db.update("UPDATE observations SET kind='exposure' WHERE user_id=? AND source_type='code_folder' AND kind='strength'", user);
        db.update("INSERT INTO memory_imports(user_id,imported_at) VALUES(?,?)", user, Instant.now().toString());
        return true;
    }

    void syncProfile(long user, String kind, String statement, String detail) {
        db.update("DELETE FROM observations WHERE user_id=? AND source_type='profile' AND kind=? AND statement<>?",
                user, kind, statement);
        if (!statement.isBlank() && db.queryForObject("SELECT COUNT(*) FROM observations WHERE user_id=? AND kind=? AND statement=?",
                Integer.class, user, kind, statement) == 0) {
            upsert(user, kind, statement, detail, "profile", null, 1);
        }
    }

    List<String> detach(long user, String feedbackId) {
        List<String> previous = db.queryForList("""
                SELECT observation_id FROM coach_evidence WHERE user_id=? AND feedback_id=? AND evidence_role='example'
                """, String.class, user, feedbackId);
        db.update("DELETE FROM coach_evidence WHERE user_id=? AND feedback_id=?", user, feedbackId);
        return previous;
    }

    void linkExample(long user, Feedback feedback, Problem problem, String topic, String cause, String kind,
                     String statement, String detail) {
        String key = kind + "|" + topic + "|" + cause;
        String id = db.queryForList("SELECT observation_id FROM coach_claims WHERE user_id=? AND claim_key=?",
                String.class, user, key).stream().findFirst().orElse(null);
        if (id == null) {
            id = db.queryForList("SELECT id FROM observations WHERE user_id=? AND kind=? AND statement=? AND source_type='feedback'",
                    String.class, user, kind, statement).stream().findFirst().orElse(null);
            if (id == null) {
                id = UUID.randomUUID().toString();
                String now = Instant.now().toString();
                if (db.queryForObject("SELECT COUNT(*) FROM observations WHERE user_id=? AND kind=? AND statement=?",
                        Integer.class, user, kind, statement) > 0) statement += "（复盘）";
                db.update("""
                        INSERT INTO observations(id,user_id,kind,statement,detail,source_type,source_id,weight,active,created_at,updated_at)
                        VALUES(?,?,?,?,?,'feedback',?,1,1,?,?)
                        """, id, user, kind, statement, detail, feedback.id, now, now);
            }
            db.update("INSERT INTO coach_claims(observation_id,user_id,claim_key,topic,cause) VALUES(?,?,?,?,?)", id,user,key,topic,cause);
        }
        link(user, id, feedback, problem, "example", detail);
    }

    void link(long user, String observationId, Feedback feedback, Problem problem, String role, String detail) {
        db.update("""
                INSERT INTO coach_evidence(user_id,observation_id,feedback_id,problem_id,code,occurred_at,evidence_role,detail)
                VALUES(?,?,?,?,?,?,?,?)
                """, user, observationId, feedback.id, feedback.problemId,
                problem == null ? feedback.problemId : problem.code, feedback.createdAt, role, detail);
        db.update("UPDATE observations SET updated_at=? WHERE user_id=? AND id=?", Instant.now().toString(), user, observationId);
    }

    /** A hint is stored against the logical attempt, without modifying the training editor's revision. */
    void recordHelp(long user, Workspace w, Problem problem, String channel) {
        if (problem == null) return;
        Set<String> ids = new HashSet<>();
        w.practices.values().stream().filter(p -> p.finishedAt == null && problem.id.equals(p.problemId))
                .forEach(p -> ids.add(p.taskId));
        if (w.plan != null) w.plan.tasks.stream().filter(t -> problem.id.equals(t.problemId) && "todo".equals(t.status))
                .forEach(t -> ids.add(t.practiceKey()));
        for (String id : ids) {
            db.update("""
                    INSERT INTO coaching_help(user_id,task_id,problem_id,channel,first_at)
                    SELECT ?,?,?,?,? WHERE NOT EXISTS
                      (SELECT 1 FROM coaching_help WHERE user_id=? AND task_id=? AND problem_id=? AND channel=?)
                    """, user, id, problem.id, channel, System.currentTimeMillis(), user, id, problem.id, channel);
        }
    }

    long firstHelp(long user, String task, String problem) {
        Long time = db.queryForObject("SELECT MIN(first_at) FROM coaching_help WHERE user_id=? AND task_id=? AND problem_id=?",
                Long.class, user, task, problem);
        return time == null ? 0 : time;
    }

    public Observation upsert(long userId, String kind, String statement, String detail, String sourceType, String sourceId, double weight) {
        String now = Instant.now().toString();
        String text = statement.length() > 400 ? statement.substring(0, 400) : statement;
        db.update(upsertSql, UUID.randomUUID().toString(), userId, kind, text, detail, sourceType, sourceId, weight, now, now);
        return list(userId, false).stream()
                .filter(item -> item.kind.equals(kind) && item.statement.equals(text))
                .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "记忆写入失败"));
    }

    public void saveFolderSignal(long userId, String kind, String statement, String detail, String reportId) {
        String now = Instant.now().toString();
        int updated = db.update("""
                UPDATE observations SET detail=?,source_id=?,updated_at=?
                WHERE user_id=? AND kind=? AND statement=? AND source_type='code_folder'
                """, detail, reportId, now, userId, kind, statement);
        if (updated == 0 && Boolean.FALSE.equals(db.queryForObject(
                "SELECT COUNT(*) > 0 FROM observations WHERE user_id=? AND kind=? AND statement=?",
                Boolean.class, userId, kind, statement))) {
            upsert(userId, kind, statement, detail, "code_folder", reportId, 0.75);
        }
    }

    public Observation correct(long userId, String id, String statement, Boolean active) {
        Observation current = list(userId, false).stream()
                .filter(item -> item.id.equals(id)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "这条观察已不存在"));
        String text = statement == null || statement.isBlank() ? current.statement
                : (statement.length() > 400 ? statement.substring(0, 400) : statement);
        boolean enabled = active == null ? current.active : active;
        if (!text.equals(current.statement) && db.queryForObject(
                "SELECT COUNT(*) FROM observations WHERE user_id=? AND statement=? AND kind=? AND id<>?",
                Integer.class, userId, text, current.kind, id) > 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已有相同内容的记忆");
        db.update("UPDATE observations SET statement=?,active=?,updated_at=? WHERE id=? AND user_id=?",
                text, enabled ? 1 : 0, Instant.now().toString(), id, userId);
        return list(userId, false).stream().filter(item -> item.id.equals(id)).findFirst().orElseThrow();
    }

    @org.springframework.transaction.annotation.Transactional
    public void remove(long userId, String id) {
        if (db.queryForObject("SELECT COUNT(*) FROM observations WHERE user_id=? AND id=?", Integer.class, userId, id) == 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "这条观察已不存在");
        db.update("DELETE FROM recall_examples WHERE user_id=? AND observation_id=?", userId, id);
        db.update("DELETE FROM recall_attempts WHERE user_id=? AND item_key=?", userId, id);
        db.update("DELETE FROM recall_preferences WHERE user_id=? AND item_key=?", userId, id);
        db.update("DELETE FROM coach_evidence WHERE user_id=? AND observation_id=?", userId, id);
        db.update("DELETE FROM coach_claims WHERE user_id=? AND observation_id=?", userId, id);
        db.update("DELETE FROM observations WHERE id=? AND user_id=?", id, userId);
    }

    public void event(long userId, String type, String summary, Object payload) {
        db.update("INSERT INTO training_events(id,user_id,type,summary,payload,created_at) VALUES(?,?,?,?,?,?)",
                UUID.randomUUID().toString(), userId, type,
                summary.length() > 400 ? summary.substring(0, 400) : summary,
                payload == null ? null : encode(payload), Instant.now().toString());
    }

    public List<Event> events(long userId, int limit) {
        return db.query("SELECT * FROM training_events WHERE user_id=? ORDER BY created_at DESC LIMIT ?", (rs, row) -> {
            Event item = new Event();
            item.id = rs.getString("id");
            item.type = rs.getString("type");
            item.summary = rs.getString("summary");
            item.createdAt = rs.getString("created_at");
            return item;
        }, userId, limit);
    }

    private String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception ex) { return null; }
    }
}
