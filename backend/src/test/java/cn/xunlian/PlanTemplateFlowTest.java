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
class PlanTemplateFlowTest {
    static final String DB_URL = "jdbc:sqlite:" + Path.of("target", "test-templates-" + UUID.randomUUID() + ".db").toAbsolutePath()
            + "?journal_mode=WAL&busy_timeout=5000";
    static final Path AI_SETTINGS = Path.of("target", "ai-settings-templates-" + UUID.randomUUID());

    @DynamicPropertySource
    static void sqlite(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB_URL);
        registry.add("xunlian.ai-settings-directory", () -> AI_SETTINGS.toString());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean PracticeProblemContext problemContext;

    @Test
    void savesPlanAndAnotherAccountReusesIt() throws Exception {
        MockHttpSession owner = register("owner");
        JsonNode generated = seedPlan(owner);
        JsonNode plan = generated.path("workspace").path("plan");
        String firstProblem = plan.path("tasks").path(0).path("problemId").asText();

        JsonNode saved = send(owner, "POST", "/api/templates",
                Map.of("title", "  二分稳步方案  ", "description", "每天先手算样例再提交"));
        assertThat(saved.path("author").asText()).isNotBlank();
        assertThat(saved.path("authorId").asLong()).isEqualTo(((Long) owner.getAttribute("userId")).longValue());
        assertThat(saved.path("topics").size()).isGreaterThan(0);
        assertThat(saved.path("level").asInt()).isGreaterThan(0);
        assertThat(saved.path("title").asText()).isEqualTo("二分稳步方案");
        assertThat(saved.path("taskCount").asInt()).isEqualTo(plan.path("tasks").size());
        assertThat(saved.path("plan").path("tasks").path(0).path("status").asText()).isEqualTo("todo");
        assertThat(saved.path("mine").asBoolean()).isTrue();

        MockHttpSession other = register("reader");
        JsonNode library = getJson(other, "/api/templates");
        JsonNode shared = findTemplate(library, saved.path("id").asText());
        assertThat(shared).isNotNull();
        assertThat(shared.path("mine").asBoolean()).isFalse();
        assertThat(shared.path("description").asText()).isEqualTo("每天先手算样例再提交");

        JsonNode applied = send(other, "POST", "/api/templates/" + saved.path("id").asText() + "/use", Map.of("revision", 0));
        JsonNode reused = applied.path("workspace").path("plan");
        assertThat(reused.path("tasks").size()).isEqualTo(plan.path("tasks").size());
        assertThat(reused.path("tasks").path(0).path("problemId").asText()).isEqualTo(firstProblem);
        assertThat(reused.path("tasks").path(0).path("status").asText()).isEqualTo("todo");
        assertThat(reused.path("tasks").path(0).path("id").asText())
                .isNotEqualTo(plan.path("tasks").path(0).path("id").asText());
        assertThat(reused.path("weekStart").asText()).matches("\\d{4}-\\d{2}-\\d{2}");
        assertThat(reused.path("explanation").asText()).contains("二分稳步方案");
        assertThat(reused.path("basis").size()).isZero();
        assertThat(reused.path("version").asInt()).isGreaterThan(0);
        assertThat(applied.path("revision").asLong()).isGreaterThan(0);
        assertThat(applied.path("workspace").path("feedback").size()).isZero();

        JsonNode after = getJson(other, "/api/templates");
        assertThat(findTemplate(after, saved.path("id").asText()).path("useCount").asInt()).isEqualTo(1);
    }

