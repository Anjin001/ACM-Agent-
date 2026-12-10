package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import static cn.xunlian.Models.Account;

@Service
public class CfVerificationService {
    private static final String PROBLEM_ID = "CF-4-A";
    private static final String PROBLEM_URL = "https://codeforces.com/problemset/problem/4/A";
    private static final long VALID_SECONDS = Duration.ofMinutes(15).toSeconds();
    private static final String INSTRUCTION = "在 15 分钟内将 token 填入 Codeforces 个人资料的 First Name / Organization，或向 CF 4A 提交一次触发编译错误(CE)的代码后点击验证";
    private static final String NO_PROOF = "尚未检测到验证标记或指定题目的编译错误提交，请确认后重试";
    private final SecureRandom random = new SecureRandom();
    private final CoachStore store;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final CodeforcesClient cf;
    private final CoachMemory memory;
    private final Clock clock;

    public CfVerificationService(CoachStore store, JdbcTemplate db, TransactionTemplate tx, CodeforcesClient cf,
                                 CoachMemory memory, Clock clock) {
        this.store = store;
        this.db = db;
        this.tx = tx;
        this.cf = cf;
        this.memory = memory;
        this.clock = clock;
    }

    public boolean isVerified(long userId, String handle) {
        if (handle == null || handle.isBlank()) return false;
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT COUNT(*) > 0 FROM cf_verifications WHERE user_id=? AND LOWER(handle)=LOWER(?) AND verified=1
                """, Boolean.class, userId, handle));
    }

    public Map<String, Object> status(Account account) {
        String handle = store.snapshot(account.id()).workspace().profile.handle;
        return status(handle, find(account.id(), handle));
    }

    public Map<String, Object> start(Account account) {
        requirePersonalAccount(account);
        return tx.execute(transaction -> {
            long userId = account.id();
            String handle = store.lockWorkspace(userId).workspace().profile.handle;
            if (handle == null || handle.isBlank()) throw bad("请先在个人设置中填写 CF handle");
            byte[] bytes = new byte[4];
            random.nextBytes(bytes);
            String token = "xunlian-" + HexFormat.of().formatHex(bytes);
            long createdAt = clock.instant().getEpochSecond();
            int existing = db.queryForObject("SELECT COUNT(*) FROM cf_verifications WHERE user_id=?", Integer.class, userId);
            if (existing == 0) {
                db.update("INSERT INTO cf_verifications(user_id,handle,token,problem_id,verified,created_at) VALUES(?,?,?,?,0,?)",
                        userId, handle, token, PROBLEM_ID, createdAt);
            } else {
                db.update("""
                        UPDATE cf_verifications SET handle=?,token=?,problem_id=?,created_at=?,verified=0,verified_at=NULL
                        WHERE user_id=?
                        """, handle, token, PROBLEM_ID, createdAt, userId);
            }
            return Map.of("handle", handle, "verified", false, "token", token, "problemId", PROBLEM_ID,
                    "problemUrl", PROBLEM_URL, "instruction", INSTRUCTION, "expiresAt", expiration(createdAt));
        });
    }

    public Map<String, Object> check(Account account) {
        requirePersonalAccount(account);
        long userId = account.id();
        String handle = store.snapshot(userId).workspace().profile.handle;
        Challenge challenge = requireChallenge(userId, handle);
        if (challenge.verified()) return status(handle, challenge);

        // Keep the network calls outside the write transaction.
        boolean matched = detectProof(challenge);
        return tx.execute(transaction -> {
            String currentHandle = store.lockWorkspace(userId).workspace().profile.handle;
            Challenge current = requireChallenge(userId, currentHandle);
            if (!current.token().equals(challenge.token()) || !current.handle().equalsIgnoreCase(challenge.handle())) {
                throw bad("验证已更新，请使用最新的验证标记");
            }
            if (current.verified()) return status(currentHandle, current);
            if (!matched) return Map.of("handle", currentHandle, "verified", false, "message", NO_PROOF);

            String verifiedAt = clock.instant().toString();
            db.update("UPDATE cf_verifications SET verified=1,verified_at=? WHERE user_id=?", verifiedAt, userId);
            memory.event(userId, "cf_verification", "验证 CF 账号归属：" + currentHandle);
            return status(currentHandle, new Challenge(current.handle(), current.token(), current.problemId(),
                    true, current.createdAt(), verifiedAt));
        });
    }

    private boolean detectProof(Challenge challenge) {
        String encodedHandle = URLEncoder.encode(challenge.handle(), StandardCharsets.UTF_8);
        try {
            JsonNode user = cf.request("user.info?handles=" + encodedHandle).path(0);
            for (String field : new String[]{"firstName", "lastName", "organization"}) {
                if (user.path(field).asText().contains(challenge.token())) return true;
            }
            JsonNode submissions = cf.request("user.status?handle=" + encodedHandle + "&from=1&count=15");
            for (JsonNode submission : submissions) {
                long submittedAt = submission.path("creationTimeSeconds").asLong();
                JsonNode problem = submission.path("problem");
                if (submittedAt >= challenge.createdAt() - 60 && submittedAt <= challenge.createdAt() + VALID_SECONDS
                        && problem.path("contestId").asInt() == 4 && "A".equals(problem.path("index").asText())
                        && "COMPILATION_ERROR".equals(submission.path("verdict").asText())) return true;
            }
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "CF 验证已中断，请稍后重试", ex);
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "暂时无法读取 CF 公开记录，请稍后重试", ex);
        }
    }

    private Challenge find(long userId, String handle) {
        if (handle == null || handle.isBlank()) return null;
        return db.query("SELECT * FROM cf_verifications WHERE user_id=? AND LOWER(handle)=LOWER(?)", (rs, row) ->
                new Challenge(rs.getString("handle"), rs.getString("token"), rs.getString("problem_id"),
                        rs.getBoolean("verified"), rs.getLong("created_at"), rs.getString("verified_at")), userId, handle)
                .stream().findFirst().orElse(null);
    }

    private Challenge requireChallenge(long userId, String handle) {
        Challenge challenge = find(userId, handle);
        if (challenge == null) throw bad("请先开始 CF 账号验证");
        if (!challenge.verified() && clock.instant().getEpochSecond() >= challenge.createdAt() + VALID_SECONDS) {
            throw bad("CF 验证已过期，请重新开始");
        }
        return challenge;
    }

    private Map<String, Object> status(String handle, Challenge challenge) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("handle", handle);
        result.put("verified", challenge != null && challenge.verified());
        result.put("token", challenge == null ? null : challenge.token());
        result.put("problemId", challenge == null ? null : challenge.problemId());
        result.put("problemUrl", challenge == null ? null : PROBLEM_URL);
        result.put("expiresAt", challenge == null ? null : expiration(challenge.createdAt()));
        result.put("verifiedAt", challenge == null ? null : challenge.verifiedAt());
        return result;
    }

    private static String expiration(long createdAt) {
        return Instant.ofEpochSecond(createdAt + VALID_SECONDS).toString();
    }

    private void requirePersonalAccount(Account account) {
        if (account.demo()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请登录个人账号后验证 CF handle");
    }

    private ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private record Challenge(String handle, String token, String problemId, boolean verified, long createdAt,
                             String verifiedAt) {}
}
