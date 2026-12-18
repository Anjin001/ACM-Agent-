package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import org.springframework.test.web.servlet.MockMvc;
import java.nio.file.Path;
import java.util.*;
import static cn.xunlian.Models.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class CoachFlowTest {
    // 每次运行独立的 SQLite 库，验证的是生产用的同一种方言。
    static final String DB_URL = "jdbc:sqlite:" + Path.of("target", "test-" + UUID.randomUUID() + ".db").toAbsolutePath()
            + "?journal_mode=WAL&busy_timeout=5000";

    private static final Path AI_SETTINGS = Path.of("target", "ai-settings-test-" + UUID.randomUUID());

    @DynamicPropertySource
    static void sqlite(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB_URL);
        registry.add("xunlian.ai-settings-directory", () -> AI_SETTINGS.toString());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CoachStore store;
    @Autowired Planner planner;
    @MockitoBean PracticeProblemContext problemContext;

    @Test
    void localModelSettingsArePrivateAndUsedByBothAiFlows() throws Exception {
        MockHttpSession owner = register();
        MockHttpSession other = register();
        String key = "test-private-model-key";
        String route = "/api/settings/ai";
        when(problemContext.lookup(any())).thenReturn(Optional.of(new PracticeProblemContext.Statement(
                "codeforces", "https://codeforces.com/problemset/problem/706/B", "fixture statement", "fixture constraints",
                "fixture output", List.of(new PracticeProblemContext.Sample("5", "2")))));
        HttpServer provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                JsonNode request = json.readTree(raw);
                if (!("Bearer " + key).equals(exchange.getRequestHeaders().getFirst("Authorization"))
                        || raw.contains(key) || !"personal-model".equals(request.path("model").asText())) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                JsonNode context = json.readTree(request.path("messages").path(1).path("content").asText());
                Object answer;
                if (context.isEmpty()) {
                    answer = Map.of("ok", true);
                } else if (context.has("reviewEvidence")) {
                    if (context.at("/reviewEvidence/verdictCounts/WA").asInt() != 1
                            || context.at("/reviewEvidence/verdictCounts/AC").asInt() != 1
                            || !context.path("coachReports").toString().contains("检查最后一个候选值")
                            || raw.contains("share_only_after_opt_in") || raw.contains("PracticeDraftCF")) {
                        exchange.sendResponseHeaders(400, -1);
                        return;
                    }
                    answer = Map.of("mistakeNote", "末位候选值可能漏查，原因仍待核对", "nextCheck", "用仅末位满足条件的输入手算并核对输出");
                } else if (context.has("previousTurns")) {
                    JsonNode turns = context.path("previousTurns");
                    String question = context.path("obstacle").asText();
                    boolean second = question.equals("second_followup_private");
                    if (!turns.path(0).path("diagnosis").asText().equals("检查最后一个候选值")
                            || turns.size() != (second ? 2 : 1)
                            || (second && (!turns.path(1).path("diagnosis").asText().equals("先核对末位偏差")
                                            || raw.contains("first_followup_private")))) {
                        exchange.sendResponseHeaders(400, -1);
                        return;
                    }
                    answer = Map.of("diagnosis", second ? "继续核对输出" : "先核对末位偏差", "nextCheck", "手算这个输入");
                } else if (context.path("kind").asText().equals("statement")) {
                    if (!context.path("obstacle").asText().isEmpty() || !context.path("snippet").asText().isEmpty()
                            || !context.at("/problemStatement/input").asText().equals("fixture constraints")
                            || !context.at("/problemStatement/samples/0/output").asText().equals("2")) {
                        exchange.sendResponseHeaders(400, -1);
                        return;
                    }
                    answer = Map.of("diagnosis", "数出符合条件的对象", "nextCheck", "样例中有两个对象符合条件");
                } else if (context.has("obstacle")) {
                    if (!context.path("snippet").asText().contains("share_only_after_opt_in") || !context.path("obstacle").asText().equals("边界检查")) {
                        exchange.sendResponseHeaders(400, -1);
                        return;
                    }
                    answer = Map.of("diagnosis", "检查最后一个候选值", "nextCheck", "手推只有一个元素的情况");
                } else if (context.has("filesScanned")) {
                    if (raw.contains("raw_only_marker")) {
                        exchange.sendResponseHeaders(400, -1);
                        return;
                    }
                    answer = Map.of("summary", "整个目录的统计已汇总", "level", "实现覆盖待验证");
                } else if (context.has("samples")) {
                    answer = Map.of("summary", "看到了二分实现", "level", "有实现经验，独立性待确认",
                            "gaps", List.of("下一步验证边界"), "nextQuestion", "这是你独立写的吗？",
                            "evidence", List.of(
                                    Map.of("topic", "二分", "file", "week1/main.cpp", "line", 1, "observation", "二分样例"),
                                    Map.of("topic", "伪造", "file", "../foreign.cpp", "line", 1, "observation", "应丢弃")));
                } else if (context.has("userMessage")) {
                    answer = Map.of("answer", "下一步做一道陌生二分变式。");
                } else if (context.has("files")) {
                    answer = Map.of("issues", List.of(Map.of("file", "main.cpp", "line", 1,
                            "kind", "实现", "message", "本地测试模型的审查结果")));
                } else {
                    JsonNode task = context.path("baselinePlan").path("tasks").path(0);
                    answer = Map.of("reason", "本地测试模型的计划", "tasks", List.of(Map.of(
                            "problemId", task.path("problemId").asText(), "day", task.path("day").asInt(),
                            "minutes", task.path("minutes").asInt())));
                }
                byte[] reply = json.writeValueAsBytes(Map.of("choices", List.of(Map.of("message",
                        Map.of("content", json.writeValueAsString(answer))))));
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        provider.start();
        try {
            String baseUrl = "http://127.0.0.1:" + provider.getAddress().getPort() + "/v1";
            Map<String, String> settings = Map.of("baseUrl", baseUrl, "model", "personal-model", "apiKey", key);
            mvc.perform(put(route).session(owner).with(request -> {
                        request.setRemoteAddr("192.0.2.1");
                        return request;
                    }).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(settings)))
                    .andExpect(status().isForbidden());

            JsonNode saved = send(owner, "PUT", route, settings);
            assertThat(saved.path("aiConfigured").asBoolean()).isTrue();
            assertThat(saved.path("aiSettings").path("hasLocalKey").asBoolean()).isTrue();
            assertThat(saved.toString()).doesNotContain(key);
            assertThat(getJson(other, "/api/state").path("aiSettings").path("hasLocalKey").asBoolean()).isFalse();
            try (var files = Files.list(AI_SETTINGS)) {
                for (Path file : files.toList()) {
                    assertThat(new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1)).doesNotContain(key);
                }
            }

            JsonNode firstChat = send(owner, "POST", "/api/code/workspace/chat",
                    Map.of("revision", 0, "question", "What evidence is available?", "useModel", true));
            assertThat(firstChat.path("folder").asText()).isEmpty();
            assertThat(firstChat.path("messages").path(1).path("engine").asText()).isEqualTo("model");
            assertThat(firstChat.path("messages").path(1).path("evidenceUsed").size()).isGreaterThanOrEqualTo(4);
            mvc.perform(delete("/api/code/workspace/" + firstChat.path("id").asText())
                    .param("revision", firstChat.path("revision").asText()).session(owner)).andExpect(status().isOk());
            JsonNode connection = send(owner, "POST", "/api/settings/ai/test", Map.of());
            assertThat(connection.path("ok").asBoolean()).isTrue();
            JsonNode plan = seedPlan(owner);
            assertThat(plan.path("workspace").path("plan").path("engine").asText()).isEqualTo("model");
            JsonNode proposal = send(owner, "POST", "/api/plan/proposal",
                    Map.of("revision", plan.path("revision").asLong(), "instruction", "每天90分钟"));
            assertThat(proposal.path("workspace").path("proposal").path("engine").asText()).isEqualTo("model");
            JsonNode review = send(owner, "POST", "/api/code/review",
                    Map.of("files", List.of(Map.of("name", "main.cpp", "content", "int main() {}"))));
            assertThat(review.path("engine").asText()).isEqualTo("model");
            assertThat(review.path("findings").toString()).contains("本地测试模型的审查结果");

            String practiceId = plan.path("workspace").path("plan").path("tasks").path(0).path("id").asText();
            String practiceRoute = "/api/practice/" + practiceId;
            send(owner, "POST", "/api/practice", Map.of("taskId", practiceId));
            JsonNode localAnalysis = send(owner, "POST", practiceRoute + "/analysis",
                    Map.of("kind", "WA", "obstacle", "边界检查", "code", "int share_only_after_opt_in = (left + right) / 2;"));
            assertThat(localAnalysis.path("engine").asText()).isEqualTo("rules");
            assertThat(localAnalysis.path("findings").path(0).path("line").asInt()).isEqualTo(1);
            verifyNoInteractions(problemContext);
            JsonNode explanation = send(owner, "POST", practiceRoute + "/analysis",
                    Map.of("kind", "statement", "useModel", true, "obstacle", "do not send", "code", "do not send"));
            assertThat(explanation.path("engine").asText()).isEqualTo("model");
            assertThat(explanation.path("statementSource").asText()).isEqualTo("codeforces");
            assertThat(explanation.path("nextCheck").asText()).isEqualTo("样例中有两个对象符合条件");
            JsonNode modelAnalysis = send(owner, "POST", practiceRoute + "/analysis",
                    Map.of("kind", "WA", "obstacle", "边界检查", "code", "int share_only_after_opt_in = (left + right) / 2;", "useModel", true));
            assertThat(modelAnalysis.path("engine").asText()).isEqualTo("model");
            assertThat(modelAnalysis.path("nextCheck").asText()).isEqualTo("手推只有一个元素的情况");
            when(problemContext.lookup(any())).thenReturn(Optional.empty());
            JsonNode unavailable = send(owner, "POST", practiceRoute + "/analysis", Map.of("kind", "statement", "useModel", true));
            assertThat(unavailable.path("statementSource").asText()).isEqualTo("unavailable");
            assertThat(unavailable.path("diagnosis").asText()).contains("没有凭题名作答");
            JsonNode savedPractice = getJson(owner, practiceRoute);
            assertThat(savedPractice.path("practice").path("analysisUsed").asBoolean()).isTrue();
            assertThat(savedPractice.toString()).doesNotContain("share_only_after_opt_in", "边界检查", "fixture statement");
            JsonNode reports = savedPractice.path("practice").path("reports");
            assertThat(reports.size()).isEqualTo(3);
            assertThat(reports.path(0).path("id").asText()).isEqualTo(modelAnalysis.path("reportId").asText()).isNotEmpty();
            assertThat(reports.path(0).path("nextCheck").asText()).isEqualTo("手推只有一个元素的情况");
            assertThat(reports.path(1).path("kind").asText()).isEqualTo("statement");
            assertThat(reports.path(1).path("nextCheck").asText()).isEqualTo("样例中有两个对象符合条件");
            assertThat(reports.path(2).path("findings").path(0).path("line").asInt()).isEqualTo(1);
            assertThat(savedPractice.path("submissions").size()).isZero();
            mvc.perform(get(practiceRoute).session(other)).andExpect(status().isNotFound());
            mvc.perform(post(practiceRoute + "/review-draft").session(other).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isNotFound());
            long ownerId = (Long) owner.getAttribute("userId");
            Snapshot draftSnap = store.snapshot(ownerId);
            draftSnap.workspace().profile.handle = "PracticeDraftCF";
            var draftPractice = draftSnap.workspace().practices.get(practiceId);
            draftPractice.handle = "PracticeDraftCF";
            draftPractice.startedAt -= 10000;
            long draftStart = draftPractice.startedAt / 1000;
            store.save(ownerId, draftSnap.revision(), draftSnap.workspace());
            store.saveSync(ownerId, "PracticeDraftCF", List.of(
                    new Submission(8101, draftPractice.problemId, "WRONG_ANSWER", draftStart + 1),
                    new Submission(8102, draftPractice.problemId, "OK", draftStart + 2)), new SyncInfo());
            long revisionBeforeDraft = store.snapshot(ownerId).revision();
            JsonNode generatedReview = send(owner, "POST", practiceRoute + "/review-draft", Map.of("useModel", true));
            assertThat(generatedReview.path("engine").asText()).isEqualTo("model");
            assertThat(generatedReview.path("evidence").path("reports").asInt()).isEqualTo(3);
            assertThat(generatedReview.path("nextCheck").asText()).isEqualTo("用仅末位满足条件的输入手算并核对输出");
            assertThat(store.snapshot(ownerId).revision()).isEqualTo(revisionBeforeDraft);
            assertThat(state(owner).path("workspace").path("feedback").size()).isZero();
            mvc.perform(post(practiceRoute + "/analysis").session(owner).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("parentReportId", "not-in-this-practice", "obstacle", "test", "useModel", true))))
                    .andExpect(status().isNotFound());
            JsonNode firstFollow = send(owner, "POST", practiceRoute + "/analysis",
                    Map.of("parentReportId", modelAnalysis.path("reportId").asText(), "obstacle", "first_followup_private", "useModel", true));
            assertThat(firstFollow.path("diagnosis").asText()).isEqualTo("先核对末位偏差");
            JsonNode secondFollow = send(owner, "POST", practiceRoute + "/analysis",
                    Map.of("parentReportId", firstFollow.path("reportId").asText(), "obstacle", "second_followup_private", "useModel", true));
            assertThat(secondFollow.path("diagnosis").asText()).isEqualTo("继续核对输出");
            JsonNode afterFollow = getJson(owner, practiceRoute);
            assertThat(afterFollow.at("/practice/reports/0/parentReportId").asText()).isEqualTo(firstFollow.path("reportId").asText());
            assertThat(afterFollow.at("/practice/reports/0/kind").asText()).isEqualTo("WA");
            assertThat(afterFollow.toString()).doesNotContain("first_followup_private", "second_followup_private");

            for (int i = 0; i < 8; i++) {
                send(owner, "POST", practiceRoute + "/analysis", Map.of("kind", "TLE", "obstacle", "size is large"));
            }
            send(owner, "POST", practiceRoute + "/finish", Map.of("result","accepted","externalHelp","none","minutes",20));
            JsonNode finishedReports = getJson(owner, practiceRoute).path("practice").path("reports");
            assertThat(finishedReports.size()).isEqualTo(10);
            assertThat(finishedReports.path(9).path("id").asText()).isEqualTo(firstFollow.path("reportId").asText());
            assertThat(state(owner).path("workspace").path("feedback").path(0).path("outcome").asText()).isEqualTo("assisted");

            String workspaceRoute = "/api/code/workspace";
            String source = "int main() { return std::lower_bound(a, a+n, x)-a; }";
            mvc.perform(post(workspaceRoute).session(owner).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(Map.of("folder", "practice", "files",
                            List.of(Map.of("name", "../outside.cpp", "content", source))))))
                    .andExpect(status().isBadRequest());
            JsonNode workspace = send(owner, "POST", workspaceRoute, Map.of("folder", "practice", "useModel", true,
                    "files", List.of(Map.of("name", "week1/main.cpp", "content", source))));
            assertThat(workspace.path("engine").asText()).isEqualTo("model");
            assertThat(workspace.path("evidence").toString()).contains("week1/main.cpp").doesNotContain("foreign.cpp");
            assertThat(workspace.toString()).doesNotContain(source);
            assertThat(getJson(other, workspaceRoute).path("report").isNull()).isTrue();

            Map<String, Object> message = Map.of("workspaceId", workspace.path("id").asText(),
                    "revision", workspace.path("revision").asLong(), "question", "第一周的代码是我独立写的",
                    "useModel", true, "remember", true);
            JsonNode chatted = send(owner, "POST", workspaceRoute + "/chat", message);
            assertThat(chatted.path("messages").path(1).path("engine").asText()).isEqualTo("model");
            assertThat(getJson(owner, workspaceRoute).path("report").path("messages").size()).isEqualTo(2);
            assertThat(getJson(owner, "/api/memory").toString()).contains("第一周的代码是我独立写的");
            mvc.perform(post(workspaceRoute + "/chat").session(owner).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(message))).andExpect(status().isConflict());
            mvc.perform(delete(workspaceRoute + "/" + chatted.path("id").asText())
                    .param("revision", chatted.path("revision").asText()).session(owner)).andExpect(status().isOk());
            assertThat(getJson(owner, workspaceRoute).path("report").isNull()).isTrue();

            String scanRoot = workspaceRoute + "/scans";
            JsonNode scan = send(owner, "POST", scanRoot, Map.of("folder", "model-folder", "fileCount", 1, "useModel", true));
            String scanRoute = scanRoot + "/" + scan.path("id").asText();
            send(owner, "POST", scanRoute + "/batches", Map.of("index", 0, "segments", List.of(
                    new CodeWorkspaceService.Segment("main.cpp", "int raw_only_marker = gcd(a,b);", 1, true, false))));
            JsonNode fullReport = json.readTree(mvc.perform(post(scanRoute + "/finish").session(owner))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            assertThat(fullReport.path("engine").asText()).isEqualTo("model");
            assertThat(fullReport.path("summary").asText()).contains("整个目录的统计已汇总");

            mvc.perform(delete(route).session(other)).andExpect(status().isOk());
            assertThat(getJson(owner, "/api/state").path("aiSettings").path("hasLocalKey").asBoolean()).isTrue();
            mvc.perform(delete(route).session(owner)).andExpect(status().isOk());
            assertThat(getJson(owner, "/api/state").path("aiSettings").path("hasLocalKey").asBoolean()).isFalse();
        } finally {
            provider.stop(0);
        }
    }

    @Test
    void scansMoreThanAThousandFilesAndRemembersEvidenceFromTheEnd() throws Exception {
        MockHttpSession session = register();
        String root = "/api/code/workspace/scans";
        int total = 1202;
        JsonNode scan = send(session, "POST", root, Map.of("folder", "practice", "fileCount", total));
        String route = root + "/" + scan.path("id").asText();
        mvc.perform(post(route + "/finish").session(session)).andExpect(status().isConflict());
        for (int offset = 0, batch = 0; offset < 1200; offset += 60, batch++) {
            List<CodeWorkspaceService.Segment> files = new ArrayList<>();
            for (int number = offset; number < offset + 60; number++) {
                String source = number == 1199 ? "int mid=(l+r)/2;" : "int main() {}";
                files.add(new CodeWorkspaceService.Segment("week/problem" + number + ".cpp", source, 1, true, false));
            }
            Map<String, Object> body = Map.of("index", batch, "segments", files);
            JsonNode progress = send(session, "POST", route + "/batches", body);
            assertThat(progress.path("filesProcessed").asInt()).isEqualTo(offset + 60);
            if (batch == 0) {
                assertThat(send(session, "POST", route + "/batches", body).path("filesProcessed").asInt()).isEqualTo(60);
            }
        }
        String prefix = "// long file\n".repeat(1000);
        List<CodeWorkspaceService.Segment> tail = List.of(
                new CodeWorkspaceService.Segment("week/tail.cpp", prefix, 1, false, false),
                new CodeWorkspaceService.Segment("week/tail.cpp", "int mid=(l+r)/2;\nint x = gcd(a,b);", 1001, true, false),
                new CodeWorkspaceService.Segment("empty.cpp", "", 1, true, true));
        assertThat(send(session, "POST", route + "/batches", Map.of("index", 20, "segments", tail))
                .path("filesProcessed").asInt()).isEqualTo(total);
        JsonNode report = json.readTree(mvc.perform(post(route + "/finish").session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(report.path("scannedFiles").asInt()).isEqualTo(1201);
        assertThat(report.path("skippedFiles").asInt()).isEqualTo(1);
        assertThat(report.path("files").size()).isEqualTo(1201);
        assertThat(report.path("recurringIssues").path(0).path("files").asInt()).isEqualTo(2);
        assertThat(report.path("evidence").toString()).contains("week/tail.cpp").contains("1002");
        JsonNode savedMemory = getJson(session, "/api/memory");
        assertThat(savedMemory.path("observations").toString())
                .contains("code_folder", "观察到专题：数学", "多文件出现待复核问题：边界", "week/tail.cpp:1002");

        String observationId = "";
        for (JsonNode item : savedMemory.path("observations")) {
            if (item.path("statement").asText().contains("观察到专题：数学")) observationId = item.path("id").asText();
        }
        assertThat(observationId).isNotBlank();
        mvc.perform(patch("/api/memory/" + observationId).session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}")).andExpect(status().isOk());
        JsonNode rescanned = send(session, "POST", root, Map.of("folder", "practice", "fileCount", 1));
        String rescanRoute = root + "/" + rescanned.path("id").asText();
        send(session, "POST", rescanRoute + "/batches", Map.of("index", 0, "segments", List.of(
                new CodeWorkspaceService.Segment("week/recheck.cpp", "int x = gcd(a,b);", 1, true, false))));
        mvc.perform(post(rescanRoute + "/finish").session(session)).andExpect(status().isOk());
        JsonNode after = getJson(session, "/api/memory").path("observations");
        int matches = 0;
        for (JsonNode item : after) {
            if (!item.path("statement").asText().contains("观察到专题：数学")) continue;
            matches++;
            assertThat(item.path("active").asBoolean()).isFalse();
            assertThat(item.path("detail").asText()).contains("week/recheck.cpp:1");
        }
        assertThat(matches).isEqualTo(1);
    }

    @Test
    void browsesOnlyTheOpenedLocalFolder(@org.junit.jupiter.api.io.TempDir Path root) throws Exception {
        MockHttpSession session = register();
        MockHttpSession other = register();
        Files.createDirectories(root.resolve("solutions"));
        Files.writeString(root.resolve("solutions/main.cpp"), "// local\nint gcd(int a, int b);\nint result = gcd(2, 4);");
        Files.createDirectories(root.resolve("build"));
        Files.writeString(root.resolve("build/ignored.cpp"), "int ignored;");
        JsonNode opened = send(session, "POST", "/api/code/local", Map.of("path", root.toString()));
        assertThat(opened.path("files").asInt()).isEqualTo(1);
        JsonNode hit = json.readTree(mvc.perform(get("/api/code/local/search").session(session)
                .param("q", "gcd").param("content", "true")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(hit.path(0).path("file").asText()).isEqualTo("solutions/main.cpp");
        assertThat(hit.path(0).path("line").asInt()).isEqualTo(2);
        assertThat(hit.path(1).path("line").asInt()).isEqualTo(3);
        mvc.perform(get("/api/code/local/file").session(session).param("file", "solutions/main.cpp").param("line", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.lines[0]").value("int gcd(int a, int b);"));
        mvc.perform(get("/api/code/local/file").session(session).param("file", "../main.cpp"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/code/local/file").session(other).param("file", "solutions/main.cpp"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/code/local/search").session(session).with(request -> {
            request.setRemoteAddr("192.0.2.5");
            return request;
        })).andExpect(status().isForbidden());
    }

    @Test
    void assessmentChecksTimeAccountVerdictAndKeepsHistory() throws Exception {
        MockHttpSession session = register();
        JsonNode initial = getJson(session, "/api/state");
        var profile = (com.fasterxml.jackson.databind.node.ObjectNode) initial.path("workspace").path("profile").deepCopy();
        profile.put("handle", "sample_user");
        profile.set("dailyMinutes", json.valueToTree(List.of(120,120,120,120,120,120,120)));
        send(session, "PUT", "/api/profile", Map.of("revision", initial.path("revision").asLong(), "profile", profile));
        long userId = store.accountByName(initial.path("username").asText()).id();
        Models.SyncInfo synced = new Models.SyncInfo();
        synced.handle = "sample_user";
        synced.syncedAt = java.time.Instant.now().toString();
        synced.fetchStartedAt = java.time.Instant.now().getEpochSecond();
        store.saveSync(userId, synced.handle, List.of(), synced);
        JsonNode started = send(session, "POST", "/api/assessment", Map.of()).path("current");
        assertThat(started.path("problemIds").size()).isEqualTo(3);
        JsonNode active = getJson(session, "/api/state");
        JsonNode activePlan = send(session, "POST", "/api/plan/generate",
                Map.of("revision", active.path("revision").asLong())).path("workspace").path("plan");
        assertThat(activePlan.path("tasks")).isNotEmpty();
        for (JsonNode reserved : started.path("problemIds")) {
            assertThat(activePlan.path("tasks").toString()).doesNotContain(reserved.asText());
        }
        String base = "/api/assessment/" + started.path("id").asText();
        mvc.perform(post(base + "/settle").session(session)).andExpect(status().isConflict());
        var snapshot = store.snapshot(userId);
        var test = snapshot.workspace().assessment;
        long end = java.time.Instant.now().getEpochSecond() - 1;
        test.startedAt = end - 3600;
        test.deadline = end;
        store.save(userId, snapshot.revision(), snapshot.workspace());
        String first = test.problemIds.get(0), second = test.problemIds.get(1), third = test.problemIds.get(2);
        store.saveSync(userId, synced.handle, List.of(
                new Models.Submission(1, first, "OK", test.startedAt + 23),
                new Models.Submission(2, second, "PENDING", test.startedAt + 30),
                new Models.Submission(3, third, "OK", end)), synced);
        mvc.perform(post(base + "/settle").session(session)).andExpect(status().isConflict());
        store.saveSync(userId, synced.handle, List.of(new Models.Submission(2, second, "WRONG_ANSWER", test.startedAt + 30)), synced);
        JsonNode results = send(session, "POST", base + "/settle", Map.of()).path("current").path("results");
        assertThat(results.path(0).path("status").asText()).isEqualTo("accepted");
        assertThat(results.path(0).path("firstAcceptedSeconds").asLong()).isEqualTo(23);
        assertThat(results.path(1).path("status").asText()).isEqualTo("attempted");
        assertThat(results.path(2).path("status").asText()).isEqualTo("unsubmitted");
        JsonNode model = getJson(session, "/api/profile/model");
        assertThat(model.path("timedEvidence").size()).isEqualTo(3);
        assertThat(model.path("codeforcesCoverage").toString()).contains("\"accepted\":1");
        assertThat(model.path("samples").asInt()).isZero();
        assertThat(send(session, "POST", base + "/settle", Map.of()).path("current").path("results")).isEqualTo(results);
        var planSnapshot = store.snapshot(userId);
        planSnapshot.workspace().profile.dailyMinutes = List.of(120, 120, 120, 120, 120, 120, 120);
        store.save(userId, planSnapshot.revision(), planSnapshot.workspace());
        JsonNode updated = getJson(session, "/api/state");
        JsonNode plan = send(session, "POST", "/api/plan/generate", Map.of("revision", updated.path("revision").asLong()))
                .path("workspace").path("plan");
        assertThat(plan.path("basis").toString()).contains("最近限时短测中");
        assertThat(plan.path("tasks").toString()).doesNotContain(first, second, third);
        assertThat(plan.path("tasks").toString()).contains("安排一道不同题目复核");
        JsonNode reflected = send(session, "PUT", base + "/reflection", Map.of("note", " 卡在边界调试 "));
        assertThat(reflected.path("current").path("reflection").asText()).isEqualTo("卡在边界调试");
        JsonNode next = send(session, "POST", "/api/assessment", Map.of());
        assertThat(next.path("history").path(0).path("reflection").asText()).isEqualTo("卡在边界调试");
        assertThat(next.path("history").size()).isEqualTo(1);
        String nextId = next.path("current").path("id").asText();
        String nextRoute = "/api/assessment/" + nextId;
        assertThat(send(session, "POST", nextRoute + "/cancel", Map.of()).path("current").path("cancelled").asBoolean()).isTrue();
        mvc.perform(post(nextRoute + "/settle").session(session)).andExpect(status().isConflict());
        assertThat(next.path("current").path("problemIds").toString()).doesNotContain(first, second, third);
    }

    @Test
    void savesSelfReportedExperienceAndValidatesCompetitionDate() throws Exception {
        MockHttpSession session = register();
        JsonNode initial = getJson(session, "/api/state");
        var profile = (com.fasterxml.jackson.databind.node.ObjectNode) initial.path("workspace").path("profile").deepCopy();
        profile.put("achievements", " 校赛团队二等奖 ");
        profile.put("competitionDate", "2026-02-30");
        long revision = initial.path("revision").asLong();
        mvc.perform(put("/api/profile").session(session).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("revision", revision, "profile", profile))))
                .andExpect(status().isBadRequest());
        profile.put("competitionDate", "2026-12-01");
        JsonNode result = send(session, "PUT", "/api/profile", Map.of("revision", revision, "profile", profile));
        assertThat(result.path("workspace").path("profile").path("achievements").asText()).isEqualTo("校赛团队二等奖");
        assertThat(getJson(session, "/api/state").path("workspace").path("profile").path("competitionDate").asText())
                .isEqualTo("2026-12-01");
        assertThat(getJson(session, "/api/profile/model").path("samples").asInt()).isZero();
    }

    @Test
    void broadAbilityChartDistinguishesCoverageFromRatedEvidence() throws Exception {
        MockHttpSession session = register();
        JsonNode initial = getJson(session, "/api/state");
        long userId = store.accountByName(initial.path("username").asText()).id();
        {
            var snapshot = store.snapshot(userId);
            var workspace = snapshot.workspace();
            workspace.profile.handle = "chart_user";
            List<Models.Problem> problems = store.problems().stream()
                    .filter(p -> p.tags.contains("二分") && "CF".equals(p.platform)).limit(3).toList();
            assertThat(problems).hasSize(3);
            for (int i = 0; i < 2; i++) {
                Models.Feedback feedback = new Models.Feedback();
                feedback.problemId = problems.get(0).id;
                feedback.outcome = "independent";
                feedback.createdAt = "2026-11-01T01:00:0" + i + "Z";
                workspace.feedback.add(feedback);
            }
            store.save(userId, snapshot.revision(), workspace);
            Models.SyncInfo synced = new Models.SyncInfo();
            synced.handle = "chart_user";
            synced.syncedAt = java.time.Instant.now().toString();
            store.saveSync(userId, synced.handle, List.of(
                    new Models.Submission(1, problems.get(0).id, "OK", 1),
                    new Models.Submission(2, problems.get(0).id, "OK", 2),
                    new Models.Submission(3, problems.get(1).id, "WRONG_ANSWER", 3)), synced);
            JsonNode early = getJson(session, "/api/profile/model").path("abilityAreas").path(1);
            assertThat(early.path("samples").asInt()).isEqualTo(1);
            assertThat(early.path("level").isNull()).isTrue();
            assertThat(early.path("codeforcesAttempted").asInt()).isEqualTo(2);
            assertThat(early.path("codeforcesAccepted").asInt()).isEqualTo(1);

            snapshot = store.snapshot(userId);
            for (var problem : problems.subList(1, 3)) {
                Models.Feedback feedback = new Models.Feedback();
                feedback.problemId = problem.id;
                feedback.outcome = "independent";
                snapshot.workspace().feedback.add(feedback);
            }
            store.save(userId, snapshot.revision(), snapshot.workspace());
        }
        JsonNode rated = getJson(session, "/api/profile/model").path("abilityAreas").path(1);
        assertThat(rated.path("samples").asInt()).isEqualTo(3);
        assertThat(rated.path("independent").asInt()).isEqualTo(3);
        assertThat(rated.path("level").asInt()).isBetween(1, 5);
    }

    @Test
    void skillsAndMistakesTrackEvidenceAcrossPracticePeriods() throws Exception {
        MockHttpSession session = register();
        JsonNode initial = getJson(session, "/api/state");
        long id = store.accountByName(initial.path("username").asText()).id();
        var snapshot = store.snapshot(id);
        for (int days : List.of(40, 2)) {
            Models.Feedback row = new Models.Feedback();
            row.problemId = "LG-P3375";
            row.outcome = days == 40 ? "editorial" : "independent";
            row.createdAt = java.time.Instant.now().minusSeconds(days * 86400L).toString();
            row.mistakeNote = "忘记初始化";
            snapshot.workspace().feedback.add(row);
        }
        Models.Feedback untagged = new Models.Feedback();
        untagged.problemId = "CF-2148-B";
        untagged.outcome = "editorial";
        untagged.editorialNotes = "用前缀和预处理";
        untagged.createdAt = java.time.Instant.now().toString();
        snapshot.workspace().feedback.add(untagged);
        store.save(id, snapshot.revision(), snapshot.workspace());

        JsonNode result = getJson(session, "/api/profile/model");
        JsonNode kmp = result.path("skillGroups").path(6).path("skills").path(0);
        assertThat(kmp.path("recentIndependent").asInt()).isEqualTo(1);
        assertThat(kmp.path("previous").asInt()).isEqualTo(1);
        assertThat(kmp.path("previousIndependent").asInt()).isZero();
        assertThat(result.path("skillGroups").toString()).contains("含题解关键词推断");
        JsonNode mistake = result.path("recurringMistakes").path(0);
        assertThat(mistake.path("name").asText()).isEqualTo("初始化与状态清理");
        assertThat(mistake.path("count").asInt()).isEqualTo(2);
        JsonNode active = getJson(session, "/api/state");
        JsonNode plan = send(session, "POST", "/api/plan/generate", Map.of("revision", active.path("revision").asLong()))
                .path("workspace").path("plan");
        assertThat(plan.path("basis").toString()).contains("训练前检查", "初始化与状态清理");
    }

    @Test
    void synced1900UsesAdvancedCandidatesAndManualLevelHasNoArtificialCeiling() throws Exception {
        MockHttpSession session = register();
        JsonNode initial = getJson(session, "/api/state");
        var profile = (com.fasterxml.jackson.databind.node.ObjectNode) initial.path("workspace").path("profile").deepCopy();
        profile.put("handle", "advanced_user");
        profile.put("level", 2400);
        profile.set("dailyMinutes", json.valueToTree(List.of(120,120,120,120,120,120,120)));
        send(session, "PUT", "/api/profile", Map.of("revision", initial.path("revision").asLong(), "profile", profile));
        long id = store.accountByName(initial.path("username").asText()).id();
        Models.SyncInfo info = new Models.SyncInfo();
        info.handle = "advanced_user";
        info.rating = 1900;
        info.syncedAt = java.time.Instant.now().toString();
        store.saveSync(id, info.handle, List.of(), info);
        var workspace = store.snapshot(id).workspace();
        assertThat(Planner.trainingLevel(workspace)).isEqualTo(1900);
        var pool = planner.candidates(id, workspace);
        // CF 题按评分带筛选；洛谷精选题没有评分，按人工资讯的等级区间进入候选。
        assertThat(pool).isNotEmpty().allSatisfy(problem ->
                assertThat(problem.rating == null || (problem.rating >= 1700 && problem.rating <= 2100)).isTrue());
        workspace.profile.manualLevel = true;
        assertThat(Planner.trainingLevel(workspace)).isEqualTo(2400);
    }

    @Test
    void aiDiagnosticsRequireBlindReviewAndArePrivateAndReplayable() throws Exception {
        MockHttpSession owner = register(), other = register();
        long user = (Long) owner.getAttribute("userId");
        var prior = store.snapshot(user);
        var w = prior.workspace();
        w.profile.handle = "must-never-send-this";
        w.profile.manualLevel = true;
        w.profile.level = 1937;
        w.assessments.add(new Assessment("history", "algorithms", 0, 1, "2026-01-01T00:00:00Z",
                List.of(new AssessmentItem("a-kmp", "KMP", 0, 1, false, 0, "PRIVATE-REVIEW")), List.of("KMP")));
        store.save(user, prior.revision(), w);
        var calls = new java.util.concurrent.CopyOnWriteArrayList<JsonNode>();
        var mode = new java.util.concurrent.atomic.AtomicReference<>("good");
        String key = "local-diagnostics-fixture";
        HttpServer provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                JsonNode request = json.readTree(raw);
                if (!("Bearer " + key).equals(exchange.getRequestHeaders().getFirst("Authorization")) ||
                        raw.contains("must-never-send-this") || raw.contains(key) || raw.contains("PRIVATE-REVIEW") ||
                        raw.contains("1937") || !request.path("model").asText().equals("private-model")) {
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
                JsonNode context = json.readTree(request.at("/messages/1/content").asText());
                calls.add(context);
                Object reply;
                if (context.path("kind").asText().equals("diagnostic-generate")) {
                    var tasks = context.get("tasks");
                    List<Object> draft = new ArrayList<>();
                    for (int i = 0; i < tasks.size(); i++) {
                        String topic = tasks.get(i).get("topic").asText();
                        String prompt = switch (mode.get()) {
                            case "repeat" -> "只改动一个数的相同题目是 " + i + " 吗？";
                            case "rename" -> "即使把当前专题改写成「" + topic + "」，下面哪个选项才是正确的？";
                            default -> mode.get() + "「" + topic + "」" + List.of("找出最小可行输入的必要条件是什么？",
                                    "重复出现的状态中应该丢弃哪个？","在什么前提下可以提前结束算法？","加入一个新元素后哪些信息要更新？",
                                    "当边权为负时哪一种推论将会失效？","这组数据用何种结构能在时限内完成？").get(i);
                        };
                        draft.add(Map.of("prompt",prompt, "topic",topic,
                                "options",List.of("第一项","第二项","第三项","第四项"),"answer",i%4,
                                "hints",List.of("先看输入边界","再列出可能状态","最后检验不变量"),
                                "explanation","只应在判分之后才显示的解释"));
                    }
                    reply = Map.of("questions",draft);
                } else {
                    var questions = context.path("questions");
                    List<Integer> answers = new ArrayList<>();
                    for (int i=0;i<questions.size();i++) {
                        var choices = questions.get(i).get("options");
                        int correct = json.convertValue(choices,List.class).indexOf(List.of("第一项","第二项","第三项","第四项").get(i%4));
                        answers.add(mode.get().equals("wrong") || mode.get().equals("partial") && i==1 ? -1 : correct);
                    }
                    reply = Map.of("answers",answers);
                }
                byte[] bytes = json.writeValueAsBytes(Map.of("choices",List.of(Map.of("message",
                        Map.of("content", json.writeValueAsString(reply))))));
                exchange.sendResponseHeaders(200,bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        provider.start();
        try {
            send(owner,"PUT","/api/settings/ai",Map.of("model","private-model","apiKey",key,
                    "baseUrl","http://127.0.0.1:"+provider.getAddress().getPort()+"/v1"));
            String url = "/api/learning/generate";
            Map<String,String> request = Map.of("route","algorithms","mode","review","after","a-kmp");
            var generated = send(owner,"POST",url,request).get("questions");
            assertThat(generated.size()).isEqualTo(6);
            assertThat(generated.toString()).doesNotContain(key,"只应在判分","answer","先看输入");
            assertThat(generated.at("/0/topic").asText()).isEqualTo("KMP");
            assertThat(calls).hasSize(2);
            assertThat(calls.get(0).at("/tasks/0/revisit").asBoolean()).isTrue();
            assertThat(calls.get(0).path("levelBand").asText()).isEqualTo("竞赛提高");
            assertThat(calls.get(1).path("kind").asText()).isEqualTo("diagnostic-review");
            assertThat(calls.get(1).toString()).doesNotContain("explanation","answer","先看输入","hint");
            assertThat(calls.get(1).at("/questions/0/options/0").asText()).isNotEqualTo("第一项");
            String id = generated.at("/0/id").asText();
            assertThat(getJson(owner,"/api/learning").at("/latest/algorithms").asText()).isEqualTo(id);
            assertThat(getJson(other,"/api/learning").get("latest").size()).isZero();
            assertThat(state(owner).toString()).doesNotContain("只应在判分");
            assertThat(catalog(owner, "?route=algorithms&focus="+id)).isEqualTo(generated);
            mvc.perform(get("/api/learning?focus="+id).session(other)).andExpect(status().isBadRequest());
            mvc.perform(post("/api/learning/hint").session(other).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("revision",0,"questionId",id)))).andExpect(status().isBadRequest());
            long revision = state(owner).get("revision").asLong();
            var hint = send(owner,"POST","/api/learning/hint",Map.of("questionId",id,"revision",revision));
            assertThat(hint.path("hint").asText()).isEqualTo("先看输入边界");
            var choices = new LinkedHashMap<String,Integer>();
            for(int i=5;i>=0;i--) choices.put(generated.get(i).get("id").asText(),i%4);
            mvc.perform(post("/api/learning/assessment").session(other).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("revision",0,"route","algorithms","answers",choices))))
                    .andExpect(status().isBadRequest());
            var assessment = send(owner,"POST","/api/learning/assessment",Map.of("revision",hint.at("/state/revision").asLong(),
                    "route","algorithms","answers",choices));
            assertThat(assessment.at("/result/correct").asInt()).isEqualTo(6);
            assertThat(assessment.at("/result/items/0/hintLevel").asInt()).isEqualTo(1);
            assertThat(assessment.at("/result/items/0/explanation").asText()).contains("只应在判分");
            assertThat(calls).hasSize(2);
            for (String failure : List.of("repeat","rename","wrong")) {
                mode.set(failure);
                mvc.perform(post(url).session(owner).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(request))).andExpect(status().isUnprocessableEntity());
                assertThat(getJson(owner, "/api/learning").at("/latest/algorithms").asText()).isEqualTo(id);
            }
            assertThat(calls).hasSize(6); // Near-duplicates never incur a second model call.
            mode.set("partial");
            var replacement = send(owner,"POST",url,Map.of("route","algorithms","mode","explore","after",id)).get("questions");
            assertThat(replacement.at("/5/source").asText()).isEqualTo("local");
            assertThat(replacement.at("/4/source").asText()).isEqualTo("ai");
            assertThat(catalog(owner,"?route=algorithms&focus="+id)).isEqualTo(generated);
            assertThat(calls.get(6).get("tasks").toString()).doesNotContain("\"revisit\":true");
            mvc.perform(post(url).session(other).contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(Map.of("route","algorithms","mode","explore","after",id))))
                    .andExpect(status().isBadRequest());
            assertThat(calls).hasSize(8);
        } finally {
            provider.stop(0);
        }
    }

    @Test
    void diagnosticSheetsRotateWithoutLosingAnEarlierSubmissionOrItsHints() throws Exception {
        MockHttpSession session = register();
        var first = catalog(session, "");
        var next = catalog(session, "?route=foundation&after=f-loop");
        assertThat(next.size()).isEqualTo(6);
        for (int i = 0; i < next.size(); i++) {
            assertThat(next.get(i).get("prompt")).isNotEqualTo(first.get(i).get("prompt"));
            assertThat(next.get(i).has("answer")).isFalse();
            assertThat(next.get(i).has("explanation")).isFalse();
        }
        String id = next.get(0).get("id").asText();
        JsonNode hinted = send(session, "POST", "/api/learning/hint", Map.of("revision", 0, "questionId", id));
        assertThat(hinted.get("hint").asText()).isNotBlank();
        long rev = hinted.at("/state/revision").asLong();
        var later = catalog(session, "?route=foundation");
        assertThat(later.get(0).get("id").asText()).isNotEqualTo(id);

        // Even if a second tab has moved on, the first one may still submit its exact sheet.
        var bank = new LearningQuestions(json.readValue(new org.springframework.core.io.ClassPathResource("questions.json")
                .getInputStream(), new com.fasterxml.jackson.core.type.TypeReference<>() {}));
        Map<String, Integer> answers = new LinkedHashMap<>();
        for (int i = next.size() - 1; i >= 0; i--) {
            var q = bank.question(next.get(i).get("id").asText());
            answers.put(q.id(), q.answer());
        }
        var mixed = new LinkedHashMap<>(answers);
        mixed.remove(id);
        mixed.put("f-loop", 1);
        mvc.perform(post("/api/learning/assessment").session(session).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("revision",rev, "route","foundation", "answers",mixed))))
                .andExpect(status().isBadRequest());
        var result = send(session,"POST","/api/learning/assessment",
                Map.of("revision",rev, "route","foundation", "answers",answers));
        assertThat(result.at("/result/correct").asInt()).isEqualTo(6);
        assertThat(result.at("/result/items/0/questionId").asText()).isEqualTo(id);
        assertThat(result.at("/result/items/0/hintLevel").asInt()).isEqualTo(1);
        assertThat(result.at("/state/workspace/learningHints").size()).isZero();
        assertThat(catalog(session, "?route=foundation&focus="+id)).isEqualTo(next);
        mvc.perform(get("/api/learning?focus=unknown").session(session)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/learning?route=algorithms&focus="+id).session(session)).andExpect(status().isBadRequest());
        assertThat(catalog(register(), "").get(0)).isEqualTo(first.get(0));
    }

    private JsonNode catalog(MockHttpSession session, String query) throws Exception {
        var response = mvc.perform(get("/api/learning"+query).session(session)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).get("questions");
    }

    @Test
    void everyDiagnosticSheetHasDistinctQuestionsAndStableAnswers() throws Exception {
        try (var input = new org.springframework.core.io.ClassPathResource("questions.json").getInputStream()) {
            var bank = new LearningQuestions(json.readValue(input, new com.fasterxml.jackson.core.type.TypeReference<>() {}));
            var ids = new HashSet<String>();
            var prompts = new HashSet<String>();
            for (String route : LearningQuestions.ROUTES) {
                for (int n = 0; n < LearningQuestions.SET_COUNT; n++) {
                    var sheet = bank.sheet(route, n);
                    assertThat(sheet).hasSize(6);
                    for (var q : sheet) {
                        assertThat(ids.add(q.id())).as(q.id()).isTrue();
                        assertThat(prompts.add(q.prompt())).as(q.prompt()).isTrue();
                        assertThat(q.options()).hasSize(4).doesNotHaveDuplicates();
                        assertThat(q.answer()).isBetween(0, 3);
                        assertThat(q.hints()).hasSize(3).allSatisfy(h -> assertThat(h).isNotBlank());
                        assertThat(q.explanation()).isNotBlank();
                        assertThat(bank.setOf(q)).isEqualTo(n);
                        assertThat(bank.question(LearningQuestions.originalId(q.id())).topic()).isEqualTo(q.topic());
                    }
                }
            }
        }
    }

    @Test
    void diagnosisTracksHintUseAndChallengesVerifyCounterexamples() throws Exception {
        MockHttpSession session=register();
        JsonNode catalog=json.readTree(mvc.perform(get("/api/learning").session(session)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(catalog.path("questions").size()).isEqualTo(12);
        assertThat(catalog.path("questions").path(0).has("answer")).isFalse();
        JsonNode hinted=send(session,"POST","/api/learning/hint",Map.of("revision",0,"questionId","f-complexity"));
        JsonNode assessed=send(session,"POST","/api/learning/assessment",Map.of("revision",hinted.path("state").path("revision").asLong(),"route","foundation","answers",Map.of("f-loop",1,"f-empty",0,"f-function",2,"f-complexity",1,"f-prefix",0,"f-binary",1)));
        assertThat(assessed.path("result").path("correct").asInt()).isEqualTo(6);
        assertThat(assessed.path("result").path("items").path(3).path("hintLevel").asInt()).isEqualTo(1);
        assertThat(assessed.path("state").path("workspace").path("learningHints").size()).isZero();
        JsonNode binary=send(session,"POST","/api/learning/challenge",Map.of("revision",assessed.path("state").path("revision").asLong(),"challengeId","binary","numbers",List.of(3),"target",3,"fix",1,"explanation","闭区间需要检查最后的位置"));
        assertThat(binary.path("result").path("counterexample").asBoolean()).isTrue();
        assertThat(binary.path("result").path("buggyOutput").asText()).isEqualTo("false");
        assertThat(binary.path("result").path("referenceOutput").asText()).isEqualTo("true");
        JsonNode overflow=send(session,"POST","/api/learning/challenge",Map.of("revision",binary.path("state").path("revision").asLong(),"challengeId","overflow","numbers",List.of(1000000000,1000000000,1000000000),"fix",0,"explanation","总和超出32位有符号整数范围"));
        assertThat(overflow.path("result").path("referenceOutput").asText()).isEqualTo("3000000000");
        assertThat(overflow.path("result").path("correctFix").asBoolean()).isTrue();
        assertThat(state(register()).path("workspace").path("challenges").size()).isZero();
    }

    @Test
    void syncMergesWindowsAndRefreshesRejudgedVerdicts() throws Exception {
        MockHttpSession session = register();
        JsonNode initial = state(session);
        JsonNode profile = initial.path("workspace").path("profile").deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) profile).put("handle", "sample_user");
        send(session, "PUT", "/api/profile", Map.of("revision", 0, "profile", profile));
        long userId = store.accountByName(initial.path("username").asText()).id();
        store.saveSync(userId, "sample_user", List.of(new Models.Submission(1,"CF-1-A","OK",1), new Models.Submission(2,"CF-1-B","OK",2)), new Models.SyncInfo());
        store.saveSync(userId, "sample_user", List.of(new Models.Submission(1,"CF-1-A","WRONG_ANSWER",1), new Models.Submission(3,"CF-1-C","OK",3)), new Models.SyncInfo());
        assertThat(store.solved(userId, "SAMPLE_USER")).containsExactlyInAnyOrder("CF-1-B", "CF-1-C");
        assertThat(store.snapshot(userId).workspace().sync.submissionCount).isEqualTo(3);
    }

    @Test
    void stateRequiresAuthenticationAndAccountsAreIsolated() throws Exception {
        mvc.perform(get("/api/state")).andExpect(status().isUnauthorized());
        MockHttpSession first = register();
        MockHttpSession second = register();
        JsonNode firstState = state(first);
        JsonNode profile = firstState.path("workspace").path("profile").deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) profile).put("name", "first-user");
        send(first, "PUT", "/api/profile", Map.of("revision", firstState.path("revision").asLong(), "profile", profile));
        assertThat(state(first).path("workspace").path("profile").path("name").asText()).isEqualTo("first-user");
        // 新账号默认昵称取用户名，两个账号的昵称因此不会都停留在“新同学”。
        assertThat(state(second).path("workspace").path("profile").path("name").asText())
                .isEqualTo(state(second).path("username").asText())
                .isNotEqualTo("first-user");
    }

    @Test
    void staleWriteFailsAndGeneratedTasksFitBudgets() throws Exception {
        MockHttpSession session = register();
        JsonNode initial = state(session);
        long revision = initial.path("revision").asLong();
        JsonNode generated = send(session, "POST", "/api/plan/generate", Map.of("revision", revision));
        mvc.perform(post("/api/plan/generate").session(session).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("revision", revision))))
                .andExpect(status().isConflict());
        JsonNode plan = generated.path("workspace").path("plan");
        Set<String> seen = new HashSet<>();
        int[] totals = new int[7];
        Set<String> candidates = new HashSet<>();
        generated.path("problems").forEach(problem -> candidates.add(problem.path("id").asText()));
        for (JsonNode task : plan.path("tasks")) {
            assertThat(seen.add(task.path("problemId").asText())).isTrue();
            assertThat(candidates).contains(task.path("problemId").asText());
            totals[task.path("day").asInt()] += task.path("minutes").asInt();
        }
        for (int day = 0; day < 7; day++) assertThat(totals[day]).isLessThanOrEqualTo(plan.path("dailyMinutes").path(day).asInt());
    }

    @Test
    void proposalAcceptanceAndUndoPreserveFeedbackAndSolvedExclusion() throws Exception {
        MockHttpSession session = register();
        JsonNode generated = send(session, "POST", "/api/plan/generate", Map.of("revision", 0));
        // Explicitly provide time on every day so this scenario works on weekends too.
        if (generated.path("workspace").path("plan").path("tasks").isEmpty()) {
            JsonNode profile = generated.path("workspace").path("profile").deepCopy();
            ((com.fasterxml.jackson.databind.node.ObjectNode) profile).set("dailyMinutes", json.valueToTree(List.of(90,90,90,90,90,90,90)));
            generated = send(session, "PUT", "/api/profile", Map.of("revision", generated.path("revision").asLong(), "profile", profile));
            generated = send(session, "POST", "/api/plan/generate", Map.of("revision", generated.path("revision").asLong()));
        }
        JsonNode task = generated.path("workspace").path("plan").path("tasks").path(0);
        JsonNode reviewed = send(session, "POST", "/api/feedback", Map.of("revision", generated.path("revision").asLong(), "taskId", task.path("id").asText(), "outcome", "independent", "minutes", 47, "note", "边界已理解"));
        JsonNode proposed = send(session, "POST", "/api/plan/proposal", Map.of("revision", reviewed.path("revision").asLong(), "instruction", "每天30分钟"));
        JsonNode proposal = proposed.path("workspace").path("proposal");
        assertThat(proposal.path("plan").path("dailyMinutes").path(5).asInt()).isEqualTo(30);
        JsonNode accepted = send(session, "POST", "/api/plan/accept", Map.of("revision", proposed.path("revision").asLong(), "proposalId", proposal.path("id").asText()));
        JsonNode undone = send(session, "POST", "/api/plan/undo", Map.of("revision", accepted.path("revision").asLong()));
        assertThat(undone.path("workspace").path("feedback").size()).isEqualTo(1);
        assertThat(undone.path("workspace").path("feedback").path(0).path("minutes").asInt()).isEqualTo(47);
        assertThat(undone.path("workspace").path("plan").path("version").asInt()).isGreaterThan(accepted.path("workspace").path("plan").path("version").asInt());
        assertThat(undone.path("solvedIds").toString()).contains(task.path("problemId").asText());
    }

    @Test
    void foreignTaskAndInvalidProfileAreRejected() throws Exception {
        MockHttpSession session = register();
        JsonNode generated = send(session, "POST", "/api/plan/generate", Map.of("revision", 0));
        mvc.perform(post("/api/feedback").session(session).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("revision", generated.path("revision").asLong(), "taskId", "foreign-task", "outcome", "independent", "minutes", 20, "note", ""))))
                .andExpect(status().isNotFound());
        JsonNode profile = generated.path("workspace").path("profile").deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) profile).set("dailyMinutes", json.valueToTree(List.of(-1,60,60,60,60,60,60)));
        mvc.perform(put("/api/profile").session(session).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("revision", generated.path("revision").asLong(), "profile", profile))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void feedbackBecomesMemoryAndPlanCitesIt() throws Exception {
        MockHttpSession session = register();
        JsonNode generated = seedPlan(session);
        JsonNode task = generated.path("workspace").path("plan").path("tasks").path(0);
        JsonNode reviewed = send(session, "POST", "/api/feedback", Map.of("revision", generated.path("revision").asLong(),
                "taskId", task.path("id").asText(), "outcome", "editorial", "minutes", 55,
                "note", "又是二分边界写错，最后还超时了"));

        JsonNode memory = getJson(session, "/api/memory");
        String statements = memory.path("observations").toString();
        assertThat(statements).contains("边界");
        assertThat(memory.path("events").size()).isGreaterThan(0);

        JsonNode regenerated = send(session, "POST", "/api/plan/generate", Map.of("revision", reviewed.path("revision").asLong()));
        assertThat(regenerated.path("workspace").path("plan").path("basis").size()).isGreaterThan(0);
    }

    @Test
    void memoryCanBeCorrectedAndDisabled() throws Exception {
        MockHttpSession session = register();
        JsonNode generated = seedPlan(session);
        JsonNode task = generated.path("workspace").path("plan").path("tasks").path(0);
        send(session, "POST", "/api/feedback", Map.of("revision", generated.path("revision").asLong(),
                "taskId", task.path("id").asText(), "outcome", "stuck", "minutes", 70, "note", "边界完全没想清楚"));

        JsonNode memory = getJson(session, "/api/memory");
        String id = memory.path("observations").path(0).path("id").asText();
        assertThat(id).isNotBlank();

        JsonNode corrected = json.readTree(mvc.perform(patch("/api/memory/" + id).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("statement", "边界判断需要回看模板", "active", false))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        JsonNode item = null;
        for (JsonNode candidate : corrected.path("observations")) {
            if (id.equals(candidate.path("id").asText())) { item = candidate; break; }
        }
        assertThat(item).as("停用后的观察必须仍然留在列表里，供面板整表刷新").isNotNull();
        assertThat(item.path("active").asBoolean()).isFalse();
        assertThat(item.path("statement").asText()).isEqualTo("边界判断需要回看模板");

        JsonNode restored = json.readTree(mvc.perform(patch("/api/memory/" + id).session(session)
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("active", true))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(restored.path("observations").size()).isGreaterThan(1);
        assertThat(restored.path("observations").toString()).contains("边界判断需要回看模板");
    }

    @Test
    void profileModelReportsLevelSamplesAndEvidence() throws Exception {
        MockHttpSession session = register();
        JsonNode generated = seedPlan(session);
        JsonNode task = generated.path("workspace").path("plan").path("tasks").path(0);
        send(session, "POST", "/api/feedback", Map.of("revision", generated.path("revision").asLong(),
                "taskId", task.path("id").asText(), "outcome", "independent", "minutes", 28, "note", "独立完成，注意了边界"));

        JsonNode model = getJson(session, "/api/profile/model");
        assertThat(model.path("samples").asInt()).isEqualTo(1);
        assertThat(model.path("summary").asText()).isNotBlank();
        JsonNode scored = null;
        for (JsonNode topic : model.path("topics")) {
            if (topic.path("samples").asInt() > 0) { scored = topic; break; }
        }
        assertThat(scored).isNotNull();
        assertThat(scored.path("evidence").size()).isGreaterThan(0);
        assertThat(scored.path("independentRate").asDouble()).isEqualTo(1.0);
    }

    @Test
    void codeReviewFindsOverflowAndPersistsHistory() throws Exception {
        MockHttpSession session = register();
        String code = String.join("\n",
                "#include <bits/stdc++.h>",
                "using namespace std;",
                "int a[1005];",
                "int main() {",
                "  int l = 1, r = 2000000000;",
                "  while (l < r) {",
                "    int mid = (l + r) / 2;",
                "    if (a[mid] < 3) l = mid + 1; else r = mid;",
                "  }",
                "  return 0;",
                "}");
        JsonNode review = send(session, "POST", "/api/code/review",
                Map.of("problemId", "CF-706-B", "files", List.of(Map.of("name", "main.cpp", "content", code))));
        assertThat(review.path("engine").asText()).isEqualTo("rules");
        assertThat(review.path("findings").toString()).contains("溢出");
        assertThat(review.path("files").path(0).path("lines").asInt()).isEqualTo(11);

        JsonNode history = getJson(session, "/api/code/review");
        assertThat(history.size()).isEqualTo(1);
        assertThat(history.path(0).path("findings").size()).isGreaterThan(0);

        JsonNode memory = getJson(session, "/api/memory");
        assertThat(memory.path("observations").toString()).contains("代码审查");
    }

    @Test
    void codeReviewRejectsOversizedSubmission() throws Exception {
        MockHttpSession session = register();
        String big = "int main(){}" + "a".repeat(21000);
        mvc.perform(post("/api/code/review").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("files", List.of(Map.of("name", "big.cpp", "content", big))))))
                .andExpect(status().isBadRequest());
    }

    /** 保证测试当天（含周末）也能排出至少一个任务。 */
    @Test
    void practiceResumesFiltersSubmissionsAndNeverCountsHintedAcAsIndependent() throws Exception {
        MockHttpSession session = register();
        JsonNode profile = state(session).path("workspace").path("profile").deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode)profile).put("handle", "PracticeHandle");
        ((com.fasterxml.jackson.databind.node.ObjectNode)profile).set("dailyMinutes", json.valueToTree(List.of(90,90,90,90,90,90,90)));
        JsonNode updated = send(session, "PUT", "/api/profile", Map.of("revision", 0, "profile", profile));
        JsonNode generated = send(session, "POST", "/api/plan/generate", Map.of("revision", updated.path("revision").asLong()));
        JsonNode task = generated.path("workspace").path("plan").path("tasks").path(0);
        String id = task.path("id").asText(), problemId = task.path("problemId").asText();
        String path = "/api/practice/" + id;
        JsonNode started = send(session, "POST", "/api/practice", Map.of("taskId", id));
        assertThat(started.path("canSync").asBoolean()).isTrue();
        long startedAt = started.path("practice").path("startedAt").asLong();
        assertThat(getJson(session, path).path("practice").path("startedAt").asLong()).isEqualTo(startedAt);
        assertThat(send(session, "POST", "/api/practice", Map.of("taskId", id)).path("practice").path("startedAt").asLong()).isEqualTo(startedAt);
        mvc.perform(get(path).session(register())).andExpect(status().isNotFound());
        JsonNode blankDraft = send(session, "POST", path + "/review-draft", Map.of("useModel", true));
        assertThat(blankDraft.path("engine").asText()).isEqualTo("no_evidence");
        assertThat(blankDraft.path("mistakeNote").asText()).isEmpty();

        JsonNode hinted = send(session, "POST", path + "/hints", Map.of("kind","WA","shown",0));
        assertThat(hinted.path("practice").path("hints").size()).isEqualTo(1);
        assertThat(send(session,"POST",path + "/hints",Map.of("kind","WA","shown",0)).path("practice").path("hints").size()).isEqualTo(1);
        JsonNode snippet = send(session, "POST", path + "/snippet", Map.of("code", "int secretPayload = (left + right) / 2;"));
        assertThat(snippet.path("prompt").asText()).contains("第 1 行");
        assertThat(getJson(session, path).toString()).doesNotContain("secretPayload");

        long user = (Long) session.getAttribute("userId");
        // Move the start into the past to make the test deterministic down to CF's second precision.
        Snapshot snap = store.snapshot(user);
        var practice = snap.workspace().practices.get(id);
        practice.startedAt -= 10000;
        long second = practice.startedAt / 1000;
        store.save(user, snap.revision(), snap.workspace());
        SyncInfo info = new SyncInfo();
        info.handle = "PracticeHandle";
        info.syncedAt = java.time.Instant.now().toString();
        store.saveSync(user, "PracticeHandle", List.of(
                new Submission(1001, problemId, "OK", second - 1),
                new Submission(1002, problemId, "OK", second),
                new Submission(1003, problemId, "WRONG_ANSWER", second + 1),
                new Submission(1004, problemId, "OK", second + 2)), info);
        JsonNode known = getJson(session, path);
        assertThat(known.path("submissions").size()).isEqualTo(2);
        assertThat(known.path("submissions").path(0).path("id").asLong()).isEqualTo(1003);
        JsonNode fallback = send(session, "POST", path + "/review-draft", Map.of("useModel", false));
        assertThat(fallback.path("engine").asText()).isEqualTo("rules");
        assertThat(fallback.at("/evidence/verdictCounts/WA").asInt()).isEqualTo(1);
        assertThat(fallback.at("/evidence/verdictCounts/AC").asInt()).isEqualTo(1);
        assertThat(fallback.path("mistakeNote").asText()).contains("具体原因未确认");
        assertThat(fallback.path("nextCheck").asText()).contains("手算预期输出");
        var form = Map.of("result","unknown","externalHelp","none","minutes",24,"note","下次先测最后一个位置");
        JsonNode done = send(session, "POST", path + "/finish", form);
        assertThat(done.path("practice").path("source").asText()).isEqualTo("codeforces");
        assertThat(done.path("practice").path("assistance").asText()).isEqualTo("used");
        mvc.perform(post(path + "/review-draft").session(session).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict());
        assertThat(send(session, "POST", path + "/finish", form).path("practice").path("feedbackId")).isEqualTo(done.path("practice").path("feedbackId"));
        JsonNode feedback = state(session).path("workspace").path("feedback");
        assertThat(feedback.size()).isEqualTo(1);
        assertThat(feedback.path(0).path("outcome").asText()).isEqualTo("assisted");
    }


    @Test
    void practiceReviewUsesOnlyConfirmedCauseForMemoryProfileAndPlanning() throws Exception {
        for (boolean confirmed : List.of(false, true)) {
            MockHttpSession session = register();
            JsonNode profile = state(session).at("/workspace/profile").deepCopy();
            ((com.fasterxml.jackson.databind.node.ObjectNode) profile).set("dailyMinutes", json.valueToTree(List.of(90,90,90,90,90,90,90)));
            JsonNode updated = send(session, "PUT", "/api/profile", Map.of("revision", 0, "profile", profile));
            JsonNode generated = send(session, "POST", "/api/plan/generate", Map.of("revision", updated.path("revision").asLong()));
            String taskId = generated.at("/workspace/plan/tasks/0/id").asText();
            String path = "/api/practice/" + taskId;
            send(session, "POST", "/api/practice", Map.of("taskId", taskId));
            Map<String, Object> form = new java.util.HashMap<>(Map.of(
                    "result", "not_passed", "externalHelp", "used", "minutes", 20,
                    "mistakeNote", "待核对：可能漏了边界", "note", "下次先手算最小边界输入"));
            String cause = "用 n=1 复现，确认遗漏单元素边界";
            if (confirmed) form.put("confirmedCause", cause);
            send(session, "POST", path + "/finish", form);
            JsonNode saved = getJson(session, path).path("savedReview");
            assertThat(saved.path("mistakeNote").asText()).isEqualTo(form.get("mistakeNote"));
            assertThat(saved.path("nextCheck").asText()).isEqualTo(form.get("note"));
            assertThat(saved.path("confirmedCause").asText()).isEqualTo(confirmed ? cause : "");
            JsonNode record = state(session).at("/workspace/feedback/0");
            assertThat(record.path("causes").size()).isEqualTo(confirmed ? 1 : 0);
            if (confirmed) assertThat(record.at("/causes/0").asText()).isEqualTo("边界");
            JsonNode observations = getJson(session, "/api/memory").path("observations");
            var errors = new java.util.ArrayList<JsonNode>();
            observations.forEach(o -> { if ("error_pattern".equals(o.path("kind").asText())) errors.add(o); });
            assertThat(errors).hasSize(confirmed ? 1 : 0);
            if (confirmed) assertThat(errors.get(0).path("detail").asText()).contains(cause);
            JsonNode mistakes = getJson(session, "/api/profile/model").path("recurringMistakes");
            assertThat(mistakes.size()).isEqualTo(confirmed ? 1 : 0);
            if (confirmed) assertThat(mistakes.at("/0/name").asText()).isEqualTo("边界与空输入");
            JsonNode modelInput = json.valueToTree(AiCoach.planningFeedback(json.treeToValue(record, Models.Feedback.class)));
            assertThat(modelInput.has("note")).isFalse();
            assertThat(modelInput.has("mistakeNote")).isFalse();
            assertThat(modelInput.path("confirmedCause").asText()).isEqualTo(confirmed ? cause : "");
        }
    }

    @Test
    void demoQuickReviewCanBeSavedAndEditedWithUnlinkedHistory() throws Exception {
        MockHttpSession s = new MockHttpSession();
        var before = getJson(s, "/api/bootstrap");
        var history = before.at("/workspace/feedback");
        assertThat(history.findValues("taskId").stream().anyMatch(JsonNode::isNull)).isTrue();
        String id = before.at("/workspace/plan/tasks/2/id").asText();
        for (int minutes : List.of(20, 31)) {
            send(s, "POST", "/api/feedback", Map.of("revision", state(s).path("revision").asLong(),
                    "taskId", id, "outcome", "editorial", "minutes", minutes, "note", "边界判断出错"));
            var saved = state(s).at("/workspace/feedback");
            assertThat(saved.size()).isEqualTo(history.size() + 1);
            for (int i = 0; i < history.size(); i++) assertThat(saved.get(i)).isEqualTo(history.get(i));
            assertThat(saved.get(history.size()).path("minutes").asInt()).isEqualTo(minutes);
        }
    }

    @Test
    void quickReviewPersistsNotesAndSelectedMistakesAsCauses() throws Exception {
        for (boolean chip : List.of(true, false)) {
            var s = register();
            var plan = seedPlan(s);
            send(s, "POST", "/api/feedback", Map.of("revision", plan.path("revision").asLong(),
                    "taskId", plan.at("/workspace/plan/tasks/0/id").asText(), "outcome", "stuck", "minutes", 25,
                    "note", chip ? "" : "二分边界判断错误", "mistakeNote", chip ? "边界条件 / 特判遗漏" : ""));
            assertThat(state(s).at("/workspace/feedback/0/causes").toString()).contains("边界");
            assertThat(getJson(s, "/api/memory").path("observations").toString()).contains("边界");
        }
    }

    private JsonNode seedPlan(MockHttpSession session) throws Exception {
        JsonNode generated = send(session, "POST", "/api/plan/generate", Map.of("revision", 0));
        if (generated.path("workspace").path("plan").path("tasks").isEmpty()) {
            JsonNode profile = generated.path("workspace").path("profile").deepCopy();
            ((com.fasterxml.jackson.databind.node.ObjectNode) profile).set("dailyMinutes", json.valueToTree(List.of(90, 90, 90, 90, 90, 90, 90)));
            generated = send(session, "PUT", "/api/profile", Map.of("revision", generated.path("revision").asLong(), "profile", profile));
            generated = send(session, "POST", "/api/plan/generate", Map.of("revision", generated.path("revision").asLong()));
        }
        assertThat(generated.path("workspace").path("plan").path("tasks").size()).isGreaterThan(0);
        return generated;
    }

    private JsonNode getJson(MockHttpSession session, String path) throws Exception {
        return json.readTree(mvc.perform(get(path).session(session)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private MockHttpSession register() throws Exception {
        MockHttpSession session = new MockHttpSession();
        send(session, "POST", "/api/auth/register", Map.of("username", "u_" + UUID.randomUUID().toString().replace("-", "").substring(0,12), "password", "testing-pass123"));
        return session;
    }

    private JsonNode state(MockHttpSession session) throws Exception {
        return json.readTree(mvc.perform(get("/api/state").session(session)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }

    private JsonNode send(MockHttpSession session, String method, String path, Object body) throws Exception {
        var builder = method.equals("PUT") ? put(path) : post(path);
        return json.readTree(mvc.perform(builder.session(session).contentType(MediaType.APPLICATION_JSON).characterEncoding("UTF-8").content(json.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }
}
