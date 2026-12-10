package cn.xunlian;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class JudgeAndHintTest {
    private static final String ECHO = """
            #include <cstdio>
            int main() { int n; if (std::scanf("%d", &n) != 1) return 3; std::printf("%d  \\t", n); }
            """;
    private static final String PROBLEM = "CF-4-A";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        Path testDir = Path.of("target", "judge-hint-" + UUID.randomUUID()).toAbsolutePath();
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + testDir + ".db?journal_mode=WAL&busy_timeout=5000");
        registry.add("xunlian.ai-settings-directory", () -> testDir + "-ai");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CoachStore store;
    @Autowired CodeReviewer reviewer;
    @Autowired JdbcTemplate db;

    @Test
    void compilerStatusRequiresALocalAuthenticatedSessionAndAllowsDemo() throws Exception {
        mvc.perform(get("/api/judge/status")).andExpect(status().isUnauthorized());
        MockHttpSession session = demo();
        for (String loopback : List.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1")) {
            JsonNode status = ok(get("/api/judge/status").session(session).with(request -> {
                request.setRemoteAddr(loopback);
                return request;
            }));
            assertCompiler(status);
        }
        mvc.perform(get("/api/judge/history").session(session).with(request -> {
            request.setRemoteAddr("192.0.2.9");
            return request;
        })).andExpect(status().isForbidden());
    }

    @Test
    void remoteRunIsForbiddenAndLocalValidationRejectsOversizedUtf8Input() throws Exception {
        MockHttpSession session = demo();
        var request = new LocalJudgeService.RunRequest(ECHO, null, null, null, null,
                List.of(new LocalJudgeService.TestCase("1", "1")));
        mvc.perform(body(post("/api/judge/run").session(session).with(remote -> {
            remote.setRemoteAddr("192.0.2.9");
            remote.addHeader("X-Forwarded-For", "127.0.0.1");
            return remote;
        }), request)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("本地判题与对拍仅限本机访问"));

        String input = "界".repeat(22000);
        mvc.perform(body(post("/api/judge/run").session(session),
                Map.of("code", ECHO, "cases", List.of(Map.of("input", input)))))
                .andExpect(status().isBadRequest());
        assertThat(ok(get("/api/judge/history").session(session))).isEmpty();
    }

    @Test
    void judgeReturnsAcWaAndRanWithNormalizedOutputAndIsolatedHistory() throws Exception {
        MockHttpSession session = demo();
        requireCompiler(session);
        JsonNode accepted = run(session, ECHO, 2000, new LocalJudgeService.TestCase("7", "7\r\n\t\r\n"));
        assertThat(accepted.path("verdict").asText()).isEqualTo("AC");
        assertThat(accepted.path("passedCount").asInt()).isEqualTo(1);
        assertThat(accepted.at("/cases/0/stdout").asText()).isEqualTo("7  \t");

        JsonNode wrong = run(session, ECHO, 2000, new LocalJudgeService.TestCase("3", "4"),
                new LocalJudgeService.TestCase("5", "5"));
        assertThat(wrong.path("verdict").asText()).isEqualTo("WA");
        assertThat(wrong.path("passedCount").asInt()).isEqualTo(1);
        assertThat(wrong.at("/cases/0/message").asText()).contains("第 1 行", "「4」", "「3」");

        JsonNode custom = run(session, ECHO, 2000, new LocalJudgeService.TestCase("8", null));
        assertThat(custom.path("verdict").asText()).isEqualTo("RAN");
        JsonNode history = ok(get("/api/judge/history").session(session));
        assertThat(history).hasSize(3);
        assertThat(history.get(0).path("verdict").asText()).isEqualTo("RAN");
        assertThat(history.get(0).path("problemId").asText()).isEqualTo(PROBLEM);
        assertThat(history.get(0).path("taskId").asText()).isEqualTo("test-task");
        assertThat(ok(get("/api/judge/history").session(demo()))).isEmpty();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM training_events WHERE user_id=? AND type='judge'", Integer.class,
                session.getAttribute("userId"))).isEqualTo(3);
    }

    @Test
    void judgeReturnsCeTleAndReAndBoundsBothOutputPipes() throws Exception {
        MockHttpSession session = demo();
        requireCompiler(session);
        var testCase = new LocalJudgeService.TestCase("", "1");
        JsonNode compileError = run(session, "int main() { does_not_exist(); }", 2000, testCase);
        assertThat(compileError.path("verdict").asText()).isEqualTo("CE");
        assertThat(compileError.path("compileOutput").asText()).contains("does_not_exist").hasSizeLessThanOrEqualTo(4000);
        assertThat(compileError.path("maxTimeMs").asInt()).isZero();
        assertThat(compileError.path("totalCount").asInt()).isEqualTo(1);
        assertThat(compileError.path("cases")).isEmpty();

        var unreadInput = new LocalJudgeService.TestCase("x".repeat(65536), "1");
        JsonNode slow = run(session, "int main() { volatile unsigned long long n = 0; for (;;) ++n; }", 200, unreadInput);
        assertThat(slow.path("verdict").asText()).isEqualTo("TLE");
        assertThat(slow.path("maxTimeMs").asInt()).isGreaterThanOrEqualTo(200);

        JsonNode crashed = run(session, """
                #include <cstdio>
                int main() {
                    for (int i=0;i<70000;++i) { std::putchar('a'); std::fputc('b', stderr); }
                    return 9;
                }
                """, 3000, testCase);
        assertThat(crashed.path("verdict").asText()).isEqualTo("RE");
        assertThat(crashed.at("/cases/0/exitCode").asInt()).isEqualTo(9);
        assertThat(crashed.at("/cases/0/stdout").asText()).hasSize(65536);
        assertThat(crashed.at("/cases/0/stderr").asText()).hasSize(65536);
        assertThat(crashed.at("/cases/0/outputTruncated").asBoolean()).isTrue();
    }

    @Test
    void stressReportsTheExactCounterexampleAndStaticDiagnosis() throws Exception {
        MockHttpSession session = demo();
        requireCompiler(session);
        String generator = """
                #include <cstdio>
                #include <cstdlib>
                int main(int argc, char** argv) {
                    long long seed;
                    if (argc != 2 || std::scanf("%lld", &seed) != 1 || seed != std::atoll(argv[1])) return 2;
                    std::printf("1");
                }
                """;
        String fast = """
                #include <cstdio>
                int main() {
                    int n; if (std::scanf("%d", &n) != 1) return 3;
                    long long mask = 1 << n;
                    std::printf("%d", n == 1 ? 0 : n + (mask == 0));
                }
                """;
        JsonNode result = ok(body(post("/api/judge/stress").session(session),
                new LocalJudgeService.StressRequest(ECHO.replace("%d  \\t", "%d"), fast, generator, PROBLEM, 3, 2000)));
        assertThat(result.path("verdict").asText()).isEqualTo("WA");
        assertThat(result.path("roundsCompleted").asInt()).isEqualTo(1);
        assertThat(result.path("totalRounds").asInt()).isEqualTo(3);
        assertThat(result.path("failingInput").asText()).isEqualTo("1");
        assertThat(result.path("bruteOutput").asText()).isEqualTo("1");
        assertThat(result.path("fastOutput").asText()).isEqualTo("0");
        assertThat(result.path("diagnosis").asText()).contains("单元素", "32 位");
        assertThat(result.path("engine").asText()).isEqualTo("rules");
        assertThat(ok(get("/api/judge/history").session(session)).at("/0/mode").asText()).isEqualTo("stress");
    }

    @Test
    void hintsProgressFromOneToFourAndFeedbackUsesTheLevelAtSubmission() throws Exception {
        MockHttpSession session = demo();
        long userId = (long) session.getAttribute("userId");
        var snapshot = store.snapshot(userId);
        Models.Task task = new Models.Task();
        task.id = "hint-feedback-task";
        task.problemId = PROBLEM;
        task.minutes = 10;
        snapshot.workspace().plan.tasks.add(task);
        store.save(userId, snapshot.revision(), snapshot.workspace());

        JsonNode initial = ok(get("/api/hints/" + PROBLEM).session(session));
        assertHint(initial, 0, "independent");
        mvc.perform(body(post("/api/hints/request").session(session), Map.of("problemId", PROBLEM, "level", 2)))
                .andExpect(status().isBadRequest());
        JsonNode one = ok(body(post("/api/hints/request").session(session), Map.of("problemId", PROBLEM, "taskId", task.id)));
        assertHint(one, 1, "independent");
        assertThat(one.at("/levels/0/content").asText()).contains("输入", "输出");
        assertThat(ok(body(post("/api/hints/request").session(session),
                Map.of("problemId", PROBLEM, "level", 1)))).isEqualTo(one);
        assertHint(stream(session).state, 2, "independent");
        assertHint(ok(body(post("/api/hints/request").session(session), Map.of("problemId", PROBLEM, "level", 3))), 3, "editorial");

        JsonNode saved = ok(body(post("/api/feedback").session(session), Map.of("taskId", task.id,
                "revision", store.snapshot(userId).revision(), "outcome", "independent", "minutes", 10, "note", "")));
        assertThat(saved.path("utilityReceipt").asText()).contains("（使用了第 3 级提示，按参考题解计入画像）");
        assertThat(store.snapshot(userId).workspace().feedback).anySatisfy(feedback -> {
            assertThat(feedback.taskId).isEqualTo(task.id);
            assertThat(feedback.hintLevelUsed).isEqualTo(3);
            assertThat(feedback.outcome).isEqualTo("editorial");
        });
        assertThat(store.queryTaskRows(userId)).anySatisfy(row -> assertThat(row)
                .containsEntry("task_id", task.id).containsEntry("status", "editorial"));
        StreamReply last = stream(session);
        assertHint(last.state, 4, "editorial");
        assertThat(last.text).contains("伪代码骨架", "边界检查");
        assertThat(ok(get("/api/hints/" + PROBLEM).session(session))).isEqualTo(last.state);
        assertHint(ok(get("/api/hints/" + PROBLEM).session(demo())), 0, "independent");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM training_events WHERE user_id=? AND type='hint'", Integer.class,
                userId)).isEqualTo(4);
    }

    @Test
    void providerStreamingFallsBackToJsonThenRulesAndNeverEmitsFullCode() throws Exception {
        HttpServer provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger streamingCalls = new AtomicInteger();
        AtomicInteger ordinaryCalls = new AtomicInteger();
        provider.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                JsonNode request = json.readTree(exchange.getRequestBody());
                JsonNode context = json.readTree(request.at("/messages/1/content").asText());
                int level = context.path("level").asInt();
                boolean stream = request.path("stream").asBoolean();
                if (stream) streamingCalls.incrementAndGet();
                else ordinaryCalls.incrementAndGet();
                if ((stream && level == 2) || level == 4) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                String content = switch (level) {
                    case 1 -> "模型提示：从最小合法输入手算输出。";
                    case 2 -> "普通模型回复：先描述一个可以验证的中间状态。";
                    default -> "```cpp\nint main() { return 0; }\n```";
                };
                String answer = json.writeValueAsString(Map.of("content", content));
                String response;
                if (stream) {
                    exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                    int middle = answer.length() / 2;
                    response = providerChunk(answer.substring(0, middle)) + providerChunk(answer.substring(middle))
                            + "data: [DONE]\n\n";
                } else {
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    response = json.writeValueAsString(Map.of("choices", List.of(Map.of("message", Map.of("content", answer)))));
                }
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        provider.start();
        try {
            MockHttpSession session = new MockHttpSession();
            ok(body(post("/api/auth/register").session(session), Map.of(
                    "username", "hint" + UUID.randomUUID().toString().substring(0, 8), "password", "valid-password-123")));
            ok(body(put("/api/settings/ai").session(session), Map.of(
                    "baseUrl", "http://127.0.0.1:" + provider.getAddress().getPort() + "/v1",
                    "model", "hint-test", "apiKey", "hint-provider-key")));
            StreamReply first = stream(session);
            assertThat(first.text).startsWith("模型提示");
            assertThat(first.state.path("engine").asText()).isEqualTo("model");
            StreamReply second = stream(session);
            assertThat(second.text).startsWith("普通模型回复");
            assertThat(second.state.path("engine").asText()).isEqualTo("model");
            StreamReply third = stream(session);
            assertThat(third.state.path("engine").asText()).isEqualTo("rules");
            assertHint(third.state, 3, "editorial");
            assertHint(stream(session).state, 4, "editorial");
            assertThat(streamingCalls.get()).isEqualTo(4);
            assertThat(ordinaryCalls.get()).isEqualTo(2);
        } finally {
            provider.stop(0);
        }
    }

    @Test
    void expiredDemoCleanupRemovesBothNewTables() throws Exception {
        MockHttpSession session = demo();
        long id = (long) session.getAttribute("userId");
        ok(body(post("/api/hints/request").session(session), Map.of("problemId", PROBLEM)));
        db.update("""
                INSERT INTO judge_runs(id,user_id,mode,verdict,summary,elapsed_ms,created_at)
                VALUES(?,?,'run','AC','test',1,?)
                """, UUID.randomUUID().toString(), id, Instant.now().toString());
        db.update("UPDATE ephemeral_demos SET created_at=0 WHERE user_id=?", id);
        store.pruneExpiredDemos();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM problem_hints WHERE user_id=?", Integer.class, id)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM judge_runs WHERE user_id=?", Integer.class, id)).isZero();
    }

    @Test
    void staticReviewFindsUnsafeInputLocalArraysShiftAndNegativeModulo() {
        Models.SourceFile source = new Models.SourceFile();
        source.name = "main.cpp";
        source.content = """
                int global[4];
                int main() {
                    char word[8];
                    gets (word);
                    const int k = 31;
                    int mask = 1 << k;
                    long long other = 1 << n;
                    int r = (a - b) % mod;
                    int safe = ((a - b) % mod + mod) % mod;
                    int safeMask = 1LL << 32;
                    static int zero[2];
                }
                """;
        List<Models.Finding> findings = reviewer.rules(List.of(source));
        assertThat(findings).anySatisfy(item -> {
            assertThat(item.line).isEqualTo(3);
            assertThat(item.message).contains("局部数组", "未初始化");
        }).anySatisfy(item -> {
            assertThat(item.line).isEqualTo(4);
            assertThat(item.message).contains("gets");
        }).anySatisfy(item -> {
            assertThat(item.line).isEqualTo(6);
            assertThat(item.message).contains("32 位");
        }).anySatisfy(item -> {
            assertThat(item.line).isEqualTo(7);
            assertThat(item.message).contains("32 位");
        }).anySatisfy(item -> {
            assertThat(item.line).isEqualTo(8);
            assertThat(item.message).contains("负余数");
        }).noneSatisfy(item -> assertThat(item.line).isIn(1, 9, 10, 11));
    }

    private void requireCompiler(MockHttpSession session) throws Exception {
        assertCompiler(ok(get("/api/judge/status").session(session)));
    }

    private void assertCompiler(JsonNode compiler) {
        assumeTrue(compiler.path("available").asBoolean(), "No local C++ compiler was discovered");
        assertThat(compiler.path("available").asBoolean()).isTrue();
        assertThat(compiler.path("compiler").asText()).isNotBlank();
        assertThat(compiler.path("version").asText()).isNotBlank();
        assertThat(compiler.path("standard").asText()).isEqualTo("C++17");
        assertThat(compiler.path("localhostOnly").asBoolean()).isTrue();
    }

    private MockHttpSession demo() throws Exception {
        MockHttpSession session = new MockHttpSession();
        ok(post("/api/auth/demo").session(session));
        return session;
    }

    private JsonNode run(MockHttpSession session, String code, int timeMs, LocalJudgeService.TestCase... cases) throws Exception {
        return ok(body(post("/api/judge/run").session(session),
                new LocalJudgeService.RunRequest(code, "cpp17", PROBLEM, "test-task", timeMs, List.of(cases))));
    }

    private void assertHint(JsonNode state, int maxLevel, String outcomeCap) {
        assertThat(state.path("problemId").asText()).isEqualTo(PROBLEM);
        assertThat(state.path("problemTitle").asText()).isNotBlank();
        assertThat(state.path("maxLevelUnlocked").asInt()).isEqualTo(maxLevel);
        assertThat(state.path("outcomeCap").asText()).isEqualTo(outcomeCap);
        assertThat(state.path("levels")).hasSize(4);
        assertThat(state.toString()).doesNotContain("int main(");
        for (int i = 0; i < 4; i++) {
            JsonNode level = state.path("levels").get(i);
            assertThat(level.path("level").asInt()).isEqualTo(i + 1);
            if (i < maxLevel) {
                assertThat(level.path("content").asText()).isNotBlank();
                assertThat(level.path("unlockedAt").asText()).isNotBlank();
            } else {
                assertThat(level.path("content").asText()).isEmpty();
                assertThat(level.has("unlockedAt")).isFalse();
            }
        }
    }

    private record StreamReply(String text, JsonNode state) {}

    private StreamReply stream(MockHttpSession session) throws Exception {
        var request = mvc.perform(get("/api/hints/stream").session(session).param("problemId", PROBLEM))
                .andExpect(request().asyncStarted()).andReturn();
        String body = mvc.perform(asyncDispatch(request)).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        List<String> chunks = new ArrayList<>();
        JsonNode state = null;
        for (String frame : body.split("\n\n")) {
            List<String> lines = frame.lines().toList();
            assertThat(lines).hasSize(2);
            assertThat(lines.get(1)).startsWith("data:");
            JsonNode data = json.readTree(lines.get(1).substring(5));
            assertThat(state).isNull();
            if ("event:chunk".equals(lines.get(0))) chunks.add(data.path("delta").asText());
            else {
                assertThat(lines.get(0)).isEqualTo("event:done");
                state = data;
            }
        }
        assertThat(chunks).isNotEmpty();
        assertThat(state).isNotNull();
        String text = String.join("", chunks);
        assertThat(text).doesNotContain("int main(").isEqualTo(state.path("levels")
                .get(state.path("maxLevelUnlocked").asInt() - 1).path("content").asText());
        return new StreamReply(text, state);
    }

    private String providerChunk(String text) throws JsonProcessingException {
        return "data: " + json.writeValueAsString(Map.of("choices", List.of(Map.of("delta", Map.of("content", text))))) + "\n\n";
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object value) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(value));
    }

    private JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }
}
