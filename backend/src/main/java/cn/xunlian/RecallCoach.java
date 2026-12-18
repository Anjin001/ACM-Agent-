package cn.xunlian;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

import static cn.xunlian.Models.*;

/** A short recall is evidence of recognition only. It never writes a solve, skill score, plan or reward. */
@Service
public class RecallCoach {
    static final int DAILY_LIMIT = 3;
    private final CoachStore store;
    private final MemoryStore memory;
    private final JdbcTemplate db;
    private final TopicService topics;
    private final RecallExamples examples;
    private final DiagnosticSheets sheets;

    public RecallCoach(CoachStore store, MemoryStore memory, JdbcTemplate db, TopicService topics, RecallExamples examples,
                       DiagnosticSheets sheets) {
        this.sheets = sheets;
        this.store = store;
        this.topics = topics;
        this.examples = examples;
        this.memory = memory;
        this.db = db;
    }

    public record Card(String key, String token, String skill, String prompt, List<String> options, String reason, String input) {}
    public record Answer(String token, Integer selected, Boolean confident, String output) {}
    public record Preference(String cue, Boolean paused) {}
    public record Result(String key, String sourceId, String token, String at, String day, String skill,
                         String prompt, int selected, String picked, String answer, String explanation,
                         boolean confident, boolean correct, String exampleId, String input) {}
    public record Track(String key, String topic, String cause, String code, String problemId, String sourceDay,
                        boolean diagnostic, String cue, String suggested, boolean paused, boolean retired,
                        String dueOn, String lastDay, String lastState, int streak, int validations,
                        String transfer, String transferCode, String feedbackId, RecallExamples.Summary example) {}
    public record Stats(int count, int correct, int confidentWrong, int unsureRight, int transferred, int repeated) {}
    public record Deck(String day, int limit, int done, int due, List<Card> cards, List<Track> tracks,
                       List<Result> recent, Stats stats) {}
    public record Receipt(Result result, Deck deck) {}

    private record Source(String key, String sourceId, String topic, String cause, String code, String problemId,
                          String at, String detail, String suggested, boolean retired, int validations,
                          List<MemoryEvidence> evidence) {
        boolean diagnostic() { return key.startsWith("diagnosis/"); }
    }

    private record Entry(Track track, String sourceId, int priority, RecallDrills.Drill drill, Card card, RecallExamples.Example example) {}
    private record View(Deck deck, Map<String,Entry> offered, Map<String,Result> today) {}

    public Deck deck(long user, List<Observation> observations) {
        return build(user, observations, store.snapshot(user).workspace(), Instant.now()).deck();
    }

    public Deck deck(long user) {
        return deck(user, memory.list(user, false));
    }

    @Transactional
    public Receipt submit(long user, Answer input) {
        if (input == null || input.token() == null || input.confident() == null || (input.selected() == null) == (input.output() == null))
            throw bad("请选择答案和把握程度");
        lockAccount(user);
        Instant now = Instant.now();
        List<Observation> observations = memory.list(user, false);
        Workspace w = store.snapshot(user).workspace();
        View view = build(user, observations, w, now);
        // Idempotent retry after a lost response. A second guess never changes the first attempt.
        Result old = view.today().get(input.token());
        if (old != null && old.confident() == input.confident()
                && (input.selected() != null ? old.selected() >= 0 && old.selected() == input.selected()
                : old.selected() < 0 && old.picked().equals(input.output().strip())))
            return new Receipt(old, view.deck());
        Entry item = view.offered().get(input.token());
        if (item == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "此题已提交或记忆已更新，请刷新今日回想");
        String key = item.track().key();
        Result result;
        if (item.example() != null) {
            var ex = item.example();
            String picked = RecallExamples.field(input.output(), 250, "你的输出");
            result = new Result(key, item.sourceId(), input.token(), now.toString(), view.deck().day(),
                    item.card().skill(), ex.question(), -1, picked, ex.expected(), ex.reason(),
                    input.confident(), RecallExamples.matches(picked, ex.expected()), ex.id(), ex.input());
        } else {
            var drill = item.drill();
            int selected = input.selected() == null ? -1 : input.selected();
            if (selected < 0 || selected >= drill.options().size()) throw bad("请选择有效答案");
            result = new Result(key, item.sourceId(), input.token(), now.toString(), view.deck().day(),
                    drill.skill(), drill.prompt(), selected, drill.options().get(selected), drill.options().get(drill.answer()),
                    drill.explanation(), input.confident(), selected == drill.answer(), "", "");
        }
        db.update("INSERT INTO recall_attempts(user_id,item_key,attempt_day,payload) VALUES(?,?,?,?)",
                user, key, result.day(), store.encode(result));
        return new Receipt(result, build(user, observations, w, now).deck());
    }

