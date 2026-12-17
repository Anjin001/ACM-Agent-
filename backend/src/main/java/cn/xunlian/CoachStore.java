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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.*;

import static cn.xunlian.Models.*;

@Repository
@DependsOnDatabaseInitialization
public class CoachStore {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final PetStore pets;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();
    private volatile List<Problem> catalog = List.of();
    private volatile Map<String, Problem> catalogById = Map.of();

    public CoachStore(JdbcTemplate db, ObjectMapper json, TransactionTemplate tx, PetStore pets,
                      org.springframework.context.ApplicationEventPublisher events) {
        this.events=events;
        this.db = db;
        this.json = json;
        this.tx = tx;
        this.pets = pets;
    }

    @PostConstruct
    void initialize() throws Exception {
        List<Problem> seed = json.readValue(new ClassPathResource("catalog.json").getInputStream(), new TypeReference<>() {});
        saveProblems(seed);
        pets.migrate();
        if (accountByName("demo") == null) {
            createAccount("demo", UUID.randomUUID().toString(), true);
            Account demo = accountByName("demo");
            seedDemoCfSubmissions(demo.id());
            seedDemoCodeWorkspace(demo.id());
            seedDemoMemory(demo.id());
        }
        Account demo = accountByName("demo");
        if (demo != null) {
            seedCuratedTemplates(demo.id());
            Integer demoSubs = db.queryForObject(
                    "SELECT COUNT(*) FROM cf_submissions WHERE user_id=?", Integer.class, demo.id());
            if (demoSubs == null || demoSubs == 0) {
                Snapshot snap = snapshot(demo.id());
                save(demo.id(), snap.revision(), demoWorkspace());
                seedDemoCfSubmissions(demo.id());
                Integer cwCount = db.queryForObject(
                        "SELECT COUNT(*) FROM code_workspaces WHERE user_id=?", Integer.class, demo.id());
                if (cwCount == null || cwCount == 0) seedDemoCodeWorkspace(demo.id());
                Integer obsCount = db.queryForObject(
                        "SELECT COUNT(*) FROM observations WHERE user_id=?", Integer.class, demo.id());
                if (obsCount == null || obsCount == 0) seedDemoMemory(demo.id());
            }
        }
    }

    public Account accountByName(String username) {
        return db.query("SELECT * FROM accounts WHERE username=?", (rs, row) ->
                new Account(rs.getLong("id"), rs.getString("username"), rs.getString("password_hash"), rs.getBoolean("demo")), username)
                .stream().findFirst().orElse(null);
    }

