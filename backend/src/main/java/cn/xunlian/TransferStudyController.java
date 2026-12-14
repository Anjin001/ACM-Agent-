package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import static cn.xunlian.CounterexamplePack.*;
import static cn.xunlian.Models.*;

@RestController
@RequestMapping("/api/transfer")
public class TransferStudyController {
    static final long DELAY = Duration.ofDays(1).toMillis();
    static final long MAX_ENTRIES = 100;
    private final CoachStore coach;
    private final TransferStudyStore store;

    TransferStudyController(CoachStore coach, TransferStudyStore store) {
        this.coach = coach;
        this.store = store;
    }

    public record Entry(String taskId, String version, long createdAt, Cause prior, Check check, Long confirmedAt) {}
    public record ProbeInput(int number, String input) {}
    public record Card(String version, List<ProbeInput> inputs, String ordering, Check check,
                       String hypothesis, Long confirmedAt, boolean canQueue) {}
    public record Outputs(List<Integer> actual) {}
    public record Confirm(boolean confirmed) {}
    public record Retest(String id, String sourceTaskId, long dueAt, Long openedAt, boolean skipped, Attempt attempt) {}
    public record Attempt(int count, Integer left, Integer right, boolean noHelp, long committedAt, String outcome) {}
    public record Answer(Integer count, Integer left, Integer right, Boolean noHelp) {}
    public record Prompt(String title, List<Integer> values, int budget) {}
    public record RetestView(String status, Long dueAt, Prompt prompt, Attempt attempt, Reveal reveal) {}
    public record Reveal(int count, int left, int right, String explanation, boolean sourceStillConfirmed) {}
    public record History(String taskId, String cause, String state, long createdAt, Long confirmedAt) {}

    @GetMapping("/probes/{task}")
    public Card get(@PathVariable String task, HttpSession session) {
        long user = user(session);
        source(user, task);
        return card(store.read(user).study().entries.get(task));
    }

    @PostMapping("/probes/{task}/open")
    @Transactional
    public Card open(@PathVariable String task, HttpSession session) {
        long user = user(session);
        source(user, task);
        var snapshot = store.read(user);
        var entries = snapshot.study().entries;
        Entry old = entries.get(task);
        if (old != null) return card(old);
        if (entries.size() >= MAX_ENTRIES) throw error(HttpStatus.CONFLICT, "试验题组记录已达上限");
        Cause prior = entries.values().stream().filter(e -> e.confirmedAt() != null)
                .max(Comparator.comparing(Entry::confirmedAt).thenComparing(Entry::taskId))
                .map(e -> e.check().candidate()).orElse(null);
        Entry entry = new Entry(task, VERSION, now(), prior, null, null);
        entries.put(task, entry);
        store.save(user, snapshot);
        return card(entry);
    }

    @PostMapping("/probes/{task}/check")
    @Transactional
    public Card compare(@PathVariable String task, @RequestBody Outputs body, HttpSession session) {
        long user = user(session);
        source(user, task);
        var snapshot = store.read(user);
        Entry old = requireEntry(snapshot.study(), task);
        if (old.check() != null) {
            if (Objects.equals(old.check().actual(), body.actual())) return card(old);
            throw error(HttpStatus.CONFLICT, "本次输出已经记录，不会用新输出覆盖");
        }
        Check checked;
        try {
            if (body.actual() == null) throw new IllegalArgumentException("请逐组填写运行输出");
            checked = check(ordered(old.prior()), body.actual());
        } catch (IllegalArgumentException e) { throw error(HttpStatus.BAD_REQUEST, e.getMessage()); }
        Entry next = new Entry(task, VERSION, old.createdAt(), old.prior(), checked, null);
        snapshot.study().entries.put(task, next);
        store.save(user, snapshot);
        Snapshot workspace = coach.snapshot(user);
        var practice = workspace.workspace().practices.get(task);
        if (practice.finishedAt == null && practice.reviewAdviceAt == null) {
            practice.reviewAdviceAt = now();
            coach.save(user, workspace.revision(), workspace.workspace());
        }
        return card(next);
    }

    @PostMapping("/probes/{task}/confirm")
    @Transactional
    public Card confirm(@PathVariable String task, @RequestBody Confirm body, HttpSession session) {
        long user = user(session);
        source(user, task);
        var snapshot = store.read(user);
        Entry old = requireEntry(snapshot.study(), task);
        if (old.check() == null || old.check().candidate() == null)
            throw error(HttpStatus.CONFLICT, "这组输出没有指向单一候选错因，先保留差异证据");
        if (body.confirmed() == (old.confirmedAt() != null)) return card(old);
        Entry next = new Entry(task, VERSION, old.createdAt(), old.prior(), old.check(), body.confirmed() ? now() : null);
        snapshot.study().entries.put(task, next);
        // Retracting evidence never removes the saved outputs or an already committed answer.
        var retest = snapshot.study().retest;
        if (!body.confirmed() && retest != null && task.equals(retest.sourceTaskId()) && retest.attempt() == null)
            snapshot.study().retest = new Retest(retest.id(), task, retest.dueAt(), retest.openedAt(), true, null);
        store.save(user, snapshot);
        return card(next);
    }

