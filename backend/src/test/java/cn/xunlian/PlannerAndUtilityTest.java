package cn.xunlian;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.xunlian.Models.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlannerAndUtilityTest {
    private final UtilityModeler utility = new UtilityModeler();

    @Test
    void computesTrainingUtilityFromGainDifficultyAndOverrun() {
        Workspace workspace = new Workspace();
        Problem rated = problem("rated", "二分", 1400, 40);
        Problem unrated = problem("unrated", "搜索", null, 40);
        workspace.feedback.add(feedback(rated.id, "independent", 60, "2026-11-02T10:00:00Z"));
        workspace.feedback.add(feedback(unrated.id, "editorial", 20, "2026-11-03T10:00:00Z"));
        workspace.feedback.add(feedback(rated.id, "stuck", 120, "2026-11-04T10:00:00Z"));

        UtilitySummary summary = utility.build(workspace, List.of(rated, unrated), 1200);
        assertThat(summary.points).extracting(UtilityPoint::gain).containsExactly(1.0, 0.4, 0.15);
        assertThat(summary.points).extracting(UtilityPoint::valence).containsExactly(0.75, 0.5, 0.75);
        assertThat(summary.points).extracting(UtilityPoint::cost).containsExactly(0.5, 0.0, 1.0);
        assertThat(summary.points.get(0).utility()).isEqualTo(1.25);
        for (UtilityPoint point : summary.points) {
            assertThat(point.utility()).isEqualTo(point.gain() + point.valence() - point.cost());
        }
        assertThat(summary.avgUtility).isCloseTo(2.05 / 3, offset(0.000001));
    }

    @Test
    void tracksSlopeAndGeneratesReceiptsForNewAndEstablishedLearners() {
        Workspace workspace = new Workspace();
        Problem rated = problem("rated", "二分", 1200, 40);
        assertThat(utility.build(workspace, List.of(rated), 1200).receipt).contains("还没有训练记录");
        workspace.feedback.add(feedback(rated.id, "stuck", 80, "2026-11-02T10:00:00Z"));
        workspace.feedback.add(feedback(rated.id, "editorial", 40, "2026-11-09T10:00:00Z"));
        workspace.feedback.add(feedback(rated.id, "independent", 40, "2026-11-16T10:00:00Z"));
        workspace.feedback.add(feedback(rated.id, "independent", 40, "2026-11-23T10:00:00Z"));

        UtilitySummary rising = utility.build(workspace, List.of(rated), 1200);
        assertThat(rising.slope).isEqualTo(1);
        assertThat(rising.topics).singleElement().satisfies(topic -> assertThat(topic.slope).isEqualTo(1));
        assertThat(rising.receipt).contains("累计 4 次训练", "效用最高的专题是 二分", "本周独立完成率 100%");

        workspace.feedback.get(0).outcome = "independent";
        workspace.feedback.get(1).outcome = "independent";
        workspace.feedback.get(2).outcome = "editorial";
        workspace.feedback.get(3).outcome = "stuck";
        UtilitySummary falling = utility.build(workspace, List.of(rated), 1200);
        assertThat(falling.slope).isEqualTo(-1);
        assertThat(falling.receipt).contains("本周独立完成率 0%");
    }

    @Test
    void shiftsTheDifficultyBandAtTheIndependentRateThresholds() {
        Planner planner = new Planner(mock(CoachStore.class), mock(TopicService.class));
        Problem binary = problem("binary", "二分", 1200, 35);
        assertThat(band(planner, binary, 3, 4)).containsExactly(1100, 1500);
        assertThat(band(planner, binary, 2, 5)).containsExactly(1000, 1250);
        assertThat(band(planner, binary, 2, 3)).containsExactly(1000, 1400);
        assertThat(band(planner, binary, 2, 2)).containsExactly(1000, 1400);
    }

    @Test
    void schedulesADecayedTopicForTheFirstDayWithBudget() {
        CoachStore store = mock(CoachStore.class);
        Planner planner = new Planner(store, mock(TopicService.class));
        Problem previouslySolved = problem("previous", "二分", 1200, 35);
        Problem recentlySolved = problem("recent", "搜索", 1200, 35);
        Problem review = problem("review", "二分", 1200, 35);
        Problem freshTopic = problem("fresh", "搜索", 1200, 35);
        when(store.problems()).thenReturn(List.of(previouslySolved, recentlySolved, review, freshTopic));
        Workspace workspace = new Workspace();
        workspace.profile.dailyMinutes = List.of(60, 60, 20, 45, 45, 0, 0);
        workspace.feedback.add(feedback(previouslySolved.id, "independent", 35, Instant.now().minus(20, ChronoUnit.DAYS).toString()));
        workspace.feedback.add(feedback(recentlySolved.id, "independent", 35, Instant.now().minus(3, ChronoUnit.DAYS).toString()));

        Task task = ReflectionTestUtils.invokeMethod(planner, "reviewTask", workspace,
                List.of(freshTopic, review), Set.of(), 2, Map.of());
        assertThat(task).isNotNull();
        assertThat(task.problemId).isEqualTo(review.id);
        assertThat(task.day).isEqualTo(3);
        assertThat(task.minutes).isEqualTo(35);
        assertThat(task.reason).contains("20 天", "对抗遗忘");
    }

    private int[] band(Planner planner, Problem problem, int independent, int samples) {
        return ReflectionTestUtils.invokeMethod(planner, "zpdBand", problem,
                Map.of("二分", new double[]{independent, samples}), 1200);
    }

    private Problem problem(String id, String topic, Integer rating, int minutes) {
        Problem problem = new Problem();
        problem.id = id;
        problem.tags = List.of(topic);
        problem.rating = rating;
        problem.minutes = minutes;
        return problem;
    }

    private Feedback feedback(String problemId, String outcome, int minutes, String createdAt) {
        Feedback feedback = new Feedback();
        feedback.problemId = problemId;
        feedback.outcome = outcome;
        feedback.minutes = minutes;
        feedback.createdAt = createdAt;
        return feedback;
    }
}
