package cn.xunlian;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class IdeFlowTest {
    private static Path tempDir;

    @DynamicPropertySource
    static void db(DynamicPropertyRegistry registry) throws Exception {
        tempDir = Files.createTempDirectory("xunlian-ide-test");
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + tempDir.resolve("test.db") + "?journal_mode=WAL&busy_timeout=5000&foreign_keys=on");
    }

    @Autowired
    private MockMvc mvc;

    @Test
    void parsesLuoguIdeStatementWithLimitsAndSamples() {
        var ctx = new PracticeProblemContext(new ObjectMapper());
        var page = Jsoup.parse("""
                <script id="lentille-context" type="application/json">
                  {
                    "data": {
                      "problem": {
                        "pid": "P1162",
                        "limits": {"time": [1000], "memory": [131072]},
                        "content": {
                          "background": "背景说明",
                          "description": "将闭合圈中的 0 改为 2。",
                          "formatI": "第一行输入 n。",
                          "formatO": "输出方阵。",
                          "hint": "从外围补一圈 0 做 BFS。"
                        },
                        "samples": [["2\\n0 0\\n0 0\\n", "0 0\\n0 0\\n"]]
                      }
                    }
                  }
                </script>
                """);
        var st = ctx.fromLuoguIde(page, "https://www.luogu.com.cn/problem/P1162", "P1162").orElseThrow();
        assertThat(st.source()).isEqualTo("luogu");
        assertThat(st.timeLimitMs()).isEqualTo(1000);
        assertThat(st.memoryLimitMb()).isEqualTo(128);
        assertThat(st.description()).contains("背景说明").contains("闭合圈");
        assertThat(st.hint()).contains("BFS");
        assertThat(st.samples()).hasSize(1);
    }

    @Test
    void listsDemoTasksFetchesStatementAndRecordsPetSubmission() throws Exception {
        MockHttpSession session = new MockHttpSession();
        var tasksRes = mvc.perform(get("/api/ide/tasks").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.planTasks").isArray())
                .andExpect(jsonPath("$.planTasks[?(@.problemId=='CF-474-B')]").exists())
                .andExpect(jsonPath("$.planTasks[?(@.problemId=='LG-P1162')]").exists())
                .andReturn();

        var root = new ObjectMapper().readTree(tasksRes.getResponse().getContentAsString());
        String cfTaskId = "";
        for (var node : root.path("planTasks")) {
            if ("CF-474-B".equals(node.path("problemId").asText())) {
                cfTaskId = node.path("taskId").asText();
            }
        }
        assertThat(cfTaskId).isNotBlank();

        mvc.perform(get("/api/ide/problems/CF-474-B/statement").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.problem.code").value("474B"))
                .andExpect(jsonPath("$.statement.description").isNotEmpty())
                .andExpect(jsonPath("$.statement.samples[0].input").isNotEmpty());

        mvc.perform(get("/api/ide/problems/LG-P1162/statement").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.problem.platform").value("LG"))
                .andExpect(jsonPath("$.statement.samples[0].output").isNotEmpty());

        String payload = """
                {
                  "taskId": "%s",
                  "problemId": "CF-474-B",
                  "mode": "local+oj",
                  "localVerdict": "AC",
                  "passedSamples": 1,
                  "totalSamples": 1,
                  "findingsCount": 0,
                  "reviewSummary": "",
                  "ojPlatform": "Codeforces",
                  "ojVerdict": "OK",
                  "ojSubmissionUrl": "https://codeforces.com/contest/474/submission/1",
                  "minutes": 18,
                  "markCompleted": true,
                  "note": "桌宠提交一次通过"
                }
                """.formatted(cfTaskId);

        mvc.perform(post("/api/ide/submit-record")
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.taskUpdated").value(true))
                .andExpect(jsonPath("$.taskStatus").value("independent"));
    }
}
