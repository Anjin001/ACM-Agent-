package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;

import static cn.xunlian.Models.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Regression checks against an isolated database. No platform or paid AI calls. */
@SpringBootTest
@AutoConfigureMockMvc
class CoachGrowthTest {
    static final String NONCE = UUID.randomUUID().toString();
    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" +
                Path.of("target", "growth-" + NONCE + ".db").toAbsolutePath() +
                "?journal_mode=WAL&busy_timeout=5000&foreign_keys=on");
        registry.add("xunlian.ai-settings-directory", () -> "target/growth-settings-" + NONCE);
        registry.add("cf.api-base", () -> "http://127.0.0.1:1/api/");
        registry.add("xunlian.diagnosis.delay-ms", () -> 90);
    }

    @Autowired CoachStore store;
    @Autowired MemoryStore memories;
    @Autowired CoachMemory coach;
    @Autowired PetStore pets;
    @Autowired Planner planner;
    @Autowired ProblemLibrary library;
    @Autowired TopicService topics;
    @Autowired ProfileModeler modeler;
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired org.springframework.transaction.support.TransactionTemplate transactions;

    private record Student(MockHttpSession session, String name, long id) {}
    private Student student() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String name = "u_" + UUID.randomUUID().toString().substring(0,8);
        request(session, post("/api/auth/register"), Map.of("username", name, "password", "fixture-pass-2026"), 200);
        return new Student(session, name, (Long)session.getAttribute("userId"));
    }

    private JsonNode request(MockHttpSession session, MockHttpServletRequestBuilder req, Object data, int status) throws Exception {
        req.session(session);
        if (data != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(data));
        var response = http.perform(req).andReturn().getResponse();
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getStatus()).as(body.substring(0, Math.min(body.length(), 190))).isEqualTo(status);
        return json.readTree(body);
    }

    private Cookie remember(Student user, Cookie previous) throws Exception {
        var login = post("/api/auth/login").secure(true).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("username", user.name, "password", "fixture-pass-2026", "remember", true)));
        if (previous != null) login.cookie(previous);
        var response = http.perform(login).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getCookies()).hasSize(1);
        Cookie cookie = response.getCookies()[0];
        assertThat(cookie.getName()).startsWith("XL_REMEMBER_");
        assertThat(cookie.getMaxAge()).isEqualTo(30 * 24 * 3600);
        assertThat(cookie.getPath()).isEqualTo("/api");
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.getAttribute("SameSite")).isEqualTo("Strict");
        return cookie;
    }

    @Test void rememberIsOptInAndRestoresAccountWithoutStoringRawCookies() throws Exception {
        Student u = student();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE user_id=?", Integer.class, u.id)).isZero();
        Cookie cookie = remember(u, null);
        String stored = db.queryForObject("SELECT token FROM auth_tokens WHERE user_id=?", String.class, u.id);
        assertThat(stored).startsWith("v1:").isNotEqualTo(cookie.getValue());
        assertThat(store.accountByAuthToken(stored)).isNull();
        var fresh = new MockHttpSession();
        String before = fresh.getId();
        JsonNode boot = request(fresh, get("/api/bootstrap").secure(true).cookie(cookie), null, 200);
        assertThat(fresh.getId()).isNotEqualTo(before);
        assertThat(boot.path("username").asText()).isEqualTo(u.name);
        assertThat(boot.path("pet").path("fish").asInt()).isEqualTo(pets.view(u.id).get("fish"));
        assertThat(request(fresh, get("/api/state"), null, 200).path("username").asText()).isEqualTo(u.name);
        assertThat(request(new MockHttpSession(), get("/api/bootstrap").cookie(
                new Cookie("XL_REMEMBER_65534", cookie.getValue())), null, 200).path("demo").asBoolean()).isTrue();
        var logout = http.perform(post("/api/auth/logout").session(fresh).secure(true).cookie(cookie)).andReturn().getResponse();
        assertThat(logout.getStatus()).isEqualTo(200);
        assertThat(logout.getCookie(cookie.getName()).getMaxAge()).isZero();
        assertThat(store.accountByAuthToken(cookie.getValue())).isNull();
        assertThat(request(new MockHttpSession(), get("/api/bootstrap").secure(true).cookie(cookie), null, 200)
                .path("demo").asBoolean()).isTrue();
    }

    @Test void accountSwitchAndExplicitDemoRevokeOnlyThisDevicesCookie() throws Exception {
        Student a = student(), b = student();
        Cookie aPhone = remember(a, null);
        Cookie aLaptop = remember(a, null);
        Cookie bLaptop = remember(b, aLaptop);
        assertThat(store.accountByAuthToken(aLaptop.getValue())).isNull();
        assertThat(store.accountByAuthToken(aPhone.getValue()).id()).isEqualTo(a.id);
        assertThat(store.accountByAuthToken(bLaptop.getValue()).id()).isEqualTo(b.id);
        JsonNode demo = request(new MockHttpSession(), post("/api/auth/demo").secure(true).cookie(bLaptop), null, 200);
        assertThat(demo.path("demo").asBoolean()).isTrue();
        assertThat(store.accountByAuthToken(bLaptop.getValue())).isNull();
        assertThat(store.accountByAuthToken(aPhone.getValue()).id()).isEqualTo(a.id);
    }

    @Test void expiredCookieOrUnselectedRememberDoesNotRestore() throws Exception {
        Student u = student();
        Cookie cookie = remember(u, null);
        db.update("UPDATE auth_tokens SET expires_at=0 WHERE user_id=?", u.id);
        assertThat(request(new MockHttpSession(), get("/api/bootstrap").secure(true).cookie(cookie), null, 200)
                .path("demo").asBoolean()).isTrue();
        cookie = remember(u, null);
        request(new MockHttpSession(), post("/api/auth/login").secure(true).cookie(cookie),
                Map.of("username",u.name,"password","fixture-pass-2026","remember",false), 200);
        assertThat(db.queryForObject("SELECT COUNT(*) FROM auth_tokens WHERE user_id=?", Integer.class, u.id)).isZero();
    }

    private JsonNode update(Student u, String route, Map<String,Object> fields, int status) throws Exception {
        Map<String,Object> data = new HashMap<>(fields);
        data.put("revision", store.snapshot(u.id).revision());
        return request(u.session, post("/api/" + route), data, status);
    }

    private Workspace settings(Student u, int level, int minutes, String handle) throws Exception {
        Snapshot s = store.snapshot(u.id);
        Profile p = s.workspace().profile;
        p.level = level;
        p.manualLevel = handle.isBlank();
        p.handle = handle;
        p.dailyMinutes = Collections.nCopies(7, minutes);
        request(u.session, put("/api/profile"), Map.of("revision", s.revision(), "profile", p), 200);
        return store.snapshot(u.id).workspace();
    }

    private Task add(Student u, String problem) throws Exception {
        update(u, "plan/tasks", Map.of("problemId", problem, "allowOvertime", true), 200);
        return store.snapshot(u.id).workspace().plan.tasks.stream().filter(t -> t.problemId.equals(problem)).findFirst().orElseThrow();
    }

    private JsonNode review(Student u, Task task, String outcome, String mistake, boolean checked) throws Exception {
        return update(u, "feedback", Map.of("taskId", task.id, "outcome", outcome, "note", "", "minutes", 40,
                "mistakeNote", mistake, "checkedTarget", checked), 200);
    }

    private Observation claim(Student u, String cause) {
        return memories.list(u.id, false).stream().filter(o -> cause.equals(o.cause)).findFirst().orElseThrow();
    }


    private String diagnosticPractice(Student u) throws Exception {
        return request(u.session,post("/api/practice/revisit"),Map.of("problemId","CF-706-B"),200)
                .at("/practice/taskId").asText();
    }

    private static PracticeSignals.Event change(String kind) {
        return new PracticeSignals.Event(UUID.randomUUID().toString(),"editor","edit",
                List.of(new PracticeSignals.Patch(kind,6,7)),0,0,"","");
    }

    private final class DiagnosisFixture implements AutoCloseable {
        final com.sun.net.httpserver.HttpServer server;
        final List<JsonNode> inputs=new CopyOnWriteArrayList<>();
        final BlockingQueue<String> replies=new LinkedBlockingQueue<>();
        final BlockingQueue<String> auth=new LinkedBlockingQueue<>();
        DiagnosisFixture() throws Exception {
            server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/v1/chat/completions",exchange->{
                try {
                    var body=json.readTree(exchange.getRequestBody());
                    auth.add(exchange.getRequestHeaders().getFirst("Authorization"));
                    inputs.add(body);
                    String answer=replies.poll(8,TimeUnit.SECONDS);
                    if (answer==null || answer.startsWith("HTTP ")) {
                        exchange.sendResponseHeaders(answer==null?503:Integer.parseInt(answer.substring(5)),-1);
                        return;
                    }
                    byte[] result=json.writeValueAsBytes(Map.of("choices",List.of(Map.of("message",Map.of("content",answer)))));
                    exchange.sendResponseHeaders(200,result.length);
                    exchange.getResponseBody().write(result);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } finally { exchange.close(); }
            });
            server.start();
        }
        void enable(Student u, String secret) throws Exception {
            var status=request(u.session,put("/api/settings/ai"),Map.of("model","deepseek-chat","apiKey",secret,
                    "baseUrl","http://127.0.0.1:"+server.getAddress().getPort()+"/v1"),200);
            assertThat(status.path("aiConfigured").asBoolean()).isTrue();
            assertThat(status.toString()).doesNotContain(secret);
        }
        String answer(String summary) throws Exception {
            return json.writeValueAsString(Map.of("status","ok","summary",summary,"category","算法",
                    "reason","表达式取值方向发生了变化，还需单独验证。","check","固定两个不相等的输入，手算一次。","basis",List.of(1)));
        }
        void awaitRequests(int count) throws Exception {
            long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
            while (inputs.size()<count && System.nanoTime()<end) Thread.sleep(30);
            assertThat(inputs).hasSize(count);
        }
        public void close() { server.stop(0); }
    }

    private JsonNode diagnosisReady(Student u,String task) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        do {
            JsonNode card=request(u.session,get("/api/diagnosis/CF-706-B?task="+task),null,200);
            if (!"analyzing".equals(card.path("status").asText())) return card;
            Thread.sleep(60);
        } while(System.nanoTime()<deadline);
        throw new AssertionError("no completed diagnosis");
    }

    @Test
    void modelDiagnosisUsesEvidenceBeyondRulesDebouncesAndRequiresConsent() throws Exception {
        try (var model=new DiagnosisFixture()) {
            Student u=student();
            String task=diagnosticPractice(u);
            String root="/api/diagnosis/CF-706-B", suffix="?task="+task;
            var event=change("MIN_TO_MAX");
            model.enable(u,"fixture-credential");
            request(u.session,post(root+"/events"+suffix),event,200);
            model.awaitRequests(1); // No card request or manual review happened.
            for (int i=0;i<4;i++) {
                var wait=request(u.session,post(root+"/analyze"+suffix),null,200);
                assertThat(wait.path("status").asText()).isEqualTo("analyzing");
                assertThat(wait.get("proposal").isNull()).isTrue();
                request(u.session,post(root+"/decision"+suffix),Map.of("token",wait.path("token").asText(),"action","confirm"),409);
            }
            assertThat(model.auth.poll()).isEqualTo("Bearer fixture-credential");
            assertThat(model.inputs.get(0).path("model").asText()).isEqualTo("deepseek-chat");
            String facts=model.inputs.get(0).at("/messages/1/content").asText();
            assertThat(facts).contains("取最大值","第 7 行").doesNotContain("fixture-credential","options","hypothesis",
                    u.name,task,event.id(),"suite","文件路径");
            model.replies.add(model.answer("合并时可能把取最大值的方向写反了。"));
            var first=diagnosisReady(u,task);
            assertThat(first.at("/proposal/engine").asText()).isEqualTo("model");
            assertThat(first.path("provider").asText()).isEqualTo("DeepSeek");
            assertThat(first.at("/proposal/summary").asText()).contains("合并时");
            assertThat(memories.list(u.id,true)).noneMatch(o -> "error_pattern".equals(o.kind));
            assertThat(memories.firstHelp(u.id,task,"CF-706-B")).isZero();
            var yes=Map.of("action","confirm","token",first.path("token").asText());
            request(u.session,post(root+"/events"+suffix),change("MIN_TO_MAX"),200);
            var current=request(u.session,post(root+"/analyze"+suffix),null,200);
            assertThat(current.at("/proposal/summary")).isEqualTo(first.at("/proposal/summary"));
            request(u.session,post(root+"/decision"+suffix),yes,409);
            var confirmed=request(u.session,post(root+"/decision"+suffix),Map.of("action","confirm",
                    "token",current.path("token").asText(),"summary","unauthorized-text"),200);
            assertThat(confirmed.path("status").asText()).isEqualTo("confirmed");
            var saved=memories.list(u.id,true).stream().filter(o->"error_pattern".equals(o.kind)).toList();
            assertThat(saved).hasSize(1);
            assertThat(saved.get(0).detail).contains("合并时","固定两个").doesNotContain("unauthorized-text","fixture-credential");
            request(u.session,post(root+"/events"+suffix),change("BOUND_UP"),200);
            assertThat(diagnosisReady(u,task).path("status").asText()).isEqualTo("confirmed");
            assertThat(model.inputs).hasSize(1);
        }
    }

    @Test
    void modelDiagnosisDoesNotSaveLateOrUntrustedAnswersOrRetryOnEveryPoll() throws Exception {
        try (var model=new DiagnosisFixture()) {
            Student u=student();
            String task=diagnosticPractice(u);
            String root="/api/diagnosis/CF-706-B", suffix="?task="+task;
            request(u.session,post(root+"/events"+suffix),change("BOUND_UP"),200);
            var local=diagnosisReady(u,task);
            model.enable(u,"first-credential");
            request(u.session,post(root+"/analyze"+suffix),null,200);
            model.awaitRequests(1);
            request(u.session,post(root+"/decision"+suffix),Map.of("token",local.path("token").asText(),"action","confirm"),409);
            request(u.session,post(root+"/events"+suffix),change("WIDEN"),200);
            model.replies.add(model.answer("过期的边界答案。"));
            model.awaitRequests(2);
            model.replies.add("HTTP 401");
            var fallback=diagnosisReady(u,task);
            assertThat(fallback.at("/proposal/engine").asText()).isEqualTo("local");
            assertThat(fallback.path("message").asText()).contains("认证");
            for (int i=0;i<3;i++) request(u.session,post(root+"/analyze"+suffix),null,200);
            assertThat(model.inputs).hasSize(2);
            model.enable(u,"fixed-credential");
            model.replies.add("{\"status\":\"unknown\"}");
            request(u.session,post(root+"/analyze"+suffix),null,200);
            model.awaitRequests(3);
            var uncertain=diagnosisReady(u,task);
            assertThat(uncertain.path("status").asText()).isEqualTo("insufficient");
            assertThat(uncertain.at("/proposal").isNull()).isTrue();
            assertThat(uncertain.path("message").asText()).contains("证据不足");
            var data=db.queryForObject("SELECT payload FROM practice_signals WHERE user_id=? AND scope_key=?",String.class,u.id,task);
            assertThat(data).doesNotContain("过期","credential","Bearer");
            assertThat(memories.list(u.id,true)).noneMatch(o->"error_pattern".equals(o.kind));
        }
    }

    @Test
    void modelDiagnosisFollowsNewCfResultsForAnOpenAttemptWithoutScanningHistory() throws Exception {
        try (var model=new DiagnosisFixture()) {
            Student u=student();
            settings(u,1900,120,"FixtureCoach");
            String task=diagnosticPractice(u);
            var snapshot=store.snapshot(u.id);
            long now=Instant.now().getEpochSecond();
            snapshot.workspace().practices.get(task).startedAt=(now-150)*1000;
            store.save(u.id,snapshot.revision(),snapshot.workspace());
            model.enable(u,"sync-credential");
            model.replies.add("{\"status\":\"unknown\"}");
            request(u.session,post("/api/diagnosis/CF-706-B/events?task="+task),change("BOUND_UP"),200);
            model.awaitRequests(1);
            assertThat(diagnosisReady(u,task).path("status").asText()).isEqualTo("insufficient");
            var rows=List.of(new Submission(91,"CF-706-B","RUNTIME_ERROR",now-200),
                    new Submission(92,"CF-706-B","WRONG_ANSWER",now-145),
                    new Submission(93,"CF-706-B","OK",now-130),
                    new Submission(94,"CF-474-B","TIME_LIMIT_EXCEEDED",now-125));
            model.replies.add(json.writeValueAsString(Map.of("status","ok","category","边界","summary","相等时可能漏算。",
                    "reason","判题有变化且二分边界有改动，两者关系还需确认。","check","先单独检查相等情况。","basis",List.of(1,2))));
            store.saveSync(u.id,"FixtureCoach",rows,synced());
            model.awaitRequests(2);
            var card=diagnosisReady(u,task);
            assertThat(card.at("/proposal/engine").asText()).isEqualTo("model");
            String payload=model.inputs.get(1).at("/messages/1/content").asText();
            assertThat(payload).contains("WA → AC","lower_bound","CF-706-B")
                    .doesNotContain("RUNTIME_ERROR","RE →","TLE","CF-474-B","FixtureCoach","sync-credential");
            store.saveSync(u.id,"FixtureCoach",rows,synced());
            assertThat(diagnosisReady(u,task).path("token")).isEqualTo(card.path("token"));
            assertThat(model.inputs).hasSize(2);
            assertThat(memories.list(u.id,true)).noneMatch(o->"error_pattern".equals(o.kind));
        }
    }

    @Test
    void modelDiagnosisNeverTransmitsAStandaloneVerdictOrAnIdePrecheckSource() throws Exception {
        try (var model=new DiagnosisFixture()) {
            Student u=student();
            String task=diagnosticPractice(u);
            model.enable(u,"testing-credential");
            var e=new PracticeSignals.Event(UUID.randomUUID().toString(),"judge","wa",List.of(),1,0,"","");
            request(u.session,post("/api/diagnosis/CF-706-B/events?task="+task),e,200);
            var card=request(u.session,post("/api/diagnosis/CF-706-B/analyze?task="+task),null,200);
            assertThat(card.path("status").asText()).isEqualTo("insufficient");
            var pre=request(u.session,post("/api/code/precheck"),Map.of("problemId","CF-706-B","taskId",task,
                    "files",List.of(Map.of("name","private.cpp","content","int mid = (left + right) / 2;"))),200);
            assertThat(pre.path("engine").asText()).isEqualTo("rules");
            assertThat(pre.path("findings").size()).isPositive();
            assertThat(request(u.session,get("/api/code/review"),null,200)).isEmpty();
            assertThat(memories.list(u.id,true)).noneMatch(o->"code_issue".equals(o.kind));
            assertThat(model.inputs).isEmpty();
        }
    }

    @Test
    void automaticProposalRequiresExactConfirmationAndUndoOnlyDetachesItsEvidence() throws Exception {
        Student u=student();
        settings(u,1900,120,"");
        String task=diagnosticPractice(u);
        String root="/api/diagnosis/CF-706-B", suffix="?task="+task;
        var snapshot=store.snapshot(u.id);
        var before=request(u.session,get(root+suffix),null,200);
        assertThat(before.path("status").asText()).isEqualTo("insufficient");
        var patch=change("BOUND_UP");
        for (int i=0;i<2;i++) request(u.session,post(root+"/events"+suffix),patch,200);
        var card=request(u.session,get(root+suffix),null,200);
        assertThat(card.path("records").asInt()).isEqualTo(1);
        assertThat(card.at("/proposal/rule").asText()).isEqualTo("BOUND_UP");
        String token=card.path("token").asText();
        var yes=Map.of("action","confirm","token",token);
        var no=Map.of("action","dismiss","token",token);
        var dismissed=request(u.session,post(root+"/decision"+suffix),no,200);
        assertThat(dismissed.path("status").asText()).isEqualTo("dismissed");
        assertThat(dismissed.path("proposal").isNull()).isTrue();
        request(u.session,post(root+"/decision"+suffix),yes,409);
        request(u.session,post(root+"/decision"+suffix),Map.of("action","restore","token",token),200);
        assertThat(memories.list(u.id,false)).noneMatch(o -> "error_pattern".equals(o.kind));
        var confirmed=request(u.session,post(root+"/decision"+suffix),yes,200);
        assertThat(confirmed.path("status").asText()).isEqualTo("confirmed");
        assertThat(request(u.session,post(root+"/decision"+suffix),yes,200)).isEqualTo(confirmed);
        assertThat(request(u.session,get(root+suffix),null,200)).isEqualTo(confirmed);
        var item=claim(u,"边界");
        assertThat(item.reminder).contains("[2, 3, 3, 5]");
        assertThat(item.sourceId).startsWith("diag-");
        assertThat(item.evidence).hasSize(1);
        assertThat(item.validations).isZero();
        assertThat(store.snapshot(u.id).revision()).isEqualTo(snapshot.revision());
        assertThat(store.snapshot(u.id).workspace().feedback).isEmpty();
        var chat=request(u.session,post("/api/code/workspace/chat"),Map.of("question","帮我复盘 706B。"),200);
        assertThat(chat.at("/messages/1/text").asText()).contains("lower_bound","下次检查");
        request(u.session,patch("/api/memory/"+item.id),Map.of("active",false),200);
        assertThat(request(u.session,get(root+suffix),null,200).toString()).doesNotContain("lower_bound").contains("muted");
        request(u.session,patch("/api/memory/"+item.id),Map.of("active",true),200);
        note(u,"CF-706-B","二分边界有问题，漏了相等","二分",200);
        assertThat(claim(u,"边界").evidence).hasSize(2);
        request(u.session,post(root+"/decision"+suffix),Map.of("action","undo","token",token),200);
        assertThat(claim(u,"边界").evidence).hasSize(1).allMatch(e -> !e.feedbackId().startsWith("diag-"));
        assertThat(store.snapshot(u.id).workspace().problemNotes.get("CF-706-B").text()).contains("漏了相等");
        assertThat(request(u.session,get(root+suffix),null,200).path("status").asText()).isEqualTo("dismissed");
    }

    @Test
    void changedEvidenceAndOtherAccountsCannotApproveAnOldDiagnosis() throws Exception {
        Student u=student(), other=student();
        String task=diagnosticPractice(u);
        String root="/api/diagnosis/CF-706-B", suffix="?task="+task;
        request(other.session,get(root+suffix),null,404);
        request(u.session,get("/api/diagnosis/CF-1251-F"+suffix),null,404);
        request(u.session,post(root+"/events"+suffix+"&owner="+other.name),change("BOUND_UP"),409);
        request(u.session,post(root+"/events"+suffix),change("wrong-private-text"),400);
        request(u.session,post(root+"/events"+suffix),change("BOUND_UP"),200);
        var card=request(u.session,get(root+suffix),null,200);
        request(u.session,post(root+"/events"+suffix),change("BOUND_DOWN"),200);
        var yes=Map.of("action","confirm","token",card.path("token").asText());
        request(u.session,post(root+"/decision"+suffix),yes,409);
        request(other.session,post(root+"/decision"+suffix),yes,404);
        var data=db.queryForObject("SELECT payload FROM practice_signals WHERE user_id=? AND scope_key=?",String.class,u.id,task);
        assertThat(data).doesNotContain("wrong-private-text");
        assertThat(memories.list(u.id,true)).noneMatch(o -> "error_pattern".equals(o.kind));
        for (int i=0;i<21;i++) request(u.session,post(root+"/events"+suffix),change("WIDEN"),200);
        var latest=request(u.session,get(root+suffix),null,200);
        assertThat(latest.path("records").asInt()).isEqualTo(PracticeSignals.LIMIT);
        assertThat(latest.toString()).doesNotContain("lower_bound");
    }

    @Test
    void cfAloneGivesHistoryNotAGuessAndOnlyTheLinkedHandleCanSupplyEvidence() throws Exception {
        Student u=student();
        settings(u,1900,120,"FixtureCoach");
        store.saveSync(u.id,"FixtureCoach",List.of(new Submission(30,"CF-706-B","OK",300),
                new Submission(20,"CF-706-B","WRONG_ANSWER",200),new Submission(35,"CF-706-B","RUNTIME_ERROR",350)),synced());
        String root="/api/diagnosis/CF-706-B";
        var before=request(u.session,get(root),null,200);
        assertThat(before.path("status").asText()).isEqualTo("insufficient");
        assertThat(before.path("evidence").toString()).contains("WA → AC").doesNotContain("RE");
        request(u.session,post(root+"/events"),change("BOUND_UP"),200);
        var proposed=request(u.session,get(root),null,200);
        assertThat(proposed.path("status").asText()).isEqualTo("pending");
        assertThat(proposed.path("evidence").toString()).contains("WA → AC","lower_bound");
        settings(u,1900,120,"AnotherCoach");
        request(u.session,get(root),null,404);
    }

    @Test
    void retestDoesNotRevealNewAdviceBeforeCompletionOrAllowOldClicks() throws Exception {
        Student u=student();
        settings(u,1200,300,"");
        evidence(u,"CF-706-B",4,"stuck","二分边界",null);
        var original=claim(u,"边界");
        update(u,"memory/"+original.id+"/retest",Map.of(),200);
        var task=store.snapshot(u.id).workspace().plan.tasks.get(0);
        String path="/api/diagnosis/"+task.problemId, key="?task="+task.id;
        String ide=path+"/ide-target"+key;
        assertThat(request(u.session,get(ide),null,200).path("taskId").asText()).isEmpty();
        request(u.session,post(path+"/events"),change("BOUND_UP"),200);
        assertThat(request(u.session,get(path),null,200).path("status").asText()).isEqualTo("locked");
        request(u.session,post("/api/practice"),Map.of("taskId",task.id),200);
        assertThat(request(u.session,get(ide),null,200).path("taskId").asText()).isEqualTo(task.id);
        request(u.session,post(path+"/events"+key),change("WIDEN"),200);
        var locked=request(u.session,get(path+key),null,200);
        assertThat(locked.path("status").asText()).isEqualTo("locked");
        assertThat(locked.toString()).doesNotContain("WIDEN","整数","lower_bound");
        var body=Map.of("token",locked.path("token").asText(),"action","confirm");
        request(u.session,post(path+"/decision"+key),body,409);
        assertThat(request(u.session,post(path+"/analyze"+key),null,200).path("status").asText()).isEqualTo("locked");
        var notices=request(u.session,get("/api/diagnosis/inbox"),null,200);
        assertThat(notices.toString()).doesNotContain("\"pending\":true");
        request(u.session,post("/api/practice/"+task.id+"/finish"),
                Map.of("result","not_passed","externalHelp","none","minutes",22),200);
        request(u.session,get(ide),null,404);
        assertThat(request(u.session,get(path+key),null,200).path("status").asText()).isEqualTo("pending");
        assertThat(claim(u,"边界").validations).isZero();
    }

    @Test
    void diagnosisInboxSeparatesSuccessivePracticesAndHonorsDismissal() throws Exception {
        Student u=student();
        String first=diagnosticPractice(u);
        String root="/api/diagnosis/CF-706-B", one="?task="+first;
        request(u.session,post(root+"/events"+one),change("WIDEN"),200);
        var pending=request(u.session,get(root+one),null,200);
        request(u.session,post("/api/practice/"+first+"/finish"),
                Map.of("result","not_passed","externalHelp","none","minutes",23),200);
        String second=diagnosticPractice(u);
        assertThat(second).isNotEqualTo(first);
        String two="?task="+second;
        assertThat(request(u.session,get(root+two),null,200).path("status").asText()).isEqualTo("insufficient");
        request(u.session,post(root+"/events"+two),change("BOUND_UP"),200);
        request(u.session,post(root+"/decision"+two),Map.of("action","confirm","token",pending.get("token").asText()),409);
        var inbox=request(u.session,get("/api/diagnosis/inbox"),null,200);
        assertThat(inbox).hasSize(2);
        assertThat(inbox.toString()).contains(first,second).doesNotContain("lower_bound","WIDEN","suite");
        assertThat(request(student().session,get("/api/diagnosis/inbox"),null,200)).isEmpty();
        request(u.session,post(root+"/decision"+one),Map.of("action","dismiss","token",pending.get("token").asText()),200);
        var updated=request(u.session,get("/api/diagnosis/inbox"),null,200);
        for (var entry:updated)
            assertThat(entry.path("pending").asBoolean()).isEqualTo(second.equals(entry.path("taskId").asText()));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="XUNLIAN_TEST_DOCKER",matches="1")
    void diagnosisSeesDockerResultAsSoonAsTheJobFinishesWithoutKeepingCode() throws Exception {
        Student u=student();
        settings(u,1900,120,"FixtureCoach");
        String task=diagnosticPractice(u);
        long now=Instant.now().getEpochSecond();
        var snap=store.snapshot(u.id);
        snap.workspace().practices.get(task).startedAt=(now-300)*1000;
        store.save(u.id,snap.revision(),snap.workspace());
        store.saveSync(u.id,"FixtureCoach",List.of(
                new Submission(101,"CF-706-B","TIME_LIMIT_EXCEEDED",now-400),
                new Submission(102,"CF-706-B","WRONG_ANSWER",now-120),
                new Submission(103,"CF-706-B","OK",now-20)),synced());
        String jobs="/api/practice/"+task+"/stress/jobs";
        String gen="#include <iostream>\nint main(){std::cout << \"3\\n2 3 5\\n3\\n2\\n3\\n5\\n\";}";
        String solution="#include <iostream>\n#include <algorithm>\nint main(){int a[3],n,q,x;std::cin>>n;"
                +"for(int i=0;i<3;i++)std::cin>>a[i];std::cin>>q;while(q--&&std::cin>>x)"
                +"std::cout<<std::upper_bound(a,a+3,x)-a<<'\\n';}";
        var files=Map.of("generator",gen,"candidate",solution.replace("upper_bound","lower_bound"),"reference",solution);
        var body=Map.of("mode","compare","rounds",1,"seed",3,"size",3,"files",files,"reviewed",true);
        var job=request(u.session,post(jobs),body,200);
        String id=job.path("id").asText();
        for (int i=0;i<300 && Set.of("running","queued").contains(job.path("status").asText());i++) {
            Thread.sleep(400);
            job=request(u.session,get(jobs+"/"+id),null,200);
        }
        assertThat(job.path("status").asText()).as(job.path("message").asText()).isEqualTo("found");
        var card=request(u.session,get("/api/diagnosis/CF-706-B?task="+task),null,200);
        assertThat(card.path("status").asText()).isEqualTo("pending");
        assertThat(card.at("/proposal/rule").asText()).isEqualTo("OFFSET");
        assertThat(card.path("evidence").toString()).contains("隔离对拍","WA → AC").doesNotContain("TLE");
        assertThat(memories.list(u.id,true)).noneMatch(o -> "error_pattern".equals(o.kind));
        var payload=db.queryForObject("SELECT payload FROM practice_signals WHERE user_id=? AND scope_key=?",String.class,u.id,task);
        assertThat(payload).contains("oneLess").doesNotContain("std::","2 3 5","include");
    }

    @Test
    void diagnosisDismissalSurvivesRepeatedEquivalentEventsButNotNewEvidence() throws Exception {
        Student u=student();
        String root="/api/diagnosis/CF-706-B", suffix="?task="+diagnosticPractice(u);
        request(u.session,post(root+"/events"+suffix),change("BOUND_UP"),200);
        var before=request(u.session,get(root+suffix),null,200);
        request(u.session,post(root+"/decision"+suffix),
                Map.of("token",before.get("token").asText(),"action","dismiss"),200);
        request(u.session,post(root+"/events"+suffix),change("BOUND_UP"),200);
        assertThat(request(u.session,get(root+suffix),null,200).path("status").asText()).isEqualTo("dismissed");
        request(u.session,post(root+"/events"+suffix),change("WIDEN"),200);
        assertThat(request(u.session,get(root+suffix),null,200).path("status").asText()).isEqualTo("pending");
        assertThat(memories.list(u.id,true)).noneMatch(o -> "error_pattern".equals(o.kind));
    }

    @Test
    void practicalProfileSeparatesJudgmentsFromDiagnosisAndIsolatesHandles() throws Exception {
        Student u = student(), other = student();
        settings(u, 1900, 120, "FixtureCoach");
        settings(other, 1800, 60, "FixtureCoach");
        var runs = new ArrayList<>(List.of(
                new Submission(3, "CF-706-B", "OK", 103),
                new Submission(1, "CF-706-B", "WRONG_ANSWER", 102),
                new Submission(2, "CF-706-B", "TIME_LIMIT_EXCEEDED", 102),
                new Submission(4, "CF-706-B", "RUNTIME_ERROR", 104),
                new Submission(5, "CF-474-B", "TESTING", 105),
                new Submission(6, "CF-363-B", "OK", 110),
                new Submission(7, "CF-279-B", "SKIPPED", 111)));
        for (int i = 0; i < 22; i++) runs.add(new Submission(10 + i, "CF-1251-F", "WRONG_ANSWER", 120 + i));
        store.saveSync(u.id, "FixtureCoach", runs, synced());
        var profile = request(u.session, get("/api/profile/practice"), null, 200);
        var attempts = profile.get("attempts");
        assertThat(attempts).hasSize(3);
        assertThat(attempts.at("/0/problem/code").asText()).isEqualTo("1251F");
        assertThat(attempts.at("/0/errors").asInt()).isEqualTo(22);
        assertThat(attempts.at("/0/trail")).hasSize(12);
        assertThat(attempts.at("/0/accepted").asBoolean()).isFalse();
        assertThat(attempts.at("/1/errors").asInt()).isZero();
        assertThat(attempts.at("/2/trail").toString()).isEqualTo(json.writeValueAsString(List.of("WRONG_ANSWER","TIME_LIMIT_EXCEEDED","OK")));
        assertThat(attempts.at("/2/errors").asInt()).isEqualTo(2);
        assertThat(attempts.at("/2/accepted").asBoolean()).isTrue();
        assertThat(profile.hasNonNull("code")).isFalse();
        note(u, "CF-474-B", "边界", "", 400);
        assertThat(request(u.session,get("/api/profile/practice?problemId=CF-474-B"),null,200).path("attempts")).isEmpty();
        assertThat(request(other.session,get("/api/profile/practice?problemId=CF-706-B"),null,200).path("attempts")).isEmpty();
        assertThat(deck(u).get("tracks")).isEmpty();
        assertThat(request(other.session, get("/api/profile/practice"), null, 200).get("attempts")).isEmpty();
        settings(u, 1800, 60, "ChangedHandle");
        assertThat(request(u.session, get("/api/profile/practice"), null, 200).get("attempts")).isEmpty();
    }

    @Test
    void pagingKeepsCompleteAttemptHistoryAndIgnoresPendingVerdicts() throws Exception {
        Student u = student();
        settings(u, 1800, 120, "FixtureCoach");
        var rows = new ArrayList<Submission>();
        for (int i = 1; i <= 32; i++) rows.add(new Submission(i,"CF-" + i + "-A","WRONG_ANSWER",100+i));
        for (int i = 33; i <= 95; i++) rows.add(new Submission(i,"CF-" + i + "-A","PENDING",150+i));
        rows.add(new Submission(100,"CF-1-A","OK",140));
        store.saveSync(u.id, "FixtureCoach", rows, synced());
        String path = "/api/profile/practice";
        var first = request(u.session, get(path), null, 200).path("attempts");
        var rest = request(u.session, get(path + "?offset=30"), null, 200).path("attempts");
        assertThat(first).hasSize(30);
        assertThat(first.at("/0/problemId").asText()).isEqualTo("CF-1-A");
        assertThat(first.at("/0/errors").asInt()).isEqualTo(1);
        assertThat(rest).hasSize(2);
        assertThat(rest.at("/0/problemId").asText()).isEqualTo("CF-3-A");
        assertThat(rest.at("/1/problemId").asText()).isEqualTo("CF-2-A");
        var old = request(u.session, get(path + "?problemId=CF-2-A"), null, 200);
        assertThat(old.path("attempts")).hasSize(1);
        assertThat(old.at("/attempts/0/problemId").asText()).isEqualTo("CF-2-A");
        assertThat(old.hasNonNull("code")).isFalse();
        request(u.session, get(path + "?problemId=invalid"), null, 400);
        request(u.session, get(path + "?problemId=CF-2-A&offset=30"), null, 400);
        request(u.session, get(path + "?offset=-1"), null, 400);
    }

    private JsonNode note(Student u, String problem, String text, String topic, int expected) throws Exception {
        return request(u.session, put("/api/profile/practice/note"), Map.of("revision",store.snapshot(u.id).revision(),
                "problemId", problem, "text", text, "topic", topic), expected);
    }

    @Test
    void oneLineAnnotationCanBeCorrectedWithoutAddingASolveOrChangingOriginalReview() throws Exception {
        Student u = student(), other = student();
        settings(u, 1900, 120, "FixtureCoach");
        store.saveSync(u.id, "FixtureCoach", List.of(new Submission(20,"CF-706-B","WRONG_ANSWER",200)), synced());
        var before = store.snapshot(u.id);
        var rewards = pets.view(u.id);
        note(other, "CF-706-B", "边界", "", 400);
        note(u, "CF-706-B", "边界", "凸包", 400);
        note(u, "CF-706-B", "x".repeat(401), "二分", 400);
        note(u, "CF-706-B", "  ", "", 400);
        var state = note(u, "CF-706-B", "等于预算的那一件没算进去", "二分", 200);
        var id = state.at("/workspace/problemNotes/CF-706-B/id").asText();
        assertThat(id).startsWith("note-");
        assertThat(state.at("/workspace/feedback")).isEmpty();
        assertThat(state.get("solvedIds")).isEmpty();
        var first = claim(u, "边界");
        assertThat(first.problemCount).isOne();
        assertThat(first.evidence.get(0).feedbackId()).isEqualTo(id);
        assertThat(first.reminder).contains("[2, 3, 3, 5]");
        assertThat(deck(u).get("tracks")).hasSize(1);
        request(u.session, put("/api/profile/practice/note"), Map.of("revision",before.revision(),
                "problemId","CF-706-B","text","越界"), 409);
        assertThat(claim(u, "边界").detail).contains("等于预算");
        note(u, "CF-706-B", "lower_bound 和 upper_bound 用反了", "二分", 200);
        var corrected = claim(u, "边界");
        assertThat(corrected.practiceCount).isOne();
        assertThat(corrected.evidence.get(0).createdAt()).isEqualTo(first.evidence.get(0).createdAt());
        assertThat(corrected.detail).contains("用反了").doesNotContain("等于预算");
        var unique = note(u, "CF-706-B", "排序之前把询问顺序改了", "", 200);
        assertThat(unique.at("/workspace/problemNotes/CF-706-B/text").asText()).contains("询问顺序");
        assertThat(deck(u).get("tracks")).isEmpty();
        assertThat(request(u.session, get("/api/profile/model"), null, 200).path("samples").asInt()).isZero();
        assertThat(pets.view(u.id)).isEqualTo(rewards);
        assertThat(request(other.session, get("/api/state"), null, 200).at("/workspace/problemNotes")).isEmpty();
        var deleted = note(u, "CF-706-B", "", "", 200);
        assertThat(deleted.at("/workspace/problemNotes")).isEmpty();
        assertThat(deleted.at("/workspace/plan").isNull()).isTrue();
    }

    @Test
    void debuggingSampleKeepsWhitespaceAndStaysOutOfCoachAndScoring() throws Exception {
        Student u = student(), other = student();
        String id = "CF-706-B", route = "/api/profile/practice/note";
        request(u.session,post("/api/practice/revisit"),Map.of("problemId",id),200);
        var state = store.snapshot(u.id);
        var data = new HashMap<String,Object>();
        data.put("problemId",id);
        data.put("revision",state.revision());
        data.put("sample",Map.of("input","test","expected"," "));
        request(u.session,put(route),data,400);
        data.put("sample",Map.of("input","x".repeat(4097),"expected","3"));
        request(u.session,put(route),data,400);
        String sample = "4\n2  3 3 5\n1\n3\n";
        data.put("sample",Map.of("input",sample,"expected","3\n","actual","PRIVATE_SAMPLE_45"));
        var saved = request(u.session,put(route),data,200);
        assertThat(saved.at("/workspace/problemNotes/CF-706-B/sample/input").asText()).isEqualTo(sample);
        assertThat(saved.at("/workspace/problemNotes/CF-706-B/sample/actual").asText()).isEqualTo("PRIVATE_SAMPLE_45");
        assertThat(saved.at("/workspace/feedback")).isEmpty();
        assertThat(request(other.session,get("/api/state"),null,200).at("/workspace/problemNotes")).isEmpty();
        assertThat(request(u.session,get("/api/profile/model"),null,200).get("samples").asInt()).isZero();
        assertThat(request(u.session,get("/api/memory"),null,200).toString()).doesNotContain("PRIVATE_SAMPLE_45");
        assertThat(deck(u).path("tracks")).isEmpty();
        var reply = request(u.session,post("/api/code/workspace/chat"),Map.of("question","帮我复盘 706B"),200);
        assertThat(reply.at("/messages/1/text").asText()).contains("本地对拍台").doesNotContain("PRIVATE_SAMPLE_45");
        data.put("revision",store.snapshot(u.id).revision());
        data.put("text","漏算等于预算的情况");
        request(u.session,put(route),data,200);
        var claim = claim(u,"边界");
        assertThat(claim.problemCount).isOne();
        data.put("revision",store.snapshot(u.id).revision());
        data.put("sample",Map.of("input","1\n3\n1\n3","expected","1"));
        request(u.session,put(route),data,200);
        assertThat(claim(u,"边界").updatedAt).isEqualTo(claim.updatedAt);
        assertThat(claim(u,"边界").practiceCount).isOne();
        assertThat(note(u,id,"","",200).at("/workspace/problemNotes")).isEmpty();
        assertThat(deck(u).path("tracks")).isEmpty();
    }

    @Test
    void practiceQuestionUsesOnlyTheCurrentProblemsActiveEvidence() throws Exception {
        Student u = student();
        settings(u, 1900, 120, "FixtureCoach");
        store.saveSync(u.id, "FixtureCoach", List.of(new Submission(20,"CF-706-B","WRONG_ANSWER",200)), synced());
        note(u, "CF-706-B", "lower_bound 和 upper_bound 用反了", "二分", 200);
        String path = "/api/code/workspace/chat";
        String question = "帮我复盘 706B。判题记录为 WA。";
        var reply = request(u.session, post(path), Map.of("question",question), 200);
        assertThat(reply.at("/messages/1/text").asText()).contains("706B", "[2, 3, 3, 5]", "预期值");
        assertThat(reply.at("/messages/1/evidenceUsed").toString()).contains("核对本题卡点");
        request(u.session,patch("/api/memory/" + claim(u,"边界").id),Map.of("active",false),200);
        var after = request(u.session,post(path),Map.of("question",question,"workspaceId",reply.get("id").asText(),
                "revision",reply.get("revision").asLong()),200);
        assertThat(after.at("/messages/3/text").asText()).contains("还不能确定").doesNotContain("[2, 3, 3, 5]", "用反了");
        note(u, "CF-706-B", "忘了开 long long，整数溢出", "二分", 200);
        var edited = request(u.session, post(path), Map.of("question",question,"workspaceId",after.get("id").asText(),
                "revision",after.get("revision").asLong()),200);
        assertThat(edited.at("/messages/5/text").asText()).contains("最坏中间值").doesNotContain("[2, 3, 3, 5]");
        var other = student();
        assertThat(request(other.session,post(path),Map.of("question",question),200).at("/messages/1/text").asText())
                .contains("还不能确定").doesNotContain("最坏中间值", "[2, 3, 3, 5]");
    }

    @Test
    void revisitUsesOneOpenSessionAndDoesNotInheritPastResultsOrReplaceThePlan() throws Exception {
        Student u = student();
        settings(u, 1900, 120, "");
        String path = "/api/practice/revisit";
        request(u.session, post(path), Map.of("problemId","garbage"), 404);
        var p = Map.of("problemId", "CF-1251-F");
        var start = request(u.session, post(path), p, 200).get("practice");
        var sessionId = start.get("taskId").asText();
        assertThat(request(u.session, post(path), p, 200).at("/practice/taskId").asText()).isEqualTo(sessionId);
        assertThat(store.snapshot(u.id).workspace().plan).isNull();
        var body = Map.of("result","not_passed","externalHelp","none","minutes",25,
                "confirmedCause","漏了补零后的最高项","confirmedTopic","多项式与FFT");
        request(u.session, post("/api/practice/" + sessionId + "/finish"), body, 200);
        var again = request(u.session, post(path), p, 200);
        assertThat(again.at("/practice/taskId").asText()).isNotEqualTo(sessionId);
        assertThat(again.at("/practice/finishedAt").isNull()).isTrue();
        assertThat(again.at("/practice/hints")).isEmpty();
        assertThat(again.at("/submissions")).isEmpty();
        assertThat(again.at("/practice/reviewClaimId").isNull()).isTrue();
        note(u,"CF-1251-F","忘了开 long long，整数溢出","多项式与FFT",200);
        assertThat(request(u.session,get("/api/practice/" + sessionId),null,200)
                .at("/savedReview/confirmedCause").asText()).isEqualTo("漏了补零后的最高项");
        assertThat(store.snapshot(u.id).workspace().feedback).hasSize(1);
        Task task = add(u, "CF-706-B");
        var planned = request(u.session, post(path), Map.of("problemId", task.problemId), 200);
        assertThat(planned.at("/practice/taskId").asText()).isEqualTo(task.id);
    }

    @Test
    void codeCluesNeverExposeChatHistorySourceOrUnrelatedTopicMatches() {
        var report = new CodeWorkspaceService.Report();
        report.folder = "training";
        report.scannedFiles = 1005;
        report.messages.add(new CodeWorkspaceService.Message("user", "CHAT_MARKER", "", false, List.of()));
        report.evidence.add(new CodeWorkspaceService.Evidence("二分", "a.cpp", 3, "出现相关实现线索"));
        report.evidence.add(new CodeWorkspaceService.Evidence("边界", "b.cpp", 11, "中点计算可能溢出"));
        report.recurringIssues.add(new CodeWorkspaceService.TopicCount("边界", 4));
        var signals = PracticeProfile.code(report);
        assertThat(signals.clues()).hasSize(1);
        assertThat(signals.files()).isEqualTo(1005);
        assertThat(signals.clues().get(0).affectedFiles()).isEqualTo(4);
        assertThat(store.encode(signals)).contains("b.cpp", "中点计算").doesNotContain("CHAT_MARKER", "a.cpp", "training");
    }

    @Test
    void busyResponseDoesNotExposeSQLOrMisclassifyOtherDatabaseErrors() throws Exception {
        var errors = new ApiErrors();
        for (var reason : List.of(org.sqlite.SQLiteErrorCode.SQLITE_BUSY,
                org.sqlite.SQLiteErrorCode.SQLITE_BUSY_SNAPSHOT, org.sqlite.SQLiteErrorCode.SQLITE_LOCKED)) {
            var reply = errors.sqlite(new org.sqlite.SQLiteException("unsafe SQL or path", reason));
            assertThat(reply.getStatusCode().value()).isEqualTo(503);
            assertThat(reply.getHeaders().getFirst("Retry-After")).isEqualTo("1");
            assertThat(reply.getBody().get("message")).contains("训练库暂时繁忙").doesNotContain("unsafe");
        }
        var other = new org.sqlite.SQLiteException("other", org.sqlite.SQLiteErrorCode.SQLITE_CONSTRAINT);
        assertThatThrownBy(() -> errors.sqlite(other)).isSameAs(other);
    }

    @Test
    void expiredWriterLockCannotPoisonTheNextTransactionOrPartiallySaveTheProfile() throws Exception {
        Student user = student();
        Snapshot before = store.snapshot(user.id);
        Profile profile = before.workspace().profile;
        int original = profile.level;
        profile.level = original == 2100 ? 2200 : 2100;
        profile.manualLevel = true;
        Map<String, Object> change = Map.of("profile", profile, "revision", before.revision());
        var dataSource = (com.zaxxer.hikari.HikariDataSource) Objects.requireNonNull(db.getDataSource());
        try (var blocker = dataSource.getConnection()) {
            blocker.setAutoCommit(false);
            try (var hold = blocker.prepareStatement("UPDATE workspaces SET revision=revision WHERE user_id=?")) {
                hold.setLong(1, user.id);
                hold.executeUpdate();
                var body = request(user.session, put("/api/profile"), change, 503);
                assertThat(body.path("message").asText()).contains("训练库暂时繁忙");
                assertThat(store.snapshot(user.id).workspace().profile.level).isEqualTo(original);
            } finally {
                blocker.rollback();
                blocker.setAutoCommit(true);
            }
        }
        // Borrow the entire pool so that a bad connection cannot hide behind a healthy one.
        List<java.sql.Connection> connections = new ArrayList<>();
        try {
            for (int i = 0; i < dataSource.getMaximumPoolSize(); i++) {
                var connection = dataSource.getConnection();
                connections.add(connection);
                assertThat(connection.getAutoCommit()).isTrue();
            }
        } finally {
            for (var connection : connections) connection.close();
        }
        assertThat(store.snapshot(user.id).revision()).isEqualTo(before.revision());
        request(user.session, put("/api/profile"), change, 200);
        assertThat(store.snapshot(user.id).workspace().profile.level).isEqualTo(profile.level);
        assertThat(store.snapshot(user.id).revision()).isEqualTo(before.revision() + 1);
    }

    @Test
    void sqliteReadersStayAvailableWhileAnUnrelatedWriteWaitsForTheReview() throws Exception {
        // A writes after reading its workspace. On a deferred WAL transaction B can commit
        // between those steps, making A's snapshot impossible to upgrade even on different rows.
        Student a = student(), b = student();
        Snapshot old = store.snapshot(a.id);
        long bRevision = store.snapshot(b.id).revision();
        var pool = Executors.newFixedThreadPool(2);
        var firstRead = new CountDownLatch(1);
        var letFirstWrite = new CountDownLatch(1);
        var secondAttempt = new CountDownLatch(1);
        try {
            Future<?> first = pool.submit(() -> transactions.executeWithoutResult(status -> {
                Snapshot snap = store.snapshot(a.id);
                firstRead.countDown();
                try {
                    if (!letFirstWrite.await(8, TimeUnit.SECONDS)) throw new AssertionError("writer not released");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
                store.save(a.id, snap.revision(), snap.workspace());
            }));
            assertThat(firstRead.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(store.snapshot(b.id).revision()).isEqualTo(bRevision);
            Future<?> second = pool.submit(() -> {
                secondAttempt.countDown();
                settings(b, 1900, 120, "");
                return null;
            });
            assertThat(secondAttempt.await(3, TimeUnit.SECONDS)).isTrue();
            // Wait at most 350 ms for the old broken interleaving. With IMMEDIATE the
            // second writer is waiting, and we release the first transaction below.
            try { second.get(350, TimeUnit.MILLISECONDS); } catch (TimeoutException expected) { }
            letFirstWrite.countDown();
            first.get(8, TimeUnit.SECONDS);
            second.get(8, TimeUnit.SECONDS);
            assertThat(store.snapshot(a.id).revision()).isEqualTo(old.revision() + 1);
            assertThat(store.snapshot(b.id).revision()).isEqualTo(bRevision + 1);
            request(a.session, put("/api/profile"), Map.of("revision", old.revision(), "profile", old.workspace().profile), 409);
        } finally {
            letFirstWrite.countDown();
            pool.shutdownNow();
            pool.awaitTermination(8, TimeUnit.SECONDS);
        }
    }

    @Test
    void concurrentLearnersCanStartAndArchiveTheSameProblemWithDifferentCauses() throws Exception {
        List<Student> group = List.of(student(), student(), student(), student());
        var pool = Executors.newFixedThreadPool(group.size());
        var start = new CyclicBarrier(group.size());
        var archive = new CyclicBarrier(group.size());
        try {
            List<Future<?>> work = new ArrayList<>();
            for (int i = 0; i < group.size(); i++) {
                Student u = group.get(i);
                int index = i;
                work.add(pool.submit(() -> {
                    settings(u, 1800 + index * 100, 120, "");
                    Task task = add(u, "CF-1251-F");
                    start.await(8, TimeUnit.SECONDS);
                    request(u.session, post("/api/practice"), Map.of("taskId", task.id), 200);
                    archive.await(8, TimeUnit.SECONDS);
                    String topic = index % 2 == 0 ? "组合计数" : "多项式与FFT";
                    var body = Map.of("result", "not_passed", "externalHelp", "none", "minutes", 30 + index,
                            "confirmedCause", "边界", "confirmedTopic", topic);
                    String finish = "/api/practice/" + task.id + "/finish";
                    var saved = request(u.session, post(finish), body, 200);
                    assertThat(request(u.session, post(finish), body, 200).at("/practice/feedbackId"))
                            .isEqualTo(saved.at("/practice/feedbackId"));
                    assertThat(deck(u).at("/tracks/0/topic").asText()).isEqualTo(topic);
                    assertThat(deck(u).get("tracks")).hasSize(1);
                    Snapshot s = store.snapshot(u.id);
                    assertThat(s.workspace().feedback).hasSize(1);
                    assertThat(s.workspace().feedback.get(0).minutes).isEqualTo(30 + index);
                    assertThat(s.workspace().profile.level).isEqualTo(1800 + index * 100);
                    return null;
                }));
            }
            for (Future<?> f : work) f.get(25, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(8, TimeUnit.SECONDS);
        }
    }

    @Test
    void levelAndTopicCoverageIncludesEveryBaselineProblem() throws Exception {
        Student u = student();
        Workspace w = settings(u, 1900, 300, "");
        for (int level : List.of(1000, 1500, 1900, 2200)) {
            w.profile.level = level;
            for (var topics : List.of(List.of("二分", "搜索"), List.of("动态规划"), List.of("字符串"), List.of("计算几何"))) {
                w.profile.topics = topics;
                Plan plan = planner.generate(u.id, w, "", List.of());
                var candidates = Planner.modelPool(w, plan, planner.candidates(u.id, w));
                assertThat(candidates).isNotEmpty().hasSizeLessThanOrEqualTo(60).extracting(p -> p.rating).contains(level);
                assertThat(candidates).extracting(p -> p.id).doesNotHaveDuplicates()
                        .containsAll(plan.tasks.stream().map(t -> t.problemId).toList());
                assertThat(plan.tasks).isNotEmpty().allSatisfy(t -> assertThat(store.problem(t.problemId).rating).isBetween(level - 200, level + 200));
            }
        }
    }

    @Test
    void temporaryPlanHonorsTopicRejectsChangedInputsAndKeepsDefaultsAfterUndo() throws Exception {
        Student u = student();
        settings(u, 1900, 120, "");
        Task t = add(u, "CF-706-B");
        review(u, t, "stuck", "忘记检查二分边界", false);
        String intent = "这周只练字符串，每天 90 分钟";
        var draft = update(u, "plan/proposal", Map.of("instruction", intent), 200).at("/workspace/proposal");
        assertThat(draft.at("/plan/requestedTopics/0").asText()).isEqualTo("字符串");
        assertThat(draft.at("/plan/explanation").asText()).doesNotContain("优先巩固二分", "优先巩固搜索");
        assertThat(draft.at("/plan/dailyMinutes/6").asInt()).isEqualTo(90);
        update(u, "plan/accept", Map.of("proposalId", draft.get("id"), "instruction", "改为图论"), 400);
        request(u.session, post("/api/memory"), Map.of("statement", "暂时不使用题解", "kind", "constraint"), 200);
        update(u, "plan/accept", Map.of("proposalId", draft.get("id"), "instruction", intent), 400);
        draft = update(u, "plan/proposal", Map.of("instruction", intent), 200).at("/workspace/proposal");
        update(u, "plan/accept", Map.of("proposalId", draft.get("id"), "instruction", intent), 200);
        var w = store.snapshot(u.id).workspace();
        assertThat(w.profile.dailyMinutes).containsOnly(120);
        assertThat(w.plan.dailyMinutes).containsOnly(90);
        assertThat(w.plan.temporaryBudget).isTrue();
        assertThat(w.plan.tasks).filteredOn(x -> "todo".equals(x.status))
                .allSatisfy(x -> assertThat(topics.matches(store.problem(x.problemId), "字符串")).isTrue());
        update(u, "plan/undo", Map.of(), 200);
        assertThat(store.snapshot(u.id).workspace().profile.dailyMinutes).containsOnly(120);
        draft = update(u, "plan/proposal", Map.of("instruction", "每天 80 分钟"), 200).at("/workspace/proposal");
        update(u, "plan/accept", Map.of("proposalId", draft.get("id"), "updateDefaults", true), 200);
        assertThat(store.snapshot(u.id).workspace().profile.dailyMinutes).containsOnly(80);
    }

    @Test
    void noBudgetNeedsExplicitOvertime() throws Exception {
        Student u = student();
        settings(u, 1500, 0, "");
        update(u, "plan/tasks", Map.of("problemId", "CF-706-B"), 400);
        assertThat(add(u, "CF-706-B").reason).contains("额外加练");
    }

    @Test
    void editingOneReviewReplacesEvidenceKeepsMuteAndAwardsOnlyOnce() throws Exception {
        Student u = student();
        Task task = add(u, "CF-706-B");
        assertThat(review(u, task, "stuck", "二分边界", false).at("/rewards/snacks").asInt()).isEqualTo(1);
        String id = claim(u,"边界").id;
        memories.correct(u.id, id, "重复值时需要取左端点", false);
        for (int i = 0; i < 3; i++) {
            assertThat(review(u, task, "stuck", "二分边界", false).at("/rewards/snacks").asInt()).isZero();
        }
        Observation item = claim(u,"边界");
        assertThat(item.id).isEqualTo(id);
        assertThat(item.statement).isEqualTo("重复值时需要取左端点");
        assertThat(item.active).isFalse();
        assertThat(item.problemCount).isOne();
        assertThat(item.evidence).hasSize(1);
        assertThat(coach.context(u.id,"二分",10)).isEmpty();
        review(u, task, "stuck", "时间复杂度超限 TLE", false);
        assertThat(memories.list(u.id, false)).noneMatch(o -> id.equals(o.id));
        assertThat(claim(u,"复杂度").problemCount).isOne();
        assertThat(pets.view(u.id)).containsEntry("snacks",1).containsEntry("fish",3);
        assertThat(store.snapshot(u.id).workspace().feedback).hasSize(1);
    }

    @Test
    void loginAndProfileEditsDoNotResurrectOutdatedClaims() throws Exception {
        Student u = student();
        settings(u, 1500, 90, "TestHandle");
        var goal = memories.list(u.id,true).stream().filter(o -> "goal".equals(o.kind)).findFirst().orElseThrow();
        memories.correct(u.id,goal.id,null,false);
        request(u.session, post("/api/auth/login"), Map.of("username",u.name,"password","fixture-pass-2026"), 200);
        assertThat(memories.list(u.id,true)).noneMatch(o -> goal.id.equals(o.id));
        settings(u, 1500, 90, "");
        assertThat(memories.list(u.id,false)).noneMatch(o -> o.statement.contains("TestHandle"));
        var other = student();
        request(other.session, patch("/api/memory/" + goal.id),Map.of("active",true),404);
        assertThat(memories.list(u.id,true)).noneMatch(o -> goal.id.equals(o.id));
    }

    @Autowired RecallCoach recall;

    private JsonNode deck(Student u) throws Exception {
        return request(u.session, get("/api/memory"), null, 200).get("recall");
    }

    @Test
    void firstRecallIsBlindPerAccountIdempotentAndDoesNotRewriteTraining() throws Exception {
        Student u = student(), other = student();
        settings(u, 1900, 240, "");
        evidence(u, "CF-706-B", 1, "stuck", "二分边界", null);
        var item = claim(u, "边界");
        var before = store.snapshot(u.id);
        var rewards = pets.view(u.id);
        JsonNode card = deck(u).at("/cards/0");
        assertThat(card.path("key").asText()).isEqualTo(item.id);
        assertThat(card.path("skill").asText()).contains("区间计数");
        assertThat(card.has("answer") || card.has("explanation") || card.has("correct")).isFalse();
        assertThat(deck(u).at("/cards/0")).isEqualTo(card);
        var drill = RecallDrills.make("二分", "边界", "", "", Objects.hash(u.id, item.id), 0, true);
        var wrong = Map.of("token", card.get("token").asText(), "selected", (drill.answer()+1)%4, "confident", true);
        String path = "/api/memory/recall/answer";
        request(other.session, post(path), wrong, 409);
        request(u.session, post(path), Map.of("token",wrong.get("token"),"selected",99,"confident",false),400);
        request(u.session, post(path), Map.of("token",wrong.get("token"),"selected",0),400);
        var answer = request(u.session, post(path), wrong, 200);
        assertThat(answer.at("/result/correct").asBoolean()).isFalse();
        assertThat(answer.at("/result/answer").asText()).isEqualTo(drill.options().get(drill.answer()));
        assertThat(answer.at("/deck/tracks/0/dueOn").asText()).isEqualTo(LocalDate.now(Nlp.ZONE).plusDays(1).toString());
        assertThat(answer.at("/deck/stats/confidentWrong").asInt()).isOne();
        assertThat(request(u.session, post(path),wrong,200).get("result")).isEqualTo(answer.get("result"));
        request(u.session, post(path), Map.of("token",wrong.get("token"),"selected",drill.answer(),"confident",true),409);
        assertThat(deck(u).get("cards")).isEmpty();
        assertThat(deck(u).get("recent")).hasSize(1);
        assertThat(deck(other).get("recent")).isEmpty();
        assertThat(store.snapshot(u.id).revision()).isEqualTo(before.revision());
        assertThat(store.snapshot(u.id).workspace().plan).isNull();
        assertThat(pets.view(u.id).get("fish")).isEqualTo(rewards.get("fish"));
        assertThat(claim(u,"边界").validations).isZero();

        String settings = "/api/memory/recall/settings";
        request(other.session,patch(settings),Map.of("key",item.id,"cue","private"),404);
        request(u.session,patch(settings),Map.of("key",item.id,"cue","a".repeat(121)),400);
        request(u.session,patch(settings),Map.of("key",item.id,"cue","用两个重复元素做自检","paused",true),200);
        assertThat(deck(u).get("recent")).isEmpty();
        assertThat(deck(other).toString()).doesNotContain("用两个重复元素做自检");
        request(u.session,patch(settings),Map.of("key",item.id,"paused",false),200);
        assertThat(deck(u).at("/tracks/0/cue").asText()).isEqualTo("用两个重复元素做自检");
        request(u.session,patch("/api/memory/"+item.id),Map.of("active",false),200);
        assertThat(deck(u).get("tracks")).isEmpty();
        request(u.session,delete("/api/memory/"+item.id),null,200);
        for (String table : List.of("recall_attempts","recall_preferences"))
            assertThat(db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id=?", Integer.class, u.id)).isZero();
    }

    @Test
    void diagnosticCluesRetireAfterIndependentRedoAndRespectQuota() throws Exception {
        Student u = student();
        var questions = json.readTree(new org.springframework.core.io.ClassPathResource("questions.json").getInputStream());
        String route = questions.get(0).get("route").asText();
        Map<String,Integer> right = new HashMap<>(), first = new HashMap<>();
        for (var question : questions) {
            if (!route.equals(question.get("route").asText())) continue;
            String id = question.get("id").asText();
            int answer = question.get("answer").asInt();
            right.put(id, answer);
            first.put(id, "f-loop".equals(id) ? answer : (answer + 1) % question.get("options").size());
        }
        update(u,"learning/hint", Map.of("questionId","f-loop"),200);
        update(u,"learning/assessment", Map.of("route", route, "answers", first),200);
        JsonNode before = deck(u);
        assertThat(before.get("tracks")).hasSize(6);
        assertThat(before.get("tracks").toString()).contains("提示后答对","诊断答错");
        assertThat(before.get("cards")).hasSize(3);
        for (var card : before.get("cards")) {
            request(u.session, post("/api/memory/recall/answer"),
                    Map.of("token",card.get("token").asText(),"selected",0,"confident",false),200);
        }
        var after = deck(u);
        assertThat(after.get("done").asInt()).isEqualTo(3);
        assertThat(after.get("cards")).isEmpty();
        assertThat(after.at("/stats/count").asInt()).isEqualTo(3);
        assertThat(memories.list(u.id, true)).noneMatch(o -> o.kind.equals("error_pattern"));
        update(u,"learning/assessment", Map.of("route", route, "answers", right),200);
        var corrected = deck(u);
        assertThat(corrected.path("due").asInt()).isZero();
        assertThat(corrected.path("tracks")).hasSize(3);
        corrected.path("tracks").forEach(t -> assertThat(t.path("retired").asBoolean()).isTrue());
    }

    @Test
    void practiceKeepsCheckPrivateUntilRevealWhichCountsAsHelp() throws Exception {
        Student u = student();
        settings(u, 1200, 300, "");
        evidence(u, "CF-706-B", 4, "stuck", "二分边界", null);
        var item = claim(u, "边界");
        String cue = "手算等号落在哪";
        recall.configure(u.id, item.id, new RecallCoach.Preference(cue,false));
        update(u, "memory/" + item.id + "/retest", Map.of(), 200);
        Task task = store.snapshot(u.id).workspace().plan.tasks.get(0);
        var start = request(u.session, post("/api/practice"),Map.of("taskId",task.id),200);
        assertThat(start.at("/moment/key").asText()).isEqualTo(item.id);
        assertThat(start.toString()).doesNotContain(cue);
        String path = "/api/practice/" + task.id;
        request(u.session, post(path+"/recall"),Map.of("key","stale"),409);
        assertThat(coach.firstHelp(u.id,task.id,task.problemId)).isZero();
        var revealed = request(u.session,post(path+"/recall"),Map.of("key",item.id),200);
        assertThat(revealed.at("/moment/cue").asText()).isEqualTo(cue);
        assertThat(coach.firstHelp(u.id,task.id,task.problemId)).isPositive();
        var finish = Map.of("result","accepted","externalHelp","none","minutes",30,"checkedTarget",true);
        var reviewed = request(u.session,post(path+"/finish"),finish,200);
        assertThat(reviewed.at("/moment/result").asText()).isEqualTo("assisted");
        assertThat(reviewed.at("/practice/assistance").asText()).isEqualTo("used");
        assertThat(claim(u,"边界").validations).isZero();
        request(u.session,post(path+"/recall"),Map.of("key",item.id),409);
        assertThat(coach.context(u.id,"二分",5).toString()).doesNotContain(cue);
    }

    @Test
    void targetedRecurrenceKeepsTheOriginalTagEvenWhenItIsNotTheFirst() throws Exception {
        Student u = student();
        evidence(u,"CF-706-B",8,"stuck","二分边界",null);
        Observation o = claim(u,"边界");
        Problem fresh = store.copy(store.problem("CF-474-B"), Problem.class);
        fresh.tags = List.of("前缀和与差分","二分");
        var f = new Feedback();
        f.id = UUID.randomUUID().toString();
        f.problemId = fresh.id;
        f.createdAt = Instant.now().toString();
        f.reviewClaimId = o.id;
        f.outcome = "stuck";
        f.confirmedCause = "边界";
        f.causes = coach.observeFeedback(u.id, f, fresh);
        assertThat(coach.recordValidation(u.id,f,fresh)).isFalse();
        assertThat(claim(u,"边界").id).isEqualTo(o.id);
        assertThat(claim(u,"边界").problemCount).isEqualTo(2);
        assertThat(memories.list(u.id,true).stream().filter(x -> "边界".equals(x.cause))).hasSize(1);
    }

    @Test
    void confirmedCounterexampleIsBlindTomorrowAndPrivateEvenToTheModel() throws Exception {
        Student u = student(), other = student();
        evidence(u, "CF-706-B", 4, "stuck", "二分边界", null);
        Observation o = claim(u,"边界");
        String path = "/api/memory/recall/examples";
        String hidden = "私有预期检查标识";
        String input = "4\n2 2 4 5\n2\n2 5";
        var dto = new HashMap<String,Object>(Map.of("key",o.id,"feedbackId",o.sourceId,
                "question","对每次查询输出小于等于它的数的个数","input",input,
                "expected","2\n4","reason",hidden,"confirmed",false));
        request(other.session,post(path),dto,404);
        request(u.session,post(path),dto,400);
        dto.put("confirmed",true);
        var saved = request(u.session,post(path),dto,200);
        request(u.session,post(path),dto,409);
        assertThat(saved.toString()).doesNotContain(hidden);
        assertThat(saved.get("cards")).isEmpty();
        var today = LocalDate.now(Nlp.ZONE);
        assertThat(saved.at("/tracks/0/dueOn").asText()).isEqualTo(today.plusDays(1).toString());
        String exampleId = saved.at("/tracks/0/example/id").asText();
        request(other.session,delete(path+"/"+exampleId),null,404);
        // Advance the saved example, not the OS clock. This DB belongs to the test only.
        String payload = db.queryForObject("SELECT payload FROM recall_examples WHERE user_id=?",String.class,u.id);
        db.update("UPDATE recall_examples SET payload=? WHERE user_id=?",
                payload.replace(today.toString(), today.minusDays(1).toString()), u.id);
        var card = deck(u).at("/cards/0");
        assertThat(card.get("input").asText()).isEqualTo(input);
        assertThat(card.get("options")).isEmpty();
        assertThat(card.toString()).doesNotContain(hidden);
        String token = card.get("token").asText();
        String submit = "/api/memory/recall/answer";
        request(u.session,post(submit),Map.of("token",token,"selected",1,"confident",true),400);
        request(u.session,post(submit),Map.of("token",token,"output"," ","confident",false),400);
        var body = Map.of("token",token,"output","  2  \n 4  ","confident",true);
        var answered = request(u.session,post(submit),body,200);
        assertThat(answered.at("/result/correct").asBoolean()).isTrue();
        assertThat(answered.at("/result/explanation").asText()).isEqualTo(hidden);
        assertThat(answered.at("/deck/tracks/0/dueOn").asText()).isEqualTo(today.plusDays(3).toString());
        assertThat(request(u.session,post(submit),body,200).at("/deck/stats/count").asInt()).isOne();
        assertThat(RecallExamples.matches("2 40","2 4")).isFalse();
        assertThat(RecallExamples.matches("24","2 4")).isFalse();
        assertThat(claim(u,"边界").validations).isZero();
        var w = store.snapshot(u.id).workspace();
        assertThat(recall.insights(u.id,w,"二分我记住了吗？").localReply())
                .contains("\n换一道陌生题","重复值").doesNotContain("\\n", hidden);
        assertThat(store.encode(w)).doesNotContain(hidden);
        assertThat(recall.insights(u.id,w,"二分有哪些回想").toString()).doesNotContain(hidden, input).contains("有把握且答对");
        assertThat(deck(other).toString()).doesNotContain(exampleId,hidden);
        request(u.session,delete(path+"/"+exampleId),null,200);
        assertThat(deck(u).get("recent")).isEmpty();
        assertThat(deck(u).toString()).doesNotContain(exampleId,hidden);
        request(u.session,post(submit),body,409);
    }


    @Test
    void retiredClaimWithoutAnyRecallStillExposesADeletablePrivateExample() throws Exception {
        Student u = student();
        evidence(u, "CF-706-B", 12, "stuck", "二分边界", null);
        Observation o = claim(u, "边界");
        String path = "/api/memory/recall/examples";
        var saved = request(u.session, post(path), Map.of("key",o.id,"feedbackId",o.sourceId,
                "question","求不超过预算的价格个数","input","2\n2 2\n1\n2",
                "expected","2","reason","不要漏掉相等的价格","confirmed",true), 200);
        String id = saved.at("/tracks/0/example/id").asText();
        assertThat(id).isNotBlank();
        var one = evidence(u, "CF-474-B", 8, "independent", "", o.id);
        var two = evidence(u, "LG-P2249", 3, "independent", "", o.id);
        assertThat(coach.recordValidation(u.id, one, store.problem(one.problemId))).isTrue();
        assertThat(coach.recordValidation(u.id, two, store.problem(two.problemId))).isTrue();
        assertThat(claim(u, "边界").status).isEqualTo("stable");
        var retired = deck(u);
        assertThat(retired.path("cards")).isEmpty();
        assertThat(retired.path("recent")).isEmpty();
        assertThat(retired.at("/tracks/0/example/id").asText()).isEqualTo(id);
        assertThat(retired.at("/tracks/0/retired").asBoolean()).isTrue();
        assertThat(retired.toString()).doesNotContain("不要漏掉相等的价格");
        request(u.session, delete(path + "/" + id), null, 200);
        assertThat(deck(u).path("tracks")).isEmpty();
        assertThat(claim(u, "边界").validations).isEqualTo(2);
    }

    @Test
    void changedSourceOrPauseRejectsStaleTokensAndResumingKeepsTheQuota() throws Exception {
        Student u = student();
        evidence(u, "CF-706-B", 3, "stuck", "二分边界", null);
        var first = deck(u).at("/cards/0");
        String key = first.path("key").asText();
        String settings = "/api/memory/recall/settings";
        String answer = "/api/memory/recall/answer";
        var attempt = Map.of("token", first.path("token").asText(), "selected", 0, "confident", false);
        request(u.session, patch(settings), Map.of("key", key, "paused", true), 200);
        request(u.session, post(answer), attempt, 409);
        request(u.session, patch(settings), Map.of("key", key, "paused", false), 200);
        evidence(u, "CF-474-B", 1, "stuck", "二分边界", key);
        request(u.session, post(answer), attempt, 409);
        assertThat(deck(u).path("done").asInt()).isZero();
        var next = deck(u).at("/cards/0");
        assertThat(next.path("token")).isNotEqualTo(first.path("token"));
        request(u.session, post(answer), Map.of("token", next.path("token").asText(), "selected", 0, "confident", false), 200);
        var muted = request(u.session, patch(settings), Map.of("key", key, "paused", true), 200);
        assertThat(muted.path("done").asInt()).isOne();
        assertThat(muted.at("/stats/count").asInt()).isZero();
        var again = request(u.session, patch(settings), Map.of("key", key, "paused", false), 200);
        assertThat(again.path("cards")).isEmpty();
        assertThat(again.at("/stats/count").asInt()).isOne();
    }

    @Test
    void rollingMonthAndLateRecallRespectLocalCalendarAndDoNotCountOldAttempts() throws Exception {
        Student u = student();
        evidence(u, "CF-706-B", 50, "stuck", "二分边界", null);
        Observation o = claim(u, "边界");
        priorRecall(u, o, 30, false, true);
        priorRecall(u, o, 29, true, false);
        priorRecall(u, o, 14, true, true);
        priorRecall(u, o, 11, true, true);
        priorRecall(u, o, 4, true, true);
        var deck = deck(u);
        assertThat(deck.at("/stats/count").asInt()).isEqualTo(4);
        assertThat(deck.at("/stats/correct").asInt()).isEqualTo(4);
        assertThat(deck.at("/stats/confidentWrong").asInt()).isZero();
        assertThat(deck.at("/stats/unsureRight").asInt()).isOne();
        assertThat(deck.at("/tracks/0/streak").asInt()).isEqualTo(3);
        assertThat(deck.at("/tracks/0/dueOn").asText()).isEqualTo(LocalDate.now(Nlp.ZONE).plusDays(10).toString());
        assertThat(deck.path("cards")).isEmpty();
        assertThat(claim(u, "边界").validations).isZero();
    }

    @Test
    void privateCounterexampleRejectsBlankUnicodeAndSharesTheSameWhitespaceRulesAsTheComparison() throws Exception {
        Student u = student();
        evidence(u, "CF-706-B", 3, "stuck", "二分边界", null);
        var o = claim(u, "边界");
        assertThat(RecallExamples.matches("\u00a02\u30004\u00a0", "2\n4")).isTrue();
        assertThat(RecallExamples.matches("\ufeff2 \t 4\r\n", "2 4")).isTrue();
        assertThat(RecallExamples.matches("02\n4", "2 4")).isFalse();
        assertThat(RecallExamples.matches("2\n4 0", "2 4")).isFalse();
        for (String invalid : List.of("\u00a0", "\ufeff", "\t\n ", "\u3000\u00a0", "\u0000")) {
            request(u.session, post("/api/memory/recall/examples"), Map.of("key",o.id,"feedbackId",o.sourceId,
                    "question","个数","input","数据","expected", invalid, "reason","相等","confirmed",true), 400);
        }
        assertThat(deck(u).path("cards")).hasSize(1);
    }


    @Test
    void practice1251FSeparatesCountingFromFftAndRejectsUnrelatedTags() throws Exception {
        for (String chosen : List.of("", "多项式与FFT")) {
            Student u = student();
            settings(u, 1900, 120, "");
            var task = add(u, "CF-1251-F");
            request(u.session, post("/api/practice"), Map.of("taskId",task.id), 200);
            String path = "/api/practice/" + task.id + "/finish";
            var body = new HashMap<String,Object>(Map.of("result","not_passed","externalHelp","none","minutes",22,
                    "confirmedCause","边界条件 / 特判遗漏","confirmedTopic","计算几何"));
            request(u.session, post(path), body, 400);
            assertThat(deck(u).get("tracks")).isEmpty();
            body.put("confirmedTopic",chosen);
            var saved = request(u.session, post(path), body, 200);
            assertThat(saved.at("/savedReview/confirmedTopic").asText()).isEqualTo(chosen);
            assertThat(saved.at("/savedReview/minutes").asInt()).isEqualTo(22);
            var question = chosen.isEmpty() ? "我的组合记住了吗" : "我的 FFT 记住了吗";
            var reply = request(u.session, post("/api/code/workspace/chat"), Map.of("question",question), 200);
            assertThat(reply.toString()).contains("1251F", "还没有回想首答", "当前独立复测 0/2");
            assertThat(deck(u).path("tracks")).hasSize(1);
            var t = deck(u).at("/tracks/0");
            assertThat(t.path("topic").asText()).isEqualTo(chosen.isEmpty() ? "组合计数" : chosen);
            assertThat(t.path("suggested").asText()).contains(chosen.isEmpty() ? "重数" : "补零");
            assertThat(deck(u).at("/cards/0/skill").asText()).isEqualTo(
                    chosen.isEmpty() ? "组合计数 · 边界与重数" : "卷积 · 补零长度");
            assertThat(request(u.session, post(path), body, 200).at("/practice/feedbackId"))
                    .isEqualTo(saved.at("/practice/feedbackId"));
            body.put("confirmedTopic",chosen.isEmpty() ? "多项式与FFT" : "组合计数");
            request(u.session, post(path), body, 409);
            assertThat(store.problem("CF-1251-F").tags).containsExactly("组合计数", "多项式与FFT");
        }
    }

    private void priorRecall(Student user, Observation o, int daysAgo, boolean correct, boolean confident) {
        LocalDate date = LocalDate.now(Nlp.ZONE).minusDays(daysAgo);
        var result = new RecallCoach.Result(o.id, o.sourceId, UUID.randomUUID().toString(),
                date.atTime(10,0).atZone(Nlp.ZONE).toInstant().toString(),date.toString(),"测试","问题",0,
                correct ? "1" : "2","1","理由",confident,correct,"","");
        db.update("INSERT INTO recall_attempts(user_id,item_key,attempt_day,payload) VALUES(?,?,?,?)",
                user.id, o.id, result.day(), store.encode(result));
    }

    @Test
    void realTransferAndRecurrenceAreDifferentFromShortAnswerSuccess() throws Exception {
        Student u = student();
        evidence(u,"CF-706-B",14,"stuck","二分边界",null);
        var source = claim(u,"边界");
        priorRecall(u,source,13,true,true);
        priorRecall(u,source,10,true,true);
        var independent = evidence(u,"CF-474-B",6,"independent","",source.id);
        assertThat(coach.recordValidation(u.id, independent, store.problem(independent.problemId))).isTrue();
        assertThat(deck(u).at("/stats/transferred").asInt()).isOne();
        assertThat(deck(u).at("/tracks/0/streak").asInt()).isEqualTo(2);
        assertThat(deck(u).at("/tracks/0/transferCode").asText()).contains("474");
        evidence(u,"LG-P2249",2,"stuck","二分边界",source.id);
        var again = deck(u);
        assertThat(again.at("/tracks/0/transfer").asText()).isEqualTo("repeated");
        assertThat(again.at("/stats/transferred").asInt()).isZero();
        assertThat(again.at("/stats/repeated").asInt()).isOne();
        assertThat(again.at("/tracks/0/streak").asInt()).isZero();
        assertThat(again.at("/tracks/0/validations").asInt()).isZero();
        assertThat(again.at("/cards/0/reason").asText()).contains("同一错因");
        var response = request(u.session,post("/api/code/workspace/chat"),Map.of("question","二分我记住了吗？"),200);
        assertThat(response.toString()).contains("同错再现","独立复测 0/2");
    }

    @Test
    void topicScopedRecallAvoidsUnrelatedExamplesAndCorrectedReviewsDisappear() throws Exception {
        Student u = student();
        evidence(u,"CF-706-B",5,"stuck","二分边界",null);
        var binary = claim(u,"边界");
        priorRecall(u,binary,3,false,true);
        evidence(u,"CF-227-A",6,"stuck","计算几何算法不会",null);
        var geometry = claim(u,"算法");
        priorRecall(u,geometry,1,true,false);
        var w = store.snapshot(u.id).workspace();
        var summary = recall.insights(u.id, w, "几何我记住了吗？");
        assertThat(summary.localReply()).contains("227A","答对但不确定").doesNotContain("二分","706B","首答正确 1/2");
        assertThat(summary.localReply()).doesNotContain("\\n");
        assertThat(summary.facts().toString()).contains("共线");
        assertThat(recall.insights(u.id,w,"我的回想情况").localReply()).contains("首答正确 1/2","706B","227A");
        memories.detach(u.id, binary.sourceId);
        assertThat(deck(u).at("/stats/count").asInt()).isOne();
        assertThat(recall.insights(u.id,w,"二分回想").facts()).isEmpty();
        assertThat(RecallCoach.interval(0)).isEqualTo(1);
        assertThat(RecallCoach.interval(1)).isEqualTo(3);
        assertThat(RecallCoach.interval(2)).isEqualTo(7);
        assertThat(RecallCoach.interval(99)).isEqualTo(14);
    }

    @Test
    void changingWordsKeepsPersonalExamplesButRetractingTheCauseCleansDerivedData() throws Exception {
        Student u = student();
        Task task = add(u,"CF-706-B");
        review(u,task,"stuck","二分边界",false);
        var before = claim(u,"边界");
        recall.configure(u.id, before.id, new RecallCoach.Preference("检查等号",false));
        recall.keepExample(u.id, new RecallExamples.Draft(before.id, before.sourceId, "", "计数", "2 2", "2", "保留重复值",true));
        priorRecall(u, before, 1, false,false);
        review(u,task,"stuck","二分边界，漏掉等号",false);
        var same = deck(u);
        assertThat(same.at("/tracks/0/example/code").asText()).isEqualTo("706B");
        assertThat(same.at("/tracks/0/cue").asText()).isEqualTo("检查等号");
        assertThat(same.at("/stats/count").asInt()).isOne();
        review(u,task,"stuck","超时",false);
        for (String table : List.of("recall_attempts","recall_preferences","recall_examples"))
            assertThat(db.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id=?",Integer.class,u.id)).isZero();
        assertThat(deck(u).toString()).doesNotContain("检查等号",before.id);
        review(u,task,"stuck","二分边界",false);
        var next = claim(u,"边界");
        assertThat(recall.keepExample(u.id, new RecallExamples.Draft(next.id,next.sourceId,"","计数","1","1","重新核实",true))
                .tracks().get(0).example()).isNotNull();
    }

    @Test
    void partialMuteKeepsActiveCauseWithoutPassingTheOriginalProseToCoach() throws Exception {
        Student u = student();
        Task task = add(u,"CF-706-B");
        review(u,task,"stuck","二分边界，还有多组数据未清空 PRIVATE_MARKER",false);
        var boundary = claim(u,"边界");
        memories.correct(u.id,boundary.id,null,false);
        var w = store.snapshot(u.id).workspace();
        var visible = coach.visibleFeedback(u.id,w);
        assertThat(visible).hasSize(1);
        assertThat(visible.get(0).causes).containsExactly("实现");
        assertThat(store.encode(visible)).doesNotContain("PRIVATE_MARKER","边界");
        assertThat(w.feedback.get(0).mistakeNote).contains("PRIVATE_MARKER");
        assertThat(deck(u).toString()).doesNotContain(boundary.id);
    }

    private Feedback evidence(Student u,String id,int daysAgo,String outcome,String cause,String target) {
        Feedback f = new Feedback();
        f.id = UUID.randomUUID().toString();
        f.problemId = id;
        f.createdAt = LocalDate.now(Nlp.ZONE).minusDays(daysAgo).atStartOfDay(Nlp.ZONE).toInstant().toString();
        f.outcome = outcome;
        f.minutes = 50;
        f.confirmedCause = cause;
        f.checkedTarget = true;
        f.reviewClaimId = target;
        f.causes = coach.observeFeedback(u.id, f,store.problem(id));
        return f;
    }

    @Test
    void twoIndependentSpacedChecksRetireReminderAndNextMistakeRestoresIt() throws Exception {
        Student u = student();
        evidence(u,"CF-706-B",10,"stuck","二分边界",null);
        String id = claim(u,"边界").id;
        var early = evidence(u,"CF-474-B",9,"independent","",id);
        assertThat(coach.recordValidation(u.id,early,store.problem(early.problemId))).isFalse();
        var assisted = evidence(u,"CF-474-B",7,"assisted","",id);
        assertThat(coach.recordValidation(u.id,assisted,store.problem(assisted.problemId))).isFalse();
        assertThat(claim(u,"边界").validations).isZero();
        var one = evidence(u,"LG-P2249",6,"independent","",id);
        assertThat(coach.recordValidation(u.id,one,store.problem(one.problemId))).isTrue();
        assertThat(claim(u,"边界").status).isEqualTo("improving");
        assertThat(coach.recordValidation(u.id,one,store.problem(one.problemId))).isFalse();
        var two = evidence(u,"CF-706-B",1,"independent","",id);
        assertThat(coach.recordValidation(u.id,two,store.problem(two.problemId))).isFalse();
        two = evidence(u,"CF-279-B",1,"independent","",id);
        assertThat(coach.recordValidation(u.id,two,store.problem(two.problemId))).isTrue();
        assertThat(claim(u,"边界").status).isEqualTo("stable");
        assertThat(memories.list(u.id,true)).noneMatch(o -> id.equals(o.id));
        evidence(u,"CF-706-B",0,"stuck","二分边界",null);
        assertThat(claim(u,"边界").validations).isZero();
        assertThat(claim(u,"边界").problemCount).isOne();
        assertThat(claim(u,"边界").practiceCount).isEqualTo(2);
    }

    @Test
    void retestUsesAnotherProblemAndGivesOneStarOnlyForExplicitIndependentCheck() throws Exception {
        Student u = student();
        settings(u, 1200, 300, "");
        evidence(u,"CF-706-B",4,"stuck","二分边界",null);
        Observation item = claim(u,"边界");
        String route = "memory/" + item.id + "/retest";
        update(u, route, Map.of(),200);
        update(u, route, Map.of(),400);
        var task = store.snapshot(u.id).workspace().plan.tasks.get(0);
        assertThat(task.reviewClaimId).isEqualTo(item.id);
        assertThat(task.problemId).isNotEqualTo("CF-706-B");
        assertThat(review(u,task,"independent","",true).at("/rewards/stars").asInt()).isOne();
        assertThat(review(u,task,"independent","",true).at("/rewards/stars").asInt()).isZero();
        assertThat(claim(u,"边界").validations).isOne();
        assertThat(pets.view(u.id)).containsEntry("stars",1);
        assertThat(pets.feed(u.id, "star",1,"retest-star-first")).containsEntry("expGained",40).containsEntry("leveledUp",true);
    }

    @Test
    void aNewDraftAndModelPoolKeepOpenPracticeAndReservedRetestWhileStaleDraftFails() throws Exception {
        Student u = student();
        settings(u, 1200, 300, "");
        Task open = add(u, "CF-474-B");
        String stale = update(u,"plan/proposal",Map.of("instruction","只练字符串"),200)
                .at("/workspace/proposal/id").asText();
        request(u.session,post("/api/practice"),Map.of("taskId", open.id),200);
        update(u, "plan/accept", Map.of("proposalId", stale), 400);
        evidence(u,"CF-706-B",4,"stuck","二分边界",null);
        Observation claim = claim(u, "边界");
        update(u, "memory/" + claim.id + "/retest", Map.of(), 400);
        update(u, "memory/" + claim.id + "/retest", Map.of("discardDraftId", stale), 200);
        Task scheduled = store.snapshot(u.id).workspace().plan.tasks.stream()
                .filter(t -> claim.id.equals(t.reviewClaimId)).findFirst().orElseThrow();
        assertThat(scheduled.problemId).isNotIn(open.problemId, "CF-706-B");
        String id = update(u,"plan/proposal",Map.of("instruction","只练字符串，每天 90 分钟"),200)
                .at("/workspace/proposal/id").asText();
        Workspace w = store.snapshot(u.id).workspace();
        var plan = w.proposal.plan;
        assertThat(plan.tasks).extracting(t -> t.id).containsOnlyOnce(open.id, scheduled.id);
        assertThat(plan.constraintNotice).contains("保留", "2 题", String.valueOf(open.minutes + scheduled.minutes));
        assertThat(Planner.modelPool(w, plan, store.problems())).extracting(p -> p.id)
                .doesNotContain(open.problemId, scheduled.problemId);
        update(u, "plan/accept", Map.of("proposalId",id), 200);
        var actual = request(u.session, post("/api/practice"), Map.of("taskId",scheduled.id), 200);
        assertThat(actual.at("/practice/reviewClaimId").asText()).isEqualTo(claim.id);
        var finish = Map.of("result","accepted","externalHelp","none","minutes",30,"checkedTarget",true);
        for (int i = 0; i < 2; i++) {
            request(u.session, post("/api/practice/" + scheduled.id + "/finish"), finish, 200);
        }
        assertThat(claim(u,"边界").validations).isOne();
        assertThat(pets.view(u.id)).containsEntry("stars",1);
    }

    @Test
    void retestProposalNeverWritesUntilExactOvertimeAndDraftAreConfirmed() throws Exception {
        Student u = student();
        settings(u,1200,1,"");
        evidence(u,"CF-706-B",4,"stuck","二分边界",null);
        String route = "memory/" + claim(u,"边界").id + "/retest";
        String draft = update(u, "plan/proposal", Map.of("instruction","这周只练字符串"), 200)
                .at("/workspace/proposal/id").asText();
        Snapshot before = store.snapshot(u.id);
        var preview = update(u, route, Map.of("preview",true), 200);
        assertThat(preview.path("draftId").asText()).isEqualTo(draft);
        assertThat(store.snapshot(u.id).revision()).isEqualTo(before.revision());
        assertThat(store.snapshot(u.id).workspace().plan).isNull();
        var slot = preview.path("slot");
        int day = slot.get("day").asInt(), extra = slot.get("extraMinutes").asInt();
        assertThat(slot.get("minutes").asInt()).isEqualTo(1 + extra);
        assertThat(extra).isPositive();
        update(u,route,Map.of("discardDraftId",draft),400);
        Map<String,Object> fields = new HashMap<>();
        fields.put("day",day);
        fields.put("problemId",slot.get("problemId").asText());
        fields.put("extraMinutes",extra);
        update(u,route,fields,400);
        fields.put("discardDraftId",draft);
        fields.put("extraMinutes",extra + 1);
        update(u,route,fields,400);
        assertThat(store.snapshot(u.id).revision()).isEqualTo(before.revision());
        fields.put("extraMinutes",extra);
        update(u,route,fields,200);
        Workspace w = store.snapshot(u.id).workspace();
        assertThat(w.proposal).isNull();
        assertThat(w.plan.temporaryBudget).isTrue();
        assertThat(w.plan.dailyMinutes.get(day)).isEqualTo(extra + 1);
        assertThat(w.plan.dailyMinutes.stream().mapToInt(Integer::intValue).sum()).isEqualTo(7 + extra);
        assertThat(w.profile.dailyMinutes).containsOnly(1);
    }

    @Test
    void punctuationAloneDoesNotEarnReviewReward() throws Exception {
        Student u = student();
        Task task = add(u, "CF-706-B");
        assertThat(review(u,task,"stuck","……   !!",false).at("/rewards/snacks").asInt()).isZero();
        assertThat(review(u,task,"stuck","漏了空区间",false).at("/rewards/snacks").asInt()).isOne();
    }

    @Test
    void coachAndPetHintsCountAsAssistedButUnknownPassDoesNotLowerAbility() throws Exception {
        Student u = student();
        Task plain = add(u, "CF-706-B");
        review(u,plain,"unverified","",false);
        var model = request(u.session,get("/api/profile/model"),null,200);
        assertThat(model.get("pendingConfirmation").asInt()).isOne();
        assertThat(model.get("samples").asInt()).isZero();
        Task active = add(u, "CF-474-B");
        request(u.session,post("/api/practice"),Map.of("taskId",active.id),200);
        request(u.session,post("/api/pet/hint"),Map.of("question","怎么切入？","problemId",active.problemId),200);
        request(u.session,post("/api/practice/" + active.id + "/finish"),
                Map.of("result","accepted","externalHelp","none","minutes",32),200);
        assertThat(store.snapshot(u.id).workspace().feedback.get(1).outcome).isEqualTo("assisted");
        Task next = add(u,"CF-279-B");
        request(u.session,post("/api/code/workspace/chat"),Map.of("question","提示一下思路","problemId",next.problemId),200);
        review(u,next,"independent","",false);
        assertThat(store.snapshot(u.id).workspace().feedback.get(2).outcome).isEqualTo("assisted");
    }

    @Test
    void storingAQuestionAboutAnActiveProblemCannotHideTheHint() throws Exception {
        Student u = student();
        Task task = add(u, "CF-474-B");
        request(u.session, post("/api/code/workspace/chat"),
                Map.of("question", "提示一下这道题的思路", "problemId", task.problemId, "remember", true), 200);
        review(u, task, "independent", "", false);
        assertThat(store.snapshot(u.id).workspace().feedback.get(0).outcome).isEqualTo("assisted");
    }

    @Test
    void feedRetriesAndLastItemRaceDoNotChangePlanRevisionOrAnotherAccount() throws Exception {
        Student u = student(), other = student();
        long revision = store.snapshot(u.id).revision();
        var data = Map.of("item","fish","count",2,"requestId","one-logical-feed");
        request(u.session,post("/api/pet/feed"),data,200);
        assertThat(request(u.session,post("/api/pet/feed"),data,200).path("replayed").asBoolean()).isTrue();
        request(u.session,post("/api/pet/feed"),Map.of("item","fish","count",1,"requestId","one-logical-feed"),409);
        request(u.session,post("/api/pet/feed"),Map.of("item","fish","count",-1,"requestId","bad-number"),400);
        assertThat(pets.view(u.id)).containsEntry("fish",1).containsEntry("exp",40);
        CountDownLatch gate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Map<String,Object>>> calls = new ArrayList<>();
            for (String key : List.of("feed-in-pet","feed-in-web")) calls.add(pool.submit(() -> {
                gate.await();
                return pets.feed(u.id,"fish",1,key);
            }));
            gate.countDown();
            int successes = 0;
            for (var call : calls) if (Boolean.TRUE.equals(call.get(10,TimeUnit.SECONDS).get("ok"))) successes++;
            assertThat(successes).isOne();
        } finally { pool.shutdownNow(); }
        assertThat(pets.view(u.id)).containsEntry("fish",0).containsEntry("exp",60);
        assertThat(pets.view(other.id)).containsEntry("fish",3).containsEntry("exp",0);
        assertThat(store.snapshot(u.id).revision()).isEqualTo(revision);
    }

    private SyncInfo synced() {
        SyncInfo info = new SyncInfo();
        info.handle = "FixtureCoach";
        info.syncedAt = Instant.now().toString();
        info.rating = 1900;
        return info;
    }

    @Test
    void cfInitialHistoryBackfillAndResyncCannotMintExtraRewards() throws Exception {
        Student u = student();
        settings(u, 1100, 120, "FixtureCoach");
        store.saveSync(u.id,"FixtureCoach",List.of(new Submission(200,"CF-706-B","OK",200)),synced());
        assertThat(Planner.trainingLevel(store.snapshot(u.id).workspace())).isEqualTo(1900);
        assertThat(pets.view(u.id)).containsEntry("fish",3);
        store.saveSync(u.id,"FixtureCoach",List.of(new Submission(100,"CF-474-B","OK",100)),synced());
        assertThat(pets.view(u.id)).containsEntry("fish",3);
        assertThat(store.snapshot(u.id).workspace().sync.newAcceptedCount).isZero();
        var live = new Submission(300,"CF-279-B","OK",300);
        for(int i=0;i<2;i++) store.saveSync(u.id,"FixtureCoach",List.of(live),synced());
        int expected = 3 + PetService.fishForProblem(store.problem("CF-279-B"));
        assertThat(pets.view(u.id)).containsEntry("fish",expected);
        assertThat(pets.solve(u.id,store.problem("CF-279-B"),"IDE")).isZero();
        assertThat(pets.solve(u.id,store.problem("CF-706-B"),"IDE")).isZero();
    }

    @Test
    void testingToAcIsRewardedOnceAndDoesNotCountHistoryOrCrossAccountChanges() throws Exception {
        Student u = student();
        settings(u, 1100, 120, "FixtureCoach");
        SyncInfo initial = synced();
        store.saveSync(u.id,"FixtureCoach",List.of(new Submission(200,"CF-706-B","TESTING",200),
                new Submission(220,"CF-279-B","OK",220)),initial);
        assertThat(initial.newAcceptedCount).isZero();
        assertThat(initial.fishEarned).isZero();
        var fetched = List.of(new Submission(200,"CF-706-B","OK",200), new Submission(100,"CF-474-B","OK",100));
        SyncInfo settled = synced();
        store.saveSync(u.id,"FixtureCoach",fetched,settled);
        assertThat(settled.newAcceptedCount).isOne();
        assertThat(settled.fishEarned).isEqualTo(PetService.fishForProblem(store.problem("CF-706-B")));
        SyncInfo replay = synced();
        store.saveSync(u.id,"FixtureCoach",fetched,replay);
        assertThat(replay.newAcceptedCount).isZero();
        assertThat(replay.fishEarned).isZero();
        settings(u, 1100, 120, "AnotherCoach");
        SyncInfo changed = synced();
        changed.handle = "AnotherCoach";
        store.saveSync(u.id,"AnotherCoach",List.of(new Submission(500,"CF-1324-D","OK",500)),changed);
        assertThat(changed.newAcceptedCount).isZero();
        assertThat(pets.view(u.id)).containsEntry("fish", 3 + settled.fishEarned);
    }

    @Test
    void genericHashingNeedsStringEvidenceToEnterStringPlans() {
        assertThat(topics.fromSourceTags(List.of("math","hashing"))).contains("哈希与映射").doesNotContain("字符串哈希");
        assertThat(topics.fromSourceTags(List.of("strings","hashing"))).contains("字符串哈希");
        assertThat(topics.matches(store.problem("CF-1899-D"),"字符串")).isFalse();
        assertThat(topics.matches(store.problem("LG-P3370"),"字符串")).isTrue();
    }

    @Test
    void matrixAndDrillUseAllTagsWithDistinctIndependentCounts() throws Exception {
        Student u = student();
        var w = store.snapshot(u.id).workspace();
        String area = "查找与决策";
        var tags = ProfileModeler.areaTags(area);
        var p = store.problems().stream().filter(q -> "CF".equals(q.platform) && q.rating != null &&
                q.tags.contains("贪心") && !q.tags.contains("二分")).findFirst().orElseThrow();
        w.feedback.add(evidence(u,p.id,1,"independent","",null));
        var row = modeler.areaDifficultyMatrix(w,store.problems(),Set.of(),Set.of()).stream()
                .filter(a -> area.equals(a.area())).findFirst().orElseThrow();
        assertThat(row.totalSolved()).isOne();
        assertThat(row.cells().stream().mapToInt(DifficultyCell::independent).sum()).isOne();
        var result = library.search(u.id,p.code,"CF","area:" + area,"all",p.rating,p.rating,1,100,false);
        assertThat(result.items()).anyMatch(r -> p.id.equals(r.problem().id))
                .allSatisfy(r -> assertThat(r.problem().tags).containsAnyElementsOf(tags));
    }

    @Test
    void confirmUnknownPassKeepsRewardsIsAccountScopedAndRespectsLoggedHelp() throws Exception {
        Student u = student();
        Task task = add(u, "CF-706-B");
        review(u, task, "unverified", "", false);
        Feedback original = store.snapshot(u.id).workspace().feedback.get(0);
        String route = "feedback/" + original.id + "/confirm";
        var before = pets.view(u.id);
        update(student(), route, Map.of("help", "none"),404);
        update(u, route, Map.of("help", "none"),200);
        update(u, route, Map.of("help", "used"),400);
        assertThat(store.snapshot(u.id).workspace().feedback.get(0).outcome).isEqualTo("independent");
        assertThat(pets.view(u.id)).containsEntry("fish", before.get("fish")).containsEntry("snacks", before.get("snacks"));
        var b = add(u,"CF-474-B");
        request(u.session,post("/api/pet/hint"),Map.of("problemId",b.problemId,"question","怎么解"),200);
        review(u,b,"unverified","",false);
        var row = store.snapshot(u.id).workspace().feedback.get(1);
        update(u,"feedback/" + row.id + "/confirm",Map.of("help","none"),200);
        assertThat(store.snapshot(u.id).workspace().feedback.get(1).outcome).isEqualTo("assisted");
    }

    @Test
    void binarySearchAndRatingDoNotConsumeTheDailyTimeSlot() throws Exception {
        Student u = student();
        settings(u, 1000, 60, "FixtureCoach");
        store.saveSync(u.id, "FixtureCoach", List.of(new Submission(1,"CF-706-B","OK",100)), synced());
        for (String request : List.of("本周只练二分和搜索，每天训练 90 分钟。", "每天训练 90 分钟，本周只练二分和搜索。")) {
            var draft = update(u, "plan/proposal", Map.of("instruction",request),200).at("/workspace/proposal");
            assertThat(draft.path("applyBlockedReason").asText()).isEmpty();
            var plan = store.snapshot(u.id).workspace().proposal.plan;
            assertThat(plan.dailyMinutes).hasSize(7).containsOnly(90);
            assertThat(plan.requestedTopics).containsExactlyInAnyOrder("二分","搜索");
            assertThat(plan.tasks).isNotEmpty().allSatisfy(t -> {
                assertThat(store.problem(t.problemId).rating).isBetween(1700,2100);
                assertThat(t.minutes).isLessThanOrEqualTo(90);
            });
        }
    }

    @Test
    void emptyDraftCannotEraseWeekUnlessStudentExplicitlyPauses() throws Exception {
        Student u = student();
        settings(u, 1900, 90, "");
        Task existing = add(u,"CF-706-B");
        var draft = update(u,"plan/proposal",Map.of("instruction","每天 1 分钟，只练二分"),200)
                .at("/workspace/proposal");
        assertThat(draft.path("applyBlockedReason").asText()).contains("原计划会保留");
        var rejected = update(u,"plan/accept",Map.of("proposalId",draft.get("id"), "updateDefaults", true),400);
        assertThat(rejected.path("message").asText()).contains("未排入新题");
        Workspace saved = store.snapshot(u.id).workspace();
        assertThat(saved.plan.tasks).extracting(t -> t.id).containsExactly(existing.id);
        assertThat(saved.profile.dailyMinutes).containsOnly(90);
        draft = update(u,"plan/proposal",Map.of("instruction","本周休息"),200).at("/workspace/proposal");
        assertThat(draft.path("applyBlockedReason").asText()).isEmpty();
        update(u,"plan/accept",Map.of("proposalId",draft.get("id")),200);
        assertThat(store.snapshot(u.id).workspace().plan.dailyMinutes).containsOnly(0);
        assertThat(store.snapshot(u.id).workspace().profile.dailyMinutes).containsOnly(90);
    }

    @Test
    void discardDraftDoesNotChangeCommittedTasks() throws Exception {
        Student u = student();
        Task task = add(u,"CF-706-B");
        String id = update(u,"plan/proposal",Map.of("instruction","本周休息"),200).at("/workspace/proposal/id").asText();
        request(u.session,delete("/api/plan/proposal/" + id).param("revision",String.valueOf(store.snapshot(u.id).revision())),null,200);
        assertThat(store.snapshot(u.id).workspace().proposal).isNull();
        assertThat(store.snapshot(u.id).workspace().plan.tasks).extracting(t -> t.id).containsExactly(task.id);
    }

    @Test
    void legacyPetInventoryMigratesOnceAndPreservesEarnedExperience() throws Exception {
        Student u = student();
        db.update("DELETE FROM pet_accounts WHERE user_id=?", u.id);
        var w = json.valueToTree(store.snapshot(u.id).workspace());
        ((com.fasterxml.jackson.databind.node.ObjectNode) w).putObject("pet").put("fish",9).put("exp",100);
        db.update("UPDATE workspaces SET payload=? WHERE user_id=?",json.writeValueAsString(w),u.id);
        pets.migrate();
        pets.migrate();
        assertThat(pets.view(u.id)).containsEntry("fish",9).containsEntry("exp",100).containsEntry("level",3);
    }
}
