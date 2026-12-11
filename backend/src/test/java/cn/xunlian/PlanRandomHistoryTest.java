package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static cn.xunlian.Models.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class PlanRandomHistoryTest {
    static final String DB_URL = "jdbc:sqlite:" + Path.of("target", "test-random-history-" + UUID.randomUUID() + ".db").toAbsolutePath()
            + "?journal_mode=WAL&busy_timeout=5000";
    static final Path AI_SETTINGS = Path.of("target", "ai-settings-random-history-" + UUID.randomUUID());

    @DynamicPropertySource
    static void sqlite(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> DB_URL);
        registry.add("xunlian.ai-settings-directory", () -> AI_SETTINGS.toString());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean PracticeProblemContext problemContext;

    @Test
    void repeatedGenerationRotatesTasksAndRestoreWorks() throws Exception {
        MockHttpSession session = new MockHttpSession();
        send(session, "POST", "/api/auth/register", Map.of("username",
                "rotate_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                "password", "testing-pass123"));

        JsonNode generated = send(session, "POST", "/api/plan/generate", Map.of("revision", 0));
        JsonNode profile = generated.path("workspace").path("profile").deepCopy();
        ((ObjectNode) profile).set("dailyMinutes", json.valueToTree(List.of(480, 480, 480, 480, 480, 480, 480)));
        generated = send(session, "PUT", "/api/profile",
                Map.of("revision", generated.path("revision").asLong(), "profile", profile));
        generated = send(session, "POST", "/api/plan/generate",
                Map.of("revision", generated.path("revision").asLong()));
        assertThat(generated.path("workspace").path("plan").path("tasks").size()).isGreaterThan(2);

        JsonNode first = generated;
        JsonNode second = send(session, "POST", "/api/plan/generate",
                Map.of("revision", first.path("revision").asLong()));
        JsonNode third = send(session, "POST", "/api/plan/generate",
                Map.of("revision", second.path("revision").asLong()));

        Set<String> firstIds = problemIds(first);
        Set<String> secondIds = problemIds(second);
        Set<String> thirdIds = problemIds(third);
        assertThat(secondIds).isNotEqualTo(firstIds);
        assertThat(thirdIds).isNotEqualTo(secondIds);
        assertThat(third.path("workspace").path("history").size()).isGreaterThanOrEqualTo(2);
        JsonNode history = third.path("workspace").path("history");
        assertThat(history.get(history.size() - 1).path("version").asInt())
                .isEqualTo(second.path("workspace").path("plan").path("version").asInt());
        assertThat(first.path("workspace").path("plan").path("createdAt").asText()).isNotBlank();

        // 恢复到第一版：任务回到当时的选择，当前版本进入历史，且恢复本身可撤销。
        int target = first.path("workspace").path("plan").path("version").asInt();
        JsonNode restored = send(session, "POST", "/api/plan/restore",
                Map.of("revision", third.path("revision").asLong(), "version", target));
        assertThat(problemIds(restored)).isEqualTo(firstIds);
        assertThat(restored.path("workspace").path("plan").path("version").asInt())
                .isGreaterThan(third.path("workspace").path("plan").path("version").asInt());
        assertThat(restored.path("workspace").path("plan").path("explanation").asText()).contains("历史版本");

        JsonNode undone = send(session, "POST", "/api/plan/undo",
                Map.of("revision", restored.path("revision").asLong()));
        assertThat(problemIds(undone)).isEqualTo(thirdIds);

        mvc.perform(post("/api/plan/restore").session(session).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("revision", undone.path("revision").asLong(), "version", 9999))))
                .andExpect(status().isBadRequest());
    }

    private Set<String> problemIds(JsonNode state) {
        Set<String> ids = new HashSet<>();
        state.path("workspace").path("plan").path("tasks").forEach(task -> ids.add(task.path("problemId").asText()));
        return ids;
    }

    private JsonNode send(MockHttpSession session, String method, String path, Object body) throws Exception {
        var builder = method.equals("PUT") ? put(path) : post(path);
        return json.readTree(mvc.perform(builder.session(session).contentType(MediaType.APPLICATION_JSON)
                        .characterEncoding("UTF-8").content(json.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
    }
}