    @GetMapping("/history")
    public List<History> history(HttpSession session) {
        return store.read(user(session)).study().entries.values().stream()
                .filter(e -> e.check() != null)
                .sorted(Comparator.comparingLong(Entry::createdAt).reversed())
                .map(e -> new History(e.taskId(), e.confirmedAt() == null ? null : e.check().candidate().label,
                        e.confirmedAt() != null ? "confirmed" : e.check().status(), e.createdAt(), e.confirmedAt())).toList();
    }

    private Card card(Entry e) {
        if (e == null) return null;
        List<Probe> ordered = ordered(e.prior());
        List<ProbeInput> inputs = new ArrayList<>();
        for (int i = 0; i < ordered.size(); i++) inputs.add(new ProbeInput(i + 1, ordered.get(i).input()));
        Cause cause = e.check() == null ? null : e.check().candidate();
        return new Card(e.version(), inputs, e.prior() == null ? "fixed" : "history",
                e.check(), cause == null ? null : cause.label, e.confirmedAt(),
                e.confirmedAt() != null && cause == Cause.STRICT_LIMIT);
    }

    @PostMapping("/retest/queue/{task}")
    @Transactional
    public RetestView queue(@PathVariable String task, HttpSession session) {
        long user = user(session);
        source(user, task);
        var snapshot = store.read(user);
        var study = snapshot.study();
        if (study.retest != null) return project(study, user);
        Entry entry = requireEntry(study, task);
        if (entry.confirmedAt() == null || entry.check().candidate() != Cause.STRICT_LIMIT)
            throw error(HttpStatus.CONFLICT, "当前只有已确认的预算比较错因有跨题复测");
        if (known(user)) throw error(HttpStatus.CONFLICT, "已发现这道复测题的练习或提交记录；当前没有未做过的替代题");
        study.retest = new Retest(UUID.randomUUID().toString(), task, now() + DELAY, null, false, null);
        store.save(user, snapshot);
        return project(study, user);
    }

    @GetMapping("/retest")
    public RetestView retest(HttpSession session) {
        long user = user(session);
        return project(store.read(user).study(), user);
    }

    @PostMapping("/retest/open")
    @Transactional
    public RetestView openRetest(HttpSession session) {
        long user = user(session);
        var snapshot = store.read(user);
        var study = snapshot.study();
        Retest r = requireRetest(study);
        if (r.attempt() != null || r.skipped() || r.openedAt() != null) return project(study, user);
        if (now() < r.dueAt() || known(user) || !stillConfirmed(study))
            throw error(HttpStatus.CONFLICT, "复测尚不可开始，或已发现既往接触记录");
        study.retest = new Retest(r.id(), r.sourceTaskId(), r.dueAt(), now(), false, null);
        store.save(user, snapshot);
        return project(study, user);
    }

    @PostMapping("/retest/seen")
    @Transactional
    public RetestView seen(HttpSession session) {
        long user = user(session);
        var snapshot = store.read(user);
        var study = snapshot.study();
        Retest r = requireRetest(study);
        if (r.attempt() == null && !r.skipped()) {
            study.retest = new Retest(r.id(), r.sourceTaskId(), r.dueAt(), r.openedAt(), true, null);
            store.save(user, snapshot);
        }
        return project(study, user);
    }

    @PostMapping("/retest/commit")
    @Transactional
    public RetestView commit(@RequestBody Answer answer, HttpSession session) {
        long user = user(session);
        var snapshot = store.read(user);
        var study = snapshot.study();
        Retest r = requireRetest(study);
        if (r.attempt() != null) {
            Attempt first = r.attempt();
            if (Objects.equals(first.count(), answer.count()) && Objects.equals(first.left(), answer.left())
                    && Objects.equals(first.right(), answer.right()) && Objects.equals(first.noHelp(), answer.noHelp()))
                return project(study, user);
            throw error(HttpStatus.CONFLICT, "首答已锁定，不会覆盖");
        }
        if (r.skipped() || r.openedAt() == null || now() < r.dueAt() || !stillConfirmed(study))
            throw error(HttpStatus.CONFLICT, "这次复测不可提交");
        boolean eligible = Boolean.TRUE.equals(answer.noHelp()) && !known(user);
        Attempt saved = grade(prompt(), answer, eligible, now());
        study.retest = new Retest(r.id(), r.sourceTaskId(), r.dueAt(), r.openedAt(), false, saved);
        store.save(user, snapshot);
        return project(study, user);
    }

