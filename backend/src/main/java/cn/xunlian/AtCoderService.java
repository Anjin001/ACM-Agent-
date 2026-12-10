package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static cn.xunlian.SessionSupport.bad;

@Service
public class AtCoderService {
    private static final int PAGE_SIZE = 500;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final CoachStore store;
    private final CoachMemory memory;
    private final ObjectMapper json;
    private final Clock clock;
    private final URI apiBase;
    private final String problemsUrl;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Object requestLock = new Object();
    private long lastRequestNanos = System.nanoTime() - TimeUnit.SECONDS.toNanos(2);
    private Map<String, Metadata> metadata = Map.of();
    private Instant metadataExpiresAt = Instant.MIN;

    public AtCoderService(JdbcTemplate db, TransactionTemplate tx, CoachStore store, CoachMemory memory, ObjectMapper json,
                          Clock clock, @Value("${atcoder.api-base:https://kenkoooo.com/atcoder/atcoder-api/v3/}") String apiBase,
                          @Value("${atcoder.problems-url:https://kenkoooo.com/atcoder/resources/problems.json}") String problemsUrl) {
        this.db = db;
        this.tx = tx;
        this.store = store;
        this.memory = memory;
        this.json = json;
        this.clock = clock;
        this.apiBase = URI.create(apiBase.endsWith("/") ? apiBase : apiBase + "/");
        this.problemsUrl = problemsUrl;
    }

    private record SavedAccount(String handle, String syncedAt, int submissionCount, int solvedCount) {}
    private record Metadata(String title, Integer difficulty) {}
    public record Handle(String handle) {}
    public record Entry(long submissionId, String problemId, String contestId, String title, String verdict,
                        long submittedAt, Integer difficulty, String url) {}
    public record Overview(String handle, String syncedAt, int submissionCount, int solvedCount, List<Entry> recentSolved) {}

    public Overview overview(long userId) {
        return tx.execute(transaction -> overview(userId, account(userId)));
    }

    private Overview overview(long userId, SavedAccount account) {
        return new Overview(account.handle(), account.syncedAt(), account.submissionCount(), account.solvedCount(), db.query("""
                SELECT s.* FROM atcoder_submissions s
                WHERE s.user_id=? AND s.verdict='AC' AND NOT EXISTS (
                    SELECT 1 FROM atcoder_submissions newer
                    WHERE newer.user_id=s.user_id AND newer.problem_id=s.problem_id AND newer.verdict='AC'
                      AND (newer.submitted_at>s.submitted_at OR
                          (newer.submitted_at=s.submitted_at AND newer.submission_id>s.submission_id))
                )
                ORDER BY s.submitted_at DESC,s.submission_id DESC LIMIT 20
                """, (row, index) -> {
            int value = row.getInt("difficulty");
            Integer difficulty = row.wasNull() ? null : value;
            return new Entry(row.getLong("submission_id"), row.getString("problem_id"), row.getString("contest_id"),
                    row.getString("title"), row.getString("verdict"), row.getLong("submitted_at"), difficulty, row.getString("url"));
        }, userId));
    }

    public Overview setHandle(long userId, Handle request) {
        String handle = request.handle();
        if (handle == null || !handle.matches("[A-Za-z0-9_]{0,24}")) bad("AtCoder 用户名需为 0～24 位字母、数字或下划线");
        return tx.execute(transaction -> {
            store.lockWorkspace(userId);
            SavedAccount existing = account(userId);
            if (existing.handle().equals(handle)) return overview(userId, existing);
            db.update("DELETE FROM atcoder_submissions WHERE user_id=?", userId);
            db.update("DELETE FROM atcoder_accounts WHERE user_id=?", userId);
            if (!handle.isEmpty()) db.update("INSERT INTO atcoder_accounts(user_id,handle) VALUES(?,?)", userId, handle);
            return overview(userId, account(userId));
        });
    }

