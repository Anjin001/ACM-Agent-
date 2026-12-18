package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static cn.xunlian.Models.*;

@RestController
@RequestMapping("/api/ide")
public class IdeController {
    private final CoachStore store;
    private final CoachMemory memory;
    private final PetStore pets;
    private final PracticeProblemContext problemContext;
    private final ObjectMapper json;
    private final String cfApiBase;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    public IdeController(PetStore pets, CoachStore store, CoachMemory memory, PracticeProblemContext problemContext,
                         ObjectMapper json, @Value("${cf.api-base:https://codeforces.com/api/}") String cfApiBase) {
        this.store = store;
        this.memory = memory;
        this.pets = pets;
        this.problemContext = problemContext;
        this.json = json;
        this.cfApiBase = cfApiBase.endsWith("/") ? cfApiBase : cfApiBase + "/";
    }

    public record IdeTask(String taskId, String problemId, String platform, String code, String title, String url,
                          Integer rating, String difficulty, List<String> tags, int day, int minutes,
                          String status, String reason) {}

    public record SubmitRecordRequest(String taskId, String problemId, String mode, String localVerdict,
                                      int passedSamples, int totalSamples, int findingsCount, String reviewSummary,
                                      String ojPlatform, String ojVerdict, String ojSubmissionUrl,
                                      Integer minutes, boolean markCompleted, String note) {}

    @GetMapping("/runtime")
    public Map<String, Object> runtime() {
        return Map.of("desktopProtocol", "client-evidence-v1", "stressWorkbench", true, "petInventory", true);
    }

    @GetMapping("/tasks")
    public Map<String, Object> tasks(HttpServletRequest request) {
        long userId = ensureUserId(request);
        Account account = store.account(userId);
        Snapshot snapshot = store.snapshot(userId);
        Workspace workspace = snapshot.workspace();

        List<IdeTask> planTasks = new ArrayList<>();
        if (workspace.plan != null && workspace.plan.tasks != null) {
            for (Task task : workspace.plan.tasks) {
                Problem p = store.problem(task.problemId);
                if (p == null) continue;
                planTasks.add(new IdeTask(
                        task.id, p.id, p.platform, p.code, p.title, p.url,
                        p.rating, p.difficulty, p.tags == null ? List.of() : p.tags,
                        task.day, task.minutes, task.status, task.reason
                ));
            }
        }

        List<UpsolvingItem> upsolving = store.upsolving(userId, workspace.profile.handle, workspace);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("username", account.username());
        result.put("demo", account.demo());
        result.put("handle", workspace.profile.handle == null ? "" : workspace.profile.handle);
        result.put("revision", snapshot.revision());
        result.put("weekStart", workspace.plan == null ? "" : workspace.plan.weekStart);
        result.put("planTasks", planTasks);
        result.put("upsolving", upsolving);
        return result;
    }

