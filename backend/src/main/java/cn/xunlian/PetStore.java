package cn.xunlian;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;
import java.util.function.Function;

import static cn.xunlian.Models.*;

/** Account-owned inventory. A feed never invalidates an in-progress plan or practice edit. */
@Repository
@DependsOnDatabaseInitialization
public class PetStore {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private record Receipt(String item, int count, String result) {}

    public PetStore(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    void create(long user, PetState state) {
        db.update("INSERT INTO pet_accounts(user_id,revision,payload) VALUES(?,0,?)", user, encode(state));
    }

    @Transactional
    public void migrate() {
        db.query("""
                SELECT w.user_id,w.payload FROM workspaces w
                LEFT JOIN pet_accounts p ON w.user_id=p.user_id WHERE p.user_id IS NULL
                """, rs -> {
            long user = rs.getLong("user_id");
            try {
                var w = json.readTree(rs.getString("payload"));
                PetState pet = w.hasNonNull("pet") ? json.treeToValue(w.get("pet"), PetState.class) : new PetState();
                PetService.view(pet);
                for (var row : w.path("feedback")) {
                    if (!"stuck".equals(row.path("outcome").asText())) pet.rewardedProblemIds.add(row.path("problemId").asText());
                    pet.bonusKeys.add("review:" + row.path("id").asText());
                }
                pet.rewardedProblemIds.addAll(db.queryForList(
                        "SELECT DISTINCT problem_id FROM cf_submissions WHERE user_id=? AND verdict='OK'", String.class, user));
                create(user, pet);
            } catch (JsonProcessingException e) { throw new IllegalStateException("无法迁移毛怪数据", e); }
        });
    }

    private PetState read(long user) {
        try {
            return json.readValue(db.queryForObject("SELECT payload FROM pet_accounts WHERE user_id=?", String.class, user), PetState.class);
        } catch (JsonProcessingException e) { throw new IllegalStateException("毛怪数据无法读取", e); }
    }

    private String encode(Object item) {
        try { return json.writeValueAsString(item); }
        catch (JsonProcessingException e) { throw new IllegalStateException("毛怪数据无法保存", e); }
    }

    public Map<String, Object> view(long user) { return PetService.view(read(user)); }

    // Acquire the account write lock before checking stock or receipts, including on SQLite.
    private <T> T update(long user, Function<PetState,T> op) {
        int count = db.update("UPDATE pet_accounts SET revision=revision+1 WHERE user_id=?", user);
        if (count != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "未找到当前账号的毛怪");
        PetState pet = read(user);
        T result = op.apply(pet);
        db.update("UPDATE pet_accounts SET payload=? WHERE user_id=?", encode(pet), user);
        return result;
    }

    @Transactional
    public PetService.Rewards review(long user, Problem p, Feedback f, boolean verified) {
        return update(user, pet -> PetService.review(pet, p, f, verified));
    }

    @Transactional
    public int confirmStar(long user, String problemId, String code) {
        return update(user, pet -> PetService.bonus(pet, "retest:" + problemId, "独立复测 · " + code, true));
    }

    @Transactional
    public int solve(long user, Problem p, String label) {
        return update(user, pet -> PetService.rewardForSolve(pet, p, p.id, label));
    }

    @Transactional
    public int activity(long user, String key, String label) {
        return update(user, pet -> PetService.rewardForSolve(pet, null, key, label));
    }

    @Transactional
    public int sync(long user, Set<String> solved, boolean first, Map<String,Problem> catalog) {
        return solved.isEmpty() ? 0 : update(user, pet -> PetService.rewardForCfSync(pet, solved, first, catalog));
    }

    @Transactional
    public Map<String, Object> feed(long user, String item, int count, String requestId) {
        if (!Set.of("fish", "snack", "star").contains(item) || count < 1 || count > 5
                || requestId == null || !requestId.matches("[a-zA-Z0-9_-]{8,80}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择食物并提供一次投喂的请求编号");
        return update(user, pet -> {
            var previous = db.query("SELECT item,quantity,result_json FROM pet_receipts WHERE user_id=? AND request_id=?",
                    (rs, i) -> new Receipt(rs.getString(1), rs.getInt(2), rs.getString(3)), user, requestId);
            if (!previous.isEmpty()) {
                Receipt receipt = previous.get(0);
                if (!item.equals(receipt.item()) || receipt.count() != count)
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "本次请求编号已用于其他投喂");
                try {
                    Map<String,Object> replay = json.readValue(receipt.result(), new TypeReference<>() {});
                    replay.put("pet", PetService.view(pet));
                    replay.put("replayed", true);
                    return replay;
                } catch (JsonProcessingException e) { throw new IllegalStateException(e); }
            }
            Map<String,Object> result = PetService.feed(pet, item, count);
            var saved = new LinkedHashMap<>(result);
            saved.remove("pet");
            db.update("INSERT INTO pet_receipts(user_id,request_id,item,quantity,result_json) VALUES(?,?,?,?,?)",
                    user, requestId, item, count, encode(saved));
            return result;
        });
    }

    @Transactional
    public Map<String,Object> customize(long user, String color) {
        return update(user, pet -> {
            if (!PetService.isBalloonUnlocked(color, pet.level))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该气球尚未解锁");
            return PetService.customize(pet, null, color);
        });
    }
}
