package cn.xunlian;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;

/** Private per-account evidence, outside /api/state and shared plan exports. */
@Repository
class CounterexampleStore {
    static final class Study {
        public LinkedHashMap<String, CounterexampleController.Entry> entries = new LinkedHashMap<>();
        // Preserve older databases without exposing or using retired hand-trace data.
        @JsonInclude(JsonInclude.Include.NON_NULL) public JsonNode retest;
        @JsonInclude(JsonInclude.Include.NON_NULL) public JsonNode seen;
        @JsonInclude(JsonInclude.Include.NON_NULL) public JsonNode finished;
    }
    record Read(long revision, Study study) {}

    private final JdbcTemplate db;
    private final ObjectMapper json;
    CounterexampleStore(JdbcTemplate db, ObjectMapper json) { this.db = db; this.json = json; }

    Read read(long user) {
        return db.query("SELECT revision, payload FROM transfer_study WHERE user_id=?",
                (row, i) -> new Read(row.getLong(1), decode(row.getString(2))), user)
                .stream().findFirst().orElseGet(() -> new Read(-1, new Study()));
    }

    void save(long user, Read old) {
        String body;
        try { body = json.writeValueAsString(old.study()); }
        catch (JsonProcessingException e) { throw new IllegalStateException("cannot encode study", e); }
        try {
            if (old.revision() < 0) {
                db.update("INSERT INTO transfer_study(user_id, revision, payload) VALUES(?, 0, ?)", user, body);
                return;
            }
            if (db.update("UPDATE transfer_study SET revision=revision+1, payload=? WHERE user_id=? AND revision=?",
                    body, user, old.revision()) == 1) return;
        } catch (DuplicateKeyException ignored) {
            // Another tab created the first record. Reread before retrying.
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "记录已变化，请刷新后重试");
    }
    private Study decode(String body) {
        try { return json.readValue(body, Study.class); }
        catch (JsonProcessingException e) { throw new IllegalStateException("cannot decode study", e); }
    }
}
