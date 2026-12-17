package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static cn.xunlian.Models.*;

@Service
public class CodeforcesClient {
    public static class Job {
        public volatile String status = "idle";
        public volatile String message = "尚未同步";
        public volatile String handle = "";
        public volatile String mode = "full";
        public volatile int pages;
        public volatile int readCount;
        private volatile boolean cancelled;
        private volatile Future<?> future;
    }
    private final ObjectMapper json;
    private final CoachStore store;
    private final TopicService topics;
    private final String baseUrl;
    private final long interval;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final ConcurrentHashMap<Long, Job> jobs = new ConcurrentHashMap<>();
    private long lastRequest;

    public CodeforcesClient(ObjectMapper json, CoachStore store, TopicService topics,
            @Value("${cf.api-base:https://codeforces.com/api/}") String baseUrl,
            @Value("${cf.interval-ms:2100}") long interval) {
        this.json = json; this.store = store; this.topics = topics;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        this.interval = interval;
    }
    @jakarta.annotation.PreDestroy
    public void shutdown() { executor.shutdownNow(); }
    public Job status(long userId) { return jobs.getOrDefault(userId, new Job()); }

    public synchronized Job start(long userId, String handle, String requestedMode) {
        Job existing = jobs.get(userId);
        if (existing != null && existing.status.equals("running") && existing.handle.equalsIgnoreCase(handle)) return existing;
        cancel(userId);
        SyncInfo previous = store.snapshot(userId).workspace().sync;
        Job job = new Job();
        job.handle = handle;
        job.mode = requestedMode.equals("full") || !previous.fullHistory || !previous.handle.equalsIgnoreCase(handle) ? "full" : "incremental";
        job.status = "running";
        job.message = "正在读取 CF 公开信息";
        jobs.put(userId, job);
        job.future = executor.submit(() -> sync(userId, handle, job, previous));
        return job;
    }

    public Job cancel(long userId) {
        Job job = jobs.get(userId);
        if (job == null) return new Job();
        synchronized (job) {
            if (job.status.equals("running")) {
                job.cancelled = true;
                job.status = "cancelled";
                job.message = "已取消本次同步，上次成功结果仍可使用";
                if (job.future != null) job.future.cancel(true);
            }
        }
        return job;
    }

