package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

import static cn.xunlian.Models.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class PlatformFeaturesTest {
    private static final Instant NOW = Instant.parse("2026-12-10T04:00:00Z");
    private static final ObjectMapper HTTP_JSON = new ObjectMapper();
    private static final List<Long> CURSORS = new CopyOnWriteArrayList<>();
    private static HttpServer atcoder;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        Path testData = Path.of("target", "platform-" + UUID.randomUUID()).toAbsolutePath();
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + testData + ".db?journal_mode=WAL&busy_timeout=5000");
        registry.add("xunlian.ai-settings-directory", () -> testData + "-ai");
        atcoder = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        atcoder.createContext("/api/v3/user/submissions", PlatformFeaturesTest::atcoderSubmissions);
        atcoder.createContext("/problems.json", exchange -> respond(exchange, 200,
                List.of(Map.of("id", "abc350_c", "title", "Sort", "difficulty", 510))));
        atcoder.start();
        String base = "http://127.0.0.1:" + atcoder.getAddress().getPort();
        registry.add("atcoder.api-base", () -> base + "/api/v3/");
        registry.add("atcoder.problems-url", () -> base + "/problems.json");
    }

    @TestConfiguration
    static class TimeConfiguration {
        @Bean @Primary Clock platformClock() { return Clock.fixed(NOW, ZoneOffset.UTC); }
    }

    @AfterAll
    static void stopServer() {
        if (atcoder != null) atcoder.stop(0);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CoachStore store;
    @Autowired JdbcTemplate db;
    @MockitoSpyBean AiCoach ai;

    @BeforeEach
    void useOfflineCoachByDefault() {
        doReturn(json.missingNode()).when(ai).featureCompletion(any(), anyString(), any());
    }

    @Test
    void backfilledReviewsKeepCheckinProgressAndSupportEveryStage() throws Exception {
        MockHttpSession session = register();
        long id = userId(session);
        addFeedback(id, "CF-4-A", "stuck", 22, 3, "边界条件");
        addFeedback(id, "CF-71-A", "editorial", 30, 1, "实现细节");

        JsonNode due = ok(get("/api/reviews/due").session(session));
        assertThat(due.path("dueCount").asInt()).isEqualTo(1);
        assertThat(due.path("upcomingCount").asInt()).isEqualTo(1);
        assertThat(due.at("/dueItems/0/problem/id").asText()).isEqualTo("CF-4-A");
        assertThat(due.at("/dueItems/0/overdueDays").asInt()).isEqualTo(2);
        JsonNode mistakes = ok(get("/api/reviews/mistakes").session(session).param("cause", "实现细节").param("status", "active"));
        assertThat(mistakes.path("items")).hasSize(1);
        assertThat(mistakes.path("causeCounts").path("边界条件").asInt()).isEqualTo(1);

        JsonNode next = checkin(session, "remembered");
        assertThat(next.path("dueCount").asInt()).isZero();
        assertThat(review(session).path("stage").asInt()).isEqualTo(2);
        assertThat(review(session).path("dueAt").asText()).isEqualTo(NOW.plus(3, ChronoUnit.DAYS).toString());
        checkin(session, "fuzzy");
        assertThat(review(session).path("stage").asInt()).isEqualTo(2);
        assertThat(review(session).path("dueAt").asText()).isEqualTo(NOW.plus(1, ChronoUnit.DAYS).toString());
        for (int expected = 3; expected <= 5; expected++) {
            checkin(session, "remembered");
            assertThat(review(session).path("stage").asInt()).isEqualTo(expected);
        }
        assertThat(checkin(session, "remembered").path("masteredCount").asInt()).isEqualTo(1);
        assertThat(review(session).path("reviewCount").asInt()).isEqualTo(6);
        assertThat(ok(get("/api/reviews/mistakes").session(session).param("status", "mastered")).path("items")).hasSize(1);
        assertThat(checkin(session, "forgot").path("masteredCount").asInt()).isZero();
        assertThat(review(session).path("stage").asInt()).isEqualTo(1);
        assertThat(review(session).path("intervalDays").asInt()).isEqualTo(1);
        assertThat(review(session).path("lastOutcome").asText()).isEqualTo("forgot");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM training_events WHERE user_id=? AND type='review_checkin'", Integer.class, id))
                .isEqualTo(7);
        mvc.perform(body(post("/api/reviews/CF-99999-A/checkin").session(session), Map.of("outcome", "remembered")))
                .andExpect(status().isNotFound());
    }

    @Test
    void feedbackEnrollsImmediatelyAndResetsAnExistingSchedule() throws Exception {
        MockHttpSession session = register();
        long id = userId(session);
        String task = addTask(id, "CF-4-A");
        submitFeedback(session, task, "independent", "忘记判断奇偶性");
        assertThat(db.queryForObject("SELECT stage FROM review_schedules WHERE user_id=? AND problem_id='CF-4-A'", Integer.class, id))
                .isEqualTo(3);
        assertThat(review(session).path("note").asText()).isEqualTo("忘记判断奇偶性");
        checkin(session, "remembered");
        submitFeedback(session, task, "stuck", "");
        assertThat(review(session).path("stage").asInt()).isEqualTo(1);
        assertThat(review(session).path("lastOutcome").asText()).isEqualTo("stuck");
        assertThat(review(session).path("reviewCount").asInt()).isEqualTo(1);
        assertThat(store.snapshot(id).workspace().feedback).hasSize(1);
    }

    @Test
    void contestCombinesManualPenaltyAndInWindowCodeforcesEvidence() throws Exception {
        MockHttpSession session = register();
        long userId = userId(session);
        Snapshot snapshot = store.snapshot(userId);
        snapshot.workspace().profile.handle = "contest_learner";
        store.save(userId, snapshot.revision(), snapshot.workspace());
        assertThat(ok(get("/api/contests").session(session)).path("presets")).hasSize(3);
        JsonNode running = ok(body(post("/api/contests").session(session), Map.of("mode", "div3", "count", 3)));
        String id = running.path("id").asText();
        String manual = running.at("/problems/0/problem/id").asText();
        String synced = running.at("/problems/1/problem/id").asText();
        String outside = running.at("/problems/2/problem/id").asText();
        assertThat(running.path("status").asText()).isEqualTo("running");
        assertThat(running.at("/problems/0/problem/rating").asInt()).isLessThanOrEqualTo(running.at("/problems/2/problem/rating").asInt());
        mvc.perform(body(post("/api/contests").session(session), Map.of("mode", "div3"))).andExpect(status().isConflict());

        String path = "/api/contests/" + id + "/mark";
        ok(body(post(path).session(session), Map.of("problemId", manual, "action", "wrong", "minutesFromStart", 5)));
        JsonNode marked = ok(body(post(path).session(session), Map.of("problemId", manual, "action", "solved", "minutesFromStart", 12)));
        assertThat(marked.at("/problems/0/penaltyMinutes").asInt()).isEqualTo(32);
        MockHttpSession stranger = register();
        mvc.perform(post("/api/contests/" + id + "/finish").session(stranger)).andExpect(status().isNotFound());
        long started = running.path("startedAt").asLong();
        for (Submission item : List.of(new Submission(1, manual, "OK", started),
                new Submission(2, synced, "WRONG_ANSWER", started), new Submission(3, synced, "OK", started),
                new Submission(4, outside, "OK", started - 1), new Submission(5, outside, "OK", started + 1))) {
            db.update("INSERT INTO cf_submissions(user_id,handle,submission_id,problem_id,verdict,submitted_at) VALUES(?,?,?,?,?,?)",
                    userId, "contest_learner", item.id(), item.problemId(), item.verdict(), item.createdAt());
        }
        JsonNode finished = ok(post("/api/contests/" + id + "/finish").session(session));
        assertThat(finished.path("status").asText()).isEqualTo("finished");
        assertThat(finished.path("solvedCount").asInt()).isEqualTo(2);
        assertThat(finished.path("totalPenaltyMinutes").asInt()).isEqualTo(52);
        assertThat(finished.at("/problems/1/source").asText()).isEqualTo("codeforces");
        assertThat(finished.at("/problems/2/solved").asBoolean()).isFalse();
        assertThat(finished.path("estimatedPerformance").asInt()).isPositive();
        assertThat(finished.path("timeAllocation")).hasSize(3);
        assertThat(finished.path("bottlenecks")).isNotEmpty();
        assertThat(finished.path("followUpTopics")).isNotEmpty();
        assertThat(finished.path("debrief").asText()).contains("2/3", "52");
        assertThat(ok(post("/api/contests/" + id + "/finish").session(session))).isEqualTo(finished);
        assertThat(ok(get("/api/contests").session(session)).path("active").isNull()).isTrue();
        mvc.perform(body(post(path).session(session), Map.of("problemId", outside, "action", "solved")))
                .andExpect(status().isConflict());
    }

    @Test
    void atcoderSyncPaginatesDeduplicatesAndResetsOnHandleChange() throws Exception {
        CURSORS.clear();
        MockHttpSession session = register();
        mvc.perform(body(put("/api/atcoder/handle").session(session), Map.of("handle", "bad&handle"))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/atcoder/sync").session(session)).andExpect(status().isBadRequest());
        ok(body(put("/api/atcoder/handle").session(session), Map.of("handle", "mock_learner")));
        JsonNode synced = ok(post("/api/atcoder/sync").session(session));
        JsonNode repeated = ok(post("/api/atcoder/sync").session(session));
        assertThat(CURSORS).containsExactly(0L, 599L, 599L);
        assertThat(repeated).isEqualTo(synced);
        assertThat(synced.path("submissionCount").asInt()).isEqualTo(501);
        assertThat(synced.path("solvedCount").asInt()).isEqualTo(2);
        assertThat(synced.at("/recentSolved/0/title").asText()).isEqualTo("Sort");
        assertThat(synced.at("/recentSolved/0/difficulty").asInt()).isEqualTo(510);
        assertThat(synced.at("/recentSolved/0/url").asText()).isEqualTo("https://atcoder.jp/contests/abc350/tasks/abc350_c");
        JsonNode changed = ok(body(put("/api/atcoder/handle").session(session), Map.of("handle", "unavailable")));
        assertThat(changed.path("submissionCount").asInt()).isZero();
        assertThat(changed.path("recentSolved")).isEmpty();
        mvc.perform(post("/api/atcoder/sync").session(session)).andExpect(status().isBadGateway());
        assertThat(ok(get("/api/atcoder").session(session))).isEqualTo(changed);
        assertThat(ok(body(put("/api/atcoder/handle").session(session), Map.of("handle", ""))).path("handle").asText()).isEmpty();
    }

    @Test
    void growthReportUsesRollingWindowsAndIncludesMarkdownAndPlatformTotals() throws Exception {
        MockHttpSession session = register();
        long id = userId(session);
        addFeedback(id, "CF-4-A", "independent", 22, 1, "边界条件");
        addFeedback(id, "CF-71-A", "editorial", 45, 12, "边界条件");
        addFeedback(id, "CF-158-A", "stuck", 90, 35, "实现细节");
        db.update("INSERT INTO atcoder_accounts(user_id,handle,synced_at,submission_count,solved_count) VALUES(?,?,?,?,?)",
                id, "report_user", NOW.toString(), 1, 1);
        db.update("""
                INSERT INTO atcoder_submissions(user_id,submission_id,problem_id,contest_id,title,verdict,submitted_at,url)
                VALUES(?,1,'abc350_c','abc350','Sort','AC',?,'https://atcoder.jp/contests/abc350/tasks/abc350_c')
                """, id, NOW.minus(2, ChronoUnit.DAYS).getEpochSecond());
        JsonNode weekly = ok(get("/api/reports/growth").session(session).param("period", "weekly"));
        JsonNode monthly = ok(get("/api/reports/growth").session(session).param("period", "monthly"));
        assertThat(weekly.path("trainedMinutes").asInt()).isEqualTo(22);
        assertThat(weekly.path("independentRate").asDouble()).isEqualTo(1);
        assertThat(weekly.path("solvedCount").asInt()).isEqualTo(2);
        assertThat(weekly.path("atcoderSolvedTotal").asInt()).isEqualTo(1);
        assertThat(weekly.path("utilityDelta").asDouble()).isPositive();
        assertThat(monthly.path("trainedMinutes").asInt()).isEqualTo(67);
        assertThat(monthly.path("independentRate").asDouble()).isEqualTo(0.5);
        assertThat(monthly.path("solvedCount").asInt()).isEqualTo(3);
        assertThat(monthly.path("utilityTrend")).hasSize(2);
        assertThat(monthly.path("topicRadar")).hasSize(8);
        assertThat(monthly.path("markdown").asText()).contains("# 训练成长月报", "| 指标 | 数值 |", "## 专题能力", "## 教练总结",
                monthly.path("coachSummary").asText());
        mvc.perform(get("/api/reports/growth").session(session).param("period", "yearly")).andExpect(status().isBadRequest());
    }

    @Test
    void configuredNarrativesPersistInContestHistoryAndGrowthMarkdown() throws Exception {
        MockHttpSession session = register();
        doReturn(json.createObjectNode().put("debrief", "先检查提交前的二分边界。"))
                .when(ai).featureCompletion(any(), contains("虚拟赛计时"), any());
        doReturn(json.createObjectNode().put("coachSummary", "下周安排一次二分专项训练。"))
                .when(ai).featureCompletion(any(), contains("错因、训练效用"), any());

        String id = ok(body(post("/api/contests").session(session), Map.of("mode", "div3"))).path("id").asText();
        assertThat(ok(post("/api/contests/" + id + "/finish").session(session)).path("debrief").asText())
                .isEqualTo("先检查提交前的二分边界。");
        assertThat(ok(get("/api/contests").session(session)).at("/history/0/debrief").asText())
                .isEqualTo("先检查提交前的二分边界。");
        JsonNode report = ok(get("/api/reports/growth").session(session));
        assertThat(report.path("coachSummary").asText()).isEqualTo("下周安排一次二分专项训练。");
        assertThat(report.path("markdown").asText()).contains("下周安排一次二分专项训练。");
    }

    @Test
    void coachAssignsCatalogProblemsAndMembersSeeActualProgress() throws Exception {
        MockHttpSession coach = register();
        MockHttpSession member = register();
        JsonNode created = ok(body(post("/api/teams").session(coach), Map.of("name", "周末集训队", "description", "专项复盘")));
        String id = created.path("id").asText();
        String invite = created.path("inviteCode").asText();
        assertThat(invite).matches("[A-Z]{8}");
        assertThat(created.path("myRole").asText()).isEqualTo("coach");
        mvc.perform(get("/api/teams/" + id).session(member)).andExpect(status().isForbidden());
        JsonNode joined = ok(body(post("/api/teams/join").session(member), Map.of("inviteCode", invite.toLowerCase(Locale.ROOT))));
        assertThat(joined.path("myRole").asText()).isEqualTo("member");
        assertThat(joined.path("members")).hasSize(2);
        assertThat(ok(body(post("/api/teams/join").session(member), Map.of("inviteCode", invite)))).isEqualTo(joined);
        assertThat(ok(get("/api/teams").session(member)).at("/teams/0/id").asText()).isEqualTo(id);
        String assignments = "/api/teams/" + id + "/assignments";
        Map<String, Object> request = Map.of("title", "实现与边界", "problemIds", List.of("CF-4-A", "CF-71-A"), "dueDate", "2026-12-18");
        mvc.perform(body(post(assignments).session(member), request)).andExpect(status().isForbidden());
        mvc.perform(body(post(assignments).session(coach), Map.of("title", "无效题", "problemIds", List.of("does-not-exist"))))
                .andExpect(status().isBadRequest());
        addFeedback(userId(member), "CF-4-A", "independent", 21, 1, "");
        JsonNode assigned = ok(body(post(assignments).session(coach), request));
        assertThat(assigned.at("/assignments/0/problems")).hasSize(2);
        assertThat(assigned.at("/assignments/0/completionByMember").path(Long.toString(userId(member))).asInt()).isEqualTo(1);
        assertThat(assigned.at("/leaderboard/0/userId").asLong()).isEqualTo(userId(member));
        assertThat(assigned.at("/leaderboard/0/weeklyMinutes").asInt()).isEqualTo(21);
        assertThat(assigned.path("heatmapTopics")).hasSize(8);
        assertThat(assigned.path("heatmap")).hasSize(2);
        assertThat(assigned.at("/heatmap/0/levels").has("动态规划")).isTrue();
    }

    @Test
    void demosHaveIsolatedSeedDataAndExpireWithTheirVirtualTeammates() throws Exception {
        MockHttpSession first = new MockHttpSession();
        MockHttpSession second = new MockHttpSession();
        ok(post("/api/auth/demo").session(first));
        ok(post("/api/auth/demo").session(second));
        long firstId = userId(first);
        String team = ok(get("/api/teams").session(first)).at("/teams/0/id").asText();
        JsonNode detail = ok(get("/api/teams/" + team).session(first));
        assertThat(detail.path("name").asText()).isEqualTo("ACM 校队春训一组");
        assertThat(detail.path("members")).hasSize(4);
        assertThat(detail.path("assignments")).hasSize(1);
        assertThat(ok(get("/api/reviews/due").session(first)).path("dueCount").asInt()).isPositive();
        assertThat(ok(get("/api/reviews/due").session(first)).path("upcomingCount").asInt()).isPositive();
        assertThat(ok(get("/api/contests").session(first)).path("history")).hasSize(1);
        assertThat(ok(get("/api/atcoder").session(first)).path("recentSolved")).hasSize(3);
        mvc.perform(get("/api/teams/" + team).session(second)).andExpect(status().isForbidden());
        List<Long> teammates = db.queryForList("SELECT user_id FROM team_members WHERE team_id=? AND user_id<>?", Long.class, team, firstId);
        assertThat(ok(body(post("/api/teams/join").session(second), Map.of("inviteCode", detail.path("inviteCode").asText())))
                .path("members")).hasSize(5);
        db.update("UPDATE ephemeral_demos SET created_at=0 WHERE user_id=?", firstId);
        store.pruneExpiredDemos();
        for (String table : List.of("review_schedules", "virtual_contests", "atcoder_accounts", "atcoder_submissions", "team_members")) {
            assertThat(db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id=?", Integer.class, firstId)).isZero();
        }
        assertThat(db.queryForObject("SELECT COUNT(*) FROM teams WHERE id=?", Integer.class, team)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM team_assignments WHERE team_id=?", Integer.class, team)).isZero();
        assertThat(teammates).allSatisfy(id -> assertThat(store.findAccount(id)).isNull());
        assertThat(ok(get("/api/teams").session(second)).path("teams")).hasSize(1);
    }

    @Test
    void ruleAgentReturnsRealToolTraceAndCandidateProblems() throws Exception {
        MockHttpSession session = new MockHttpSession();
        ok(post("/api/auth/demo").session(session));
        JsonNode reply = ask(session, "我有哪些到期错题？接下来推荐 1000-1400 分的二分题。");
        assertThat(reply.path("engine").asText()).isEqualTo("rules");
        assertThat(reply.at("/toolCalls/0/tool").asText()).isEqualTo("get_due_reviews");
        assertThat(reply.at("/toolCalls/1/tool").asText()).isEqualTo("search_candidate_problems");
        assertThat(reply.path("toolCalls")).hasSize(2);
        assertThat(reply.path("answer").asText()).contains("到期题", "二分");
        assertThat(reply.path("suggestedProblems")).isNotEmpty().allSatisfy(problem ->
                assertThat(problem.path("rating").asInt()).isBetween(1000, 1400));
        assertThat(reply.path("suggestedActions")).isNotEmpty();
    }

    @Test
    void modelAgentReceivesLiveEvidenceAndCannotExceedThreeToolCalls() throws Exception {
        List<JsonNode> contexts = new CopyOnWriteArrayList<>();
        HttpServer model = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        model.createContext("/v1/chat/completions", exchange -> {
            JsonNode providerRequest = HTTP_JSON.readTree(exchange.getRequestBody());
            JsonNode context = HTTP_JSON.readTree(providerRequest.at("/messages/1/content").asText());
            contexts.add(context);
            int evidence = context.path("toolResults").size();
            String tool = switch (evidence) {
                case 0 -> "get_profile_overview";
                case 1 -> "inspect_current_plan";
                case 2 -> "get_due_reviews";
                default -> "get_contest_and_judge_recent";
            };
            Map<String, Object> response = context.path("message").asText().startsWith("模型") && evidence == 3
                    ? Map.of("answer", "训练等级 " + context.at("/toolResults/0/result/trainingLevel").asInt(), "suggestedActions", List.of("先复习到期题"))
                    : Map.of("tool", tool, "args", Map.of(), "reason", "核对真实记录");
            respond(exchange, 200, Map.of("choices", List.of(Map.of("message", Map.of("content", HTTP_JSON.writeValueAsString(response))))));
        });
        model.start();
        try {
            doCallRealMethod().when(ai).featureCompletion(any(), anyString(), any());
            MockHttpSession session = register();
            ok(body(put("/api/settings/ai").session(session), Map.of("baseUrl", "http://127.0.0.1:" + model.getAddress().getPort() + "/v1",
                    "model", "offline-agent", "apiKey", "offline-test")));
            JsonNode answer = ask(session, "模型：查看综合训练状态");
            assertThat(answer.path("engine").asText()).isEqualTo("model");
            assertThat(answer.path("answer").asText()).isEqualTo("训练等级 1000");
            assertThat(answer.path("toolCalls")).hasSize(3);
            assertThat(contexts.get(3).path("allowTools").asBoolean()).isFalse();
            assertThat(contexts.get(3).at("/toolResults/1/result/hasPlan").asBoolean()).isFalse();
            assertThat(contexts.get(3).at("/toolResults/2/result/dueCount").asInt()).isZero();

            JsonNode fallback = ask(session, "比赛情况");
            assertThat(fallback.path("engine").asText()).isEqualTo("rules");
            assertThat(fallback.path("toolCalls")).hasSize(3).noneSatisfy(call ->
                    assertThat(call.path("tool").asText()).isEqualTo("get_contest_and_judge_recent"));
            assertThat(fallback.path("answer").asText()).isNotBlank();
            assertThat(contexts).hasSize(8);
        } finally {
            model.stop(0);
        }
    }

    private JsonNode ask(MockHttpSession session, String message) throws Exception {
        return ok(body(post("/api/coach/agent").session(session), Map.of("message", message)));
    }

    private JsonNode review(MockHttpSession session) throws Exception {
        for (JsonNode item : ok(get("/api/reviews/mistakes").session(session)).path("items")) {
            if ("CF-4-A".equals(item.at("/problem/id").asText())) return item;
        }
        throw new AssertionError("CF-4-A review missing");
    }

    private JsonNode checkin(MockHttpSession session, String outcome) throws Exception {
        return ok(body(post("/api/reviews/CF-4-A/checkin").session(session), Map.of("outcome", outcome, "minutes", 12)));
    }

    private MockHttpSession register() throws Exception {
        MockHttpSession session = new MockHttpSession();
        ok(body(post("/api/auth/register").session(session), Map.of(
                "username", "test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12), "password", "platform-test-password")));
        return session;
    }

    private void addFeedback(long userId, String problem, String outcome, int minutes, int daysAgo, String cause) {
        Snapshot snapshot = store.snapshot(userId);
        Feedback feedback = new Feedback();
        feedback.id = UUID.randomUUID().toString();
        feedback.problemId = problem;
        feedback.outcome = outcome;
        feedback.minutes = minutes;
        feedback.createdAt = NOW.minus(daysAgo, ChronoUnit.DAYS).toString();
        feedback.note = cause;
        feedback.causes = cause.isEmpty() ? List.of() : List.of(cause);
        snapshot.workspace().feedback.add(feedback);
        store.save(userId, snapshot.revision(), snapshot.workspace());
    }

    private String addTask(long id, String problemId) {
        Snapshot snapshot = store.snapshot(id);
        Task task = new Task();
        task.id = UUID.randomUUID().toString();
        task.problemId = problemId;
        task.minutes = 30;
        Plan plan = new Plan();
        plan.weekStart = "2026-12-07";
        plan.dailyMinutes = snapshot.workspace().profile.dailyMinutes;
        plan.tasks.add(task);
        snapshot.workspace().plan = plan;
        store.save(id, snapshot.revision(), snapshot.workspace());
        return task.id;
    }

    private void submitFeedback(MockHttpSession session, String task, String outcome, String mistakeNote) throws Exception {
        ok(body(post("/api/feedback").session(session), Map.of("taskId", task, "revision", store.snapshot(userId(session)).revision(),
                "outcome", outcome, "minutes", 18, "note", "", "mistakeNote", mistakeNote)));
    }

    private static long userId(MockHttpSession session) { return (long) session.getAttribute("userId"); }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
    }

    private JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private static void atcoderSubmissions(HttpExchange exchange) throws IOException {
        String query = exchange.getRequestURI().getQuery();
        if (!query.contains("user=mock_learner&")) {
            respond(exchange, 503, Map.of("error", "unavailable"));
            return;
        }
        long cursor = Long.parseLong(query.split("from_second=")[1]);
        CURSORS.add(cursor);
        List<Map<String, Object>> page = new ArrayList<>();
        if (cursor == 0) {
            for (int i = 1; i <= 500; i++) page.add(atcoderSubmission(i, 99 + i, "abc350_a", i == 1 || i == 500 ? "AC" : "WA"));
        } else if (cursor <= 599) {
            page.add(atcoderSubmission(500, 599, "abc350_a", "AC"));
            page.add(atcoderSubmission(501, 600, "abc350_c", "AC"));
        }
        respond(exchange, 200, page);
    }

    private static Map<String, Object> atcoderSubmission(long id, long time, String problem, String result) {
        return Map.of("id", id, "epoch_second", time, "problem_id", problem, "contest_id", "abc350", "result", result);
    }

    private static void respond(HttpExchange exchange, int code, Object body) throws IOException {
        try (exchange) {
            byte[] payload = HTTP_JSON.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(code, payload.length);
            exchange.getResponseBody().write(payload);
        }
    }
}