    private RetestView project(TransferStudyStore.Study study, long user) {
        Retest r = study.retest;
        if (r == null) return new RetestView("none", null, null, null, null);
        if (r.attempt() != null) return new RetestView("committed", r.dueAt(), prompt(), r.attempt(), reveal(stillConfirmed(study)));
        if (r.skipped() || !stillConfirmed(study)) return new RetestView("skipped", null, null, null, null);
        if (r.openedAt() != null) return new RetestView("open", r.dueAt(), prompt(), null, null);
        if (known(user)) return new RetestView("seen", null, null, null, null);
        return new RetestView(now() < r.dueAt() ? "waiting" : "ready", r.dueAt(), null, null, null);
    }

    static Prompt prompt() { return new Prompt("连续阅读", List.of(7, 3, 2, 5, 6), 10); }
    static Attempt grade(Prompt p, Answer a, boolean eligible, long at) {
        int n = p.values().size();
        if (a.count() == null || a.count() < 0 || a.count() > n || a.noHelp() == null
                || (a.count() == 0 && (a.left() != null || a.right() != null))
                || (a.count() > 0 && (a.left() == null || a.right() == null || a.left() < 1
                    || a.right() > n || a.right() < a.left() || a.right() - a.left() + 1 != a.count())))
            throw error(HttpStatus.BAD_REQUEST, "请填写最大数量和一个长度一致、下标有效的区间；数量为 0 时不填区间");
        int total = a.count() == 0 ? 0 : p.values().subList(a.left()-1, a.right()).stream().mapToInt(Integer::intValue).sum();
        int optimum = best(p, false)[0], strict = best(p, true)[0];
        String status = !eligible ? "inconclusive" : a.count() == optimum && total <= p.budget() ? "target_pass"
                : a.count() == strict && strict < optimum && total < p.budget() ? "compatible_recurrence" : "incorrect_other";
        return new Attempt(a.count(), a.left(), a.right(), a.noHelp(), at, status);
    }

    static int[] best(Prompt p, boolean strict) {
        int[] best = {0, 0, 0};
        for (int i = 0; i < p.values().size(); i++) {
            int total = 0;
            for (int j = i; j < p.values().size(); j++) {
                total += p.values().get(j);
                if (strict ? total >= p.budget() : total > p.budget()) break;
                if (j-i+1 > best[0]) best = new int[]{j-i+1, i+1, j+1};
            }
        }
        return best;
    }

    private static Reveal reveal(boolean stillConfirmed) {
        int[] b = best(prompt(), false);
        return new Reveal(b[0], b[1], b[2], "第 2 至 4 本共耗时 10，刚好读完仍合法。两个长度为 4 的区间耗时均超预算。", stillConfirmed);
    }

    private boolean known(long user) {
        Workspace w = coach.snapshot(user).workspace();
        return w.practices.values().stream().anyMatch(p -> TARGET.equals(p.problemId))
                || w.feedback.stream().anyMatch(f -> TARGET.equals(f.problemId))
                || coach.hasAttemptedProblem(user, TARGET);
    }

    private static boolean stillConfirmed(TransferStudyStore.Study study) {
        Entry e = study.entries.get(study.retest.sourceTaskId());
        return e != null && e.confirmedAt() != null;
    }

    private static Entry requireEntry(TransferStudyStore.Study study, String task) {
        Entry e = study.entries.get(task);
        if (e == null || !VERSION.equals(e.version())) throw error(HttpStatus.CONFLICT, "请先打开当前版本的反例测试");
        return e;
    }

    private static Retest requireRetest(TransferStudyStore.Study study) {
        if (study.retest == null) throw error(HttpStatus.NOT_FOUND, "没有待复测记录");
        return study.retest;
    }

    private void source(long user, String task) {
        var practice = coach.snapshot(user).workspace().practices.get(task);
        if (practice == null || !SOURCE.equals(practice.problemId))
            throw error(HttpStatus.NOT_FOUND, "此练习没有配置反例测试");
    }

    private long user(HttpSession s) {
        if (!(s.getAttribute("userId") instanceof Long user)) throw error(HttpStatus.UNAUTHORIZED, "请先登录");
        if (coach.account(user).demo()) throw error(HttpStatus.FORBIDDEN, "请使用个人账号");
        return user;
    }

    private static long now() { return Instant.now().toEpochMilli(); }
    private static ResponseStatusException error(HttpStatus s, String text) { return new ResponseStatusException(s, text); }
}
