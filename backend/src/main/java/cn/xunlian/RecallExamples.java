package cn.xunlian;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.*;

import static cn.xunlian.Models.*;

/** Private, learner-confirmed counterexamples. Storage is separate from AI, normal review notes and shared plans. */
@Repository
public class RecallExamples {
    private final JdbcTemplate db;
    private final CoachStore store;

    public RecallExamples(JdbcTemplate db, CoachStore store) {
        this.db = db;
        this.store = store;
    }

    public record Draft(String key, String feedbackId, String replaceId, String question, String input,
                        String expected, String reason, boolean confirmed) {}
    public record Summary(String id, String code, String createdOn) {}
    record Example(String id, String feedbackId, String code, String createdOn,
                   String question, String input, String expected, String reason) {
        Summary summary() { return new Summary(id, code, createdOn); }
    }

    Map<String,Example> list(long user) {
        Map<String,Example> items = new HashMap<>();
        db.query("SELECT observation_id,payload FROM recall_examples WHERE user_id=?", rs -> {
            items.put(rs.getString(1), store.decode(rs.getString(2), Example.class));
        }, user);
        return items;
    }

    void save(long user, Draft draft, Observation target) {
        if (store.account(user).demo())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请登录个人账号后保存自己的反例");
        if (!draft.confirmed()) throw bad("请先核实输入、输出和唯一性");
        MemoryEvidence e = target.evidence.stream().filter(row -> row.feedbackId().equals(draft.feedbackId())
                && "example".equals(row.role())).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "反例对应的复盘已变化，请刷新"));
        Example old = list(user).get(target.id);
        if (!Objects.equals(old == null ? "" : old.id(), Objects.toString(draft.replaceId(), "")))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已保存的反例有变化，请刷新后确认");
        Example item = new Example(UUID.randomUUID().toString(), e.feedbackId(), e.code(), LocalDate.now(Nlp.ZONE).toString(),
                field(draft.question(), 180, "题意"), field(draft.input(), 350, "输入"),
                field(draft.expected(), 250, "预期输出"), field(draft.reason(), 250, "易错原因"));
        if (old != null) remove(user, old.id());
        db.update("INSERT INTO recall_examples(user_id,observation_id,id,feedback_id,payload) VALUES(?,?,?,?,?)",
                user, target.id, item.id(), item.feedbackId(), store.encode(item));
    }

    // Updating a review can move it to a different cause. Remove derived records for withdrawn
    // sources only, so merely editing the wording never wipes a learner's examples or attempts.
    void reconcile(long user, String feedback, List<String> previous) {
        for (String key : previous) {
            List<String> sources = db.queryForList("""
                    SELECT feedback_id FROM coach_evidence WHERE user_id=? AND observation_id=? AND evidence_role='example'
                    """, String.class, user, key);
            if (sources.contains(feedback)) continue;
            if (sources.isEmpty()) {
                db.update("DELETE FROM recall_attempts WHERE user_id=? AND item_key=?", user, key);
                db.update("DELETE FROM recall_preferences WHERE user_id=? AND item_key=?", user, key);
                db.update("DELETE FROM recall_examples WHERE user_id=? AND observation_id=?", user, key);
                continue;
            }
            db.queryForList("SELECT id FROM recall_examples WHERE user_id=? AND observation_id=? AND feedback_id=?",
                    String.class,user,key,feedback).forEach(id -> remove(user, id));
            purge(user, key, r -> feedback.equals(r.sourceId()));
        }
    }

    void remove(long user, String id) {
        String key = db.queryForList("SELECT observation_id FROM recall_examples WHERE user_id=? AND id=?", String.class,
                user, id).stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "反例已不存在"));
        // Answers can contain the exact input, expected output and the learner's explanation. Purge just that example.
        purge(user, key, result -> id.equals(result.exampleId()));
        db.update("DELETE FROM recall_examples WHERE user_id=? AND observation_id=? AND id=?", user, key, id);
    }

    private void purge(long user, String key, java.util.function.Predicate<RecallCoach.Result> matches) {
        var days = db.queryForList("SELECT payload FROM recall_attempts WHERE user_id=? AND item_key=?", String.class, user, key)
                .stream().map(row -> store.decode(row, RecallCoach.Result.class)).filter(matches).toList();
        for (var result : days) {
            db.update("DELETE FROM recall_attempts WHERE user_id=? AND item_key=? AND attempt_day=?", user, key, result.day());
        }
    }

    // Same token boundaries as the browser comparison, including non-breaking spaces
    // or the leading byte order mark of pasted text. Keep the actual answer text intact.
    private static final java.util.regex.Pattern WHITESPACE =
            java.util.regex.Pattern.compile("(?U)[\\s\\uFEFF]+");

    static String field(String value, int limit, String name) {
        if (value == null || value.isEmpty() || value.length() > limit || WHITESPACE.matcher(value).matches() || value.chars().anyMatch(c ->
                Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t'))
            throw bad(name + "不能为空，请控制在 " + limit + " 字以内");
        return value.strip();
    }

    static boolean matches(String actual, String expected) {
        return WHITESPACE.matcher(actual).replaceAll(" ").strip()
                .equals(WHITESPACE.matcher(expected).replaceAll(" ").strip());
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
