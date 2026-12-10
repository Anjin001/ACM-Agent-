package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static cn.xunlian.Models.*;

@Service
public class AiCoach {
    private final ObjectMapper json;
    private final CoachStore store;
    private final LocalAiSettings settings;
    private final UtilityModeler utility;
    private final PromptTemplates prompts;
    private final String endpoint = System.getenv("AI_BASE_URL");
    private final String apiKey = System.getenv("AI_API_KEY");
    private final String model = System.getenv("AI_MODEL");
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public AiCoach(ObjectMapper json, CoachStore store, LocalAiSettings settings, UtilityModeler utility, PromptTemplates prompts) {
        this.json = json;
        this.store = store;
        this.settings = settings;
        this.utility = utility;
        this.prompts = prompts;
    }

    boolean configured(LocalAiSettings.Status status) {
        return status.hasLocalKey() || environmentConfigured();
    }

    private boolean environmentConfigured() {
        return endpoint != null && !endpoint.isBlank() && apiKey != null && !apiKey.isBlank()
                && model != null && !model.isBlank();
    }

    private LocalAiSettings.Credentials credentials(Account account) {
        LocalAiSettings.Credentials local = settings.read(account);
        if (local != null || !environmentConfigured()) return local;
        return new LocalAiSettings.Credentials(endpoint, model, apiKey);
    }