    private void sync(long userId, String handle, Job job, SyncInfo previous) {
        try {
            JsonNode user = request("user.info?handles=" + URLEncoder.encode(handle, StandardCharsets.UTF_8)).path(0);
            if (!user.isObject() || user.path("handle").asText().isBlank())
                throw new IllegalStateException("CF 没有返回有效的账号资料，请稍后重试。");
            Map<Long, Submission> submissions = new LinkedHashMap<>();
            Map<String, Problem> metadata = new LinkedHashMap<>();
            long latest = job.mode.equals("incremental") ? store.latestSubmission(userId, handle) : 0;
            long newest = latest;
            long fetchStartedAt = Instant.now().getEpochSecond();
            long coverageStart = Long.MAX_VALUE;
            for (int page = 0; ; page++) {
                checkCancelled(job);
                job.message = (job.mode.equals("full") ? "正在读取完整历史" : "正在更新最近记录") + "，第 " + (page + 1) + " 页";
                JsonNode rows = request("user.status?handle=" + URLEncoder.encode(handle, StandardCharsets.UTF_8) + "&from=" + (page * 1000L + 1) + "&count=1000");
                if (!rows.isArray()) throw new IllegalStateException("CF 提交记录格式异常，请稍后重试");
                checkCancelled(job);
                long oldest = Long.MAX_VALUE;
                for (JsonNode row : rows) {
                    long id = row.path("id").asLong();
                    oldest = Math.min(oldest, id);
                    newest = Math.max(newest, id);
                    long createdAt = row.path("creationTimeSeconds").asLong();
                    if (createdAt > 0) coverageStart = Math.min(coverageStart, createdAt);
                    JsonNode raw = row.path("problem");
                    if (!raw.has("contestId")) continue;
                    Problem problem = toProblem(raw);
                    metadata.put(problem.id, problem);
                    submissions.put(id, new Submission(id, problem.id, row.path("verdict").asText("PENDING"), createdAt));
                }
                job.pages = page + 1;
                job.readCount += rows.size();
                if (rows.size() < 1000 || latest > 0 && oldest <= latest) break;
            }
            SyncInfo info = new SyncInfo();
            info.handle = handle;
            info.syncedAt = Instant.now().toString();
            info.fullHistory = job.mode.equals("full") || previous.fullHistory;
            info.lastFullSyncAt = job.mode.equals("full") ? info.syncedAt : previous.lastFullSyncAt;
            info.lastSubmissionId = newest;
            info.truncated = false;
            info.fetchStartedAt = fetchStartedAt;
            info.coverageStartsAt = coverageStart == Long.MAX_VALUE ? null : coverageStart;
            info.rating = user.has("rating") ? user.path("rating").asInt() : null;
            synchronized (job) {
                checkCancelled(job);
                store.saveProblems(new ArrayList<>(metadata.values()));
                store.saveSync(userId, handle, new ArrayList<>(submissions.values()), info);
                job.message = "同步完成，共保存 " + info.submissionCount + " 条提交、" + info.solvedCount + " 道已通过题目";
                if (info.newAcceptedCount > 0) job.message += "，新通过 " + info.newAcceptedCount + " 题";
                if (info.fishEarned > 0) job.message += "，小鱼干 +" + info.fishEarned;
                job.status = "success";
            }
        } catch (Exception ex) {
            synchronized (job) {
                if (!job.cancelled) {
                    job.message = failure(ex) + "已保存的记录仍可使用。";
                    job.status = "error";
                }
            }
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }

    private void checkCancelled(Job job) throws InterruptedException {
        if (job.cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedException("cancelled");
    }

    private Problem toProblem(JsonNode raw) {
        int contest = raw.path("contestId").asInt();
        String index = raw.path("index").asText();
        String id = "CF-" + contest + "-" + index;
        Problem known = store.problem(id);
        Problem problem = known == null ? new Problem() : store.copy(known, Problem.class);
        problem.id = id;
        problem.platform = "CF";
        problem.code = contest + index;
        problem.title = raw.path("name").asText(problem.code);
        problem.url = contest >= 100000 ? "https://codeforces.com/gym/" + contest + "/problem/" + index
                : "https://codeforces.com/problemset/problem/" + contest + "/" + index;
        List<String> sourceTags = new ArrayList<>();
        raw.path("tags").forEach(tag -> sourceTags.add(tag.asText()));
        if (!sourceTags.isEmpty()) {
            problem.sourceTags = sourceTags;
            problem.tags = topics.fromSourceTags(sourceTags);
        }
        if (raw.has("rating")) problem.rating = raw.path("rating").asInt();
        problem.difficulty = problem.rating == null ? "暂无评分" : problem.rating.toString();
        problem.minLevel = 800;
        problem.maxLevel = 4000;
        if (known == null) {
            problem.minutes = problem.rating == null ? 45 : Math.min(90, 30 + Math.max(0, problem.rating - 1000) / 20);
            problem.provenance = "CF 官方公开提交记录";
        }
        return problem;
    }

    String failure(Exception ex) {
        if (ex instanceof IllegalStateException && ex.getMessage()!=null && ex.getMessage().startsWith("CF ")) return ex.getMessage();
        if (ex instanceof HttpTimeoutException) return "CF 接口响应超时，请检查网络后重试。";
        if (ex instanceof javax.net.ssl.SSLException) return "CF 安全连接失败，请检查系统时间、证书或网络代理。";
        if (ex instanceof com.fasterxml.jackson.core.JsonProcessingException) return "CF 未返回有效 JSON，请检查网络是否需要登录或验证。";
        if (ex instanceof java.io.IOException) {
            if (!"https://codeforces.com/api/".equalsIgnoreCase(baseUrl))
                return "CF 自定义接口连接失败，请检查服务端 cf.api-base 设置或切回官方接口。";
            return "CF 官方接口连接失败，请检查本机网络、DNS 或代理后重试。";
        }
        return "CF 同步未完成，请检查服务端数据处理或本地存储。";
    }

    private synchronized JsonNode request(String method) throws Exception {
        long delay = interval - (System.currentTimeMillis() - lastRequest);
        if (delay > 0) Thread.sleep(delay);
        lastRequest = System.currentTimeMillis();
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + method)).timeout(Duration.ofSeconds(25)).header("User-Agent", "XunlianCourseProject/0.3").GET().build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        int status = response.statusCode();
        if (status == 429) throw new IllegalStateException("CF 请求过于频繁（HTTP 429），请稍后再同步。");
        if (status == 403) throw new IllegalStateException("CF 拒绝了访问（HTTP 403），请检查当前网络是否能访问 Codeforces API。");
        if (status != 200 && status != 400) throw new IllegalStateException("CF 请求返回 HTTP " + status + "，请稍后重试。");
        JsonNode data = json.readTree(response.body());
        if (data == null || !data.isObject()) throw new IllegalStateException("CF 返回的数据格式异常，请稍后重试。");
        if (status != 200 || !"OK".equals(data.path("status").asText())) {
            // Never echo an arbitrary response (for instance a proxy error page) into the UI.
            String comment = data.path("comment").asText("").toLowerCase(Locale.ROOT);
            if (comment.contains("limit exceeded") || comment.contains("too many requests"))
                throw new IllegalStateException("CF 请求过于频繁，请稍后再同步。");
            if (comment.contains("not found") || comment.contains("not exist") || comment.contains("invalid handle"))
                throw new IllegalStateException("CF 找不到这个账号，请核对 Handle 的拼写和改名情况。");
            throw new IllegalStateException("CF 暂未提供可用的数据，请稍后重试。");
        }
        return data.path("result");
    }
}
