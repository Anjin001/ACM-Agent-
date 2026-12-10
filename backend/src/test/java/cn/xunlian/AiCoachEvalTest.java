package cn.xunlian;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentMatchers;
import org.springframework.mock.web.MockHttpSession;

import java.net.InetSocketAddress;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;

import static cn.xunlian.Models.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AiCoachEvalTest {
    private final ObjectMapper json = new ObjectMapper();
    private final PromptTemplates prompts = new PromptTemplates();
    private final CoachStore store = mock(CoachStore.class);
    private final TopicService topics = mock(TopicService.class);
    private final Planner planner = new Planner(store, topics);
    private final UtilityModeler utility = new UtilityModeler();
    private final Workspace workspace = new Workspace();
    private final Account learner = new Account(1, "offline_learner", "", false);

    AiCoachEvalTest() throws Exception {
        workspace.profile.level = 1200;
        workspace.profile.topics = List.of("二分");
        when(topics.names()).thenReturn(Set.of("二分", "搜索"));
        when(topics.matches(any(Problem.class), anyString())).thenAnswer(call -> call.<Problem>getArgument(0).tags.contains(call.getArgument(1)));
        when(store.snapshot(learner.id())).thenReturn(new Snapshot(0, workspace));
        when(store.excluded(learner.id(), workspace)).thenAnswer(call -> new HashSet<String>());
        when(store.copy(any(Plan.class), eq(Plan.class))).thenAnswer(call -> json.readValue(json.writeValueAsBytes(call.getArgument(0)), Plan.class));
        when(store.copy(any(Profile.class), eq(Profile.class))).thenAnswer(call -> json.readValue(json.writeValueAsBytes(call.getArgument(0)), Profile.class));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "New learner with sparse evidence,1,2,1000,1400",
            "Learner repeatedly needing the editorial,2,5,1000,1250",
            "Learner ready to stretch above their level,3,4,1100,1500"
    })
    void candidateDifficultyStaysInAdaptiveZpdBand(String scenario, int independent, int samples, int min, int max) {
        Problem practiced = problem("practiced", 1200, 20);
        when(store.problem(practiced.id)).thenReturn(practiced);
        for (int i = 0; i < samples; i++) {
            Feedback item = new Feedback();
            item.problemId = practiced.id;
            item.outcome = i < independent ? "independent" : "editorial";
            workspace.feedback.add(item);
        }
        List<Problem> catalog = List.of(problem("below", min - 1, 20), problem("low", min, 20),
                problem("mid", 1200, 20), problem("high", max, 20), problem("above", max + 1, 20));
        when(store.problems()).thenReturn(catalog);
        assertThat(planner.candidates(learner.id(), workspace)).extracting(problem -> problem.id)
                .containsExactlyInAnyOrder("low", "mid", "high");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "Learner with one short training slot,25,1",
            "Learner on a full rest week,0,0"
    })
    void planRespectsDailyTimeBudget(String scenario, int finalDayBudget, int expectedTasks) {
        workspace.profile.dailyMinutes = List.of(0, 0, 0, 0, 0, 0, finalDayBudget);
        when(store.problems()).thenReturn(List.of(problem("fits", 1200, 25), problem("over-budget", 1200, 26)));
        Plan plan = planner.generate(learner.id(), workspace, "");
        assertThat(plan.tasks).hasSize(expectedTasks)
                .allSatisfy(task -> assertThat(task.problemId).isEqualTo("fits"));
        for (int day = 0; day < plan.dailyMinutes.size(); day++) {
            int currentDay = day;
            int scheduled = plan.tasks.stream().filter(task -> task.day == currentDay).mapToInt(task -> task.minutes).sum();
            assertThat(scheduled).isLessThanOrEqualTo(plan.dailyMinutes.get(day));
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "Learner with a grounded model citation,边界条件,false,false",
            "Learner with an embellished model citation,二分常漏边界条件并已赢得比赛,true,true"
    })
    void modelPlanChecksMemoryCitationsAndNeverCommitsOverscheduledWork(String scenario, String citation,
                                                                         boolean rejectCitation, boolean overschedule) throws Exception {
        String evidence = "二分常漏边界条件";
        Problem candidate = problem("candidate", 1200, 20);
        when(store.problems()).thenReturn(List.of(candidate));
        when(store.codeforcesEvidence(learner.id(), workspace)).thenReturn(Map.of());
        workspace.profile.dailyMinutes = Collections.nCopies(7, 25);
        Plan original = planner.generate(learner.id(), workspace, "", List.of(evidence));
        Proposal proposal = new Proposal();
        proposal.plan = original;
        int today = LocalDate.now(ZoneId.of("Asia/Shanghai")).getDayOfWeek().getValue() - 1;
        byte[] providerReply = providerReply(candidate.id, today, 20, citation);
        byte[] overBudgetReply = providerReply(candidate.id, today, 26, citation);
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        HttpServer provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                byte[] reply = attempts.getAndIncrement() == 0 ? providerReply : overBudgetReply;
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        provider.start();
        try {
            LocalAiSettings settings = mock(LocalAiSettings.class);
            when(settings.read(learner)).thenReturn(new LocalAiSettings.Credentials(
                    "http://127.0.0.1:" + provider.getAddress().getPort() + "/v1", "offline", "evaluation-only-key"));
            AiCoach coach = new AiCoach(json, store, settings, utility, prompts);
            coach.refine(learner, proposal, workspace, List.of(candidate), "", List.of(evidence), new ProfileModel());
            assertThat(proposal.engine).isEqualTo("model");
            assertThat(proposal.basis).contains(evidence);
            if (rejectCitation) assertThat(proposal.basis).containsExactly(evidence);
            else assertThat(proposal.basis).contains(citation);
            if (overschedule) {
                Proposal fallback = new Proposal();
                fallback.plan = original;
                coach.refine(learner, fallback, workspace, List.of(candidate), "", List.of(evidence), new ProfileModel());
                assertThat(fallback.engine).isEqualTo("rules");
                assertThat(fallback.plan).isSameAs(original);
                assertThat(fallback.modelMessage).contains("使用规则方案");
                assertThat(attempts.get()).isEqualTo(2);
            }
        } finally {
            provider.stop(0);
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "Learner using conceptual hints,2,independent",
            "Learner using the pseudocode hint,3,editorial"
    })
    void feedbackOutcomeReflectsTheHighestHintUsed(String scenario, int level, String expected) {
        Task task = new Task();
        task.id = "task";
        task.problemId = "CF-4-A";
        workspace.plan = new Plan();
        workspace.plan.tasks.add(task);

        SessionSupport sessions = mock(SessionSupport.class);
        StateService state = mock(StateService.class);
        CoachMemory memory = mock(CoachMemory.class);
        HintService hints = mock(HintService.class);
        ReviewScheduleService reviews = mock(ReviewScheduleService.class);
        MockHttpSession session = new MockHttpSession();
        when(sessions.userId(session)).thenReturn(learner.id());
        when(state.state(session)).thenReturn(new LinkedHashMap<>());
        when(hints.maxLevel(learner.id(), task.problemId)).thenReturn(level);
        when(store.updateLatest(eq(learner.id()), ArgumentMatchers.<Function<Snapshot, Object>>any())).thenAnswer(call ->
                call.<Function<Snapshot, Object>>getArgument(1).apply(new Snapshot(0, workspace)));
        PlanController controller = new PlanController(sessions, state, store, topics, planner, mock(AiCoach.class),
                mock(CodeforcesClient.class), memory, new ProfileModeler(), utility, hints, reviews);

        controller.feedback(new FeedbackRequest(0, task.id, "independent", 30, "", "", ""), session);
        assertThat(workspace.feedback).singleElement().satisfies(feedback -> {
            assertThat(feedback.hintLevelUsed).isEqualTo(level);
            assertThat(feedback.outcome).isEqualTo(expected);
            verify(reviews).enrollFromFeedback(learner.id(), feedback);
        });
        assertThat(task.status).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "Forgetful learner asking about old errors,有哪些到期错题？,get_due_reviews,边界检查题",
            "Learner diagnosing an empty week,帮我检查本周计划的时间预算,inspect_current_plan,周训练时间预算",
            "Learner looking for a rated binary search task,推荐 1100-1300 分二分题,search_candidate_problems,二分候选题"
    })
    void ruleAgentChoosesRelevantToolsAndUsesTheirEvidence(String scenario, String question, String firstTool, String evidence) {
        AiCoach ai = mock(AiCoach.class);
        when(ai.featureCompletion(eq(learner), eq(prompts.coachAgent), any())).thenReturn(json.missingNode());
        ReviewScheduleService reviews = mock(ReviewScheduleService.class);
        Problem review = problem("old", 1200, 20);
        review.title = "边界检查题";
        var item = new ReviewScheduleService.Item(review, 1, 1, "2026-12-08T00:00:00Z", 2,
                "stuck", List.of("边界"), "检查边界", 0, "active");
        when(reviews.due(learner.id())).thenReturn(new ReviewScheduleService.Due(1, 0, 0, List.of(item), List.of()));
        when(reviews.mistakes(learner.id(), "all", "active")).thenReturn(new ReviewScheduleService.Mistakes(Map.of("边界", 1), List.of(item)));
        Problem candidate = problem("binary", 1200, 25);
        candidate.title = "二分候选题";
        when(store.problems()).thenReturn(List.of(candidate, problem("too-hard", 1500, 25)));
        var agent = new CoachAgentService(store, new ProfileModeler(), utility, mock(CoachMemory.class), reviews, planner, topics,
                mock(LocalJudgeService.class), mock(VirtualContestService.class), ai, prompts, json);
        CoachAgentService.Reply response = agent.coach(learner, new CoachAgentService.Ask(question, List.of()));
        assertThat(response.engine()).isEqualTo("rules");
        assertThat(response.toolCalls().get(0).tool()).isEqualTo(firstTool);
        assertThat(response.answer()).contains(evidence);
        if ("search_candidate_problems".equals(firstTool)) {
            assertThat(response.suggestedProblems()).extracting(problem -> problem.id).containsExactly("binary");
        }
    }

    private byte[] providerReply(String problemId, int day, int minutes, String citation) throws Exception {
        String content = json.writeValueAsString(Map.of("basis", List.of(citation), "tasks", List.of(Map.of(
                "problemId", problemId, "day", day, "minutes", minutes, "reason", "练习二分边界"))));
        return json.writeValueAsBytes(Map.of("choices", List.of(Map.of("message", Map.of("content", content)))));
    }

    private static Problem problem(String id, int rating, int minutes) {
        Problem problem = new Problem();
        problem.id = id;
        problem.code = id;
        problem.title = id;
        problem.rating = rating;
        problem.minutes = minutes;
        problem.tags = List.of("二分");
        return problem;
    }
}
