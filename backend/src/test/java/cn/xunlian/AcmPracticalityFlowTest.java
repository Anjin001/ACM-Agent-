package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static cn.xunlian.Models.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AcmPracticalityFlowTest {
    static final String DB_URL = "jdbc:sqlite:" + Path.of("target", "test-acm-" + UUID.randomUUID() + ".db").toAbsolutePath()
            + "?journal_mode=WAL&busy_timeout=5000";
    static final Path AI_SETTINGS = Path.of("target", "ai-settings-acm-" + UUID.randomUUID());

    @DynamicPropertySource
    static void sqlite(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB_URL);
        registry.add("xunlian.ai-settings-directory", () -> AI_SETTINGS.toString());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired UtilityModeler utilityModeler;
    @MockitoBean PracticeProblemContext problemContext;

    @Test
    void demoHasUpsolvingHeatmapRatingBucketsAndCuratedTemplates() throws Exception {
        MockHttpSession demo = new MockHttpSession();
        send(demo, "POST", "/api/auth/demo", Map.of());

        JsonNode upsolving = getJson(demo, "/api/cf/upsolving");
        assertThat(upsolving.isArray()).isTrue();
        assertThat(upsolving.size()).isGreaterThanOrEqualTo(3);
        assertThat(upsolving.get(0).path("attempts").asInt()).isGreaterThan(0);

        JsonNode model = getJson(demo, "/api/profile/model");
        assertThat(model.path("activityHeatmap").size()).isEqualTo(364);
        assertThat(model.path("areaDifficultyMatrix").size()).isEqualTo(8);
        assertThat(model.path("activeDays90").asInt()).isGreaterThan(5);
        assertThat(model.path("cfRatingBuckets").size()).isGreaterThan(0);

        JsonNode templates = getJson(demo, "/api/templates");
        assertThat(templates.size()).isGreaterThanOrEqualTo(4);
        boolean hasCurated = false;
        for (JsonNode item : templates) {
            if ("curated-dp-foundation".equals(item.path("id").asText())) {
                hasCurated = true;
                assertThat(item.path("problemTitles").size()).isGreaterThan(0);
            }
        }
        assertThat(hasCurated).isTrue();

        JsonNode hint = send(demo, "POST", "/api/pet/hint", Map.of("question", "455A 状态转移卡住了"));
        assertThat(hint.path("reply").asText()).isNotBlank();
        assertThat(hint.path("problemCode").asText()).isEqualTo("455A");
    }

    @Test
    void manualAddAndRemovePlanTasksRespectRevisionAndDuplicates() throws Exception {
        MockHttpSession session = new MockHttpSession();
        JsonNode created = send(session, "POST", "/api/auth/register", Map.of(
                "username", "acm_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                "password", "testing-pass123"));
        long rev = created.path("revision").asLong();

        JsonNode added = send(session, "POST", "/api/plan/tasks", Map.of(
                "revision", rev,
                "problemId", "CF-455-A",
                "day", 2,
                "reason", "补题清单加入"));
        assertThat(added.path("workspace").path("plan").path("tasks").size()).isEqualTo(1);
        JsonNode task = added.path("workspace").path("plan").path("tasks").get(0);
        assertThat(task.path("problemId").asText()).isEqualTo("CF-455-A");
        assertThat(task.path("day").asInt()).isEqualTo(2);

        // 重复加入被拒绝
        mvc.perform(post("/api/plan/tasks").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("revision", added.path("revision").asLong(), "problemId", "CF-455-A"))))
                .andExpect(status().isBadRequest());

        // 陈旧 revision 拒绝删除
        mvc.perform(delete("/api/plan/tasks/" + task.path("id").asText() + "?revision=" + rev).session(session))
                .andExpect(status().isConflict());

        // 正常删除待做任务
        String removedBody = mvc.perform(delete("/api/plan/tasks/" + task.path("id").asText()
                        + "?revision=" + added.path("revision").asLong()).session(session))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode removed = json.readTree(removedBody);
        assertThat(removed.path("workspace").path("plan").path("tasks").size()).isZero();
    }

    @Test
    void utilitySlopeDetectsTwoWeekProgress() {
        Workspace ws = new Workspace();
        Problem p1 = new Problem();
        p1.id = "CF-1";
        p1.tags = List.of("动态规划");
        p1.rating = 1200;
        p1.minutes = 40;

        Feedback week1 = new Feedback();
        week1.problemId = "CF-1";
        week1.outcome = "stuck";
        week1.minutes = 60;
        week1.createdAt = "2026-10-05T10:00:00Z";

        Feedback week2 = new Feedback();
        week2.problemId = "CF-1";
        week2.outcome = "independent";
        week2.minutes = 30;
        week2.createdAt = "2026-10-12T10:00:00Z";

        ws.feedback.add(week1);
        ws.feedback.add(week2);

        UtilitySummary summary = utilityModeler.build(ws, List.of(p1), 1200);
        assertThat(summary.trend).hasSize(2);
        assertThat(summary.slope).isEqualTo(1);
    }

    private JsonNode getJson(MockHttpSession session, String path) throws Exception {
        return json.readTree(mvc.perform(get(path).session(session)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode send(MockHttpSession session, String method, String path, Object body) throws Exception {
        var builder = method.equals("PUT") ? put(path) : post(path);
        return json.readTree(mvc.perform(builder.session(session).contentType(MediaType.APPLICATION_JSON)
                        .characterEncoding("UTF-8").content(json.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
