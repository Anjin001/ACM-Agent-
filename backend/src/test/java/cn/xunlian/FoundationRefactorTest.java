package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static cn.xunlian.Models.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.sql.init.mode=never")
@AutoConfigureMockMvc
class FoundationRefactorTest {
    private static final String PASSWORD = "test-password";
    private static final String DB_URL = "jdbc:sqlite:" + Path.of("target", "foundation-" + UUID.randomUUID() + ".db").toAbsolutePath()
            + "?journal_mode=WAL&busy_timeout=5000&foreign_keys=on";
    private static final Map<String, String> PROFILE_TOKENS = new ConcurrentHashMap<>();
    private static final Map<String, List<Map<String, Object>>> SUBMISSIONS = new ConcurrentHashMap<>();
    private static final ObjectMapper FIXTURE_JSON = new ObjectMapper();
    private static final HttpServer CF = startCodeforcesFixture();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB_URL);
        registry.add("cf.api-base", () -> "http://127.0.0.1:" + CF.getAddress().getPort() + "/api/");
        registry.add("cf.interval-ms", () -> 0);
    }

    @AfterAll
    static void stopCodeforcesFixture() { CF.stop(0); }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired CoachStore store;
    @Autowired TransactionTemplate tx;
    @Autowired DatabaseMigrator migrator;
    @Autowired Clock clock;

    @Test
    void planAndStaleFeedbackStayNormalizedAfterCodeforcesSync() throws Exception {
        MockHttpSession session = register("feedback_owner");
        long id = userId(session);
        JsonNode profileState = setHandle(session, "sync_fixture");
        JsonNode planState = ok(post("/api/plan/generate").session(session), Map.of("revision", revision(profileState)));
        JsonNode tasks = planState.at("/workspace/plan/tasks");
        assertThat(tasks.size()).isPositive();
        JsonNode task = tasks.get(0);
        assertThat(store.queryTaskRows(id)).hasSize(tasks.size()).anySatisfy(row -> assertThat(row)
                .containsEntry("task_id", task.path("id").asText()).containsEntry("status", "todo"));

        SyncInfo sync = new SyncInfo();
        sync.handle = "sync_fixture";
        sync.syncedAt = clock.instant().toString();
        store.saveSync(id, sync.handle, List.of(new Submission(101, task.path("problemId").asText(), "OK", 1)), sync);
        assertThat(store.queryTaskRows(id)).anySatisfy(row -> assertThat(row)
                .containsEntry("task_id", task.path("id").asText()).containsEntry("status", "synced"));
        mvc.perform(body(post("/api/plan/generate").session(session), Map.of("revision", revision(planState))))
                .andExpect(status().isConflict());

        JsonNode saved = submitFeedback(session, planState, task, "editorial", "下标越界，需要复查边界");
        assertThat(revision(saved)).isEqualTo(revision(planState) + 2);
        assertThat(saved.path("utilityReceipt").asText()).contains("累计 1 次训练");
        JsonNode feedback = saved.at("/workspace/feedback/0");
        assertThat(feedback.path("causes").size()).isPositive();
        assertThat(store.queryFeedbackRows(id)).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("id", feedback.path("id").asText())
                .containsEntry("task_id", task.path("id").asText())
                .containsEntry("outcome", "editorial").containsEntry("causes", feedback.path("causes").toString()));
        assertThat(store.queryTaskRows(id)).anySatisfy(row -> assertThat(row)
                .containsEntry("task_id", task.path("id").asText()).containsEntry("status", "editorial"));
        mvc.perform(body(post("/api/feedback").session(session), feedbackBody(planState, "missing-task", "stuck", "过时任务")))
                .andExpect(status().isConflict());
        mvc.perform(body(post("/api/feedback").session(session), feedbackBody(saved, "missing-task", "stuck", "未知任务")))
                .andExpect(status().isNotFound());
        assertThat(store.snapshot(id).revision()).isEqualTo(revision(saved));

        submitFeedback(session, saved, task, "independent", "重新独立完成");
        assertThat(store.queryFeedbackRows(id)).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("outcome", "independent").containsEntry("note", "重新独立完成"));
    }

    @Test
    void syncRetriesAgainstTheLatestWorkspaceWhenItsFirstRevisionLoses() throws Exception {
        MockHttpSession session = register("sync_retry_owner");
        setHandle(session, "sync_retry_fixture");
        long id = userId(session);
        long before = store.snapshot(id).revision();
        CoachStore syncStore = spy(new CoachStore(db, json, tx, migrator, clock));
        AtomicInteger reads = new AtomicInteger();
        doAnswer(invocation -> {
            Snapshot snapshot = (Snapshot) invocation.callRealMethod();
            if (reads.getAndIncrement() == 0) {
                Snapshot latest = store.snapshot(id);
                latest.workspace().profile.name = "Learner edit during sync";
                store.save(id, latest.revision(), latest.workspace());
            }
            return snapshot;
        }).when(syncStore).snapshot(id);

        SyncInfo sync = new SyncInfo();
        sync.handle = "sync_retry_fixture";
        syncStore.saveSync(id, sync.handle, List.of(new Submission(102, "CF-4-A", "OK", 1)), sync);

        assertThat(reads.get()).isEqualTo(2);
        Snapshot after = store.snapshot(id);
        assertThat(after.revision()).isEqualTo(before + 2);
        assertThat(after.workspace().profile.name).isEqualTo("Learner edit during sync");
        assertThat(after.workspace().sync.submissionCount).isEqualTo(1);
        assertThat(store.solved(id, sync.handle)).containsExactly("CF-4-A");
    }

    @Test
    void concurrentDemoSessionsHaveIndependentPlansFeedbackAndMemory() throws Exception {
        Account template = store.accountByName("demo");
        Snapshot templateBefore = store.snapshot(template.id());
        MockHttpSession first = new MockHttpSession();
        MockHttpSession second = new MockHttpSession();
        var pool = Executors.newFixedThreadPool(2);
        JsonNode firstState;
        JsonNode secondState;
        try {
            var left = pool.submit(() -> updateDemo(first, "第一位演示学员", "stuck"));
            var right = pool.submit(() -> updateDemo(second, "第二位演示学员", "editorial"));
            firstState = left.get(20, TimeUnit.SECONDS);
            secondState = right.get(20, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        long oldFirstId = userId(first);
        long secondId = userId(second);
        assertThat(oldFirstId).isNotEqualTo(secondId).isNotEqualTo(template.id());
        assertThat(secondId).isNotEqualTo(template.id());
        assertDemo(firstState);
        assertDemo(secondState);
        assertThat(firstState.at("/workspace/feedback").toString()).contains("第一位演示学员").doesNotContain("第二位演示学员");
        assertThat(secondState.at("/workspace/feedback").toString()).contains("第二位演示学员").doesNotContain("第一位演示学员");
        assertThat(store.queryTaskRows(oldFirstId)).anySatisfy(row -> assertThat(row).containsEntry("status", "stuck"));
        assertThat(store.queryTaskRows(secondId)).noneSatisfy(row -> assertThat(row).containsEntry("status", "stuck"));
        assertThat(ok(get("/api/memory").session(first), null).toString()).contains("第一位演示学员").doesNotContain("第二位演示学员");
        assertThat(ok(get("/api/memory").session(second), null).toString()).contains("第二位演示学员").doesNotContain("第一位演示学员");
        assertThat(ok(get("/api/code/workspace").session(first), null).at("/report/folder").asText()).isEqualTo("demo-solutions");
        assertThat(store.solved(secondId, "DemoLearner")).isEqualTo(store.solved(template.id(), "DemoLearner")).isNotEmpty();
        assertThat(ok(get("/api/bootstrap").session(second), null)).isEqualTo(secondState);

        JsonNode reset = ok(post("/api/auth/demo").session(first), null);
        assertDemo(reset);
        assertThat(userId(first)).isNotEqualTo(oldFirstId).isNotEqualTo(secondId);
        assertThat(reset.at("/workspace/plan/version").asInt()).isEqualTo(templateBefore.workspace().plan.version);
        assertThat(reset.toString()).doesNotContain("第一位演示学员");
        assertDeletedDemo(oldFirstId);
        assertThat(ok(get("/api/state").session(second), null)).isEqualTo(secondState);
        assertThat(store.snapshot(template.id()).revision()).isEqualTo(templateBefore.revision());
        assertThat(store.encode(store.snapshot(template.id()).workspace())).isEqualTo(store.encode(templateBefore.workspace()));
    }

    @Test
    void periodicPruningRemovesEveryExpiredDemoRowAndPreservesTheTemplate() {
        Account expired = store.createEphemeralDemo(null);
        Account active = store.createEphemeralDemo(null);
        db.update("UPDATE ephemeral_demos SET created_at=? WHERE user_id=?", clock.instant().getEpochSecond() - 86401, expired.id());
        db.update("INSERT INTO cf_verifications(user_id,handle,token,problem_id,created_at) VALUES(?,'demo','old','CF-4-A',0)", expired.id());
        db.update("INSERT INTO code_reviews(id,user_id,engine,files,findings,created_at) VALUES('expired-review',?,'rules','[]','[]','')", expired.id());

        for (int i = 0; i < 50; i++) store.createEphemeralDemo(null);

        assertDeletedDemo(expired.id());
        assertThat(store.account(active.id())).isEqualTo(active);
        assertThat(store.accountByName("demo").demo()).isTrue();
    }

    @Test
    void loginRejectsTheSixthFailureKeyWithoutBlockingRegistrationOrOtherClients() throws Exception {
        register("limited_owner");
        Map<String, String> wrong = Map.of("username", "limited_owner", "password", "wrong-password");
        for (int i = 0; i < 5; i++) {
            mvc.perform(body(post("/api/auth/login"), wrong)).andExpect(status().isUnauthorized());
        }
        mvc.perform(body(post("/api/auth/login"), Map.of("username", "LIMITED_OWNER", "password", PASSWORD)))
                .andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.message").value("登录尝试过于频繁，请稍后再试"));
        mvc.perform(body(post("/api/auth/login"), Map.of("username", "limited_owner", "password", "short")))
                .andExpect(status().isTooManyRequests());
        mvc.perform(body(post("/api/auth/login").with(request -> {
            request.setRemoteAddr("127.0.0.2");
            return request;
        }), Map.of("username", "limited_owner", "password", PASSWORD))).andExpect(status().isOk());
        register("not_limited");
    }

    @Test
    void verifiesAProfileTokenAndTracksTheCurrentHandleCaseInsensitively() throws Exception {
        MockHttpSession session = register("token_owner");
        mvc.perform(post("/api/cf/verify/start").session(session)).andExpect(status().isBadRequest());
        setHandle(session, "TokenFixture");
        mvc.perform(post("/api/cf/verify/check").session(session)).andExpect(status().isBadRequest());
        JsonNode challenge = ok(post("/api/cf/verify/start").session(session), null);
        assertThat(challenge.path("token").asText()).matches("xunlian-[0-9a-f]{8}");
        assertThat(challenge.path("problemId").asText()).isEqualTo("CF-4-A");
        assertThat(challenge.path("problemUrl").asText()).isEqualTo("https://codeforces.com/problemset/problem/4/A");
        assertThat(Instant.parse(challenge.path("expiresAt").asText())).isAfter(clock.instant());
        JsonNode pending = ok(get("/api/cf/verify").session(session), null);
        assertThat(pending.path("token")).isEqualTo(challenge.path("token"));
        assertThat(pending.path("verified").asBoolean()).isFalse();

        PROFILE_TOKENS.put("tokenfixture", challenge.path("token").asText());
        JsonNode verified = ok(post("/api/cf/verify/check").session(session), null);
        assertThat(verified.path("verified").asBoolean()).isTrue();
        assertThat(Instant.parse(verified.path("verifiedAt").asText())).isBeforeOrEqualTo(clock.instant());
        assertThat(ok(get("/api/state").session(session), null).path("handleVerified").asBoolean()).isTrue();
        assertThat(setHandle(session, "tokenfixture").path("handleVerified").asBoolean()).isTrue();
        assertThat(ok(get("/api/memory").session(session), null).toString()).contains("验证 CF 账号归属：TokenFixture");
        assertThat(setHandle(session, "DifferentFixture").path("handleVerified").asBoolean()).isFalse();
    }

    @Test
    void verifiesOnlyAnInWindowCompilationErrorOnTheTargetProblem() throws Exception {
        MockHttpSession session = register("compile_owner");
        setHandle(session, "CompileFixture");
        ok(post("/api/cf/verify/start").session(session), null);
        long started = db.queryForObject("SELECT created_at FROM cf_verifications WHERE user_id=?", Long.class, userId(session));

        SUBMISSIONS.put("compilefixture", List.of(
                submission(started - 61, 4, "A", "COMPILATION_ERROR"),
                submission(started, 4, "B", "COMPILATION_ERROR"),
                submission(started, 4, "A", "WRONG_ANSWER"),
                submission(started + 901, 4, "A", "COMPILATION_ERROR")));
        JsonNode noProof = ok(post("/api/cf/verify/check").session(session), null);
        assertThat(noProof.path("verified").asBoolean()).isFalse();
        assertThat(noProof.path("message").asText()).contains("尚未检测到验证标记");

        SUBMISSIONS.put("compilefixture", List.of(submission(started - 60, 4, "A", "COMPILATION_ERROR")));
        assertThat(ok(post("/api/cf/verify/check").session(session), null).path("verified").asBoolean()).isTrue();
        assertThat(ok(get("/api/state").session(session), null).path("handleVerified").asBoolean()).isTrue();
    }

    @Test
    void refusesExpiredChallengesAndDemoVerification() throws Exception {
        MockHttpSession session = register("expiry_owner");
        setHandle(session, "ExpiredFixture");
        ok(post("/api/cf/verify/start").session(session), null);
        db.update("UPDATE cf_verifications SET created_at=? WHERE user_id=?", clock.instant().getEpochSecond() - 900, userId(session));
        mvc.perform(post("/api/cf/verify/check").session(session)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("CF 验证已过期，请重新开始"));

        MockHttpSession demo = new MockHttpSession();
        ok(post("/api/auth/demo").session(demo), null);
        mvc.perform(post("/api/cf/verify/start").session(demo)).andExpect(status().isForbidden());
    }

    private JsonNode updateDemo(MockHttpSession session, String marker, String outcome) throws Exception {
        JsonNode initial = ok(get("/api/bootstrap").session(session), null);
        JsonNode task = initial.at("/workspace/plan/tasks/0");
        JsonNode submitted = submitFeedback(session, initial, task, outcome, marker);
        ok(post("/api/memory").session(session), Map.of("kind", "goal", "statement", marker));
        return ok(post("/api/plan/generate").session(session), Map.of("revision", revision(submitted)));
    }

    private void assertDeletedDemo(long id) {
        assertThat(store.findAccount(id)).isNull();
        for (String table : List.of("ephemeral_demos", "workspace_tasks", "workspace_feedback", "cf_submissions",
                "observations", "training_events", "code_reviews", "code_workspaces", "cf_verifications", "workspaces")) {
            assertThat(db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id=?", Integer.class, id))
                    .as(table).isZero();
        }
    }

    private void assertDemo(JsonNode state) {
        assertThat(state.path("username").asText()).isEqualTo("demo");
        assertThat(state.path("demo").asBoolean()).isTrue();
        assertThat(state.path("demoIsolated").asBoolean()).isTrue();
    }

    private MockHttpSession register(String username) throws Exception {
        MockHttpSession session = new MockHttpSession();
        ok(post("/api/auth/register").session(session), Map.of("username", username, "password", PASSWORD));
        return session;
    }

    private JsonNode setHandle(MockHttpSession session, String handle) throws Exception {
        JsonNode before = ok(get("/api/state").session(session), null);
        ObjectNode profile = before.at("/workspace/profile").deepCopy();
        profile.put("handle", handle);
        profile.set("dailyMinutes", json.valueToTree(List.of(120, 120, 120, 120, 120, 120, 120)));
        return ok(put("/api/profile").session(session), Map.of("revision", revision(before), "profile", profile));
    }

    private JsonNode submitFeedback(MockHttpSession session, JsonNode state, JsonNode task, String outcome, String note) throws Exception {
        return ok(post("/api/feedback").session(session), feedbackBody(state, task.path("id").asText(), outcome, note));
    }

    private Map<String, Object> feedbackBody(JsonNode state, String taskId, String outcome, String note) {
        return Map.of("revision", revision(state), "taskId", taskId, "outcome", outcome, "minutes", 30, "note", note);
    }

    private JsonNode ok(MockHttpServletRequestBuilder request, Object value) throws Exception {
        return json.readTree(mvc.perform(value == null ? request : body(request, value)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object value) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(value));
    }

    private long revision(JsonNode state) { return state.path("revision").asLong(); }

    private long userId(MockHttpSession session) { return (Long) session.getAttribute("userId"); }

    private static Map<String, Object> submission(long timestamp, int contest, String index, String verdict) {
        return Map.of("creationTimeSeconds", timestamp, "verdict", verdict, "problem", Map.of("contestId", contest, "index", index));
    }

    private static HttpServer startCodeforcesFixture() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/user.info", exchange -> {
                String handle = exchange.getRequestURI().getQuery().substring("handles=".length());
                String token = PROFILE_TOKENS.getOrDefault(handle.toLowerCase(Locale.ROOT), "");
                respond(exchange, List.of(Map.of("handle", handle, "organization", "Training " + token)));
            });
            server.createContext("/api/user.status", exchange -> {
                String query = exchange.getRequestURI().getQuery();
                String handle = query.split("&")[0].substring("handle=".length());
                if (query.endsWith("&from=1&count=15")) {
                    respond(exchange, SUBMISSIONS.getOrDefault(handle.toLowerCase(Locale.ROOT), List.of()));
                } else {
                    try (exchange) { exchange.sendResponseHeaders(400, -1); }
                }
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    private static void respond(HttpExchange exchange, Object rows) throws IOException {
        try (exchange) {
            byte[] response = FIXTURE_JSON.writeValueAsBytes(Map.of("status", "OK", "result", rows));
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
        }
    }
}
