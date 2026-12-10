package cn.xunlian;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.*;

import static cn.xunlian.Models.*;
import static cn.xunlian.SessionSupport.bad;

@Service
public class VirtualContestService {
    private static final List<Preset> PRESETS = List.of(
            new Preset("div3", "Div.3 基础限时赛 (90 分钟 / 4 题)", 90, 4),
            new Preset("div2", "Div.2 进阶实战赛 (120 分钟 / 4 题)", 120, 4),
            new Preset("weakness", "薄弱专题突击赛 (75 分钟 / 3 题)", 75, 3));

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final CoachStore store;
    private final TopicService topics;
    private final ProfileModeler modeler;
    private final CoachMemory memory;
    private final Clock clock;
    private final AiCoach ai;
    private final PromptTemplates prompts;

    public VirtualContestService(JdbcTemplate db, TransactionTemplate tx, CoachStore store, TopicService topics,
                                 ProfileModeler modeler, CoachMemory memory, Clock clock, AiCoach ai, PromptTemplates prompts) {
        this.db = db;
        this.tx = tx;
        this.store = store;
        this.topics = topics;
        this.modeler = modeler;
        this.memory = memory;
        this.clock = clock;
        this.ai = ai;
        this.prompts = prompts;
    }

    public record Preset(String mode, String title, int durationMinutes, int count) {}
    public record Contests(ContestDto active, List<ContestDto> history, List<Preset> presets) {}
    public record Create(String title, String mode, Integer durationMinutes, List<String> topics, Integer count) {}
    public record Mark(String problemId, String action, Integer minutesFromStart, String note) {}
    public record TimeAllocation(String problemId, String title, int minutes, Long solvedAtSeconds, boolean solved) {}
    private record FinishResult(ContestDto contest, boolean newlyFinished) {}

    public static class ContestDto {
        public String id;
        public String title;
        public String category;
        public int durationMinutes;
        public long startedAt;
        public long endsAt;
        public Long finishedAt;
        public String status = "running";
        public List<ContestProblem> problems = new ArrayList<>();
        public int solvedCount;
        public int totalPenaltyMinutes;
        public Integer estimatedPerformance;
        public List<TimeAllocation> timeAllocation = List.of();
        public List<String> bottlenecks = List.of();
        public List<String> followUpTopics = List.of();
        public String debrief;
    }

    public static class ContestProblem {
        public Problem problem;
        public int wrongAttempts;
        public boolean solved;
        public Long solvedAtSeconds;
        public int penaltyMinutes;
        public String note = "";
        public String source;
        public List<Long> attemptTimes = new ArrayList<>();

        public ContestProblem() {}

        ContestProblem(Problem problem) { this.problem = problem; }

        void mark(String action, long seconds, String source, String note) {
            this.source = source;
            attemptTimes.add(seconds);
            if ("solved".equals(action)) {
                solved = true;
                solvedAtSeconds = seconds;
                penaltyMinutes = (int) (seconds / 60) + 20 * wrongAttempts;
            } else {
                wrongAttempts++;
            }
            if (note != null) this.note = note;
        }
    }

    public Contests list(long userId) {
        List<ContestDto> contests = db.query("""
                SELECT payload FROM virtual_contests WHERE user_id=? ORDER BY started_at DESC, id DESC
                """, (row, index) -> store.decode(row.getString(1), ContestDto.class), userId);
        ContestDto active = contests.stream().filter(contest -> "running".equals(contest.status)).findFirst().orElse(null);
        return new Contests(active, contests.stream().filter(contest -> "finished".equals(contest.status)).toList(), PRESETS);
    }

