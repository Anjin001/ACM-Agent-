package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;
import static cn.xunlian.CounterexamplePack.*;
import static cn.xunlian.Models.*;

@RestController
@RequestMapping("/api/counterexamples")
public class CounterexampleController {
    static final long MAX_ENTRIES = 100;
    private final CoachStore coach;
    private final CounterexampleStore store;

    CounterexampleController(CoachStore coach, CounterexampleStore store) {
        this.coach = coach;
        this.store = store;
    }

    public record Entry(String taskId, String version, long createdAt, Cause prior, Check check, Long confirmedAt, Repair repair) {
        public Entry(String taskId, String version, long createdAt, Cause prior, Check check, Long confirmedAt) {
            this(taskId, version, createdAt, prior, check, confirmedAt, null);
        }
    }
    public record Repair(List<Integer> actual, List<Integer> differences, long checkedAt) {}
    public record ProbeInput(int number, String input) {}
    public record Card(String version, List<ProbeInput> inputs, String batchInput, List<Integer> queryBudgets,
                       String ordering, Check check, String hypothesis, Long confirmedAt, Repair repair) {}
    public record Outputs(List<Integer> actual, String output) {}
    public record Confirm(boolean confirmed) {}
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
        List<Probe> probes = ordered(old.version(), old.prior());
        List<Integer> actual;
        Check checked;
        try {
            actual = body.output() == null ? body.actual() : parseOutput(body.output(), probes.size());
            if (actual == null) throw new IllegalArgumentException("请粘贴运行输出");
            if (old.check() != null) {
                if (Objects.equals(old.check().actual(), actual)) return card(old);
                throw error(HttpStatus.CONFLICT, "本次输出已经记录，不会用新输出覆盖");
            }
            checked = check(probes, actual);
        } catch (IllegalArgumentException e) { throw error(HttpStatus.BAD_REQUEST, e.getMessage()); }
        Entry next = new Entry(task, old.version(), old.createdAt(), old.prior(), checked, null);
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

    @PostMapping("/probes/{task}/repair")
    @Transactional
    public Card repair(@PathVariable String task, @RequestBody Outputs body, HttpSession session) {
        long user = user(session);
        source(user, task);
        var snapshot = store.read(user);
        Entry old = requireEntry(snapshot.study(), task);
        if (old.check() == null || old.check().witnessNumbers().isEmpty())
            throw error(HttpStatus.CONFLICT, "没有可复查的原始差异");
        try {
            var probes = ordered(old.version(), old.prior());
            var corrected = parseOutput(body.output(), probes.size());
            if (old.repair() != null && old.repair().actual().equals(corrected)) return card(old);
            var checked = check(probes, corrected);
            var proof = new Repair(corrected, checked.witnessNumbers(), now());
            Entry next = new Entry(task, old.version(), old.createdAt(), old.prior(), old.check(), old.confirmedAt(), proof);
            snapshot.study().entries.put(task, next);
            store.save(user, snapshot);
            return card(next);
        } catch (IllegalArgumentException e) { throw error(HttpStatus.BAD_REQUEST, e.getMessage()); }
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
        Entry next = new Entry(task, old.version(), old.createdAt(), old.prior(), old.check(), body.confirmed() ? now() : null, old.repair());
        snapshot.study().entries.put(task, next);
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
        List<Probe> ordered = ordered(e.version(), e.prior());
        boolean batch = VERSION.equals(e.version());
        List<ProbeInput> inputs = new ArrayList<>();
        if (!batch) for (int i = 0; i < ordered.size(); i++) inputs.add(new ProbeInput(i + 1, ordered.get(i).input()));
        Cause cause = e.check() == null ? null : e.check().candidate();
        return new Card(e.version(), inputs, batch ? batchInput(ordered) : null, ordered.stream().map(Probe::budget).toList(),
                e.prior() == null ? "fixed" : "history", e.check(), cause == null ? null : cause.label, e.confirmedAt(), e.repair());
    }

    private static Entry requireEntry(CounterexampleStore.Study study, String task) {
        Entry e = study.entries.get(task);
        if (e == null || !(VERSION.equals(e.version()) || LEGACY_VERSION.equals(e.version())))
            throw error(HttpStatus.CONFLICT, "请先打开支持的反例测试版本");
        return e;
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