    @Transactional
    public Deck configure(long user, String key, Preference change) {
        if (change == null || change.cue() == null && change.paused() == null) throw bad("请指定自检句或回想状态");
        lockAccount(user);
        Deck before = deck(user);
        Track t = before.tracks().stream().filter(row -> row.key().equals(key)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "这条记忆已不可用"));
        String cue = change.cue() == null ? t.cue() : change.cue().strip();
        if (!cue.isEmpty() && store.account(user).demo())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "演示空间共用，请登录个人账号后再保存自检句");
        if (cue.length() > 120 || cue.chars().anyMatch(Character::isISOControl)) throw bad("自检句请用 120 字以内的一句话");
        boolean paused = change.paused() == null ? t.paused() : change.paused();
        db.update("DELETE FROM recall_preferences WHERE user_id=? AND item_key=?", user, key);
        if (paused || !cue.isBlank()) db.update("INSERT INTO recall_preferences(user_id,item_key,cue,paused) VALUES(?,?,?,?)",
                user, key, cue, paused ? 1 : 0);
        return deck(user);
    }

    @Transactional
    public Deck keepExample(long user, RecallExamples.Draft draft) {
        lockAccount(user);
        Observation target = memory.list(user, true).stream()
                .filter(o -> o.id.equals(draft.key()) && !o.cause.isBlank()).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "请从仍在跟进的复盘错因中保存反例"));
        examples.save(user, draft, target);
        return deck(user);
    }

    @Transactional
    public Deck removeExample(long user, String id) {
        lockAccount(user);
        examples.remove(user, id);
        return deck(user);
    }

    // Serialize admissions to the account's daily quota on both SQLite and MySQL, without advancing the plan revision.
    private void lockAccount(long user) {
        db.update("UPDATE workspaces SET revision=revision WHERE user_id=?", user);
    }

    private static List<Source> sources(List<Observation> observations, Workspace w) {
        List<Source> all = new ArrayList<>();
        for (Observation o : observations) {
            if (!o.active || !"error_pattern".equals(o.kind) || o.cause.isEmpty()) continue;
            MemoryEvidence last = o.evidence.stream().filter(e -> "example".equals(e.role()) && e.feedbackId().equals(o.sourceId))
                    .findFirst().orElse(null);
            if (last != null) all.add(new Source(o.id, o.sourceId, o.topic, o.cause, last.code(), last.problemId(),
                    last.createdAt(), last.detail(), o.reminder, "stable".equals(o.status), o.validations, o.evidence));
        }
        // Latest outcome per diagnostic question wins. A hinted answer is never labelled an algorithm weakness.
        Set<String> seen = new HashSet<>();
        for (int i = w.assessments.size() - 1; i >= 0; i--) {
            Assessment a = w.assessments.get(i);
            for (AssessmentItem item : a.items()) {
                if (!seen.add(item.questionId())) continue;
                boolean passed = item.correct() && item.hintLevel() == 0;
                all.add(new Source("diagnosis/" + item.questionId(), a.id(), item.topic(),
                        passed ? "独立答对" : item.correct() ? "提示后答对" : "诊断答错",
                        "理解诊断", "", a.createdAt(), "", "先复述条件，再造一个会让原答案失效的例子。",
                        passed, 0, List.of()));
            }
        }
        return all;
    }

    private Map<String,Preference> preferences(long user) {
        Map<String,Preference> prefs = new HashMap<>();
        db.query("SELECT * FROM recall_preferences WHERE user_id=?", rs -> {
            prefs.put(rs.getString("item_key"), new Preference(rs.getString("cue"), rs.getBoolean("paused")));
        }, user);
        return prefs;
    }

    private View build(long user, List<Observation> observations, Workspace w, Instant now) {
        LocalDate today = day(now);
        List<Result> rows = db.query("SELECT payload FROM recall_attempts WHERE user_id=? ORDER BY attempt_day DESC",
                (rs, i) -> store.decode(rs.getString(1), Result.class), user);
        Map<String,Preference> prefs = preferences(user);
        Map<String,RecallExamples.Example> saved = examples.list(user);
        int done = (int) rows.stream().filter(r -> r.day().equals(today.toString())).count();
        Map<String,List<Result>> byKey = rows.stream().collect(Collectors.groupingBy(Result::key));
        List<Result> history = new ArrayList<>();
        List<Entry> entries = new ArrayList<>();
        var diagnostic = sheets.lookup(user);
        boolean advanced = Planner.trainingLevel(w) >= 1600;
        for (Source s : sources(observations, w)) {
            List<Result> attempts = byKey.getOrDefault(s.key(), List.of());
            // Editing an earlier review must not leave its recall as evidence of a retracted error.
            if (!s.diagnostic() && !attempts.isEmpty()) {
                Set<String> valid = s.evidence().stream().filter(e -> "example".equals(e.role()))
                        .map(MemoryEvidence::feedbackId).collect(Collectors.toSet());
                attempts = attempts.stream().filter(r -> valid.contains(r.sourceId())).toList();
            }
            Preference settings = prefs.getOrDefault(s.key(), new Preference("", false));
            var candidate = saved.get(s.key());
            var ex = candidate;
            if (ex != null && s.evidence().stream().noneMatch(e -> e.feedbackId().equals(candidate.feedbackId())
                    && "example".equals(e.role()))) ex = null;
            // Retiring a reminder must not strand a saved example that has never been answered.
            if (s.retired() && attempts.isEmpty() && !prefs.containsKey(s.key()) && ex == null) continue;
            Entry item = entry(user, s, attempts, settings, today, advanced, ex, diagnostic);
            if (!settings.paused()) history.addAll(attempts);
            entries.add(item);
        }
        entries.sort(Comparator.comparingInt(Entry::priority).reversed().thenComparing(e -> e.track().dueOn())
                .thenComparing(e -> e.track().key()));
        List<Track> tracks = entries.stream().map(Entry::track).toList();
        List<Entry> due = entries.stream().filter(e -> e.card() != null).toList();
        Map<String,Entry> offered = new LinkedHashMap<>();
        due.stream().limit(Math.max(0, DAILY_LIMIT - done)).forEach(e -> offered.put(e.card().token(), e));
        history.sort(Comparator.comparing((Result r) -> Instant.parse(r.at())).reversed());
        Map<String,Result> submitted = history.stream().filter(r -> today.toString().equals(r.day()))
                .collect(Collectors.toMap(Result::token, r -> r));
        List<Result> month = history.stream().filter(r -> !LocalDate.parse(r.day()).isBefore(today.minusDays(29))).toList();
        Stats stats = new Stats(month.size(), (int) month.stream().filter(Result::correct).count(),
                (int) month.stream().filter(r -> !r.correct() && r.confident()).count(),
                (int) month.stream().filter(r -> r.correct() && !r.confident()).count(),
                (int) tracks.stream().filter(t -> !t.paused() && "verified".equals(t.transfer())).count(),
                (int) tracks.stream().filter(t -> !t.paused() && "repeated".equals(t.transfer())).count());
        Deck deck = new Deck(today.toString(), DAILY_LIMIT, Math.min(DAILY_LIMIT, done), due.size(),
                offered.values().stream().map(Entry::card).toList(), tracks, history.stream().limit(12).toList(), stats);
        return new View(deck, offered, submitted);
    }

    private static Entry entry(long user, Source s, List<Result> attempts, Preference settings, LocalDate today, boolean advanced,
                               RecallExamples.Example example, java.util.function.Function<String, Models.Question> diagnostic) {
        Result last = attempts.isEmpty() ? null : attempts.get(0);
        boolean fresh = last == null || !s.sourceId().equals(last.sourceId());
        int streak = 0;
        for (Result row : attempts) {
            if (!row.sourceId().equals(s.sourceId()) || !row.confident() || !row.correct()) break;
            streak++;
        }
        String state = last == null ? "" : last.correct() ? last.confident() ? "sureRight" : "unsureRight"
                : last.confident() ? "sureWrong" : "unsureWrong";
        LocalDate sourceDay = day(Instant.parse(s.at()));
        LocalDate due = fresh ? sourceDay : LocalDate.parse(last.day()).plusDays(interval(streak));
        boolean untried = example != null && attempts.stream().noneMatch(r -> example.id().equals(r.exampleId()));
        // The author already knows today's solution. Ask tomorrow, then alternate their case and a new variant.
        if (untried) due = LocalDate.parse(example.createdOn()).plusDays(1);
        boolean replay = example != null && (untried || fresh || last == null ||
                !example.id().equals(last.exampleId()) || !last.correct() || !last.confident());
        if (last != null && !due.isAfter(LocalDate.parse(last.day()))) due = LocalDate.parse(last.day()).plusDays(1);
        String outcome = "", code = "";
        if (!s.diagnostic() && last != null) {
            // Compare real, different problems after the first recall; absence of a note is not a success.
            Instant start = Instant.parse(attempts.get(attempts.size() - 1).at());
            Set<String> seen = new HashSet<>();
            for (MemoryEvidence e : s.evidence()) {
                if (!seen.add(e.problemId()) || !Instant.parse(e.createdAt()).isAfter(start)) continue;
                if ("verified".equals(e.role()) && s.validations() > 0) outcome = "verified";
                else if ("example".equals(e.role())) outcome = "repeated";
                else if ("assisted".equals(e.role())) outcome = "assisted";
                else continue;
                code = e.code();
            }
        }
        Track t = new Track(s.key(), s.topic(), s.cause(), s.code(), s.problemId(), sourceDay.toString(), s.diagnostic(),
                settings.cue(), s.suggested(), settings.paused(), s.retired(), s.retired() ? "" : due.toString(),
                last == null ? "" : last.day(), state, streak, s.validations(), outcome, code, s.sourceId(),
                example == null ? null : example.summary());
        if (s.retired() || settings.paused() || due.isAfter(today))
            return new Entry(t, s.sourceId(), settings.paused() ? -3 : s.retired() ? -2 : -1, null, null, null);
        boolean surprise = !fresh && "sureWrong".equals(state);
        boolean repeated = fresh && "repeated".equals(outcome);
        int priority = (surprise ? 6 : repeated ? 5 : s.diagnostic() ? 1 : 3)
                + (int) Math.min(12, today.toEpochDay() - due.toEpochDay());
        String reason = surprise ? "上次有把握却答错" : repeated ? "换题后又遇到同一错因"
                : fresh ? (s.diagnostic() ? s.cause() : "来自 " + s.code() + " 的复盘")
                : "unsureRight".equals(state) ? "上次答对但没把握" : "到期了，换个问法";
        if (replay) {
            String token = UUID.nameUUIDFromBytes((user + "|" + today + "|" + s.sourceId() + "|" + example.id())
                    .getBytes(StandardCharsets.UTF_8)).toString();
            Card card = new Card(s.key(), token, "反例回放 · " + example.code(), example.question(), List.of(),
                    "按自己核实的输出作答", example.input());
            return new Entry(t, s.sourceId(), priority + 12, null, card, example);
        }
        int seed = Objects.hash(user, s.key());
        String question = s.diagnostic() ? s.key().substring("diagnosis/".length()) : "";
        // New topics may not have an equivalent replay drill. Keep the exact exercise instead of a generic substitute.
        var exact = question.startsWith("ai-") || question.startsWith("practice-") ? diagnostic.apply(question) : null;
        RecallDrills.Drill drill = exact == null
                ? RecallDrills.make(s.topic(), s.cause(), LearningQuestions.originalId(question), s.detail(), seed, attempts.size(), advanced)
                : new RecallDrills.Drill(exact.topic(), exact.prompt(), exact.options(), exact.answer(), exact.explanation());
        if (exact != null && !fresh && !surprise) reason = "到期了，重做原题检验掌握情况";
        String material = "v1|" + user + "|" + today + "|" + s.key() + "|" + s.sourceId() + "|" + attempts.size()
                + "|" + drill.prompt() + "|" + drill.options();
        String token = UUID.nameUUIDFromBytes(material.getBytes(StandardCharsets.UTF_8)).toString();
        return new Entry(t, s.sourceId(), priority, drill,
                new Card(s.key(), token, drill.skill(), drill.prompt(), drill.options(), reason, ""), null);
    }

    public record Moment(String key, String code, String cue, boolean scheduled, String result, int validations,
                         String feedbackId, String cause, RecallExamples.Summary example) {}

    /** Do not send the checklist before an explicit reveal. An unrelated weak tag cannot replace a scheduled check. */
    Moment practice(long user, Problem problem, PracticeController.Practice p) {
        if (problem == null) return null;
        List<Observation> rows = memory.list(user, false);
        Map<String,Preference> prefs = preferences(user);
        boolean finished = p.finishedAt != null;
        List<Observation> eligible = rows.stream()
                .filter(o -> o.active && !o.cause.isBlank() && (finished || !o.status.equals("stable")))
                .filter(o -> !prefs.getOrDefault(o.id, new Preference("", false)).paused())
                .filter(o -> p.reviewClaimId == null ? problem.tags.contains(o.topic) : o.id.equals(p.reviewClaimId))
                .filter(o -> finished || o.evidence.stream().noneMatch(e -> e.problemId().equals(p.problemId)))
                .sorted(Comparator.comparingInt((Observation o) -> {
                    if (finished && o.evidence.stream().anyMatch(e -> e.feedbackId().equals(p.feedbackId))) return 3;
                    if (o.id.equals(p.shownRecallKey)) return 2;
                    return o.due ? 1 : 0;
                }).reversed()).toList();
        for (Observation o : eligible) {
            MemoryEvidence prior = null, current = null;
            for (MemoryEvidence e : o.evidence) {
                if (e.feedbackId().equals(p.feedbackId)) current = e;
                else if ("example".equals(e.role()) && !e.problemId().equals(p.problemId)
                        && Instant.parse(e.createdAt()).toEpochMilli() <= p.startedAt) prior = e;
            }
            if (prior == null && current == null) continue;
            String result = !finished ? "" : current == null ? "unconfirmed" :
                    "example".equals(current.role()) ? prior == null ? "new" : "repeated" : current.role();
            if (current != null && "example".equals(current.role()) && "stable".equals(o.status)) result = "stable";
            String cue = prefs.getOrDefault(o.id, new Preference("", false)).cue();
            if (cue.isBlank()) cue = o.reminder;
            var example = finished ? examples.list(user).get(o.id) : null;
            return new Moment(o.id, prior == null ? problem.code : prior.code(),
                    finished || o.id.equals(p.shownRecallKey) ? cue : "", o.id.equals(p.reviewClaimId), result, o.validations,
                    finished ? p.feedbackId : "", finished ? o.cause : "", example == null ? null : example.summary());
        }
        return null;
    }

    /** Safe to include in the model request. No private cue, selected answer or original input is included. */
    record Insights(List<String> facts, String localReply, String version) {}

    Insights insights(long user, Workspace w, String question) {
        Deck deck = build(user, memory.list(user, false), w, Instant.now()).deck();
        // Only use the global figures when the learner asks about all topics. "几何" should not bring in a counting drill.
        String normalized = question.toLowerCase(Locale.ROOT);
        List<String> tags = topics.names().stream().filter(name -> normalized.contains(name.toLowerCase(Locale.ROOT))).toList();
        if (tags.isEmpty() && (normalized.contains("fft") || question.contains("卷积"))) tags = List.of("多项式与FFT");
        if (tags.isEmpty() && question.contains("组合")) tags = List.of("组合计数");
        if (tags.isEmpty() && question.contains("几何")) tags = List.of("计算几何");
        if (tags.isEmpty() && normalized.contains("dp")) tags = List.of("动态规划");
        if (tags.isEmpty()) tags = ProfileModeler.AREAS.stream().filter(a -> question.contains(a.name()))
                .flatMap(a -> a.tags().stream()).distinct().toList();
        List<String> mentioned = tags;
        List<String> requested = mentioned.stream()
                .filter(tag -> mentioned.stream().noneMatch(other -> !tag.equals(other) && other.contains(tag))).toList();
        List<Track> rows = deck.tracks().stream()
                .filter(t -> requested.isEmpty() || requested.stream().anyMatch(tag -> topics.includes(tag, t.topic())))
                .filter(t -> !t.paused() && (!t.lastState().isEmpty() || !t.retired()))
                .sorted(Comparator.comparingInt((Track t) -> relevance(t, question)).reversed()
                        .thenComparing(Track::lastDay, Comparator.reverseOrder())).toList();
        List<String> facts = rows.stream().limit(4).map(t -> fact(t) +
                (t.retired() ? "" : " 可检查的动作 · " + t.suggested())).toList();
        Stats stats = deck.stats();
        StringBuilder reply = new StringBuilder();
        if (!requested.isEmpty()) {
            if (rows.isEmpty()) reply.append("这个专题暂时没有可核对的回想首答。");
            else reply.append("我找到了与").append(String.join("、", requested)).append("有关的记录。");
        } else if (stats.count() > 0) {
            reply.append("近 30 天回想首答正确 ").append(stats.correct()).append("/").append(stats.count())
                    .append(" 次，有把握却答错 ").append(stats.confidentWrong())
                    .append(" 次，答对但不确定 ").append(stats.unsureRight()).append(" 次。");
        } else {
            reply.append("近 30 天没有可用的回想首答。");
        }
        rows.stream().limit(2).map(RecallCoach::fact).forEach(f -> reply.append("\n").append(f));
        Card next = deck.cards().stream().filter(c -> requested.isEmpty() || rows.stream().anyMatch(t -> t.key().equals(c.key())))
                .findFirst().orElse(null);
        if (next != null) reply.append("\n今天可以在长期记忆里试试「").append(next.skill()).append("」。");
        else if (rows.isEmpty()) reply.append("可以先做理解诊断，或在复盘里写下具体错因。");
        else if (rows.get(0).retired()) reply.append("\n该项已暂停提醒，新出现的同类失误会重新进入回想。");
        else if (rows.get(0).diagnostic()) reply.append("\n可以在理解诊断中不看提示重做，编码能力仍需新题验证。");
        else reply.append("\n换一道陌生题，先不看提示。").append(rows.get(0).suggested())
                .append("独立通过后再确认这项检查，才能验证能否用上。");
        String revision = deck.tracks().stream().filter(t -> !t.paused())
                .map(t -> t.key() + t.lastDay() + t.lastState() + t.cause() + t.transfer() + t.retired()).sorted()
                .collect(Collectors.joining("|"));
        return new Insights(facts, reply.toString(), UUID.nameUUIDFromBytes(revision.getBytes(StandardCharsets.UTF_8)).toString());
    }

    private static int relevance(Track t, String question) {
        int weight = (!t.topic().isBlank() && question.contains(t.topic()) || question.contains(t.cause())) ? 20 : 0;
        if (t.retired()) return weight - 5;
        if ("repeated".equals(t.transfer())) weight += 5;
        if ("sureWrong".equals(t.lastState())) weight += 4;
        if (!t.lastState().isBlank()) weight++;
        return weight;
    }

    private static String fact(Track t) {
        String last = switch (t.lastState()) {
            case "sureWrong" -> "有把握却答错";
            case "unsureWrong" -> "不确定且答错";
            case "unsureRight" -> "答对但不确定";
            case "sureRight" -> "有把握且答对";
            default -> "待回想";
        };
        if (!t.diagnostic() && t.lastDay().isEmpty()) {
            return t.topic() + " · " + t.code() + " · " + t.cause() + "。还没有回想首答，当前独立复测 " + t.validations() + "/2。";
        }
        String transfer = switch (t.transfer()) {
            case "verified" -> t.transferCode() + " 独立核对通过";
            case "repeated" -> t.transferCode() + " 同错再现";
            case "assisted" -> t.transferCode() + " 跟练或未确认";
            default -> "回想后暂无换题证据";
        };
        return t.topic() + " · " + t.code() + " · " + t.cause() + "。"
                + (t.lastDay().isBlank() ? last : t.lastDay() + " 回想首答" + last)
                + (t.diagnostic() ? "，仅作理解线索。" : "，" + transfer + "，当前独立复测 " + t.validations() + "/2。");
    }

    static int interval(int streak) {
        return switch (streak) { case 0 -> 1; case 1 -> 3; case 2 -> 7; default -> 14; };
    }

    private static LocalDate day(Instant at) { return at.atZone(Nlp.ZONE).toLocalDate(); }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
