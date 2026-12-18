package cn.xunlian;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import static cn.xunlian.Models.Question;

/** Answer keys stay on the server, never in the workspace returned to the client. */
@Service
final class DiagnosticSheets {
    private static final Pattern GENERATED = Pattern.compile("ai-[0-9a-f]{32}-[0-5]");
    private final JdbcTemplate db;
    private final CoachStore store;
    final LearningQuestions local;

    DiagnosticSheets(JdbcTemplate db, CoachStore store, ObjectMapper json) throws Exception {
        this.db = db;
        this.store = store;
        try (var input = new ClassPathResource("questions.json").getInputStream()) {
            local = new LearningQuestions(json.readValue(input, new TypeReference<>() {}));
        }
    }

    record Sheet(List<Question> questions, int modelCount) {}

    Sheet save(long user, String route, List<Question> verified, int modelCount) {
        String group = "ai-" + UUID.randomUUID().toString().replace("-", "");
        List<Question> items = new ArrayList<>();
        for (Question q : verified) {
            items.add(new Question(group + "-" + items.size(), route, q.topic(), q.prompt(),
                    q.options(), q.answer(), q.explanation(), q.hints()));
        }
        Sheet sheet = new Sheet(List.copyOf(items), modelCount);
        db.update("INSERT INTO diagnostic_sheets (user_id,id,route,created_at,payload) VALUES(?,?,?,?,?)",
                user, group, route, System.currentTimeMillis(), store.encode(sheet));
        return sheet;
    }

    List<Sheet> recent(long user, String route) {
        return db.query("SELECT payload FROM diagnostic_sheets WHERE user_id=? AND route=? ORDER BY created_at DESC LIMIT 5",
                (rs, i) -> store.decode(rs.getString(1), Sheet.class), user, route);
    }

    Map<String,String> latest(long user) {
        Map<String,String> latest = new LinkedHashMap<>();
        for (String route : LearningQuestions.ROUTES) {
            db.query("SELECT id FROM diagnostic_sheets WHERE user_id=? AND route=? ORDER BY created_at DESC LIMIT 1",
                    rs -> { latest.put(route, rs.getString(1) + "-0"); }, user, route);
        }
        return latest;
    }

    private static String group(String id) {
        return id != null && GENERATED.matcher(id).matches() ? id.substring(0, id.length()-2) : "";
    }

    private Optional<Sheet> saved(long user, String key) {
        return db.query("SELECT payload FROM diagnostic_sheets WHERE user_id=? AND id=?",
                (rs, i) -> store.decode(rs.getString(1), Sheet.class), user, key).stream().findFirst();
    }

    Sheet resolve(long user, String id) {
        Question q = local.question(id);
        if (q != null) return new Sheet(local.sheet(q.route(), local.setOf(q)), 0);
        String key = group(id);
        if (key.isEmpty()) return null;
        return saved(user, key).filter(s -> s.questions().stream().anyMatch(item -> item.id().equals(id))).orElse(null);
    }

    // Cache only within a single deck build. A set with several mistakes requires one query.
    Function<String, Question> lookup(long user) {
        Map<String, Optional<Sheet>> cache = new HashMap<>();
        return id -> {
            String key = group(id);
            if (key.isEmpty()) return local.question(id);
            return cache.computeIfAbsent(key, k -> saved(user, k)).stream()
                    .flatMap(sheet -> sheet.questions().stream()).filter(q -> q.id().equals(id)).findFirst().orElse(null);
        };
    }

    List<Question> submitted(long user, String route, Map<String, Integer> answers) {
        if (answers == null || answers.size() != 6) return List.of();
        Sheet sheet = resolve(user, answers.keySet().iterator().next());
        if (sheet == null || sheet.questions().size() != 6 || sheet.questions().stream()
                .anyMatch(q -> !q.route().equals(route) || !answers.containsKey(q.id()))) return List.of();
        return sheet.questions();
    }
}