    public ContestDto start(long userId, Create request) {
        String mode = Objects.toString(request.mode(), "");
        Preset preset = PRESETS.stream().filter(item -> mode.equals(item.mode())).findFirst().orElse(null);
        if (preset == null && !"custom".equals(mode)) bad("请选择有效的虚拟赛类型");
        int duration = request.durationMinutes() == null ? (preset == null ? 90 : preset.durationMinutes()) : request.durationMinutes();
        int count = request.count() == null ? (preset == null ? 4 : preset.count()) : request.count();
        if (duration < 30 || duration > 300) bad("比赛时长需在 30～300 分钟之间");
        if (count < 2 || count > 6) bad("比赛题量需在 2～6 道之间");
        String title = Objects.toString(request.title(), "").strip();
        if (title.length() > 160) bad("比赛标题最多 160 个字符");
        List<String> requestedTopics = request.topics() == null ? List.of() : request.topics();
        if (requestedTopics.size() > 30 || requestedTopics.stream().anyMatch(topic -> topic == null || !topics.names().contains(topic))) {
            bad("请选择有效的比赛专题");
        }

        return tx.execute(transaction -> {
            Workspace workspace = store.lockWorkspace(userId).workspace();
            Contests existing = list(userId);
            if (existing.active() != null) throw new ResponseStatusException(HttpStatus.CONFLICT, "已有一场比赛待结束");
            List<String> focus = requestedTopics;
            if (focus.isEmpty() && "weakness".equals(mode)) {
                focus = modeler.build(workspace, store.problems()).weaknesses.stream()
                        .map(weakness -> weakness.split("：", 2)[0]).limit(3).toList();
                if (focus.isEmpty()) focus = workspace.profile.topics;
            }
            Set<String> seen = store.attempted(userId, workspace.profile.handle);
            workspace.feedback.forEach(feedback -> seen.add(feedback.problemId));
            existing.history().forEach(contest -> contest.problems.forEach(item -> seen.add(item.problem.id)));
            workspace.assessmentHistory.forEach(assessment -> seen.addAll(assessment.problemIds));
            if (workspace.assessment != null) seen.addAll(workspace.assessment.problemIds);
            ContestDto contest = new ContestDto();
            contest.id = UUID.randomUUID().toString();
            contest.category = mode;
            contest.title = title.isEmpty() ? defaultTitle(preset, duration, count) : title;
            contest.durationMinutes = duration;
            contest.startedAt = clock.instant().getEpochSecond();
            contest.endsAt = contest.startedAt + duration * 60L;
            pick(seen, focus, count, Planner.trainingLevel(workspace), mode).forEach(problem -> contest.problems.add(new ContestProblem(problem)));
            db.update("""
                    INSERT INTO virtual_contests(id,user_id,title,category,duration_minutes,started_at,ends_at,status,payload)
                    VALUES(?,?,?,?,?,?,?,?,?)
                    """, contest.id, userId, contest.title, mode, duration, contest.startedAt, contest.endsAt, contest.status, store.encode(contest));
            return contest;
        });
    }

    private static String defaultTitle(Preset preset, int duration, int count) {
        if (preset == null) return "自定义虚拟赛";
        return preset.title().split(" \\(", 2)[0] + " (" + duration + " 分钟 / " + count + " 题)";
    }

    private List<Problem> pick(Set<String> seen, List<String> focus, int count, int level, String mode) {
        List<Problem> pool = new ArrayList<>(store.problems().stream()
                .filter(problem -> problem.rating != null && !problem.historicalOnly && !seen.contains(problem.id))
                .filter(problem -> focus.isEmpty() || focus.stream().anyMatch(topic -> topics.matches(problem, topic))).toList());
        if (pool.size() < count) bad("当前专题下的未做题目不足，请调整专题或题量");
        List<Problem> selected = new ArrayList<>();
        int firstRating = level + ("div2".equals(mode) ? -100 : -300);
        for (int index = 0; index < count; index++) {
            int target = Math.max(800, Math.min(3500, firstRating + index * 200));
            Problem problem = pool.stream().min(Comparator.comparingInt((Problem item) -> Math.abs(item.rating - target))
                    .thenComparing(item -> item.id)).orElseThrow();
            selected.add(problem);
            pool.remove(problem);
        }
        selected.sort(Comparator.comparingInt(problem -> problem.rating));
        return selected;
    }