    @Test
    void validatesInputOwnershipAndRevision() throws Exception {
        MockHttpSession guest = new MockHttpSession();
        send(guest, "POST", "/api/auth/demo", Map.of());
        mvc.perform(post("/api/templates").session(guest).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("title", "演示账号方案"))))
                .andExpect(status().isForbidden());
        assertThat(getJson(guest, "/api/templates").isArray()).isTrue();

        MockHttpSession session = register("writer");
        mvc.perform(post("/api/templates").session(session).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("title", "没有计划的方案"))))
                .andExpect(status().isBadRequest());
        JsonNode generated = seedPlan(session);
        mvc.perform(post("/api/templates").session(session).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("title", "  "))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/templates").session(session).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("title", "a".repeat(61)))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/templates").session(session).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("title", "说明过长", "description", "x".repeat(501)))))
                .andExpect(status().isBadRequest());

        JsonNode saved = send(session, "POST", "/api/templates", Map.of("title", "可复用的方案", "description", "适合入门"));
        String id = saved.path("id").asText();
        // 演示空间可以浏览，但保存和采用都必须先登录个人账号。
        mvc.perform(post("/api/templates/" + id + "/use").session(guest).contentType(MediaType.APPLICATION_JSON)
                .content("{\"revision\":0}")).andExpect(status().isForbidden());
        assertThat(findTemplate(getJson(guest, "/api/templates"), id).path("useCount").asInt()).isZero();
        MockHttpSession other = register("stranger");
        mvc.perform(delete("/api/templates/" + id).session(other)).andExpect(status().isNotFound());
        mvc.perform(post("/api/templates/" + id + "/use").session(other).contentType(MediaType.APPLICATION_JSON)
                .content("{\"revision\":99}")).andExpect(status().isConflict());
        mvc.perform(post("/api/templates/missing-id/use").session(other).contentType(MediaType.APPLICATION_JSON)
                .content("{\"revision\":0}")).andExpect(status().isNotFound());

        // 陈旧 revision 的采用请求被拒绝，不会改动工作区。
        long before = getJson(other, "/api/state").path("revision").asLong();
        mvc.perform(post("/api/templates/" + id + "/use").session(other).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("revision", before - 1))))
                .andExpect(status().isConflict());
        assertThat(getJson(other, "/api/state").path("revision").asLong()).isEqualTo(before);

        mvc.perform(delete("/api/templates/" + id).session(session)).andExpect(status().isOk());
        assertThat(findTemplate(getJson(session, "/api/templates"), id)).isNull();
        mvc.perform(delete("/api/templates/" + id).session(session)).andExpect(status().isNotFound());
    }

    @Test
    void reuseKeepsFeedbackAndCanBeUndone() throws Exception {
        MockHttpSession session = register("undo");
        JsonNode generated = seedPlan(session);
        JsonNode task = generated.path("workspace").path("plan").path("tasks").path(0);
        JsonNode reviewed = send(session, "POST", "/api/feedback", Map.of("revision", generated.path("revision").asLong(),
                "taskId", task.path("id").asText(), "outcome", "independent", "minutes", 33, "note", "独立完成了二分边界"));
        JsonNode saved = send(session, "POST", "/api/templates", Map.of("title", "带复盘的方案"));
        JsonNode applied = send(session, "POST", "/api/templates/" + saved.path("id").asText() + "/use",
                Map.of("revision", reviewed.path("revision").asLong()));
        assertThat(applied.path("workspace").path("feedback").size()).isEqualTo(1);
        assertThat(applied.path("workspace").path("feedback").path(0).path("minutes").asInt()).isEqualTo(33);
        assertThat(applied.path("workspace").path("history").size()).isGreaterThanOrEqualTo(1);

        JsonNode undone = send(session, "POST", "/api/plan/undo", Map.of("revision", applied.path("revision").asLong()));
        assertThat(undone.path("workspace").path("feedback").size()).isEqualTo(1);
        assertThat(undone.path("workspace").path("feedback").path(0).path("note").asText()).contains("二分边界");
    }

    private JsonNode findTemplate(JsonNode list, String id) {
        for (JsonNode item : list) if (id.equals(item.path("id").asText())) return item;
        return null;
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

    private MockHttpSession register(String label) throws Exception {
        MockHttpSession session = new MockHttpSession();
        send(session, "POST", "/api/auth/register", Map.of("username",
                label + "_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                "password", "testing-pass123"));
        return session;
    }

    private JsonNode send(MockHttpSession session, String method, String path, Object body) throws Exception {
        var builder = method.equals("PUT") ? put(path) : post(path);
        return json.readTree(mvc.perform(builder.session(session).contentType(MediaType.APPLICATION_JSON)
                        .characterEncoding("UTF-8").content(json.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }
}