    /**
     * 用模型细化规则方案。记忆与画像一起进上下文，模型给出的引用会逐条校验，
     * 只有确实出自记忆或画像的条目才会被采用。
     */
    public void refine(Account account, Proposal proposal, Workspace workspace, List<Problem> candidates, String instruction,
                       List<String> memory, ProfileModel profile) {
        proposal.engine = "rules";
        proposal.basis = new ArrayList<>(proposal.plan.basis);
        try {
            LocalAiSettings.Credentials config = credentials(account);
            if (config == null) {
                proposal.modelMessage = "当前使用规则教练。配置模型服务后，可根据复盘文字进一步调整。";
                return;
            }
            if (proposal.plan.tasks.stream().noneMatch(task -> "todo".equals(task.status))) {
                proposal.modelMessage = "当前没有可排入的待做任务，请检查剩余时间和训练专题。";
                return;
            }
            List<Problem> pool = candidates.stream().limit(60).toList();
            Map<String, Problem> byId = new HashMap<>();
            pool.forEach(problem -> byId.put(problem.id, problem));
            Map<String, Object> context = new LinkedHashMap<>();
            context.put("profile", workspace.profile);
            context.put("codeforces", store.codeforcesEvidence(account.id(), workspace));
            context.put("effectiveTrainingLevel", Planner.trainingLevel(workspace));
            context.put("utility", utility.build(workspace, store.problems(), Planner.trainingLevel(workspace)));
            context.put("profileSummary", profile == null ? "" : profile.summary);
            context.put("weaknesses", profile == null ? List.of() : profile.weaknesses);
            context.put("memory", memory);
            context.put("recentMistakePatterns", AbilityDetails.mistakes(workspace.feedback).stream()
                    .filter(mistake -> mistake.count() >= 2)
                    .map(mistake -> Map.of("name", mistake.name(), "count", mistake.count(), "reminder", mistake.reminder()))
                    .toList());
            var latestAssessment = workspace.assessment != null && !workspace.assessment.results.isEmpty()
                    ? workspace.assessment : workspace.assessmentHistory.stream().filter(test -> !test.results.isEmpty()).findFirst().orElse(null);
            if (latestAssessment != null) {
                context.put("recentTimedAssessment", latestAssessment.results);
                context.put("learnerReportedReflection", latestAssessment.reflection);
            }
            context.put("recentFeedback", workspace.feedback.stream().skip(Math.max(0, workspace.feedback.size() - 8)).toList());
            context.put("baselinePlan", proposal.plan);
            context.put("candidates", pool);
            context.put("instruction", instruction);
            JsonNode result = json.readTree(complete(config, prompts.planRefine, context, 40));
            JsonNode tasks = result.path("tasks");
            if (!tasks.isArray() || tasks.size() == 0 || tasks.size() > 6) throw new IllegalArgumentException("模型返回的任务数量无效");
            Plan refined = store.copy(proposal.plan, Plan.class);
            refined.tasks.removeIf(task -> task.status.equals("todo"));
            int[] used = new int[7];
            Set<String> seen = new HashSet<>();
            refined.tasks.forEach(task -> { used[task.day] += task.minutes; seen.add(task.problemId); });
            int firstDay = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai")).getDayOfWeek().getValue() - 1;
            for (JsonNode item : tasks) {
                String id = item.path("problemId").asText();
                int day = item.path("day").asInt(-1);
                int minutes = item.path("minutes").asInt(-1);
                Problem problem = byId.get(id);
                if (problem == null || !seen.add(id) || day < firstDay || day > 6 || minutes < problem.minutes || minutes > 480) throw new IllegalArgumentException("模型任务未通过候选题或时间检查");
                if (used[day] + minutes > refined.dailyMinutes.get(day)) throw new IllegalArgumentException("模型任务超出当天时间预算");
                used[day] += minutes;
                Task task = new Task();
                task.id = UUID.randomUUID().toString();
                task.problemId = id;
                task.day = day;
                task.minutes = minutes;
                String taskReason = item.path("reason").asText("根据训练反馈安排。");
                task.reason = taskReason.substring(0, Math.min(300, taskReason.length()));
                refined.tasks.add(task);
            }
            String reason = result.path("reason").asText("根据近期训练反馈调整后续练习。");
            refined.tasks.sort(Comparator.comparingInt(task -> task.day));
            refined.engine = "model";
            refined.explanation = reason.substring(0, Math.min(1500, reason.length()));
            LinkedHashSet<String> basis = new LinkedHashSet<>(refined.basis);
            basis.addAll(citations(result, memory, profile));
            refined.basis = new ArrayList<>(basis);
            proposal.plan = refined;
            proposal.reason = refined.explanation;
            proposal.engine = "model";
            proposal.basis = new ArrayList<>(refined.basis);
            proposal.modelMessage = "模型已生成方案，题目、时间预算与引用依据已通过检查。";
        } catch (Exception ex) {
            proposal.modelMessage = failureMessage(ex) + " 本次使用规则方案。";
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }

    /** 只接受能对应到记忆或画像原文的引用，避免模型编造依据。 */
    private List<String> citations(JsonNode result, List<String> memory, ProfileModel profile) {
        List<String> allowed = new ArrayList<>(memory);
        if (profile != null) {
            allowed.add(profile.summary);
            allowed.addAll(profile.weaknesses);
        }
        List<String> picked = new ArrayList<>();
        for (JsonNode node : result.path("basis")) {
            String text = node.asText("").trim();
            if (text.isEmpty() || picked.contains(text)) continue;
            boolean grounded = allowed.stream().anyMatch(item -> item != null && !item.isBlank() && item.contains(text));
            if (grounded) picked.add(text.length() > 160 ? text.substring(0, 160) : text);
            if (picked.size() == 3) break;
        }
        return picked.isEmpty() ? new ArrayList<>(memory.stream().limit(2).toList()) : picked;
    }

    Map<String, Object> testConnection(Account account) {
        try {
            LocalAiSettings.Credentials config = credentials(account);
            if (config == null) return Map.of("ok", false, "message", "请先保存模型服务地址、模型名称和 API Key。");
            JsonNode reply = json.readTree(complete(config, prompts.connectionTest, Map.of(), 20));
            boolean ok = reply != null && reply.path("ok").asBoolean();
            return Map.of("ok", ok, "message", ok ? "连接成功，模型已返回可用结果。" : "服务已响应，但未返回可用的 JSON 结果。");
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            return Map.of("ok", false, "message", failureMessage(ex));
        }
    }

    private String failureMessage(Exception ex) {
        if (ex instanceof ProviderStatus provider) {
            return switch (provider.status) {
                case 401, 403 -> "模型服务拒绝认证，请核对 API Key 和模型权限。";
                case 404 -> "模型服务返回 404，请核对服务地址和模型名称。";
                case 429 -> "模型服务限流或额度不足，请稍后重试。";
                default -> "模型服务返回 HTTP " + provider.status + "，请检查服务配置。";
            };
        }
        if (ex instanceof java.io.IOException && !(ex instanceof com.fasterxml.jackson.core.JsonProcessingException)) {
            return "模型服务连接失败或超时，请检查地址和网络。";
        }
        return "模型回复或配置未通过校验，请检查模型是否支持 JSON 输出。";
    }

    private static final class ProviderStatus extends RuntimeException {
        final int status;
        ProviderStatus(int status) { this.status = status; }
    }

    /** 代码审查的模型通道；失败时保留规则结果。 */
    public boolean reviewCode(Account account, CodeReview review, Problem problem, List<SourceFile> files) {
        try {
            LocalAiSettings.Credentials config = credentials(account);
            if (config == null) return false;
            Map<String, Object> context = new LinkedHashMap<>();
            context.put("problem", problem == null ? Map.of("id", Objects.toString(review.problemId, "")) : problem);
            List<Map<String, Object>> snippets = new ArrayList<>();
            Map<String, Integer> lineCounts = new LinkedHashMap<>();
            for (SourceFile file : files) {
                String content = file.content.length() > 8000 ? file.content.substring(0, 8000) : file.content;
                int lines = file.content.split("\n", -1).length;
                lineCounts.put(file.name, lines);
                snippets.add(Map.of("name", file.name, "lines", lines, "content", content));
            }
            context.put("files", snippets);
            JsonNode result = json.readTree(complete(config, prompts.codeReview, context, 50));
            List<Finding> extra = new ArrayList<>();
            for (JsonNode node : result.path("issues")) {
                String file = node.path("file").asText("");
                int line = node.path("line").asInt(0);
                Integer limit = lineCounts.get(file);
                if (limit == null || line < 1 || line > limit) continue;
                String severity = node.path("severity").asText("low");
                if (!List.of("high", "medium", "low").contains(severity)) severity = "low";
                Finding item = new Finding();
                item.file = file;
                item.line = line;
                item.severity = severity;
                item.kind = clip(node.path("kind").asText("实现"), 12);
                item.message = clip(node.path("message").asText(""), 300);
                item.suggestion = clip(node.path("suggestion").asText(""), 300);
                if (item.message.isBlank()) continue;
                extra.add(item);
                if (extra.size() == 10) break;
            }
            review.findings.addAll(extra);
            String summary = clip(result.path("summary").asText(""), 300);
            if (!summary.isBlank()) review.summary = summary;
            return true;
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            return false;
        }
    }

    JsonNode workspaceReply(Account account, String system, Object context) {
        try {
            LocalAiSettings.Credentials config = credentials(account);
            if (config != null) return json.readTree(complete(config, system, context, 50));
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
        }
        return json.createObjectNode();
    }

    String socraticHint(Account account, Object context, boolean stream) {
        try {
            LocalAiSettings.Credentials config = credentials(account);
            if (config == null) return "";
            if (stream) {
                try {
                    String content = json.readTree(streamComplete(config, prompts.socraticHint, context))
                            .path("content").asText("");
                    if (!content.isBlank()) return content;
                } catch (InterruptedException ex) {
                    throw ex;
                } catch (Exception ignored) {
                    // Some compatible providers only implement ordinary JSON completions.
                }
            }
            return json.readTree(complete(config, prompts.socraticHint, context, 20)).path("content").asText("");
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            return "";
        }
    }

    String diagnoseStress(Account account, Object context) {
        try {
            LocalAiSettings.Credentials config = credentials(account);
            if (config == null) return "";
            return clip(json.readTree(complete(config, prompts.stressDiagnosis, context, 20))
                    .path("diagnosis").asText("").strip(), 800);
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            return "";
        }
    }

    JsonNode featureCompletion(Account account, String prompt, Object context) {
        try {
            LocalAiSettings.Credentials config = credentials(account);
            return config == null ? json.missingNode() : json.readTree(complete(config, prompt, context, 15));
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            return json.missingNode();
        }
    }

    private String complete(LocalAiSettings.Credentials config, String system, Object context, int timeoutSeconds) throws Exception {
        HttpResponse<String> response = http.send(completionRequest(config, system, context, timeoutSeconds, false),
                HttpResponse.BodyHandlers.ofString());
        return checkedContent(config, completionContent(response));
    }

    private String streamComplete(LocalAiSettings.Credentials config, String system, Object context) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        var pending = http.sendAsync(completionRequest(config, system, context, 20, true),
                HttpResponse.BodyHandlers.ofInputStream());
        HttpResponse<InputStream> response;
        try {
            response = pending.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
        } finally {
            if (!pending.isDone()) pending.cancel(true);
        }
        try (InputStream body = response.body()) {
            if (response.statusCode() != 200) throw new ProviderStatus(response.statusCode());
            boolean sse = response.headers().firstValue("Content-Type").orElse("")
                    .toLowerCase(Locale.ROOT).contains("text/event-stream");
            // Body reads need their own deadline after the HTTP client delivers the headers.
            var reading = CompletableFuture.supplyAsync(() -> {
                try {
                    if (sse) return streamContent(new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8)));
                    return messageContent(json.readTree(body.readNBytes(65536)));
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });
            return checkedContent(config, reading.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS));
        }
    }

    private String streamContent(BufferedReader reader) throws IOException {
        StringBuilder content = new StringBuilder();
        StringBuilder data = new StringBuilder();
        boolean finished = false;
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.startsWith("data:")) {
                if (!data.isEmpty()) data.append('\n');
                data.append(line.substring(5).stripLeading());
                if (data.length() > 65536) throw new IllegalArgumentException("模型提示事件过长");
            } else if (line.isEmpty() && !data.isEmpty()) {
                if ("[DONE]".contentEquals(data)) return content.toString();
                JsonNode choice = json.readTree(data.toString()).path("choices").path(0);
                content.append(choice.path("delta").path("content").asText(""));
                finished |= "stop".equals(choice.path("finish_reason").asText());
                if (content.length() > 8000) throw new IllegalArgumentException("模型提示过长");
                data.setLength(0);
            }
        }
        if (!finished) throw new IllegalArgumentException("模型提示流提前结束");
        return content.toString();
    }

    private HttpRequest completionRequest(LocalAiSettings.Credentials config, String system, Object context,
                                          int timeoutSeconds, boolean stream) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.model());
        body.put("messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", json.writeValueAsString(context))));
        body.put("temperature", 0.3);
        body.put("response_format", Map.of("type", "json_object"));
        if (stream) body.put("stream", true);
        String base = config.baseUrl().replaceAll("/+$", "");
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + "/chat/completions"))
                .timeout(Duration.ofSeconds(timeoutSeconds)).header("Authorization", "Bearer " + config.apiKey());
        if (stream) request.header("Accept", "text/event-stream");
        return request
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
    }

    private String completionContent(HttpResponse<String> response) throws Exception {
        if (response.statusCode() != 200) throw new ProviderStatus(response.statusCode());
        return messageContent(json.readTree(response.body()));
    }

    private String messageContent(JsonNode reply) {
        return reply.path("choices").path(0).path("message").path("content").asText();
    }

    private String checkedContent(LocalAiSettings.Credentials config, String content) {
        if (config.apiKey().length() >= 8 && content.contains(config.apiKey())) {
            throw new IllegalArgumentException("模型返回中包含认证信息");
        }
        return content;
    }

    private String clip(String text, int limit) {
        if (text == null) return "";
        return text.length() <= limit ? text : text.substring(0, limit);
    }
}