    public ContestDto mark(long userId, String id, Mark request) {
        String action = Objects.toString(request.action(), "");
        if (!Set.of("wrong", "solved").contains(action)) bad("请选择有效的比赛标记");
        String note = request.note() == null ? null : request.note().strip();
        if (note != null && note.length() > 500) bad("比赛备注最多 500 个字符");
        return tx.execute(transaction -> {
            store.lockWorkspace(userId);
            ContestDto contest = find(userId, id);
            long now = clock.instant().getEpochSecond();
            if (!"running".equals(contest.status) || now > contest.endsAt) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "比赛已结束，请查看复盘");
            }
            ContestProblem item = contest.problems.stream().filter(entry -> entry.problem.id.equals(request.problemId()))
                    .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "这道题不在本场比赛中"));
            if (item.solved) {
                if ("solved".equals(action)) return contest;
                throw new ResponseStatusException(HttpStatus.CONFLICT, "这道题已通过");
            }
            long seconds = request.minutesFromStart() == null ? Math.max(0, now - contest.startedAt) : request.minutesFromStart() * 60L;
            if (seconds < 0 || seconds > contest.endsAt - contest.startedAt) bad("标记时间需在比赛时长内");
            item.mark(action, seconds, "manual", note);
            updateScore(contest);
            save(userId, contest);
            return contest;
        });
    }

    public ContestDto finish(Account account, String id) {
        long userId = account.id();
        FinishResult result = tx.execute(transaction -> {
            Workspace workspace = store.lockWorkspace(userId).workspace();
            ContestDto contest = find(userId, id);
            if ("finished".equals(contest.status)) return new FinishResult(contest, false);
            contest.finishedAt = clock.instant().getEpochSecond();
            long end = Math.min(contest.finishedAt, contest.endsAt);
            Map<String, ContestProblem> untouched = new HashMap<>();
            contest.problems.stream().filter(item -> item.source == null).forEach(item -> untouched.put(item.problem.id, item));
            if (!untouched.isEmpty() && !workspace.profile.handle.isBlank()) {
                store.submissionsBetween(userId, workspace.profile.handle, contest.startedAt, end + 1).stream()
                        .sorted(Comparator.comparingLong(Submission::createdAt).thenComparingLong(Submission::id))
                        .forEach(submission -> applySubmission(untouched, contest.startedAt, submission));
            }
            contest.status = "finished";
            summarize(contest, Planner.trainingLevel(workspace));
            save(userId, contest);
            memory.event(userId, "contest_finished", contest.title + "：通过 " + contest.solvedCount + "/" + contest.problems.size() + " 题");
            return new FinishResult(contest, true);
        });
        ContestDto contest = result.contest();
        if (result.newlyFinished()) {
            String narrative = ai.featureCompletion(account, prompts.contestDebrief, contest).path("debrief").asText("").strip();
            if (!narrative.isBlank()) {
                contest.debrief = narrative.substring(0, Math.min(narrative.length(), 2000));
                // UPDATE cannot recreate a contest if its demo session expires during the request.
                db.update("UPDATE virtual_contests SET payload=? WHERE id=? AND user_id=?", store.encode(contest), id, userId);
            }
        }
        return contest;
    }

    private static void applySubmission(Map<String, ContestProblem> untouched, long startedAt, Submission submission) {
        ContestProblem item = untouched.get(submission.problemId());
        if (item == null || item.solved) return;
        if ("OK".equals(submission.verdict()) || "WRONG_ANSWER".equals(submission.verdict())) {
            item.mark("OK".equals(submission.verdict()) ? "solved" : "wrong", submission.createdAt() - startedAt, "codeforces", null);
        }
    }

    private ContestDto find(long userId, String id) {
        return db.query("SELECT payload FROM virtual_contests WHERE id=? AND user_id=?",
                        (row, index) -> store.decode(row.getString(1), ContestDto.class), id, userId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到这场比赛"));
    }

    private void save(long userId, ContestDto contest) {
        db.update("UPDATE virtual_contests SET status=?, finished_at=?, payload=? WHERE id=? AND user_id=?",
                contest.status, contest.finishedAt, store.encode(contest), contest.id, userId);
    }

    private static void updateScore(ContestDto contest) {
        contest.solvedCount = (int) contest.problems.stream().filter(item -> item.solved).count();
        contest.totalPenaltyMinutes = contest.problems.stream().mapToInt(item -> item.penaltyMinutes).sum();
    }

    static void summarize(ContestDto contest, int trainingLevel) {
        updateScore(contest);
        int hardest = contest.problems.stream().filter(item -> item.solved && item.problem.rating != null)
                .mapToInt(item -> item.problem.rating).max().orElse(trainingLevel - 300);
        contest.estimatedPerformance = Math.max(800, Math.min(3500, hardest + (contest.solvedCount == contest.problems.size() ? 100 : 0)));
        record Attempt(long seconds, String problemId) {}
        List<Attempt> attempts = contest.problems.stream()
                .flatMap(item -> item.attemptTimes.stream().map(time -> new Attempt(time, item.problem.id)))
                .sorted(Comparator.comparingLong(Attempt::seconds)).toList();
        Map<String, Long> secondsByProblem = new HashMap<>();
        long elapsed = 0;
        for (Attempt attempt : attempts) {
            secondsByProblem.merge(attempt.problemId(), attempt.seconds() - elapsed, Long::sum);
            elapsed = attempt.seconds();
        }
        contest.timeAllocation = contest.problems.stream().map(item -> new TimeAllocation(item.problem.id, item.problem.title,
                (int) (secondsByProblem.getOrDefault(item.problem.id, 0L) / 60), item.solvedAtSeconds, item.solved)).toList();
        List<String> bottlenecks = new ArrayList<>();
        Set<String> focus = new LinkedHashSet<>();
        for (ContestProblem item : contest.problems) {
            if (item.solved && item.wrongAttempts == 0) continue;
            String issue = item.solved ? "通过前错交 " + item.wrongAttempts + " 次"
                    : (item.wrongAttempts == 0 ? "未记录提交" : "未通过，错交 " + item.wrongAttempts + " 次");
            bottlenecks.add(item.problem.title + "：" + issue);
            focus.addAll(item.problem.tags);
        }
        contest.bottlenecks = bottlenecks;
        contest.followUpTopics = focus.stream().limit(4).toList();
        String next = focus.isEmpty() ? "下一场把后半程留给更高难度题，最后 10 分钟检查样例和边界。"
                : "优先补练" + String.join("、", contest.followUpTopics) + "。先复做首道未通过或错交的题，再限时做一道同类题。";
        contest.debrief = "本场通过 " + contest.solvedCount + "/" + contest.problems.size() + " 题，按 ICPC 规则累计罚时 "
                + contest.totalPenaltyMinutes + " 分钟。按通过难度估计表现为 " + contest.estimatedPerformance + " 分。"
                + (bottlenecks.isEmpty() ? "" : "复盘首项：" + bottlenecks.get(0) + "。") + next;
    }
}
