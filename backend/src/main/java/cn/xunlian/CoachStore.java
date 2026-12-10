package cn.xunlian;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static cn.xunlian.Models.*;

@Repository
@DependsOnDatabaseInitialization
public class CoachStore {
    private static final String REVISION_CONFLICT = "数据已有更新，请刷新后重试";
    private static final List<String> DEMO_DATA_TABLES = List.of("workspace_tasks", "workspace_feedback",
            "cf_submissions", "observations", "training_events", "code_reviews", "code_workspaces", "cf_verifications",
            "judge_runs", "problem_hints", "review_schedules", "virtual_contests", "atcoder_accounts", "atcoder_submissions",
            "team_members");
    private static final String DEMO_TEAMMATE_PREFIX = "demo-member#";
    private static final SecureRandom INVITES = new SecureRandom();
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final DatabaseMigrator migrator;
    private final Clock clock;
    private final AtomicInteger demoCreations = new AtomicInteger();
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    private volatile List<Problem> catalog = List.of();
    private volatile Map<String, Problem> catalogById = Map.of();

    public CoachStore(JdbcTemplate db, ObjectMapper json, TransactionTemplate tx, DatabaseMigrator migrator, Clock clock) {
        this.db = db;
        this.json = json;
        this.tx = tx;
        this.migrator = migrator;
        this.clock = clock;
    }

    @PostConstruct
    void initialize() throws Exception {
        migrator.migrate();
        try (var catalogStream = new ClassPathResource("catalog.json").getInputStream()) {
            List<Problem> seed = json.readValue(catalogStream, new TypeReference<>() {});
            saveProblems(seed);
        }
        pruneExpiredDemos();
        if (accountByName("demo") == null) {
            tx.executeWithoutResult(status -> {
                Account demo = createAccount("demo", UUID.randomUUID().toString(), true);
                seedDemoCfSubmissions(demo.id());
                seedDemoCodeWorkspace(demo.id());
                seedDemoMemory(demo.id());
            });
        }
        backfillWorkspaceRows();
    }

    public Account accountByName(String username) {
        return db.query("SELECT * FROM accounts WHERE username=?", (rs, row) ->
                new Account(rs.getLong("id"), rs.getString("username"), rs.getString("password_hash"), rs.getBoolean("demo")), username)
                .stream().findFirst().orElse(null);
    }