    public Account account(long id) {
        return db.query("SELECT * FROM accounts WHERE id=?", (rs, row) ->
                new Account(rs.getLong("id"), rs.getString("username"), rs.getString("password_hash"), rs.getBoolean("demo")), id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请重新登录"));
    }

    public synchronized Account createAccount(String username, String password, boolean demo) {
        // Password hashing needs no database lock.
        String hash = passwords.encode(password);
        try {
            return tx.execute(status -> {
                db.update("INSERT INTO accounts(username,password_hash,demo) VALUES(?,?,?)", username, hash, demo);
                Account account = accountByName(username);
                Workspace state = demo ? demoWorkspace() : new Workspace();
                // 新账号默认用用户名当昵称，避免所有新账号都显示“新同学”。
                if (!demo) state.profile.name = username;
                db.update("INSERT INTO workspaces(user_id,revision,payload) VALUES(?,0,?)", account.id(), encode(state));
                pets.create(account.id(), state.pet);
                return account;
            });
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

    public boolean verifyPassword(Account account, String password) {
        return !account.demo() && passwords.matches(password, account.passwordHash());
    }

    static final int REMEMBER_SECONDS = 30 * 24 * 3600;
    private static final SecureRandom RANDOM = new SecureRandom();

    private static String tokenDigest(String token) {
        try {
            return "v1:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    @Transactional
    public String issueAuthToken(long userId) {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = HexFormat.of().formatHex(bytes);
        long now = System.currentTimeMillis();
        long expiresAt = now + REMEMBER_SECONDS * 1000L;
        db.update("DELETE FROM auth_tokens WHERE expires_at <= ?", now);
        db.update("INSERT INTO auth_tokens(token,user_id,expires_at,created_at) VALUES(?,?,?,?)",
                tokenDigest(token), userId, expiresAt, now);
        return token;
    }

    public Account accountByAuthToken(String token) {
        if (token == null || !token.matches("[0-9a-f]{64}")) return null;
        return db.query("SELECT a.* FROM auth_tokens t JOIN accounts a ON a.id=t.user_id WHERE a.demo=0 AND t.token=? AND t.expires_at > ?",
                (rs, row) -> new Account(rs.getLong("id"), rs.getString("username"), rs.getString("password_hash"), rs.getBoolean("demo")),
                tokenDigest(token), System.currentTimeMillis()).stream().findFirst().orElse(null);
    }

    public void revokeAuthToken(String token) {
        if (token == null || !token.matches("[0-9a-f]{64}")) return;
        db.update("DELETE FROM auth_tokens WHERE token=?", tokenDigest(token));
    }

    public Snapshot snapshot(long userId) {
        return db.queryForObject("SELECT revision,payload FROM workspaces WHERE user_id=?", (rs, row) ->
                new Snapshot(rs.getLong("revision"), decode(rs.getString("payload"), Workspace.class)), userId);
    }

    public void save(long userId, long revision, Workspace workspace) {
        int count = db.update("UPDATE workspaces SET payload=?,revision=revision+1 WHERE user_id=? AND revision=?", encode(workspace), userId, revision);
        if (count != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "数据已有更新，请刷新后重试");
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
        loaded.forEach(problem -> {
            TopicService.correctLegacyTags(problem);
            byId.put(problem.id, problem);
        });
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
        ids.addAll(workspace.problemNotes.keySet());
        workspace.practices.values().forEach(practice -> ids.add(practice.problemId));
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

    // Direct lookup for old problems. Do not fetch or page through other submission histories.
    List<Submission> problemSubmissions(long user, String handle, String problemId) {
        return db.query("""
                SELECT submission_id,problem_id,verdict,submitted_at FROM cf_submissions
                 WHERE user_id=? AND LOWER(handle)=LOWER(?) AND problem_id=?
                """, (rs, row) -> new Submission(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)),
                user, handle, problemId);
    }

    // Limit by distinct problems, not submissions: a long debugging session counts only once.
    List<Submission> recentProblemRuns(long user, String handle, int offset) {
        return db.query("""
                SELECT s.submission_id,s.problem_id,s.verdict,s.submitted_at
                  FROM cf_submissions s JOIN (
                    SELECT problem_id FROM cf_submissions
                     WHERE user_id=? AND LOWER(handle)=LOWER(?)
                       AND verdict IN ('OK','WRONG_ANSWER','TIME_LIMIT_EXCEEDED','MEMORY_LIMIT_EXCEEDED',
                                       'RUNTIME_ERROR','COMPILATION_ERROR','PRESENTATION_ERROR',
                                       'IDLENESS_LIMIT_EXCEEDED','CHALLENGED','PARTIAL')
                     GROUP BY problem_id ORDER BY MAX(submitted_at) DESC, MAX(submission_id) DESC, problem_id LIMIT 30 OFFSET ?
                  ) recent ON recent.problem_id=s.problem_id
                 WHERE s.user_id=? AND LOWER(s.handle)=LOWER(?)
                """, (rs, row) -> new Submission(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)),
                user, handle, offset, user, handle);
    }

    public int todaySolved(long user, Workspace workspace) {
        var date = LocalDate.now(Nlp.ZONE);
        Set<String> ids = new HashSet<>();
        if (!workspace.profile.handle.isBlank() && workspace.profile.handle.equalsIgnoreCase(workspace.sync.handle)) {
            submissionsBetween(user, workspace.profile.handle, date.atStartOfDay(Nlp.ZONE).toEpochSecond(),
                    date.plusDays(1).atStartOfDay(Nlp.ZONE).toEpochSecond()).stream()
                    .filter(row -> "OK".equals(row.verdict())).forEach(row -> ids.add(row.problemId()));
        }
        for (Feedback row : workspace.feedback) {
            if (row.createdAt == null || !Set.of("independent", "editorial", "unverified", "assisted").contains(Objects.toString(row.outcome, ""))) continue;
            try {
                if (Instant.parse(row.createdAt).atZone(Nlp.ZONE).toLocalDate().equals(date)) ids.add(row.problemId);
            } catch (java.time.format.DateTimeParseException ignored) { /* Legacy timestamps. */ }
        }
        return ids.size();
    }

    public Set<String> solved(long userId, String handle) {
        return new HashSet<>(db.queryForList("SELECT DISTINCT problem_id FROM cf_submissions WHERE user_id=? AND LOWER(handle)=LOWER(?) AND verdict='OK'", String.class, userId, handle));
    }

    /** 补题清单：在 CF 上有提交记录但从未 AC 的题目，按最近提交时间倒序，便于赛后补题。 */
    public List<UpsolvingItem> upsolving(long userId, String handle, Workspace workspace) {
        if (handle == null || handle.isBlank() || workspace.sync.syncedAt == null || !handle.equalsIgnoreCase(workspace.sync.handle)) {
            return List.of();
        }
        Set<String> accepted = solved(userId, handle);
        Set<String> inPlan = new HashSet<>();
        if (workspace.plan != null) {
            workspace.plan.tasks.forEach(task -> inPlan.add(task.problemId));
        }
        List<Submission> all = db.query("""
                SELECT submission_id,problem_id,verdict,submitted_at FROM cf_submissions
                WHERE user_id=? AND LOWER(handle)=LOWER(?)
                ORDER BY submitted_at DESC, submission_id DESC
                """, (rs, row) -> new Submission(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4)),
                userId, handle);
        Map<String, List<Submission>> grouped = new LinkedHashMap<>();
        for (Submission s : all) {
            if (accepted.contains(s.problemId())) continue;
            grouped.computeIfAbsent(s.problemId(), key -> new ArrayList<>()).add(s);
        }
        List<UpsolvingItem> items = new ArrayList<>();
        for (Map.Entry<String, List<Submission>> entry : grouped.entrySet()) {
            List<Submission> rows = entry.getValue();
            Submission latest = rows.get(0);
            items.add(new UpsolvingItem(
                    catalogById.get(entry.getKey()),
                    entry.getKey(),
                    rows.size(),
                    latest.verdict(),
                    latest.createdAt(),
                    inPlan.contains(entry.getKey())));
        }
        return items;
    }

    /** 生成最近 N 天（默认 91 天 = 13 周）的每日活跃热力图数据，合并 CF 提交与站内复盘。 */
    public List<ActivityDay> activityHeatmap(long userId, String handle, Workspace workspace, int days) {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        LocalDate today = LocalDate.now(zone);
        LocalDate startDate = today.minusDays(days - 1L);
        long startEpoch = startDate.atStartOfDay(zone).toEpochSecond();
        Map<String, int[]> counts = new LinkedHashMap<>();
        for (int i = 0; i < days; i++) {
            counts.put(startDate.plusDays(i).toString(), new int[3]); // [cfSub, cfAc, review]
        }
        if (handle != null && !handle.isBlank() && workspace.sync.syncedAt != null && handle.equalsIgnoreCase(workspace.sync.handle)) {
            db.query("""
                    SELECT verdict, submitted_at FROM cf_submissions
                    WHERE user_id=? AND LOWER(handle)=LOWER(?) AND submitted_at>=?
                    """, rs -> {
                String date = Instant.ofEpochSecond(rs.getLong("submitted_at")).atZone(zone).toLocalDate().toString();
                int[] bucket = counts.get(date);
                if (bucket != null) {
                    bucket[0]++;
                    if ("OK".equals(rs.getString("verdict"))) bucket[1]++;
                }
            }, userId, handle, startEpoch);
        }
        for (Feedback fb : workspace.feedback) {
            if (fb.createdAt == null || fb.createdAt.isBlank()) continue;
            try {
                String date = Instant.parse(fb.createdAt).atZone(zone).toLocalDate().toString();
                int[] bucket = counts.get(date);
                if (bucket != null) bucket[2]++;
            } catch (Exception ignored) {
                // ignore malformed legacy timestamps
            }
        }
        List<ActivityDay> result = new ArrayList<>(days);
        counts.forEach((date, arr) -> result.add(new ActivityDay(date, arr[0], arr[1], arr[2])));
        return result;
    }

    public synchronized void saveSync(long userId, String handle, List<Submission> submissions, SyncInfo info) {
        tx.executeWithoutResult(status -> {
            Snapshot snapshot = snapshot(userId);
            if (!snapshot.workspace().profile.handle.equalsIgnoreCase(handle)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "CF handle 已更改，请重新同步");
            }
            Workspace workspace = snapshot.workspace();
            boolean initialSync = workspace.sync == null || workspace.sync.syncedAt == null || workspace.sync.syncedAt.isBlank()
                    || !handle.equalsIgnoreCase(workspace.sync.handle);
            long previousMax = initialSync ? 0 : latestSubmission(userId, handle);
            Set<String> previousSolved = solved(userId, handle);
            Set<Long> known = new HashSet<>(), pending = new HashSet<>();
            db.query("SELECT submission_id,handle,verdict FROM cf_submissions WHERE user_id=?", row -> {
                long id = row.getLong("submission_id");
                known.add(id);
                if (handle.equalsIgnoreCase(row.getString("handle"))
                        && Set.of("TESTING", "PENDING").contains(row.getString("verdict"))) pending.add(id);
            }, userId);
            List<Submission> fresh = submissions.stream().filter(submission -> !known.contains(submission.id())).toList();
            List<Submission> updates = submissions.stream().filter(submission -> known.contains(submission.id())).toList();
            // Merge the fetched window, retaining older records and refreshing rejudged verdicts.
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
            info.submissionCount = db.queryForObject("SELECT COUNT(*) FROM cf_submissions WHERE user_id=? AND LOWER(handle)=LOWER(?)", Integer.class, userId, handle);
            workspace.sync = info;
            Set<String> solved = solved(userId, handle);
            info.solvedCount = solved.size();
            Set<String> newlySolved = new LinkedHashSet<>(solved);
            newlySolved.removeAll(previousSolved);
            if (!initialSync && previousMax > 0) {
                Set<String> live = new HashSet<>();
                // A pending submission may acquire an AC without acquiring a new submission ID.
                submissions.stream().filter(s -> (s.id() > previousMax || pending.contains(s.id())) && "OK".equals(s.verdict()))
                        .forEach(s -> live.add(s.problemId()));
                Set<String> history = new HashSet<>(newlySolved);
                history.removeAll(live);
                pets.sync(userId, history, true, catalogById);
                newlySolved.retainAll(live);
            }
            info.newAcceptedCount = initialSync ? 0 : newlySolved.size();
            info.fishEarned = pets.sync(userId, newlySolved, initialSync, catalogById);
            alignSyncedTasks(userId, workspace);
            workspace.proposal = null;
            save(userId, snapshot.revision(), workspace);
            // Refresh only ongoing attempts with a matching submission in their own time window.
            // Never enqueue every problem in a history import. The listener also requires a
            // meaningful non-verdict signal before it will call the learner's model.
            if (!workspace.practices.isEmpty()) {
                Map<String,Long> latestByProblem=new HashMap<>();
                for (var row:submissions) {
                    if (PracticeProfile.judged(row)) latestByProblem.merge(row.problemId(),row.createdAt(),Math::max);
                }
                for (var p:workspace.practices.values()) {
                    if (p.finishedAt==null && handle.equalsIgnoreCase(p.handle)
                            && latestByProblem.getOrDefault(p.problemId,0L)>p.startedAt/1000)
                        events.publishEvent(new PracticeSignals.Changed(userId,p.taskId,p.problemId));
                }
            }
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
        workspace.pet.fish = 5;
        workspace.pet.snacks = 2;
        workspace.pet.stars = 1;
        workspace.pet.totalFishEarned = 7;
        workspace.pet.totalFishFed = 2;
        workspace.pet.exp = 40;
        workspace.pet.level = 2;
        workspace.pet.energy = 85;
        workspace.pet.theme = "light";
        workspace.pet.balloonColor = "green";
        workspace.pet.rewardedProblemIds.addAll(List.of("CF-706-B", "LG-P2249"));
        String now = Instant.now().toString();
        workspace.pet.recentLogs.add(new PetLog("earn", 2, 0, "独立通过 CF 706B", now));
        workspace.pet.recentLogs.add(new PetLog("feed", -2, 40, "连喂 2 条小鱼干 · 升至 Lv.2", now));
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

    /** 为演示学员写入一批横跨近半年的 CF 公开提交，覆盖 8 大领域、多段位难度与赛后补题样本。 */
    private void seedDemoCfSubmissions(long demoId) {
        // 每行：题目ID、提交次数、是否最终通过（1 通过 / 0 未通过）、提交间隔天数（相对今天往前）。
        String[][] rows = {
                {"CF-1850-E", "1", "1", "0"},
                {"CF-1985-F", "2", "1", "0"},
                {"CF-1742-E", "2", "1", "1"},
                {"CF-1324-D", "2", "0", "1"},
                {"CF-455-A", "4", "0", "2"},
                {"CF-1926-C", "1", "1", "2"},
                {"CF-1352-C", "1", "1", "3"},
                {"CF-279-B", "3", "0", "4"},
                {"CF-1915-E", "2", "1", "4"},
                {"CF-1873-E", "1", "1", "5"},
                {"CF-520-B", "2", "0", "6"},
                {"CF-20-C", "3", "0", "8"},
                {"CF-1950-E", "2", "1", "9"},
                {"CF-474-B", "1", "1", "10"},
                {"CF-1007-A", "1", "1", "11"},
                {"CF-1182-B", "3", "1", "12"},
                {"CF-1307-B", "2", "1", "13"},
                {"CF-1249-B2", "5", "1", "14"},
                {"CF-1178-B", "2", "1", "15"},
                {"CF-1176-C", "1", "1", "16"},
                {"CF-1271-C", "1", "1", "17"},
                {"CF-1096-B", "3", "1", "18"},
                {"CF-1037-A", "4", "1", "19"},
                {"CF-1234-B2", "2", "1", "20"},
                {"CF-1037-C", "1", "1", "21"},
                {"CF-1065-B", "2", "1", "22"},
                {"CF-227-A", "3", "1", "23"},
                {"CF-1029-A", "2", "1", "24"},
                {"CF-1003-C", "1", "1", "25"},
                {"CF-1100-B", "1", "1", "26"},
                {"CF-1016-B", "1", "1", "27"},
                {"CF-706-B", "2", "1", "28"},
                {"CF-1353-D", "3", "1", "33"},
                {"CF-580-C", "2", "1", "35"},
                {"CF-489-C", "2", "1", "38"},
                {"CF-1850-F", "1", "1", "41"},
                {"CF-1363-B", "2", "1", "44"},
                {"CF-1829-E", "1", "1", "47"},
                {"CF-466-C", "3", "1", "51"},
                {"CF-1800-D", "2", "1", "54"},
                {"CF-1475-C", "2", "1", "58"},
                {"CF-1791-E", "1", "1", "62"},
                {"CF-1703-F", "2", "1", "67"},
                {"CF-1692-E", "2", "1", "72"},
                {"CF-1365-D", "4", "1", "76"},
                {"CF-1669-F", "1", "1", "81"},
                {"CF-1538-C", "2", "1", "86"},
                {"CF-1520-D", "1", "1", "93"},
                {"CF-1360-D", "2", "1", "98"},
                {"CF-1343-C", "1", "1", "105"},
                {"CF-1374-C", "1", "1", "112"},
                {"CF-489-B", "2", "1", "119"},
                {"CF-492-B", "1", "1", "126"},
                {"CF-230-B", "2", "1", "134"},
                {"CF-4-C", "1", "1", "141"},
                {"CF-189-A", "2", "1", "148"},
                {"CF-368-B", "1", "1", "156"},
                {"CF-580-A", "1", "1", "163"},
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
                String failVerdict = (daysAgo % 3 == 0) ? "TIME_LIMIT_EXCEEDED"
                        : (daysAgo % 3 == 2 && last) ? "RUNTIME_ERROR" : "WRONG_ANSWER";
                String verdict = accepted && last ? "OK" : (attempt == 0 ? "WRONG_ANSWER" : failVerdict);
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

    /** 预置 4 套面向 ACM 选手的经典阶梯训练方案（幂等写入），避免本机启动方案库空荡荡。 */
    private void seedCuratedTemplates(long demoId) {
        String createdAt = "2026-11-01T08:00:00Z";
        record Spec(String id, String title, String description, List<String> topics, int level, int uses,
                    String[][] tasks) {}
        List<Spec> specs = List.of(
                new Spec(
                        "curated-cf-binary-twopointers",
                        "CF 1100–1400 二分与双指针稳步周训",
                        "聚焦单调性判定、二分答案与滑动窗口双指针，适合刚突破 1200 分、想稳定 AC Div.2 B/C 的选手。",
                        List.of("二分", "双指针", "模拟"),
                        1200,
                        18,
                        new String[][]{
                                {"CF-706-B", "0", "30", "基础有序数组 upper_bound 判定，热身边界写法。"},
                                {"LG-P2249", "1", "35", "手写二分查找首个出现位置，杜绝死循环。"},
                                {"CF-474-B", "2", "35", "前缀和 + 二分定位区间，经典入门组合。"},
                                {"CF-1742-E", "3", "40", "前缀最大值维护单调性后二分回答询问。"},
                                {"CF-279-B", "4", "45", "双指针维护合法连续子段长度，体会 O(n) 优化。"},
                                {"CF-1324-D", "5", "50", "不等式移项转化 + 排序二分/双指针计数。"},
                        }),
                new Spec(
                        "curated-dp-foundation",
                        "动态规划入门与状态设计六题",
                        "从线性递推、01 背包过渡到值域 DP 与构造贪心，重点训练状态定义与转移方程推导。",
                        List.of("动态规划", "贪心", "背包DP"),
                        1300,
                        24,
                        new String[][]{
                                {"CF-580-A", "0", "25", "最长非降连续子段，熟悉最简线性状态。"},
                                {"LG-P1048", "1", "35", "标准 01 背包模型与一维滚动数组压缩。"},
                                {"CF-368-B", "2", "35", "后缀递推维护不同元素计数，反向扫描思维。"},
                                {"CF-189-A", "3", "40", "完全背包/可行性 DP，注意非法状态初始化为 -INF。"},
                                {"CF-455-A", "4", "50", "值域转换后的打家劫舍 DP，经典必刷题。"},
                                {"CF-489-C", "5", "50", "按位贪心与可行性剪枝结合，处理边界极值。"},
                        }),
                new Spec(
                        "curated-graph-search",
                        "搜索、树上遍历与最短路核心冲刺",
                        "涵盖网格 BFS/DFS、回溯剪枝、树上状态传递及堆优化 Dijkstra，对应蓝桥省赛与 ICPC 签到到铜牌题。",
                        List.of("搜索", "图论", "最短路", "树上遍历"),
                        1500,
                        15,
                        new String[][]{
                                {"LG-P1162", "0", "35", "网格外围 Flood Fill 标记边界连通块。"},
                                {"LG-P1025", "1", "40", "整数划分回溯搜索，体会上下界可行性剪枝。"},
                                {"CF-520-B", "2", "40", "状态图 BFS 求最少操作步数，兼顾逆向贪心。"},
                                {"CF-580-C", "3", "45", "树上 DFS 传递连续状态，注意叶子节点特判。"},
                                {"LG-P4779", "4", "50", "堆优化 Dijkstra 标准板子，检查 long long 与重边。"},
                                {"CF-20-C", "5", "60", "Dijkstra 最短路并还原完整路径，检验代码实现力。"},
                        }),
                new Spec(
                        "curated-ds-string",
                        "数据结构与字符串高频套题",
                        "涵盖并查集、括号栈、哈希转化、前缀后缀与线段树/KMP 模板，适合赛前巩固常用数据结构手感。",
                        List.of("数据结构", "字符串", "并查集", "线段树", "KMP"),
                        1400,
                        12,
                        new String[][]{
                                {"LG-P3367", "0", "30", "路径压缩并查集标准实现与连通性查询。"},
                                {"CF-1374-C", "1", "30", "括号序列贪心平衡度分析，O(n) 一次扫描。"},
                                {"CF-1520-D", "2", "35", "移项构造 a[i]-i 哈希计数，注意答案爆 int。"},
                                {"CF-1363-B", "3", "40", "枚举分割点 + 前后缀 0/1 计数最小修改次数。"},
                                {"LG-P3372", "4", "55", "带懒标记的区间加线段树，核对 pushdown 顺序。"},
                                {"LG-P3375", "5", "55", "KMP 前缀函数与失配指针，手推 border 数组。"},
                        }));
        for (Spec spec : specs) {
            Integer exists = db.queryForObject("SELECT COUNT(*) FROM plan_templates WHERE id=?", Integer.class, spec.id());
            if (exists != null && exists > 0) continue;
            Plan plan = new Plan();
            plan.weekStart = LocalDate.now(ZoneId.of("Asia/Shanghai")).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString();
            plan.createdAt = createdAt;
            plan.dailyMinutes = new ArrayList<>(List.of(45, 60, 45, 60, 60, 90, 0));
            plan.explanation = spec.description();
            for (String[] row : spec.tasks()) {
                if (!catalogById.containsKey(row[0])) continue;
                Task task = new Task();
                task.id = UUID.randomUUID().toString();
                task.problemId = row[0];
                task.day = Integer.parseInt(row[1]);
                task.minutes = Integer.parseInt(row[2]);
                task.status = "todo";
                task.reason = row[3];
                plan.tasks.add(task);
            }
            if (plan.tasks.isEmpty()) continue;
            db.update("INSERT INTO plan_templates(id,author_id,author,title,description,topics,level,plan,use_count,created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                    spec.id(), demoId, "循练精选", spec.title(), spec.description(),
                    encode(spec.topics()), spec.level(), encode(plan), spec.uses(), createdAt);
        }
    }
}