    @GetMapping("/problems/{key}/statement")
    public Map<String, Object> statement(@PathVariable String key, HttpServletRequest request) {
        ensureUserId(request);
        Problem problem = resolveProblem(key);
        if (problem == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "题库中未找到题目: " + key);
        }
        PracticeProblemContext.IdeStatement st = problemContext.lookupForIde(problem);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("problem", problem);
        result.put("statement", st);
        return result;
    }

    @PostMapping("/submit-record")
    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> recordSubmission(@RequestBody SubmitRecordRequest body, HttpServletRequest request) {
        long userId = ensureUserId(request);
        Problem problem = resolveProblem(body.problemId());
        if (problem == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应题目");
        }
        Snapshot snapshot = store.snapshot(userId);
        Workspace workspace = snapshot.workspace();

        String label = problem.platform + " " + problem.code;
        String detail = buildEventDetail(label, body);
        memory.event(userId, "ide_submit", detail);

        Task matchedTask = null;
        if (workspace.plan != null && workspace.plan.tasks != null) {
            if (body.taskId() != null && !body.taskId().isBlank()) {
                matchedTask = workspace.plan.tasks.stream()
                        .filter(t -> body.taskId().equals(t.id) && problem.id.equals(t.problemId))
                        .findFirst()
                        .orElse(null);
            }
            if (matchedTask == null && (body.taskId() == null || body.taskId().isBlank())) {
                matchedTask = workspace.plan.tasks.stream()
                        .filter(t -> problem.id.equals(t.problemId))
                        .findFirst()
                        .orElse(null);
            }
        }

        boolean taskUpdated = false;
        String targetTaskId = matchedTask == null ? "" : matchedTask.id;
        boolean preserved = matchedTask != null && (workspace.practices.containsKey(matchedTask.practiceKey())
                || workspace.practices.values().stream().anyMatch(p -> p.finishedAt == null && problem.id.equals(p.problemId))
                || workspace.feedback.stream().anyMatch(f -> targetTaskId.equals(f.taskId)));
        boolean ojAccepted = Set.of("OK", "AC", "ACCEPTED").contains(Objects.toString(body.ojVerdict(), "").strip().toUpperCase(Locale.ROOT));
        boolean workspaceDirty = false;
        if (body.markCompleted() && ojAccepted && matchedTask != null && !preserved && !store.account(userId).demo()) {
            matchedTask.status = "unverified";
            Feedback fb = new Feedback();
            fb.id = UUID.randomUUID().toString();
            fb.taskId = targetTaskId;
            fb.reviewClaimId = matchedTask.reviewClaimId;
            fb.problemId = problem.id;
            fb.outcome = "unverified";
            fb.minutes = Math.max(1, Math.min(300, body.minutes() == null ? Math.max(5, matchedTask.minutes / 2) : body.minutes()));
            fb.note = (body.note() != null && !body.note().isBlank())
                    ? body.note().trim()
                    : buildAutoNote(body);
            fb.editorialNotes = "";
            fb.mistakeNote = body.findingsCount() > 0 && body.reviewSummary() != null ? body.reviewSummary() : "";
            fb.confirmedCause = "";
            fb.createdAt = Instant.now().toString();
            workspace.feedback.add(fb);
            workspace.proposal = null;
            workspaceDirty = true;
            fb.causes = memory.observeFeedback(userId, fb, problem);
            memory.event(userId, "feedback", "桌宠记录原站通过：" + problem.code + "（独立性未确认）");
            taskUpdated = true;
        }

        int fishEarned = ojAccepted ? pets.solve(userId, problem, "原站通过") : 0;
        if (workspaceDirty) {
            store.save(userId, snapshot.revision(), workspace);
        }

        Snapshot latest = store.snapshot(userId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("problemId", problem.id);
        out.put("taskId", matchedTask == null ? "" : matchedTask.id);
        out.put("taskUpdated", taskUpdated);
        out.put("taskStatus", matchedTask == null ? "" : matchedTask.status);
        out.put("revision", latest.revision());
        out.put("petReward", fishEarned);
        out.put("pet", pets.view(userId));
        out.put("message", preserved ? detail + "。保留已有陪练或复盘，不覆盖完成状态。" : detail);
        return out;
    }

    @GetMapping("/cf/recent")
    public Map<String, Object> recentCfSubmission(
            @RequestParam String handle,
            @RequestParam int contestId,
            @RequestParam String index,
            @RequestParam(defaultValue = "0") long afterEpoch,
            @RequestParam(defaultValue = "0") long submissionId,
            HttpServletRequest request) {
        ensureUserId(request);
        String cleanHandle = Objects.toString(handle, "").trim();
        String cleanIndex = Objects.toString(index, "").trim().toUpperCase(Locale.ROOT);
        if (cleanHandle.isEmpty() || contestId <= 0 || cleanIndex.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "参数不完整");
        }
        try {
            String url = cfApiBase + "user.status?handle=" + URLEncoder.encode(cleanHandle, StandardCharsets.UTF_8) + "&from=1&count=15";
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", "Xunlian/0.3 (ACM desktop companion)")
                    .GET()
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                return Map.of("found", false, "error", "CF API HTTP " + resp.statusCode());
            }
            JsonNode root = json.readTree(resp.body());
            if (!"OK".equals(root.path("status").asText())) {
                return Map.of("found", false, "error", root.path("comment").asText("CF API error"));
            }
            for (JsonNode row : root.path("result")) {
                long createdAt = row.path("creationTimeSeconds").asLong(0);
                // An earlier AC on the same problem must not settle this submission.
                if (createdAt < afterEpoch) continue;
                long subId = row.path("id").asLong(0);
                if (subId <= 0 || (submissionId > 0 && subId != submissionId)) continue;
                JsonNode members = row.path("author").path("members");
                if (members.isArray()) {
                    boolean ours = false;
                    for (JsonNode member : members) {
                        if (cleanHandle.equalsIgnoreCase(member.path("handle").asText())) {
                            ours = true;
                            break;
                        }
                    }
                    if (!ours) continue;
                }
                JsonNode prob = row.path("problem");
                if (prob.path("contestId").asInt(-1) == contestId
                        && cleanIndex.equalsIgnoreCase(prob.path("index").asText(""))) {
                    String verdict = row.path("verdict").asText("TESTING");
                    int passedTests = row.path("passedTestCount").asInt(0);
                    int timeMs = row.path("timeConsumedMillis").asInt(0);
                    long memoryBytes = row.path("memoryConsumedBytes").asLong(0);
                    String submissionUrl = (contestId >= 100000
                            ? "https://codeforces.com/gym/" : "https://codeforces.com/contest/")
                            + contestId + "/submission/" + subId;
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("found", true);
                    out.put("id", subId);
                    out.put("verdict", verdict);
                    out.put("testing", "TESTING".equalsIgnoreCase(verdict) || verdict.isBlank());
                    out.put("accepted", "OK".equalsIgnoreCase(verdict));
                    out.put("passedTestCount", passedTests);
                    out.put("timeMs", timeMs);
                    out.put("memoryKb", memoryBytes / 1024);
                    out.put("createdAt", createdAt);
                    out.put("submissionUrl", submissionUrl);
                    return out;
                }
            }
            return Map.of("found", false);
        } catch (Exception ex) {
            return Map.of("found", false, "error", ex.getMessage() == null ? "查询失败" : ex.getMessage());
        }
    }

    private Problem resolveProblem(String rawKey) {
        String key = Objects.toString(rawKey, "").trim();
        if (key.isEmpty()) return null;
        Problem direct = store.problem(key);
        if (direct != null) return direct;
        String upper = key.toUpperCase(Locale.ROOT);
        for (Problem p : store.problems()) {
            if (p.id != null && p.id.equalsIgnoreCase(upper)) return p;
            if (p.code != null && p.code.equalsIgnoreCase(upper)) return p;
            if (p.platform != null && p.code != null && (p.platform + p.code).equalsIgnoreCase(upper)) return p;
        }
        return null;
    }

    private long ensureUserId(HttpServletRequest request) {
        HttpSession session = request.getSession();
        Object value = session.getAttribute("userId");
        if (value instanceof Long id) return id;
        Account demo = store.accountByName("demo");
        if (demo == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录循练账号");
        }
        session.setAttribute("userId", demo.id());
        return demo.id();
    }

    private static String buildEventDetail(String label, SubmitRecordRequest body) {
        StringBuilder sb = new StringBuilder("桌宠提交 ").append(label).append("：");
        if (body.totalSamples() > 0) {
            sb.append("本地样例 ").append(body.passedSamples()).append("/").append(body.totalSamples())
                    .append(" ").append(Objects.toString(body.localVerdict(), "DONE"));
        } else {
            sb.append("本地代码检查完成");
        }
        if (body.ojVerdict() != null && !body.ojVerdict().isBlank()) {
            sb.append(" · ").append(Objects.toString(body.ojPlatform(), "OJ")).append(" 判题 ")
                    .append(body.ojVerdict());
        }
        return sb.toString();
    }

    private static String buildAutoNote(SubmitRecordRequest body) {
        if (body.ojVerdict() != null && !body.ojVerdict().isBlank()) {
            return "通过 IDE + 毛怪桌宠完成本地样例预检并提交至 "
                    + Objects.toString(body.ojPlatform(), "OJ")
                    + "，判题结果：" + body.ojVerdict() + "。";
        }
        return "通过 IDE + 毛怪桌宠完成本地样例预检（"
                + body.passedSamples() + "/" + body.totalSamples()
                + "）与静态代码检查，记为完成。";
    }
}