    public Overview sync(long userId) {
        SavedAccount before = account(userId);
        if (before.handle().isEmpty()) bad("请先设置 AtCoder 用户名");
        Long latest = db.queryForObject("SELECT MAX(submitted_at) FROM atcoder_submissions WHERE user_id=?", Long.class, userId);
        List<Entry> submissions = fetchSubmissions(before.handle(), latest == null ? 0 : Math.max(0, latest - 1));
        return tx.execute(transaction -> {
            store.lockWorkspace(userId);
            if (!before.equals(account(userId))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "AtCoder 账号或同步状态已更新，请重试");
            }
            Set<Long> known = new HashSet<>(db.queryForList("SELECT submission_id FROM atcoder_submissions WHERE user_id=?", Long.class, userId));
            List<Object[]> updates = new ArrayList<>();
            List<Object[]> inserts = new ArrayList<>();
            for (Entry item : submissions) {
                Object[] values = {item.problemId(), item.contestId(), item.title(), item.verdict(), item.submittedAt(),
                        item.difficulty(), item.url(), userId, item.submissionId()};
                (known.contains(item.submissionId()) ? updates : inserts).add(values);
            }
            db.batchUpdate("""
                    UPDATE atcoder_submissions SET problem_id=?,contest_id=?,title=?,verdict=?,submitted_at=?,difficulty=?,url=?
                    WHERE user_id=? AND submission_id=?
                    """, updates);
            db.batchUpdate("""
                    INSERT INTO atcoder_submissions(problem_id,contest_id,title,verdict,submitted_at,difficulty,url,user_id,submission_id)
                    VALUES(?,?,?,?,?,?,?,?,?)
                    """, inserts);
            Integer count = db.queryForObject("SELECT COUNT(*) FROM atcoder_submissions WHERE user_id=?", Integer.class, userId);
            Integer solved = db.queryForObject("SELECT COUNT(DISTINCT problem_id) FROM atcoder_submissions WHERE user_id=? AND verdict='AC'",
                    Integer.class, userId);
            db.update("UPDATE atcoder_accounts SET synced_at=?,submission_count=?,solved_count=? WHERE user_id=?",
                    clock.instant().toString(), count, solved, userId);
            memory.event(userId, "atcoder_sync", "同步 AtCoder " + before.handle() + "，共 " + count + " 条提交、" + solved + " 道通过题");
            return overview(userId, account(userId));
        });
    }

    Set<String> newSolves(long userId, long from, long through) {
        return new HashSet<>(db.queryForList("""
                SELECT problem_id FROM atcoder_submissions WHERE user_id=? AND verdict='AC' AND submitted_at<=?
                GROUP BY problem_id HAVING MIN(submitted_at)>=?
                """, String.class, userId, through, from));
    }

    int solvedTotal(long userId) { return account(userId).solvedCount(); }

    private SavedAccount account(long userId) {
        return db.query("SELECT * FROM atcoder_accounts WHERE user_id=?", (row, index) -> new SavedAccount(
                row.getString("handle"), row.getString("synced_at"), row.getInt("submission_count"), row.getInt("solved_count")), userId)
                .stream().findFirst().orElse(new SavedAccount("", null, 0, 0));
    }

    private List<Entry> fetchSubmissions(String handle, long fromSecond) {
        Map<Long, JsonNode> submissions = new LinkedHashMap<>();
        try {
            while (true) {
                JsonNode page = request(apiBase.resolve("user/submissions?user=" + handle + "&from_second=" + fromSecond), 12);
                if (!page.isArray() || page.size() > PAGE_SIZE) throw new IOException("Invalid AtCoder submission page");
                long last = fromSecond;
                for (JsonNode row : page) {
                    long id = row.path("id").asLong(-1);
                    long time = row.path("epoch_second").asLong(-1);
                    String problem = row.path("problem_id").asText();
                    String contest = row.path("contest_id").asText();
                    String verdict = row.path("result").asText();
                    if (id < 1 || time < 0 || !problem.matches("[A-Za-z0-9_-]{1,64}")
                            || !contest.matches("[A-Za-z0-9_-]{1,64}") || verdict.isBlank() || verdict.length() > 32) {
                        throw new IOException("Invalid AtCoder submission");
                    }
                    submissions.put(id, row);
                    last = Math.max(last, time);
                }
                if (page.size() < PAGE_SIZE) break;
                if (last <= fromSecond) throw new IOException("AtCoder pagination did not advance");
                // The API cursor is inclusive. Revisit the last second to cover ties across pages.
                fromSecond = last;
            }
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "读取 AtCoder 提交失败，请稍后重试", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AtCoder 同步已中断", ex);
        }
        if (submissions.isEmpty()) return List.of();
        Map<String, Metadata> metadata = problemMetadata();
        return submissions.values().stream().map(row -> {
            String problem = row.path("problem_id").asText();
            String contest = row.path("contest_id").asText();
            Metadata info = metadata.getOrDefault(problem, new Metadata(problem, null));
            return new Entry(row.path("id").asLong(), problem, contest, info.title(), row.path("result").asText(),
                    row.path("epoch_second").asLong(), info.difficulty(), "https://atcoder.jp/contests/" + contest + "/tasks/" + problem);
        }).toList();
    }

    private synchronized Map<String, Metadata> problemMetadata() {
        if (problemsUrl.isBlank() || clock.instant().isBefore(metadataExpiresAt)) return metadata;
        try {
            JsonNode data = request(URI.create(problemsUrl), 5);
            Map<String, Metadata> loaded = new HashMap<>();
            if (data.isArray()) {
                for (JsonNode problem : data) addMetadata(loaded, problem.path("id").asText(), problem);
            } else if (data.isObject()) {
                data.properties().forEach(entry -> addMetadata(loaded, entry.getKey(), entry.getValue()));
            } else {
                throw new IOException("Invalid AtCoder metadata");
            }
            metadata = Map.copyOf(loaded);
            metadataExpiresAt = clock.instant().plus(Duration.ofHours(12));
        } catch (IOException | IllegalArgumentException ignored) {
            metadataExpiresAt = clock.instant().plus(Duration.ofMinutes(5));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        return metadata;
    }

    private static void addMetadata(Map<String, Metadata> loaded, String id, JsonNode problem) {
        if (id.isBlank()) return;
        String title = problem.path("title").asText(problem.path("name").asText(id));
        JsonNode difficulty = problem.path("difficulty");
        loaded.put(id, new Metadata(title.substring(0, Math.min(title.length(), 200)),
                difficulty.isIntegralNumber() && difficulty.canConvertToInt() ? difficulty.asInt() : null));
    }

    private JsonNode request(URI uri, int seconds) throws IOException, InterruptedException {
        synchronized (requestLock) {
            long remaining = TimeUnit.MILLISECONDS.toNanos(1100) - (System.nanoTime() - lastRequestNanos);
            if (remaining > 0) TimeUnit.NANOSECONDS.sleep(remaining);
            lastRequestNanos = System.nanoTime();
        }
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(seconds))
                .header("Accept", "application/json").build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("AtCoder returned " + response.statusCode());
        return json.readTree(response.body());
    }
}
