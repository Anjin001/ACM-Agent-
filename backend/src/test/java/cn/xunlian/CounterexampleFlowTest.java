package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import static cn.xunlian.Models.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc
class CounterexampleFlowTest {
    static final Path DB = Path.of("target", "transfer-test-" + UUID.randomUUID() + ".db").toAbsolutePath();
    @DynamicPropertySource static void settings(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", () -> "jdbc:sqlite:" + DB + "?journal_mode=WAL&busy_timeout=5000");
        r.add("xunlian.ai-settings-directory", () -> DB + "-ai");
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CoachStore coach;
    @Autowired CounterexampleStore study;
    @Autowired JdbcTemplate db;

    @Test void capturesPrivateEvidenceAndRetainsOriginalAfterRepair() throws Exception {
        var session = account();
        var other = account();
        String task = lab(session);
        String path = "/api/counterexamples/probes/" + task;
        request(other, path, null, 404);
        assertThat(request(session, path + "/open", Map.of(), 200).path("ordering").asText()).isEqualTo("fixed");
        request(session, path + "/confirm", Map.of("confirmed", true), 409);
        request(session, path + "/check", Map.of("actual", List.of(1, 2)), 400);
        var output = Map.of("output", "0\r\n 4 0 1\t3 4\n");
        JsonNode check = request(session, path + "/check", output, 200);
        assertThat(check.path("check").path("candidate").asText()).isEqualTo("STRICT_LIMIT");
        assertThat(check.path("check").path("contrastNumbers").size()).isLessThan(6);
        assertThat(request(session, path + "/check", output, 200)).isEqualTo(check);
        request(session, path + "/check", Map.of("output", "0 4 1 3 4 5"), 409);
        request(session, path + "/confirm", Map.of("confirmed", true), 200);
        var corrected = request(session, path + "/repair", Map.of("output","0 4 1 3 4 5"), 200);
        assertThat(corrected.path("repair").path("differences").isEmpty()).isTrue();
        assertThat(corrected.path("check")).isEqualTo(check.path("check"));
        var history = request(session, "/api/counterexamples/history", null, 200);
        assertThat(history.get(0).path("taskId").asText()).isEqualTo(task);
        assertThat(history.get(0).path("state").asText()).isEqualTo("confirmed");
        assertThat(request(other, "/api/counterexamples/history", null, 200).isEmpty()).isTrue();
        assertThat(request(session, "/api/state", null, 200).toString()).doesNotContain("cf706b-batch-v2");
        request(session, path + "/confirm", Map.of("confirmed", false), 200);
        assertThat(request(session, path, null, 200).path("check")).isEqualTo(check.path("check"));
    }

    @Test void retiredHandTraceRoutesAreGoneAndOldRowsRoundTripPrivately() throws Exception {
        var session = account();
        String task = lab(session);
        long id = user(session);
        var legacy = json.createObjectNode();
        legacy.putObject("entries");
        legacy.putObject("retest").put("id","private-retired-round").put("skipped",false);
        legacy.putArray("seen").add("BOOKS");
        legacy.putArray("finished").addObject().put("id","old-result");
        db.update("INSERT INTO transfer_study(user_id,revision,payload) VALUES(?,0,?)", id, legacy.toString());

        request(session, "/api/transfer/retest", null, 404);
        request(session, "/api/transfer/retest/queue/" + task, Map.of(), 404);
        request(session, "/api/transfer/retest/commit", Map.of(), 404);
        var card = request(session, "/api/counterexamples/probes/" + task + "/open", Map.of(), 200);
        assertThat(card.toString()).doesNotContain("private-retired-round", "old-result", "canQueue");
        var saved = json.readTree(db.queryForObject("SELECT payload FROM transfer_study WHERE user_id=?", String.class, id));
        for (String key : List.of("retest","seen","finished")) assertThat(saved.path(key)).isEqualTo(legacy.path(key));
    }

    @Test void resumesSameProblemAcrossPlanReplacementAndPreservesExactSaveReceipt() throws Exception {
        var session = account();
        String original = lab(session);
        Snapshot s = coach.snapshot(user(session));
        s.workspace().plan = new Plan();
        Task replacement = new Task();
        replacement.problemId = CounterexamplePack.SOURCE;
        replacement.id = "replacement-task";
        replacement.minutes = 15;
        s.workspace().plan.tasks.add(replacement);
        coach.save(user(session), s.revision(), s.workspace());
        assertThat(request(session, "/api/practice", Map.of("taskId", replacement.id), 200)
                .path("practice").path("taskId").asText()).isEqualTo(original);
        String uri = "/api/practice/" + original + "/finish";
        var form = Map.of("result","not_passed","externalHelp","none","minutes",10,"note","first-note");
        String feedback = request(session, uri, form, 200).path("practice").path("feedbackId").asText();
        assertThat(request(session, uri, form, 200).path("practice").path("feedbackId").asText()).isEqualTo(feedback);
        request(session, uri, Map.of("result","not_passed","externalHelp","none","minutes",10,"note","stale-note"),409);
        assertThat(coach.snapshot(user(session)).workspace().feedback).hasSize(1);
        assertThat(coach.snapshot(user(session)).workspace().feedback.get(0).note).isEqualTo("first-note");
    }

    @Test void linkedPracticeUpdatesOnlyTheResumedTaskAndSurvivesUndo() throws Exception {
        var s = account();
        var plan = request(s, "/api/plan/tasks", Map.of("revision", 0, "problemId", CounterexamplePack.SOURCE), 200);
        String original = plan.at("/workspace/plan/tasks/0/id").asText();
        String template = request(s, "/api/templates", Map.of("title", "复用同一题"), 200).path("id").asText();
        request(s, "/api/practice", Map.of("taskId", original), 200);
        request(s, "/api/practice/" + original + "/hints", Map.of("kind","WA","shown",0), 200);
        String use = "/api/templates/" + template + "/use";
        var reused = request(s, use, Map.of("revision", coach.snapshot(user(s)).revision()), 200);
        String replacement = reused.at("/workspace/plan/tasks/0/id").asText();
        assertThat(replacement).isNotEqualTo(original);
        assertThat(request(s, "/api/practice", Map.of("taskId",replacement), 200)
                .at("/practice/taskId").asText()).isEqualTo(original);
        var done = request(s, "/api/practice/" + original + "/finish",
                Map.of("result","accepted","externalHelp","none","minutes",25), 200);
        Snapshot saved = coach.snapshot(user(s));
        assertThat(saved.workspace().plan.tasks.get(0).status).isEqualTo("assisted");
        assertThat(saved.workspace().feedback).hasSize(1);
        assertThat(saved.workspace().feedback.get(0).taskId).isEqualTo(original);
        assertThat(request(s, "/api/practice", Map.of("taskId",replacement), 200).at("/practice/feedbackId"))
                .isEqualTo(done.at("/practice/feedbackId"));
        request(s, "/api/feedback", Map.of("revision", saved.revision(), "taskId", replacement,
                "outcome","independent","minutes",1,"note",""), 400);
        var undo = request(s, "/api/plan/undo", Map.of("revision", saved.revision()), 200);
        assertThat(undo.at("/workspace/plan/tasks").size()).isOne();
        assertThat(undo.at("/workspace/plan/tasks/0/status").asText()).isEqualTo("assisted");
        var fresh = request(s, use, Map.of("revision", undo.path("revision").asLong()), 200);
        String retry = fresh.at("/workspace/plan/tasks/0/id").asText();
        assertThat(request(s, "/api/practice", Map.of("taskId",retry), 200).at("/practice/taskId").asText())
                .isEqualTo(retry);
    }

    @Test void newProbePacketUsesOnlyActivePriorConfirmation() throws Exception {
        var s = account();
        String first = "/api/counterexamples/probes/" + lab(s);
        request(s, first + "/open", Map.of(), 200);
        request(s, first + "/check", Map.of("output", "0\r\n 4 0 1\t3 4\n"), 200);
        request(s, first + "/confirm", Map.of("confirmed", true), 200);
        String task = first.substring(first.lastIndexOf('/') + 1);
        request(s, "/api/practice/" + task + "/finish", Map.of("result","not_passed","externalHelp","none","minutes",10), 200);
        String second = "/api/counterexamples/probes/" + lab(s);
        var prioritized = request(s, second + "/open", Map.of(), 200);
        assertThat(prioritized.path("ordering").asText()).isEqualTo("history");
        assertThat(prioritized.path("queryBudgets").get(0).asInt()).isEqualTo(2);
        assertThat(prioritized.path("batchInput").asText()).startsWith("5\n2 4 4 5 9\n6\n2\n");
        request(s, first + "/confirm", Map.of("confirmed", false), 200);
        assertThat(request(s, second, null, 200)).isEqualTo(prioritized); // never reshuffle an open packet
        String secondTask = second.substring(second.lastIndexOf('/') + 1);
        request(s, "/api/practice/" + secondTask + "/finish", Map.of("result","not_passed","externalHelp","none","minutes",10), 200);
        assertThat(request(s, "/api/counterexamples/probes/" + lab(s) + "/open", Map.of(), 200)
                .path("ordering").asText()).isEqualTo("fixed");
    }

    @Test void substantiveDraftBeforeAcCannotBecomeIndependentByIgnoringTheNote() throws Exception {
        var session = account();
        String task = lab(session);
        long user = user(session);
        long second = Instant.now().getEpochSecond();
        Snapshot snap = coach.snapshot(user);
        snap.workspace().profile.handle = "fixture";
        var practice = snap.workspace().practices.get(task);
        practice.handle = "fixture";
        practice.startedAt = (second - 100) * 1000;
        coach.save(user, snap.revision(), snap.workspace());
        db.update("INSERT INTO cf_submissions(user_id,handle,submission_id,problem_id,verdict,submitted_at) VALUES(?,?,?,?,?,?)",
                user, "fixture", 80L, CounterexamplePack.SOURCE, "WRONG_ANSWER", second-1);
        var draft = request(session, "/api/practice/" + task + "/review-draft", Map.of("useModel", false), 200);
        assertThat(draft.path("nextCheck").asText()).isNotBlank();
        assertThat(coach.snapshot(user).workspace().practices.get(task).reviewAdviceAt).isNotNull();
        db.update("INSERT INTO cf_submissions(user_id,handle,submission_id,problem_id,verdict,submitted_at) VALUES(?,?,?,?,?,?)",
                user, "fixture", 81L, CounterexamplePack.SOURCE, "OK", Instant.now().getEpochSecond());
        var done = request(session, "/api/practice/" + task + "/finish",
                Map.of("result","accepted","externalHelp","none","minutes",10), 200);
        assertThat(done.path("practice").path("source").asText()).isEqualTo("codeforces");
        assertThat(coach.snapshot(user).workspace().feedback.get(0).outcome).isEqualTo("assisted");
    }

    @Test void oldSavedAndOpenPacketsStayOnTheirOriginalVersion() throws Exception {
        var session = account();
        String task = lab(session);
        var old = study.read(user(session));
        old.study().entries.put(task, new CounterexampleController.Entry(task, CounterexamplePack.LEGACY_VERSION, 1, null, null, null));
        study.save(user(session), old);
        String path = "/api/counterexamples/probes/" + task;
        var saved = request(session, path + "/check", Map.of("actual", List.of(1,2,0,2,2,0)), 200);
        assertThat(saved.path("check").path("candidate").asText()).isEqualTo("STRICT_LIMIT");
        assertThat(saved.path("batchInput").isNull()).isTrue();
        assertThat(request(session, path + "/confirm", Map.of("confirmed",true), 200).path("version").asText())
                .isEqualTo(CounterexamplePack.LEGACY_VERSION);
    }

    private MockHttpSession account() throws Exception {
        var s = new MockHttpSession();
        request(s, "/api/auth/register", Map.of("username","lab_"+UUID.randomUUID().toString().substring(0,8), "password","only-local-lab123"), 200);
        return s;
    }
    private long user(MockHttpSession s) { return (Long) s.getAttribute("userId"); }
    private String lab(MockHttpSession s) throws Exception {
        return request(s, "/api/practice/lab", Map.of(), 200).path("practice").path("taskId").asText();
    }
    private JsonNode request(MockHttpSession s, String path, Object body, int status) throws Exception {
        var response = mvc.perform(body == null ? get(path).session(s) : post(path).session(s)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body))).andReturn().getResponse();
        assertThat(response.getStatus()).as(path + ": " + response.getContentAsString()).isEqualTo(status);
        return response.getContentAsByteArray().length == 0 ? json.nullNode() : json.readTree(response.getContentAsByteArray());
    }
}