    public Account account(long id) {
        Account account = findAccount(id);
        if (account == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录");
        return account;
    }

    Account findAccount(long id) {
        return db.query("SELECT * FROM accounts WHERE id=?", (rs, row) ->
                new Account(rs.getLong("id"), rs.getString("username"), rs.getString("password_hash"), rs.getBoolean("demo")), id)
                .stream().findFirst().orElse(null);
    }

    public Account createAccount(String username, String password, boolean demo) {
        String hash = passwords.encode(password);
        Workspace workspace = demo ? demoWorkspace() : new Workspace();
        if (!demo) workspace.profile.name = username;
        try {
            return tx.execute(status -> insertAccount(username, hash, demo, workspace));
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "用户名已被使用");
        } catch (org.springframework.dao.DataAccessException ex) {
            // SQLite 的唯一约束不一定被翻译成 DuplicateKeyException，这里兜住同一语义。
            if (String.valueOf(ex.getMessage()).contains("UNIQUE")) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "用户名已被使用");
            }
            throw ex;
        }
    }

    private Account insertAccount(String username, String hash, boolean demo, Workspace workspace) {
        db.update("INSERT INTO accounts(username,password_hash,demo) VALUES(?,?,?)", username, hash, demo);
        Account account = accountByName(username);
        db.update("INSERT INTO workspaces(user_id,revision,payload) VALUES(?,0,?)", account.id(), encode(workspace));
        insertTaskRows(account.id(), workspace.plan);
        insertFeedbackRows(account.id(), workspace.feedback);
        return account;
    }

    Account createEphemeralDemo(Long previousId) {
        Account template = accountByName("demo");
        Workspace workspace = snapshot(template.id()).workspace();
        Map<String, String> feedbackIds = new HashMap<>();
        for (Feedback feedback : workspace.feedback) {
            if (feedback.id != null) {
                String previous = feedback.id;
                feedback.id = UUID.randomUUID().toString();
                feedbackIds.put(previous, feedback.id);
            }
        }
        workspace.feedback.add(demoFeedback("CF-71-A", "independent", 18, "先写出最短输入的预期缩写。", 1));
        workspace.feedback.add(demoFeedback("CF-158-A", "editorial", 35, "参考题解才发现相同分值和零分的边界。", 2));
        workspace.feedback.add(demoFeedback("CF-231-A", "independent", 22, "独立完成，用真值计数化简判断。", 4));
        // Drop UUID separators to fit the existing MySQL username column.
        String username = "demo#" + UUID.randomUUID().toString().replace("-", "");
        Account demo = tx.execute(status -> {
            Account account = insertAccount(username, template.passwordHash(), true, workspace);
            db.update("INSERT INTO ephemeral_demos(user_id,created_at) VALUES(?,?)", account.id(), clock.instant().getEpochSecond());
            cloneDemoData(template.id(), account.id(), feedbackIds);
            seedDemoPlatformData(account);
            if (previousId != null) deleteEphemeralDemo(previousId);
            return account;
        });
        if (demoCreations.incrementAndGet() % 50 == 0) pruneExpiredDemos();
        return demo;
    }

    private void cloneDemoData(long templateId, long userId, Map<String, String> feedbackIds) {
        db.update("""
                INSERT INTO cf_submissions(user_id,handle,submission_id,problem_id,verdict,submitted_at)
                SELECT ?,handle,submission_id,problem_id,verdict,submitted_at FROM cf_submissions WHERE user_id=?
                """, userId, templateId);
        db.update("""
                INSERT INTO code_workspaces(user_id,id,revision,payload)
                SELECT ?,id,revision,payload FROM code_workspaces WHERE user_id=?
                """, userId, templateId);
        db.queryForList("SELECT * FROM observations WHERE user_id=?", templateId).forEach(row -> {
            Object sourceId = row.get("source_id");
            if ("feedback".equals(row.get("source_type")) && feedbackIds.containsKey(sourceId)) {
                sourceId = feedbackIds.get(sourceId);
            }
            db.update("""
                    INSERT INTO observations(id,user_id,kind,statement,detail,source_type,source_id,weight,active,created_at,updated_at)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?)
                    """, UUID.randomUUID().toString(), userId, row.get("kind"), row.get("statement"), row.get("detail"),
                    row.get("source_type"), sourceId, row.get("weight"), row.get("active"), row.get("created_at"), row.get("updated_at"));
        });
        db.queryForList("SELECT * FROM training_events WHERE user_id=?", templateId).forEach(row -> db.update("""
                INSERT INTO training_events(id,user_id,type,summary,payload,created_at) VALUES(?,?,?,?,?,?)
                """, UUID.randomUUID().toString(), userId, row.get("type"), row.get("summary"), row.get("payload"), row.get("created_at")));
    }

    void pruneExpiredDemos() {
        long cutoff = clock.instant().minus(Duration.ofHours(24)).getEpochSecond();
        List<Long> expired = db.queryForList("SELECT user_id FROM ephemeral_demos WHERE created_at<? ORDER BY user_id", Long.class, cutoff);
        expired.forEach(id -> tx.executeWithoutResult(status -> deleteEphemeralDemo(id)));
    }

    private void deleteEphemeralDemo(long userId) {
        if (db.update("DELETE FROM ephemeral_demos WHERE user_id=?", userId) == 0) return;
        db.update("UPDATE workspaces SET revision=revision WHERE user_id=?", userId);
        db.update("UPDATE teams SET invite_code=invite_code WHERE coach_user_id=?", userId);
        List<Long> teammates = db.queryForList("""
                SELECT DISTINCT a.id FROM accounts a JOIN team_members m ON m.user_id=a.id
                JOIN teams t ON t.id=m.team_id WHERE t.coach_user_id=? AND a.demo=TRUE AND a.username LIKE ?
                """, Long.class, userId, DEMO_TEAMMATE_PREFIX + "%");
        db.update("DELETE FROM team_assignments WHERE team_id IN (SELECT id FROM teams WHERE coach_user_id=?)", userId);
        db.update("DELETE FROM team_members WHERE team_id IN (SELECT id FROM teams WHERE coach_user_id=?)", userId);
        db.update("DELETE FROM teams WHERE coach_user_id=?", userId);
        teammates.forEach(this::deleteDemoAccountRows);
        deleteDemoAccountRows(userId);
    }

    private void deleteDemoAccountRows(long userId) {
        db.update("DELETE FROM workspaces WHERE user_id=?", userId);
        for (String table : DEMO_DATA_TABLES) db.update("DELETE FROM " + table + " WHERE user_id=?", userId);
        db.update("DELETE FROM accounts WHERE id=?", userId);
    }

    String insertTeam(long coachId, String name, String description) {
        String id = UUID.randomUUID().toString();
        String now = clock.instant().toString();
        for (int attempt = 0; attempt < 5; attempt++) {
            StringBuilder code = new StringBuilder(8);
            for (int i = 0; i < 8; i++) code.append((char) ('A' + INVITES.nextInt(26)));
            try {
                db.update("INSERT INTO teams(id,name,invite_code,coach_user_id,description,created_at) VALUES(?,?,?,?,?,?)",
                        id, name, code.toString(), coachId, description, now);
            } catch (org.springframework.dao.DataIntegrityViolationException ex) {
                if (db.queryForList("SELECT id FROM teams WHERE invite_code=?", String.class, code.toString()).isEmpty()) throw ex;
                continue;
            }
            db.update("INSERT INTO team_members(team_id,user_id,role,joined_at) VALUES(?,?,'coach',?)", id, coachId, now);
            return id;
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "暂时无法生成队伍邀请码，请重试");
    }

    private Feedback demoFeedback(String problemId, String outcome, int minutes, String note, int daysAgo) {
        Feedback feedback = new Feedback();
        feedback.id = UUID.randomUUID().toString();
        feedback.problemId = problemId;
        feedback.outcome = outcome;
        feedback.minutes = minutes;
        feedback.note = note;
        feedback.causes = Nlp.causes(note).stream().map(Nlp.Cause::tag).toList();
        feedback.createdAt = clock.instant().minus(Duration.ofDays(daysAgo)).toString();
        return feedback;
    }

    private void seedDemoPlatformData(Account demo) {
        long userId = demo.id();
        Instant now = clock.instant();
        List<DemoReview> reviews = List.of(
                new DemoReview("CF-158-A", 2, 3, -2, "editorial", "边界条件", "检查满分线是否包含同分选手。", 0, "active"),
                new DemoReview("CF-1249-B2", 1, 1, -1, "stuck", "状态定义", "画一个小置换环，验证每次移动后的状态。", 1, "active"),
                new DemoReview("LG-P2249", 2, 3, 1, "editorial", "边界条件", "重写查找首个等于目标值的位置。", 0, "active"),
                new DemoReview("CF-1182-B", 4, 14, 5, "remembered", "遗漏情况", "用最小十字和多余星号验证。", 2, "active"),
                new DemoReview("CF-706-B", 5, 30, 20, "remembered", "边界条件", "已能独立写出右边界二分。", 5, "mastered"));
        for (DemoReview item : reviews) {
            db.update("""
                    INSERT INTO review_schedules(user_id,problem_id,stage,interval_days,due_at,last_outcome,causes,note,
                        review_count,status,last_reviewed_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
                    """, userId, item.problemId(), item.stage(), item.interval(), now.plus(Duration.ofDays(item.daysUntilDue())).toString(),
                    item.outcome(), encode(List.of(item.cause())), item.note(), item.count(), item.status(),
                    item.count() == 0 ? null : now.minus(Duration.ofDays(7)).toString(), now.toString());
        }
        seedDemoContest(userId, now);
        seedDemoAtCoder(userId, now);
        seedDemoTeam(demo, now);
    }

    private record DemoReview(String problemId, int stage, int interval, int daysUntilDue, String outcome,
                              String cause, String note, int count, String status) {}

    private void seedDemoContest(long userId, Instant now) {
        VirtualContestService.ContestDto contest = new VirtualContestService.ContestDto();
        contest.id = UUID.randomUUID().toString();
        contest.title = "春训模拟赛 · 二分与双指针";
        contest.category = "div3";
        contest.durationMinutes = 90;
        contest.startedAt = now.minus(Duration.ofDays(3)).getEpochSecond();
        contest.endsAt = contest.startedAt + 5400;
        contest.finishedAt = contest.endsAt;
        contest.status = "finished";
        for (String id : List.of("CF-71-A", "CF-706-B", "CF-474-B", "CF-279-B")) {
            contest.problems.add(new VirtualContestService.ContestProblem(Objects.requireNonNull(problem(id))));
        }
        contest.problems.get(0).mark("solved", 480, "manual", "先实现再补边界样例");
        contest.problems.get(1).mark("wrong", 1080, "manual", "同价商品没有全部计入");
        contest.problems.get(1).mark("solved", 1860, "manual", "改用 upper_bound");
        contest.problems.get(2).mark("wrong", 3700, "manual", "前缀和下标错一位");
        VirtualContestService.summarize(contest, 1280);
        db.update("""
                INSERT INTO virtual_contests(id,user_id,title,category,duration_minutes,started_at,ends_at,finished_at,status,payload)
                VALUES(?,?,?,?,?,?,?,?,?,?)
                """, contest.id, userId, contest.title, contest.category, contest.durationMinutes, contest.startedAt,
                contest.endsAt, contest.finishedAt, contest.status, encode(contest));
    }

    private void seedDemoAtCoder(long userId, Instant now) {
        db.update("INSERT INTO atcoder_accounts(user_id,handle,synced_at,submission_count,solved_count) VALUES(?,?,?,?,?)",
                userId, "XunlianDemo", now.toString(), 4, 3);
        String[][] tasks = {{"abc350_a", "Past ABCs", "AC"}, {"abc350_b", "Dentist Aoki", "AC"},
                {"abc350_c", "Sort", "WA"}, {"abc350_c", "Sort", "AC"}};
        for (int i = 0; i < tasks.length; i++) {
            String[] task = tasks[i];
            db.update("""
                    INSERT INTO atcoder_submissions(user_id,submission_id,problem_id,contest_id,title,verdict,submitted_at,difficulty,url)
                    VALUES(?,?,?,?,?,?,?,?,?)
                    """, userId, i + 1, task[0], "abc350", task[1], task[2], now.minus(Duration.ofHours(80 - i * 9L)).getEpochSecond(),
                    i < 2 ? 100 + i * 180 : 510, "https://atcoder.jp/contests/abc350/tasks/" + task[0]);
        }
    }

    private void seedDemoTeam(Account demo, Instant now) {
        String teamId = insertTeam(demo.id(), "ACM 校队春训一组", "每周完成专题训练，周末一起复盘虚拟赛。");
        String[] names = {"林予安", "陈嘉禾", "周小满"};
        String[][] exercises = {{"CF-706-B", "CF-474-B", "CF-279-B", "CF-4-A", "CF-71-A"},
                {"CF-1100-B", "CF-1016-B", "CF-1003-C", "CF-279-B", "CF-158-A"},
                {"CF-1037-C", "CF-1176-C", "CF-1182-B", "CF-474-B", "CF-231-A"}};
        for (int i = 0; i < names.length; i++) {
            Workspace learner = new Workspace();
            learner.profile.name = names[i];
            learner.profile.handle = "XunlianDemo" + (i + 1);
            learner.profile.level = 1000 + i * 150;
            for (int j = 0; j < exercises[i].length; j++) {
                String outcome = j < 2 + i ? "independent" : j == 4 ? "stuck" : "editorial";
                String note = "independent".equals(outcome) ? "写出思路和两个边界样例后独立通过。" : "边界条件漏判，需要限时重做。";
                learner.feedback.add(demoFeedback(exercises[i][j], outcome, 24 + j * 5 + i * 3, note, j + 1));
            }
            Account teammate = insertAccount(DEMO_TEAMMATE_PREFIX + UUID.randomUUID().toString().replace("-", "").substring(0, 24),
                    demo.passwordHash(), true, learner);
            db.update("INSERT INTO team_members(team_id,user_id,role,joined_at) VALUES(?,?,'member',?)",
                    teamId, teammate.id(), now.minus(Duration.ofDays(10 - i)).toString());
        }
        db.update("""
                INSERT INTO team_assignments(id,team_id,title,description,problem_ids,due_date,created_at)
                VALUES(?,?,?,?,?,?,?)
                """, UUID.randomUUID().toString(), teamId, "第一周 · 二分边界", "提交后写出判定函数和一个容易漏掉的样例。",
                encode(List.of("CF-706-B", "CF-474-B", "CF-279-B")),
                LocalDate.ofInstant(now, ZoneId.of("Asia/Shanghai")).plusDays(4).toString(), now.toString());
    }

    public boolean verifyPassword(Account account, String password) {
        return !account.demo() && passwords.matches(password, account.passwordHash());
    }

    public Snapshot snapshot(long userId) {
        return db.queryForObject("SELECT revision,payload FROM workspaces WHERE user_id=?", (rs, row) ->
                new Snapshot(rs.getLong("revision"), decode(rs.getString("payload"), Workspace.class)), userId);
    }

    public void save(long userId, long revision, Workspace workspace) {
        tx.executeWithoutResult(status -> {
            int count = db.update("UPDATE workspaces SET payload=?,revision=revision+1 WHERE user_id=? AND revision=?",
                    encode(workspace), userId, revision);
            if (count != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, REVISION_CONFLICT);
            replaceWorkspaceRows(userId, workspace);
        });
    }

    <T> T updateLatest(long userId, Function<Snapshot, T> update) {
        return tx.execute(status -> {
            // Claim the write before reading so a simultaneous sync cannot invalidate the feedback revision.
            int count = db.update("UPDATE workspaces SET revision=revision+1 WHERE user_id=?", userId);
            if (count != 1) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录");
            Snapshot latest = snapshot(userId);
            T result = update.apply(new Snapshot(latest.revision() - 1, latest.workspace()));
            persistClaimedWorkspace(userId, latest.workspace());
            return result;
        });
    }

    Snapshot lockWorkspace(long userId) {
        db.update("UPDATE workspaces SET revision=revision WHERE user_id=?", userId);
        if (findAccount(userId) == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录");
        return snapshot(userId);
    }

    private void persistClaimedWorkspace(long userId, Workspace workspace) {
        db.update("UPDATE workspaces SET payload=? WHERE user_id=?", encode(workspace), userId);
        replaceWorkspaceRows(userId, workspace);
    }

    private void backfillWorkspaceRows() {
        for (long userId : db.queryForList("SELECT user_id FROM workspaces", Long.class)) {
            tx.executeWithoutResult(status -> {
                Workspace workspace = lockWorkspace(userId).workspace();
                int taskCount = db.queryForObject("SELECT COUNT(*) FROM workspace_tasks WHERE user_id=?", Integer.class, userId);
                int feedbackCount = db.queryForObject("SELECT COUNT(*) FROM workspace_feedback WHERE user_id=?", Integer.class, userId);
                if (taskCount != (workspace.plan == null ? 0 : workspace.plan.tasks.size())) replaceTaskRows(userId, workspace.plan);
                if (feedbackCount != workspace.feedback.size()) replaceFeedbackRows(userId, workspace.feedback);
            });
        }
    }

    private void replaceWorkspaceRows(long userId, Workspace workspace) {
        replaceTaskRows(userId, workspace.plan);
        replaceFeedbackRows(userId, workspace.feedback);
    }

    private void replaceTaskRows(long userId, Plan plan) {
        db.update("DELETE FROM workspace_tasks WHERE user_id=?", userId);
        insertTaskRows(userId, plan);
    }

    private void insertTaskRows(long userId, Plan plan) {
        if (plan == null) return;
        String updatedAt = clock.instant().toString();
        db.batchUpdate("""
                INSERT INTO workspace_tasks(user_id,task_id,week_start,problem_id,day_index,minutes,status,reason,updated_at)
                VALUES(?,?,?,?,?,?,?,?,?)
                """, plan.tasks, 500, (ps, task) -> {
            ps.setLong(1, userId);
            ps.setString(2, task.id);
            ps.setString(3, Objects.toString(plan.weekStart, ""));
            ps.setString(4, task.problemId);
            ps.setInt(5, task.day);
            ps.setInt(6, task.minutes);
            ps.setString(7, task.status);
            ps.setString(8, task.reason);
            ps.setString(9, updatedAt);
        });
    }

    private void replaceFeedbackRows(long userId, List<Feedback> feedback) {
        db.update("DELETE FROM workspace_feedback WHERE user_id=?", userId);
        insertFeedbackRows(userId, feedback);
    }

    private void insertFeedbackRows(long userId, List<Feedback> feedback) {
        List<Object[]> rows = new ArrayList<>(feedback.size());
        for (int i = 0; i < feedback.size(); i++) {
            Feedback item = feedback.get(i);
            // Old payloads can lack IDs or timestamps. Keep their JSON intact during backfill.
            String id = item.id;
            if (id == null || id.isBlank()) {
                id = UUID.nameUUIDFromBytes(("legacy-feedback:" + userId + ":" + i).getBytes(StandardCharsets.UTF_8)).toString();
            }
            rows.add(new Object[]{id, userId, item.taskId, item.problemId, item.outcome, item.minutes, item.note,
                    item.editorialNotes, item.mistakeNote, encode(item.causes), Objects.toString(item.createdAt, "")});
        }
        db.batchUpdate("""
                INSERT INTO workspace_feedback(id,user_id,task_id,problem_id,outcome,minutes,note,editorial_notes,mistake_note,causes,created_at)
                VALUES(?,?,?,?,?,?,?,?,?,?,?)
                """, rows);
    }

    public List<Map<String, Object>> queryTaskRows(long userId) {
        return db.queryForList("SELECT * FROM workspace_tasks WHERE user_id=? ORDER BY day_index,task_id", userId);
    }

    public List<Map<String, Object>> queryFeedbackRows(long userId) {
        return db.queryForList("SELECT * FROM workspace_feedback WHERE user_id=? ORDER BY created_at,id", userId);
    }

    Map<String, Boolean> feedbackCompletion(long userId) {
        Map<String, Boolean> completion = new HashMap<>();
        db.query("""
                SELECT problem_id, MAX(CASE WHEN outcome<>'stuck' THEN 1 ELSE 0 END) AS completed
                FROM workspace_feedback WHERE user_id=? GROUP BY problem_id
                """, rs -> { completion.put(rs.getString("problem_id"), rs.getBoolean("completed")); }, userId);
        return completion;
    }

    public synchronized void saveProblems(List<Problem> problems) {
        Set<String> known = new HashSet<>(db.queryForList("SELECT id FROM problems", String.class));
        List<Problem> fresh = problems.stream().filter(problem -> !known.contains(problem.id)).toList();
        List<Problem> existing = problems.stream().filter(problem -> known.contains(problem.id)).toList();
        tx.executeWithoutResult(status -> {
            db.batchUpdate("INSERT INTO problems(id,payload) VALUES(?,?)", fresh, 500, (ps, problem) -> {
                ps.setString(1, problem.id);
                ps.setString(2, encode(problem));
            });
            db.batchUpdate("UPDATE problems SET payload=? WHERE id=?", existing, 500, (ps, problem) -> {
                ps.setString(1, encode(problem));
                ps.setString(2, problem.id);
            });
        });
        List<Problem> loaded = db.query("SELECT payload FROM problems ORDER BY id", (rs, row) -> decode(rs.getString(1), Problem.class));
        Map<String, Problem> byId = new LinkedHashMap<>();
        loaded.forEach(problem -> byId.put(problem.id, problem));
        catalogById = Collections.unmodifiableMap(byId);
        catalog = List.copyOf(loaded);
    }

    public List<Problem> problems() {
        return catalog;
    }

    public Problem problem(String id) { return catalogById.get(id); }

    public List<Problem> referencedProblems(Workspace workspace) {
        Set<String> ids = new LinkedHashSet<>();
        if (workspace.plan != null) workspace.plan.tasks.forEach(task -> ids.add(task.problemId));
        if (workspace.proposal != null) workspace.proposal.plan.tasks.forEach(task -> ids.add(task.problemId));
        workspace.history.forEach(plan -> plan.tasks.forEach(task -> ids.add(task.problemId)));
        workspace.feedback.forEach(feedback -> ids.add(feedback.problemId));
        if (workspace.assessment != null) ids.addAll(workspace.assessment.problemIds);
        workspace.assessmentHistory.forEach(assessment -> ids.addAll(assessment.problemIds));
        return ids.stream().map(catalogById::get).filter(Objects::nonNull).toList();
    }

    public long latestSubmission(long userId, String handle) {
        Long latest = db.queryForObject("SELECT MAX(submission_id) FROM cf_submissions WHERE user_id=? AND LOWER(handle)=LOWER(?)", Long.class, userId, handle);
        return latest == null ? 0 : latest;
    }

    public Set<String> attempted(long userId, String handle) {
        return new HashSet<>(db.queryForList("SELECT DISTINCT problem_id FROM cf_submissions WHERE user_id=? AND LOWER(handle)=LOWER(?)", String.class, userId, handle));
    }

    public Map<String, long[]> acceptedStats(long userId, String handle) {
        Map<String, long[]> result = new HashMap<>();
        db.query("SELECT problem_id,MIN(submitted_at) AS first_ac,MAX(submitted_at) AS last_ac,COUNT(*) AS ac_count FROM cf_submissions WHERE user_id=? AND LOWER(handle)=LOWER(?) AND verdict='OK' GROUP BY problem_id", rs -> {
            result.put(rs.getString("problem_id"), new long[]{rs.getLong("first_ac"), rs.getLong("last_ac"), rs.getLong("ac_count")});
        }, userId, handle);
        return result;
    }

    public void alignSyncedTasks(long userId, Workspace workspace) {
        Set<String> accepted = solved(userId, workspace.profile.handle);
        if (workspace.plan == null) return;
        for (Task task : workspace.plan.tasks) {
            if (task.status.equals("todo") && accepted.contains(task.problemId)) task.status = "synced";
            else if (task.status.equals("synced") && !accepted.contains(task.problemId)) task.status = "todo";
        }
    }

    public Map<String, Object> codeforcesEvidence(long userId, Workspace workspace) {
        String handle = workspace.profile.handle;
        if (handle.isBlank() || workspace.sync.syncedAt == null || !handle.equalsIgnoreCase(workspace.sync.handle)) {
            return Map.of("handle", handle, "synced", false);
        }
        List<Map<String, Object>> recent = db.queryForList("""
                SELECT submission_id,problem_id,verdict,submitted_at FROM cf_submissions
                WHERE user_id=? AND LOWER(handle)=LOWER(?) ORDER BY submitted_at DESC,submission_id DESC LIMIT 40
                """, userId, handle);
        var attempted = attempted(userId, handle);
        var solved = solved(userId, handle);
        Map<String, int[]> difficulty = new TreeMap<>();
        for (Problem problem : problems()) {
            if (problem.rating == null || !attempted.contains(problem.id)) continue;
            int[] counts = difficulty.computeIfAbsent(problem.difficulty, key -> new int[2]);
            counts[0]++;
            if (solved.contains(problem.id)) counts[1]++;
        }
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("synced", true);
        evidence.put("summary", workspace.sync);
        evidence.put("recentSubmissions", recent);
        evidence.put("catalogDifficultyAttemptedAndAccepted", difficulty);
        return evidence;
    }

    public List<Submission> submissionsBetween(long userId, String handle, long start, long end) {
        return db.query("""
                SELECT submission_id,problem_id,verdict,submitted_at FROM cf_submissions
                WHERE user_id=? AND LOWER(handle)=LOWER(?) AND submitted_at>=? AND submitted_at<?
                """, (rs, row) -> new Submission(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)),
                userId, handle, start, end);
    }

    public Set<String> solved(long userId, String handle) {
        return new HashSet<>(db.queryForList("SELECT DISTINCT problem_id FROM cf_submissions WHERE user_id=? AND LOWER(handle)=LOWER(?) AND verdict='OK'", String.class, userId, handle));
    }

    public void saveSync(long userId, String handle, List<Submission> submissions, SyncInfo info) {
        for (int retry = 0; retry <= 3; retry++) {
            Snapshot snapshot = snapshot(userId);
            if (!snapshot.workspace().profile.handle.equalsIgnoreCase(handle)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "CF handle 已更改，请重新同步");
            }
            boolean saved = Boolean.TRUE.equals(tx.execute(status -> {
                int count = db.update("UPDATE workspaces SET revision=revision+1 WHERE user_id=? AND revision=?",
                        userId, snapshot.revision());
                if (count == 0) return false;
                mergeSubmissions(userId, handle, submissions);
                Workspace workspace = snapshot.workspace();
                info.submissionCount = db.queryForObject("SELECT COUNT(*) FROM cf_submissions WHERE user_id=? AND LOWER(handle)=LOWER(?)",
                        Integer.class, userId, handle);
                info.solvedCount = solved(userId, handle).size();
                workspace.sync = info;
                alignSyncedTasks(userId, workspace);
                workspace.proposal = null;
                persistClaimedWorkspace(userId, workspace);
                return true;
            }));
            if (saved) return;
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, REVISION_CONFLICT);
    }

    private void mergeSubmissions(long userId, String handle, List<Submission> submissions) {
        Set<Long> known = new HashSet<>(db.queryForList("SELECT submission_id FROM cf_submissions WHERE user_id=?", Long.class, userId));
        List<Submission> fresh = submissions.stream().filter(submission -> !known.contains(submission.id())).toList();
        List<Submission> updates = submissions.stream().filter(submission -> known.contains(submission.id())).toList();
        db.batchUpdate("INSERT INTO cf_submissions(user_id,handle,submission_id,problem_id,verdict,submitted_at) VALUES(?,?,?,?,?,?)", fresh, 500, (ps, submission) -> {
            ps.setLong(1, userId);
            ps.setString(2, handle);
            ps.setLong(3, submission.id());
            ps.setString(4, submission.problemId());
            ps.setString(5, submission.verdict());
            ps.setLong(6, submission.createdAt());
        });
        db.batchUpdate("UPDATE cf_submissions SET verdict=?,handle=? WHERE user_id=? AND submission_id=?", updates, 500, (ps, submission) -> {
            ps.setString(1, submission.verdict());
            ps.setString(2, handle);
            ps.setLong(3, userId);
            ps.setLong(4, submission.id());
        });
    }

    public Set<String> excluded(long userId, Workspace workspace) {
        Set<String> result = solved(userId, workspace.profile.handle);
        for (Feedback feedback : workspace.feedback) {
            if (!feedback.outcome.equals("stuck")) result.add(feedback.problemId);
        }
        return result;
    }

    public <T> T copy(T value, Class<T> type) { return decode(encode(value), type); }

    public String encode(Object value) {
        try { return json.writeValueAsString(value); }
        catch (Exception ex) { throw new IllegalStateException("无法保存数据", ex); }
    }

    <T> T decode(String payload, Class<T> type) {
        try { return json.readValue(payload, type); }
        catch (Exception ex) { throw new IllegalStateException("无法读取数据", ex); }
    }

    private Workspace demoWorkspace() {
        Workspace workspace = new Workspace();
        workspace.profile.name = "演示学员";
        workspace.profile.level = 1200;
        workspace.profile.goal = "巩固二分与搜索，独立完成 1200 分左右的题目";
        LocalDate monday = LocalDate.now(ZoneId.of("Asia/Shanghai")).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        Plan plan = new Plan();
        plan.weekStart = monday.toString();
        plan.dailyMinutes = new ArrayList<>(workspace.profile.dailyMinutes);
        plan.explanation = "本周先巩固二分判定，再练习搜索中的状态与边界。预留时间用于复盘。";
        String[] ids = {"CF-706-B", "LG-P2249", "CF-474-B", "LG-P1162", "CF-279-B", "LG-P1025"};
        int[] minutes = {30, 40, 40, 45, 50, 60};
        for (int i = 0; i < ids.length; i++) {
            Task task = new Task();
            task.id = UUID.randomUUID().toString();
            task.problemId = ids[i];
            task.day = i;
            task.minutes = minutes[i];
            task.reason = i < 3 || i == 4 ? "练习有序序列中的边界判断，巩固二分思路。" : "在搜索练习中关注状态表示与结束条件。";
            if (i < 2) task.status = i == 0 ? "independent" : "editorial";
            plan.tasks.add(task);
            if (i < 2) {
                Feedback feedback = new Feedback();
                feedback.id = UUID.randomUUID().toString();
                feedback.taskId = task.id;
                feedback.problemId = task.problemId;
                feedback.minutes = i == 0 ? 32 : 55;
                feedback.outcome = task.status;
                feedback.note = i == 0 ? "独立完成，注意 upper_bound 的边界。" : "参考题解才理清边界，想再做一道同类题。";
                feedback.causes = Nlp.causes(feedback.note).stream().map(Nlp.Cause::tag).toList();
                feedback.createdAt = monday.plusDays(i).atTime(20, 30).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toString();
                workspace.feedback.add(feedback);
            }
        }
        // 补充覆盖各算法大类的演示复盘，让能力评估页能展示出有等级、有层次的能力画像。
        // 每条为 {题目ID, 完成情况, 用时, 复盘文案}，按时间从旧到新排列。
        String[][] demoFeedback = {
                {"CF-1016-B", "independent", "34", "模拟题独立完成，注意差分统计区间重叠次数。"},
                {"CF-1100-B", "independent", "28", "独立完成，用计数数组维护每题通过人数。"},
                {"CF-1003-C", "independent", "36", "独立完成，前缀和维护区间平均值。"},
                {"CF-1029-A", "independent", "30", "独立完成，KMP 前缀匹配构造最短周期串。"},
                {"CF-227-A", "editorial", "52", "参考题解才理清叉积判断左右转的符号。"},
                {"CF-1065-B", "independent", "41", "独立完成，图论里孤立点数量的上下界分析。"},
                {"CF-1037-C", "independent", "38", "独立完成，相邻字符交换的贪心 DP 转移。"},
                {"CF-1234-B2", "independent", "33", "独立完成，用双端队列维护最近消息列表。"},
                {"CF-1037-A", "editorial", "58", "参考题解才想到二进制拆分的构造方式。"},
                {"CF-1096-B", "editorial", "49", "参考题解理清首尾相同字符的计数去重。"},
                {"CF-1271-C", "independent", "44", "独立完成，枚举候补点并计算曼哈顿距离。"},
                {"CF-1176-C", "independent", "39", "独立完成，贪心匹配递增子序列，DP 记录状态。"},
                {"CF-1178-B", "editorial", "55", "参考题解理清前缀 w 数量与后缀 ow 的乘积。"},
                {"CF-1249-B2", "editorial", "60", "参考题解才想到并查集找置换环的周期。"},
                {"CF-1307-B", "independent", "42", "独立完成，贪心取最大步长求 ceil 的距离。"},
                {"CF-1182-B", "editorial", "57", "参考题解理清十字中心四个方向延伸的判定。"},
                {"CF-1007-A", "independent", "40", "独立完成，排序后双指针贪心重排数组。"},
        };
        int day = 0;
        for (String[] row : demoFeedback) {
            Feedback feedback = new Feedback();
            feedback.id = UUID.randomUUID().toString();
            feedback.taskId = null;
            feedback.problemId = row[0];
            feedback.outcome = row[1];
            feedback.minutes = Integer.parseInt(row[2]);
            feedback.note = row[3];
            feedback.causes = Nlp.causes(feedback.note).stream().map(Nlp.Cause::tag).toList();
            feedback.createdAt = monday.minusDays(30 - day).atTime(20, 30)
                    .atZone(ZoneId.of("Asia/Shanghai")).toInstant().toString();
            workspace.feedback.add(feedback);
            day++;
        }
        // 演示学员关联一个虚构 CF 账号，并写入一批公开提交，让「CF 已做题」与能力评估的旁证可展示。
        workspace.profile.handle = "DemoLearner";
        workspace.profile.achievements = "校 ACM 集训队成员，蓝桥杯省一";
        workspace.profile.competitionDate = "2026-11-08";
        SyncInfo sync = workspace.sync;
        sync.handle = "DemoLearner";
        sync.syncedAt = monday.minusDays(1).atTime(9, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toString();
        sync.fullHistory = true;
        sync.lastFullSyncAt = sync.syncedAt;
        sync.truncated = false;
        sync.rating = 1280;
        sync.coverageStartsAt = 0L;
        sync.fetchStartedAt = monday.minusDays(1).atTime(9, 0).atZone(ZoneId.of("Asia/Shanghai")).toEpochSecond();
        workspace.sync = sync;

        // 补充两场已结算的限时短测，让短测页「历次短测」有可展示的历史。
        workspace.assessmentHistory.add(demoAssessment(
                new String[]{"CF-1016-B", "CF-1065-B", "CF-1037-C"},
                new int[]{1, 3, 1},
                new Long[]{780L, 1940L, 1150L},
                new String[]{"accepted", "accepted", "accepted"},
                "三道都独立通过，图论那道一开始没想清楚孤立点，写了个小样例才理清。",
                monday.minusDays(14), 1260L));
        workspace.assessmentHistory.add(demoAssessment(
                new String[]{"CF-1007-A", "CF-1096-B", "CF-1307-B"},
                new int[]{2, 4, 0},
                new Long[]{1500L, null, null},
                new String[]{"accepted", "attempted", "unsubmitted"},
                "第一道双指针写得顺，字符串计数那题卡在边界去重，最后一道没来得及提交。",
                monday.minusDays(7), 1680L));

        workspace.plan = plan;
        return workspace;
    }

    /** 构造一场已结算的演示短测。 */
    private AssessmentService.Assessment demoAssessment(String[] problemIds, int[] submissions,
                                                        Long[] firstAcceptedSeconds, String[] statuses,
                                                        String reflection, LocalDate date, long durationSeconds) {
        AssessmentService.Assessment assessment = new AssessmentService.Assessment();
        assessment.id = UUID.randomUUID().toString();
        assessment.handle = "DemoLearner";
        long start = date.atTime(20, 0).atZone(ZoneId.of("Asia/Shanghai")).toEpochSecond();
        assessment.startedAt = start;
        assessment.deadline = start + 3600;
        assessment.endedAt = start + durationSeconds;
        assessment.cancelled = false;
        assessment.reflection = reflection;
        assessment.problemIds = new ArrayList<>(List.of(problemIds));
        for (int i = 0; i < problemIds.length; i++) {
            assessment.results.add(new AssessmentService.Result(problemIds[i], statuses[i],
                    submissions[i], firstAcceptedSeconds[i]));
        }
        return assessment;
    }

    /** 为演示学员写入一批 CF 公开提交，覆盖复盘涉及的题目，让「CF 已做题」与旁证可展示。 */
    private void seedDemoCfSubmissions(long demoId) {
        // 每行：题目ID、提交次数、是否最终通过（1 通过 / 0 未通过）、提交间隔天数（相对今天往前）。
        String[][] rows = {
                {"CF-706-B", "2", "1", "28"},
                {"CF-1016-B", "1", "1", "27"},
                {"CF-1100-B", "1", "1", "26"},
                {"CF-1003-C", "1", "1", "25"},
                {"CF-1029-A", "2", "1", "24"},
                {"CF-227-A", "3", "1", "23"},
                {"CF-1065-B", "2", "1", "22"},
                {"CF-1037-C", "1", "1", "21"},
                {"CF-1234-B2", "2", "1", "20"},
                {"CF-1037-A", "4", "1", "19"},
                {"CF-1096-B", "3", "1", "18"},
                {"CF-1271-C", "1", "1", "17"},
                {"CF-1176-C", "1", "1", "16"},
                {"CF-1178-B", "2", "1", "15"},
                {"CF-1249-B2", "5", "1", "14"},
                {"CF-1307-B", "2", "1", "13"},
                {"CF-1182-B", "3", "1", "12"},
                {"CF-1007-A", "1", "1", "11"},
                {"CF-474-B", "1", "1", "10"},
                {"CF-279-B", "1", "0", "9"},
        };
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        long base = today.atTime(20, 0).atZone(ZoneId.of("Asia/Shanghai")).toEpochSecond();
        long seq = 900000000L;
        for (String[] row : rows) {
            String problemId = row[0];
            int attempts = Integer.parseInt(row[1]);
            boolean accepted = "1".equals(row[2]);
            int daysAgo = Integer.parseInt(row[3]);
            for (int attempt = 0; attempt < attempts; attempt++) {
                boolean last = attempt == attempts - 1;
                String verdict = accepted && last ? "OK" : (attempt == 0 ? "WRONG_ANSWER" : "TIME_LIMIT_EXCEEDED");
                long submittedAt = base - daysAgo * 86400L - (attempts - attempt) * 180L;
                db.update("INSERT INTO cf_submissions(user_id,handle,submission_id,problem_id,verdict,submitted_at) VALUES(?,?,?,?,?,?)",
                        demoId, "DemoLearner", seq++, problemId, verdict, submittedAt);
            }
        }
        // 回填 workspace.sync 的提交数与通过数，供「CF 已做题」与概览页展示。
        Snapshot snapshot = snapshot(demoId);
        Workspace workspace = snapshot.workspace();
        SyncInfo info = workspace.sync;
        info.submissionCount = db.queryForObject(
                "SELECT COUNT(*) FROM cf_submissions WHERE user_id=? AND LOWER(handle)=LOWER(?)", Integer.class, demoId, "DemoLearner");
        info.solvedCount = solved(demoId, "DemoLearner").size();
        info.lastSubmissionId = db.queryForObject(
                "SELECT MAX(submission_id) FROM cf_submissions WHERE user_id=?", Long.class, demoId);
        workspace.sync = info;
        save(demoId, snapshot.revision(), workspace);
    }

    /** 为演示学员写入一份目录扫描报告，让「教练工作台」有代码分析演示数据。 */
    private void seedDemoCodeWorkspace(long demoId) {
        CodeWorkspaceService.Report report = new CodeWorkspaceService.Report();
        report.id = UUID.randomUUID().toString();
        report.revision = 1;
        report.folder = "demo-solutions";
        report.analyzedAt = Instant.now().toString();
        report.engine = "rules";
        report.scannedFiles = 6;
        report.skippedFiles = 1;
        report.summary = "扫描了 6 个 C/C++ 文件，另有 1 个空文件、非文本或读取失败。";
        report.level = "代码覆盖 4 类专题。独立解题、迁移和限时表现仍待验证。";
        report.nextQuestion = "这些文件里哪一份是你独立写的？当时最费时间的是想思路、实现还是调试？";
        report.files.add(new ReviewedFile("binary_search.cpp", 42, 980));
        report.files.add(new ReviewedFile("dfs_maze.cpp", 57, 1330));
        report.files.add(new ReviewedFile("knapsack.cpp", 66, 1520));
        report.files.add(new ReviewedFile("segment_tree.cpp", 88, 2140));
        report.files.add(new ReviewedFile("math_number_theory.cpp", 51, 1180));
        report.files.add(new ReviewedFile("string_kmp.cpp", 47, 1060));
        report.topics.add(new CodeWorkspaceService.TopicCount("二分", 2));
        report.topics.add(new CodeWorkspaceService.TopicCount("搜索", 1));
        report.topics.add(new CodeWorkspaceService.TopicCount("动态规划", 1));
        report.topics.add(new CodeWorkspaceService.TopicCount("数据结构", 1));
        report.evidence.add(new CodeWorkspaceService.Evidence("二分", "binary_search.cpp", 18, "出现相关实现线索，需结合题意确认用途。"));
        report.evidence.add(new CodeWorkspaceService.Evidence("搜索", "dfs_maze.cpp", 24, "出现相关实现线索，需结合题意确认用途。"));
        report.evidence.add(new CodeWorkspaceService.Evidence("动态规划", "knapsack.cpp", 31, "出现相关实现线索，需结合题意确认用途。"));
        report.evidence.add(new CodeWorkspaceService.Evidence("数据结构", "segment_tree.cpp", 40, "出现相关实现线索，需结合题意确认用途。"));
        report.gaps.add("选一道未见过的同类题，记录独立完成情况、用时和卡点。");
        db.update("INSERT INTO code_workspaces(user_id,id,revision,payload) VALUES(?,?,?,?)",
                demoId, report.id, report.revision, encode(report));
    }

    /** 为演示学员补充教练记忆观察与训练事件，让记忆面板与时间线更完整。 */
    private void seedDemoMemory(long demoId) {
        long now = Instant.now().getEpochSecond();
        String[][] observations = {
                {"strength", "「二分」题能独立定位边界条件并一次通过", "来自演示复盘样本", "feedback"},
                {"constraint", "CF handle 关联：DemoLearner", "用于同步公开提交记录", "profile"},
                {"code_issue", "线段树实现中下标边界偶发越界", "来自目录扫描", "code_folder"},
        };
        for (String[] row : observations) {
            String id = UUID.randomUUID().toString();
            String stamp = Instant.now().toString();
            db.update("INSERT INTO observations(id,user_id,kind,statement,detail,source_type,source_id,weight,active,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,1,?,?)",
                    id, demoId, row[0], row[1], row[2], row[3], null, 1.0, stamp, stamp);
        }
        String[][] events = {
                {"sync", "开始同步 CF 公开提交记录（完整）"},
                {"assessment", "限时短测通过 3/3 道题"},
                {"assessment", "限时短测通过 1/3 道题"},
                {"plan", "生成本周计划 v1，共 6 个任务"},
        };
        long eventSeq = 0;
        for (String[] row : events) {
            db.update("INSERT INTO training_events(id,user_id,type,summary,payload,created_at) VALUES(?,?,?,?,?,?)",
                    UUID.randomUUID().toString(), demoId, row[0], row[1], null,
                    Instant.ofEpochSecond(now - eventSeq * 3600).toString());
            eventSeq++;
        }
    }
}
