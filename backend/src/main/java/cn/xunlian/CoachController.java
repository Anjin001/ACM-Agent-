package cn.xunlian;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

import static cn.xunlian.Models.*;

@RestController
@RequestMapping("/api")
public class CoachController {
    private static final Set<String> MEMORY_KINDS = Set.of("goal", "error_pattern", "code_issue", "strength", "constraint");

    private final TopicService topics;
    private final ProblemLibrary library;
    private final CoachStore store;
    private final Planner planner;
    private final AiCoach ai;
    private final LocalAiSettings aiSettings;
    private final CodeforcesClient cf;
    private final CoachMemory memory;
    private final MemoryStore memoryStore;
    private final ProfileModeler modeler;
    private final UtilityModeler utility;
    private final CodeReviewer reviewer;
    private final CodeWorkspaceService codeWorkspaces;
    private final LocalCodeFiles localFiles;
    private final AssessmentService assessments;
    private final PlanTemplateStore templates;

    public CoachController(CoachStore store, Planner planner, AiCoach ai, CodeforcesClient cf,
                           TopicService topics, ProblemLibrary library,
                           CoachMemory memory, MemoryStore memoryStore, ProfileModeler modeler, UtilityModeler utility, CodeReviewer reviewer,
                           LocalAiSettings aiSettings, CodeWorkspaceService codeWorkspaces, LocalCodeFiles localFiles,
                           AssessmentService assessments, PlanTemplateStore templates) {
        this.store = store;
        this.planner = planner;
        this.ai = ai;
        this.aiSettings = aiSettings;
        this.cf = cf;
        this.topics = topics;
        this.library = library;
        this.memory = memory;
        this.memoryStore = memoryStore;
        this.modeler = modeler;
        this.utility = utility;
        this.reviewer = reviewer;
        this.codeWorkspaces = codeWorkspaces;
        this.localFiles = localFiles;
        this.assessments = assessments;
        this.templates = templates;
    }

    @GetMapping("/health")
    public Map<String, Object> health() { return Map.of("status", "ok", "version", "0.3.0"); }

    @GetMapping("/bootstrap")
    public Map<String, Object> bootstrap(HttpServletRequest request) {
        if (!(request.getSession().getAttribute("userId") instanceof Long)) authenticate(request, store.accountByName("demo"));
        return state(request.getSession());
    }

    @GetMapping("/state")
    public Map<String, Object> state(HttpSession session) {
        long id = userId(session);
        Account account = store.account(id);
        Snapshot snapshot = store.snapshot(id);
        LocalAiSettings.Status modelSettings = aiSettings.status(account);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("revision", snapshot.revision());
        result.put("workspace", snapshot.workspace());
        result.put("username", account.username());
        result.put("demo", account.demo());
        result.put("problems", store.referencedProblems(snapshot.workspace()));
        result.put("catalogTotal", store.problems().size());
        result.put("topics", topics.topics());
        result.put("solvedIds", store.excluded(id, snapshot.workspace()));
        result.put("cfSolvedIds", store.solved(id, snapshot.workspace().profile.handle));
        result.put("aiConfigured", ai.configured(modelSettings));
        result.put("aiSettings", modelSettings);
        result.put("pet", PetService.view(snapshot.workspace()));
        CodeforcesClient.Job job = cf.status(id);
        result.put("syncJob", job.handle.equalsIgnoreCase(snapshot.workspace().profile.handle) ? job : new CodeforcesClient.Job());
        return result;
    }

    @GetMapping("/problems")
    public ProblemPage problems(HttpSession session,
            @RequestParam(defaultValue="") String q, @RequestParam(defaultValue="all") String platform,
            @RequestParam(defaultValue="all") String topic, @RequestParam(defaultValue="all") String completion,
            @RequestParam(defaultValue="0") int minRating, @RequestParam(defaultValue="0") int maxRating,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int pageSize) {
        return library.search(userId(session), q, platform, topic, completion, minRating, maxRating, page, pageSize, false);
    }

    @GetMapping("/cf/solved")
    public ProblemPage solvedProblems(HttpSession session,
            @RequestParam(defaultValue="") String q, @RequestParam(defaultValue="all") String topic,
            @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int pageSize) {
        return library.search(userId(session), q, "CF", topic, "solved", 0, 0, page, pageSize, true);
    }

    @GetMapping("/cf/upsolving")
    public List<UpsolvingItem> upsolving(HttpSession session) {
        long id = userId(session);
        Workspace workspace = store.snapshot(id).workspace();
        return store.upsolving(id, workspace.profile.handle, workspace);
    }

    @PostMapping("/settings/ai/test")
    public Map<String, Object> testAiSettings(HttpServletRequest request) {
        return ai.testConnection(localAiAccount(request));
    }

    @PutMapping("/settings/ai")
    public Map<String, Object> saveAiSettings(@RequestBody LocalAiSettings.Update update, HttpServletRequest request) {
        Account account = localAiAccount(request);
        aiSettings.save(account, update);
        return state(request.getSession());
    }

    @DeleteMapping("/settings/ai")
    public Map<String, Object> clearAiSettings(HttpServletRequest request) {
        aiSettings.clear(localAiAccount(request));
        return state(request.getSession());
    }

    private Account localAiAccount(HttpServletRequest request) {
        Account account = store.account(userId(request.getSession()));
        String address = request.getRemoteAddr();
        if (account.demo() || !Set.of("127.0.0.1", "::1", "0:0:0:0:0:0:0:1").contains(address)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请从本机登录个人账号后使用此功能");
        }
        return account;
    }

    @PostMapping("/auth/demo")
    public Map<String, Object> demo(HttpServletRequest request) {
        authenticate(request, store.accountByName("demo"));
        return state(request.getSession());
    }

    @PostMapping("/auth/register")
    public Map<String, Object> register(@RequestBody Credentials credentials, HttpServletRequest request, HttpServletResponse response) {
        validateCredentials(credentials);
        if (credentials.username().equalsIgnoreCase("demo")) bad("请使用其他用户名");
        Account account = store.createAccount(credentials.username(), credentials.password(), false);
        authenticate(request, account);
        rememberLogin(response, account);
        return state(request.getSession());
    }

    @PostMapping("/auth/login")
    public Map<String, Object> login(@RequestBody Credentials credentials, HttpServletRequest request, HttpServletResponse response) {
        validateCredentials(credentials);
        Account account = store.accountByName(credentials.username());
        if (account == null || !store.verifyPassword(account, credentials.password())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户名或密码有误");
        }
        authenticate(request, account);
        rememberLogin(response, account);
        return state(request.getSession());
    }

    /** 退出登录：使会话失效，并回到课程演示空间。 */
    @PostMapping("/auth/logout")
    public Map<String, Object> logout(HttpServletRequest request, HttpServletResponse response) {
        clearRememberLogin(request, response);
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
        authenticate(request, store.accountByName("demo"));
        return state(request.getSession());
    }

    private void rememberLogin(HttpServletResponse response, Account account) {
        if (account.demo()) return;
        String token = store.issueAuthToken(account.id());
        response.addHeader("Set-Cookie", RememberMeFilter.COOKIE + "=" + token
                + "; Path=/; Max-Age=2592000; HttpOnly; SameSite=Lax");
    }

    private void clearRememberLogin(HttpServletRequest request, HttpServletResponse response) {
        store.revokeAuthToken(RememberMeFilter.readToken(request));
        response.addHeader("Set-Cookie", RememberMeFilter.COOKIE
                + "=; Path=/; Max-Age=0; HttpOnly; SameSite=Lax");
    }

    @PutMapping("/profile")
    public Map<String, Object> profile(@RequestBody ProfileRequest body, HttpSession session) {
        Profile profile = body.profile();
        if (profile == null || profile.name == null || profile.name.isBlank() || profile.name.length() > 30) bad("昵称需要 1～30 个字符");
        if (profile.handle == null || !profile.handle.matches("[A-Za-z0-9_.-]{0,24}")) bad("请填写有效的 CF handle");
        if (profile.goal == null || profile.goal.length() > 300) bad("训练目标最多 300 个字符");
        if (profile.topics == null || profile.topics.isEmpty() || profile.topics.size() > 30
                || profile.topics.stream().anyMatch(topic -> topic == null || !topics.names().contains(topic))) {
            bad("请选择 1～30 个有效训练专题");
        }
        if (profile.level < 1 || profile.level > 3500) bad("训练起点需在 1～3500 之间");
        if (profile.dailyMinutes == null || profile.dailyMinutes.size() != 7 || profile.dailyMinutes.stream().anyMatch(minutes -> minutes == null || minutes < 0 || minutes > 480)) bad("每天可用时间需在 0～480 分钟之间");
        long id = userId(session);
        Snapshot snapshot = checked(id, body.revision());
        profile.achievements = Objects.toString(profile.achievements, "").strip();
        if (profile.achievements.length() > 800) bad("荣誉和参赛经历最多 800 个字符");
        profile.competitionDate = Objects.toString(profile.competitionDate, "").strip();
        if (!profile.competitionDate.isEmpty()) {
            try {
                if (!profile.competitionDate.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) bad("请输入有效的比赛日期");
                java.time.LocalDate.parse(profile.competitionDate);
            } catch (java.time.format.DateTimeParseException ex) {
                bad("请输入有效的比赛日期");
            }
        }
        snapshot.workspace().profile = profile;
        snapshot.workspace().proposal = null;
        store.alignSyncedTasks(id, snapshot.workspace());
        store.save(id, snapshot.revision(), snapshot.workspace());
        if (!cf.status(id).handle.equalsIgnoreCase(profile.handle)) cf.cancel(id);
        memory.observeGoal(id, profile);
        memory.event(id, "profile", "更新训练目标与时间预算");
        return state(session);
    }

    @PostMapping("/plan/generate")
    public Map<String, Object> generate(@RequestBody RevisionRequest body, HttpSession session) {
        long id = userId(session);
        Snapshot snapshot = checked(id, body.revision());
        Workspace workspace = snapshot.workspace();
        List<String> statements = memory.activeStatements(id, 3);
        Proposal proposal = new Proposal();
        proposal.plan = planner.generate(id, workspace, "", statements);
        proposal.reason = proposal.plan.explanation;
        List<Problem> problems = store.problems();
        ai.refine(store.account(id), proposal, workspace, planner.candidates(id, workspace), "",
                statements, modeler.build(workspace, problems));
        Plan plan = proposal.plan;
        plan.modelMessage = proposal.modelMessage;
        plan.createdAt = Instant.now().toString();
        archive(workspace);
        workspace.plan = plan;
        workspace.proposal = null;
        store.save(id, snapshot.revision(), workspace);
        memory.event(id, "plan", "生成本周计划 v" + plan.version + "，共 " + plan.tasks.size() + " 个任务");
        return state(session);
    }

    /** 从题库、专题或补题清单中一键加入一道题到本周训练计划。 */
    @PostMapping("/plan/tasks")
    public Map<String, Object> addTaskToPlan(@RequestBody AddTaskRequest body, HttpSession session) {
        if (body.problemId() == null || body.problemId().isBlank()) bad("请选择要加入的题目");
        Problem problem = store.problem(body.problemId().trim());
        if (problem == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "题库中未找到该题目");
        long id = userId(session);
        Snapshot snapshot = checked(id, body.revision());
        Workspace workspace = snapshot.workspace();
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        String monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString();
        if (workspace.plan == null) {
            Plan plan = new Plan();
            plan.weekStart = monday;
            plan.createdAt = Instant.now().toString();
            plan.dailyMinutes = new ArrayList<>(workspace.profile.dailyMinutes);
            plan.version = 1;
            plan.explanation = "手动选题创建的本周训练计划。";
            workspace.plan = plan;
        }
        boolean duplicate = workspace.plan.tasks.stream()
                .anyMatch(t -> t.problemId.equals(problem.id) && "todo".equals(t.status));
        if (duplicate) bad("这道题已经在当前待做计划中了");
        int day;
        if (body.day() != null && body.day() >= 0 && body.day() <= 6) {
            day = body.day();
        } else {
            int todayIdx = today.getDayOfWeek().getValue() - 1;
            int picked = todayIdx;
            int minLoad = Integer.MAX_VALUE;
            for (int d = todayIdx; d < 7; d++) {
                final int slot = d;
                int budget = workspace.plan.dailyMinutes.size() > d ? workspace.plan.dailyMinutes.get(d) : 60;
                int used = workspace.plan.tasks.stream().filter(t -> t.day == slot).mapToInt(t -> t.minutes).sum();
                if (budget > 0 && used < minLoad) {
                    minLoad = used;
                    picked = d;
                }
            }
            day = picked;
        }
        int minutes = body.minutes() != null && body.minutes() >= 10 && body.minutes() <= 240
                ? body.minutes()
                : Math.max(20, Math.min(90, problem.minutes > 0 ? problem.minutes : 40));
        Task task = new Task();
        task.id = UUID.randomUUID().toString();
        task.problemId = problem.id;
        task.day = day;
        task.minutes = minutes;
        task.status = "todo";
        task.reason = body.reason() != null && !body.reason().isBlank()
                ? body.reason().trim().substring(0, Math.min(200, body.reason().trim().length()))
                : "手动加入本周训练计划（" + problem.code + "）。";
        workspace.plan.tasks.add(task);
        workspace.plan.tasks.sort(Comparator.comparingInt(t -> t.day));
        workspace.proposal = null;
        store.alignSyncedTasks(id, workspace);
        store.save(id, snapshot.revision(), workspace);
        memory.event(id, "plan", "手动加入训练任务：" + problem.code + " " + problem.title);
        return state(session);
    }

    /** 从当前周计划中移除尚未记录复盘/陪练的待做任务。 */
    @DeleteMapping("/plan/tasks/{taskId}")
    public Map<String, Object> removeTaskFromPlan(@PathVariable String taskId, @RequestParam long revision, HttpSession session) {
        long id = userId(session);
        Snapshot snapshot = checked(id, revision);
        Workspace workspace = snapshot.workspace();
        if (workspace.plan == null) bad("当前没有周计划");
        Task target = workspace.plan.tasks.stream().filter(t -> t.id.equals(taskId)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "任务不存在或已移除"));
        if (!"todo".equals(target.status) || workspace.practices.containsKey(target.practiceKey())) {
            bad("已有训练或复盘记录的任务不可直接删除");
        }
        workspace.plan.tasks.remove(target);
        workspace.proposal = null;
        store.save(id, snapshot.revision(), workspace);
        memory.event(id, "plan", "从周计划移除待做任务：" + target.problemId);
        return state(session);
    }

    @PostMapping("/feedback")
    public Map<String, Object> feedback(@RequestBody FeedbackRequest body, HttpSession session) {
        if (!Set.of("independent", "editorial", "stuck").contains(Objects.toString(body.outcome(), ""))) bad("请选择完成情况");
        if (body.minutes() < 1 || body.minutes() > 600) bad("训练用时需在 1～600 分钟之间");
        if (body.note() == null || body.note().length() > 1500) bad("复盘最多 1500 个字符");
        long id = userId(session);
        Snapshot snapshot = checked(id, body.revision());
        Workspace workspace = snapshot.workspace();
        if (workspace.plan == null) bad("请先生成训练计划");
        Task task = workspace.plan.tasks.stream().filter(item -> item.id.equals(body.taskId())).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "训练任务已变化，请刷新"));
        if (workspace.practices.containsKey(task.practiceKey())) bad("请在单题陪练页完成这次复盘");
        Feedback feedback = new Feedback();
        feedback.id = UUID.randomUUID().toString();
        feedback.taskId = task.id;
        feedback.problemId = task.problemId;
        feedback.outcome = body.outcome();
        feedback.minutes = body.minutes();
        feedback.note = body.note().trim();
        feedback.editorialNotes = Objects.toString(body.editorialNotes(), "").strip();
        feedback.mistakeNote = body.mistakeNote() == null ? null : body.mistakeNote().strip();
        if (feedback.editorialNotes.length() > 1200 || (feedback.mistakeNote != null && feedback.mistakeNote.length() > 400)) {
            bad("题解要点最多 1200 字，本次失误最多 400 字");
        }
        feedback.createdAt = Instant.now().toString();
        workspace.feedback.removeIf(item -> task.id.equals(item.taskId) && task.problemId.equals(item.problemId));
        workspace.feedback.add(feedback);
        task.status = body.outcome();
        workspace.proposal = null;
        Problem problem = store.problems().stream().filter(item -> item.id.equals(feedback.problemId)).findFirst().orElse(null);
        boolean solvedOutcome = "independent".equals(body.outcome()) || "editorial".equals(body.outcome());
        boolean hasNotes = !feedback.note.isBlank() || !feedback.editorialNotes.isBlank()
                || (feedback.mistakeNote != null && !feedback.mistakeNote.isBlank());
        int fishEarned = PetService.rewardForSolve(workspace, problem, feedback.problemId,
                "independent".equals(body.outcome()) ? "独立通过" : "参考题解完成", solvedOutcome, hasNotes);

        feedback.causes = memory.observeFeedback(id, feedback, problem);
        store.save(id, snapshot.revision(), workspace);

        memory.event(id, "feedback", "记录复盘：" + (problem == null ? feedback.problemId : problem.code) + "（" + outcomeLabel(body.outcome()) + "）");
        Map<String, Object> result = state(session);
        result.put("utilityReceipt", utility.build(workspace, store.problems(), Planner.trainingLevel(workspace)).receipt);
        result.put("petReward", fishEarned);
        return result;
    }

    @PostMapping("/plan/proposal")
    public Map<String, Object> propose(@RequestBody AdjustRequest body, HttpSession session) {
        if (body.instruction() == null || body.instruction().length() > 1500) bad("调整要求最多 1500 个字符");
        long id = userId(session);
        Snapshot snapshot = checked(id, body.revision());
        Workspace workspace = snapshot.workspace();
        if (workspace.plan == null) bad("请先生成训练计划");
        List<String> statements = memory.activeStatements(id, 6);
        Proposal proposal = new Proposal();
        proposal.id = UUID.randomUUID().toString();
        proposal.baseVersion = workspace.plan.version;
        proposal.plan = planner.generate(id, workspace, body.instruction(), statements);
        proposal.reason = proposal.plan.explanation;
        proposal.basis = new ArrayList<>(proposal.plan.basis);
        ProfileModel model = modeler.build(workspace, store.problems());
        ai.refine(store.account(id), proposal, workspace, planner.candidates(id, workspace), body.instruction(), statements, model);
        if (proposal.basis == null || proposal.basis.isEmpty()) proposal.basis = new ArrayList<>(statements.stream().limit(2).toList());
        workspace.proposal = proposal;
        store.save(id, snapshot.revision(), workspace);
        memory.event(id, "proposal", "生成调整方案（" + ("model".equals(proposal.engine) ? "模型" : "规则") + "）");
        return state(session);
    }

    @PostMapping("/plan/accept")
    public Map<String, Object> accept(@RequestBody AcceptRequest body, HttpSession session) {
        long id = userId(session);
        Snapshot snapshot = checked(id, body.revision());
        Workspace workspace = snapshot.workspace();
        Proposal proposal = workspace.proposal;
        if (proposal == null || !proposal.id.equals(body.proposalId()) || proposal.baseVersion != workspace.plan.version) bad("方案已失效，请重新生成");
        proposal.plan.createdAt = Instant.now().toString();
        archive(workspace);
        workspace.plan = proposal.plan;
        workspace.profile.dailyMinutes = new ArrayList<>(proposal.plan.dailyMinutes);
        workspace.proposal = null;
        store.save(id, snapshot.revision(), workspace);
        memory.event(id, "accept", "接受调整方案，计划更新到 v" + proposal.plan.version);
        return state(session);
    }

    @PostMapping("/plan/undo")
    public Map<String, Object> undo(@RequestBody RevisionRequest body, HttpSession session) {
        long id = userId(session);
        Snapshot snapshot = checked(id, body.revision());
        Workspace workspace = snapshot.workspace();
        if (workspace.history.isEmpty()) bad("暂无可撤销的计划修改");
        Plan previous = workspace.history.remove(workspace.history.size() - 1);
        applyHistoricalPlan(id, snapshot, workspace, previous, "已撤销上次计划修改");
        memory.event(id, "undo", "撤销上次计划修改，保留新增复盘");
        return state(session);
    }

    /** 从历史版本列表中恢复指定版本；当前计划先入历史，因此恢复本身也可以再撤销。 */
    @PostMapping("/plan/restore")
    public Map<String, Object> restore(@RequestBody RestoreRequest body, HttpSession session) {
        long id = userId(session);
        Snapshot snapshot = checked(id, body.revision());
        Workspace workspace = snapshot.workspace();
        int index = -1;
        for (int i = workspace.history.size() - 1; i >= 0; i--) {
            if (workspace.history.get(i).version == body.version()) { index = i; break; }
        }
        if (index < 0) bad("该历史版本不存在或已被清理");
        Plan selected = workspace.history.remove(index);
        archive(workspace);
        applyHistoricalPlan(id, snapshot, workspace, selected, "已恢复到历史版本 v" + body.version());
        memory.event(id, "restore", "恢复历史计划 v" + body.version());
        return state(session);
    }

    private void applyHistoricalPlan(long id, Snapshot snapshot, Workspace workspace, Plan previous, String label) {
        Map<String, Task> recorded = new LinkedHashMap<>();
        if (workspace.plan != null && previous.weekStart.equals(workspace.plan.weekStart)) {
            workspace.plan.tasks.stream().filter(task -> !task.status.equals("todo")).forEach(task -> recorded.put(task.practiceKey(), task));
        }
        for (int i = 0; i < previous.tasks.size(); i++) {
            Task historical = previous.tasks.get(i);
            Task current = recorded.remove(historical.practiceKey());
            if (current != null) historical.status = current.status;
        }
        previous.tasks.addAll(recorded.values());
        previous.tasks.sort(Comparator.comparingInt(task -> task.day));
        previous.version = workspace.plan == null ? previous.version + 1 : workspace.plan.version + 1;
        previous.explanation = label + "，并保留之后产生的训练反馈。";
        previous.createdAt = Instant.now().toString();
        workspace.plan = previous;
        store.alignSyncedTasks(id, workspace);
        if (!previous.dailyMinutes.isEmpty()) workspace.profile.dailyMinutes = new ArrayList<>(previous.dailyMinutes);
        workspace.proposal = null;
        store.save(id, snapshot.revision(), workspace);
    }

    // ---------------------------------------------------------------- 方案库

    /** 方案库对所有账号开放：浏览共享方案，把自己的一套好方案留给后来的人。 */
    @GetMapping("/templates")
    public List<PlanTemplate> templates(HttpSession session) {
        long id = userId(session);
        List<PlanTemplate> items = templates.list();
        items.forEach(item -> {
            item.mine = item.authorId == id;
            if (item.plan != null && item.plan.tasks != null) {
                for (Task task : item.plan.tasks) {
                    Problem p = store.problem(task.problemId);
                    if (p != null) {
                        item.problemTitles.put(task.problemId, p.code + " · " + p.title);
                    }
                }
            }
        });
        return items;
    }

    /** 把当前周计划保存为一份静态方案；执行状态和原作者的记忆依据留在原账号里。 */
    @PostMapping("/templates")
    public PlanTemplate saveTemplate(@RequestBody TemplateSaveRequest body, HttpSession session) {
        long id = userId(session);
        Account account = store.account(id);
        if (account.demo()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请登录个人账号后保存方案");
        String title = body.title() == null ? "" : body.title().trim();
        if (title.isEmpty() || title.length() > 60) bad("方案名称需要 1～60 个字符");
        String description = Objects.toString(body.description(), "").strip();
        if (description.length() > 500) bad("使用说明最多 500 个字符");
        Workspace workspace = store.snapshot(id).workspace();
        Plan current = workspace.plan;
        if (current == null || current.tasks == null || current.tasks.isEmpty()) bad("请先生成一套训练方案，再保存下来");

        PlanTemplate item = new PlanTemplate();
        item.id = UUID.randomUUID().toString();
        item.title = title;
        item.description = description;
        item.authorId = id;
        item.author = workspace.profile.name == null || workspace.profile.name.isBlank() ? account.username() : workspace.profile.name;
        item.createdAt = Instant.now().toString();
        item.topics = new ArrayList<>(workspace.profile.topics == null ? List.of() : workspace.profile.topics);
        item.level = workspace.profile.level;
        item.plan = store.copy(current, Plan.class);
        for (Task task : item.plan.tasks) {
            task.status = "todo";
            task.resumedPracticeId = null;
        }
        item.plan.basis = new ArrayList<>();
        item.plan.timeEcho = "";
        item.plan.modelMessage = "";
        item.taskCount = item.plan.tasks.size();
        item.mine = true;
        templates.insert(item);
        memory.event(id, "template", "保存方案：" + title);
        return item;
    }

    /** 只有作者本人能撤回自己共享的方案。 */
    @DeleteMapping("/templates/{id}")
    public Map<String, Object> deleteTemplate(@PathVariable String id, HttpSession session) {
        long userId = userId(session);
        Account account = store.account(userId);
        if (account.demo()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "演示空间不能删除共享方案");
        PlanTemplate item = templates.find(id);
        if (item == null || item.authorId != userId) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "方案不存在，或不是你保存的");
        templates.delete(id, userId);
        memory.event(userId, "template", "删除方案：" + item.title);
        return Map.of("deleted", id);
    }

    /** 采用共享方案：按本周重新排期、任务换新 ID 并重置为待训练，原计划进入历史可撤销。 */
    @PostMapping("/templates/{id}/use")
    public Map<String, Object> useTemplate(@PathVariable String id, @RequestBody TemplateUseRequest body, HttpSession session) {
        long userId = userId(session);
        Account account = store.account(userId);
        if (account.demo()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请登录个人账号后采用方案");
        Snapshot snapshot = checked(userId, body.revision());
        Workspace workspace = snapshot.workspace();
        PlanTemplate item = templates.find(id);
        if (item == null || item.plan == null || item.plan.tasks == null || item.plan.tasks.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "方案不存在或没有可用任务");
        }
        Plan reused = store.copy(item.plan, Plan.class);
        LocalDate monday = LocalDate.now(ZoneId.of("Asia/Shanghai")).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        reused.weekStart = monday.toString();
        reused.createdAt = Instant.now().toString();
        reused.version = (workspace.plan == null ? 0 : workspace.plan.version) + 1;
        String note = item.description == null || item.description.isBlank() ? "" : item.description + "。";
        reused.explanation = "采用「" + item.title + "」的训练安排。" + note
                + " " + Objects.toString(item.plan.explanation, "");
        reused.basis = new ArrayList<>();
        reused.timeEcho = "";
        reused.modelMessage = "";
        for (Task task : reused.tasks) {
            task.id = UUID.randomUUID().toString();
            task.status = "todo";
            task.resumedPracticeId = null;
        }
        archive(workspace);
        workspace.plan = reused;
        if (!reused.dailyMinutes.isEmpty()) workspace.profile.dailyMinutes = new ArrayList<>(reused.dailyMinutes);
        workspace.proposal = null;
        store.alignSyncedTasks(userId, workspace);
        store.save(userId, snapshot.revision(), workspace);
        templates.incrementUse(id);
        memory.event(userId, "template", "采用共享方案：" + item.title);
        return state(session);
    }

    @PostMapping("/sync")
    public CodeforcesClient.Job sync(@RequestBody(required=false) SyncRequest request, HttpSession session) {
        long id = userId(session);
        String handle = store.snapshot(id).workspace().profile.handle;
        if (handle.isBlank()) bad("请先在个人设置中填写 CF handle");
        String mode = request == null || request.mode() == null ? "incremental" : request.mode();
        if (!Set.of("full", "incremental").contains(mode)) bad("请选择完整同步或快速同步");
        memory.event(id, "sync", "开始同步 CF 公开提交记录（" + ("full".equals(mode) ? "完整" : "快速") + "）");
        return cf.start(id, handle, mode);
    }

    @PostMapping("/sync/cancel")
    public CodeforcesClient.Job cancelSync(HttpSession session) { return cf.cancel(userId(session)); }

    @GetMapping("/sync")
    public CodeforcesClient.Job syncStatus(HttpSession session) { return cf.status(userId(session)); }

    // ---------------------------------------------------------------- 能力画像

    @GetMapping("/profile/model")
    public ProfileModel profileModel(HttpSession session) {
        long id = userId(session);
        Workspace workspace = store.snapshot(id).workspace();
        List<Problem> problems = store.problems();
        ProfileModel model = modeler.build(workspace, problems);
        String handle = workspace.profile.handle;
        Set<String> attempted = Set.of();
        Set<String> accepted = Set.of();
        if (!handle.isBlank() && handle.equalsIgnoreCase(workspace.sync.handle) && workspace.sync.syncedAt != null) {
            attempted = store.attempted(id, handle);
            accepted = store.solved(id, handle);
            model.codeforcesCoverage = modeler.platformCoverage(problems, attempted, accepted);
            model.codeforcesCoverageTruncated = workspace.sync.truncated;
            model.cfRatingBuckets = modeler.cfRatingBuckets(problems, attempted, accepted);
        }
        model.activityHeatmap = store.activityHeatmap(id, handle, workspace, 364);
        model.areaDifficultyMatrix = modeler.areaDifficultyMatrix(workspace, problems, attempted, accepted);
        model.currentStreak = modeler.currentStreak(model.activityHeatmap);
        model.activeDays90 = (int) model.activityHeatmap.stream()
                .filter(d -> d.cfSubmissions() + d.reviews() > 0).count();
        model.skillGroups = AbilityDetails.details(problems, workspace.feedback, accepted);
        model.recurringMistakes = AbilityDetails.mistakes(workspace.feedback);
        model.abilityAreas = modeler.abilityAreas(workspace, problems, attempted, accepted);
        model.utility = utility.build(workspace, problems, Planner.trainingLevel(workspace));
        return model;
    }

    // ---------------------------------------------------------------- 训练效用

    @GetMapping("/profile/utility")
    public UtilitySummary profileUtility(HttpSession session) {
        long id = userId(session);
        Workspace workspace = store.snapshot(id).workspace();
        return utility.build(workspace, store.problems(), Planner.trainingLevel(workspace));
    }

    // ---------------------------------------------------------------- 教练记忆

    @GetMapping("/memory")
    public Map<String, Object> memory(HttpSession session) {
        long id = userId(session);
        return Map.of("observations", memoryStore.list(id, false), "events", memoryStore.events(id, 12));
    }

    @PostMapping("/memory")
    public Map<String, Object> addMemory(@RequestBody MemoryRequest body, HttpSession session) {
        long id = userId(session);
        if (body.statement() == null || body.statement().isBlank() || body.statement().length() > 200) bad("观察内容需要 1～200 个字符");
        String kind = body.kind() != null && MEMORY_KINDS.contains(body.kind()) ? body.kind() : "goal";
        Observation item = memoryStore.upsert(id, kind, body.statement().trim(), body.detail(), "manual", null, 1.0);
        memory.event(id, "memory", "手动补充观察：" + item.statement);
        return Map.of("observations", memoryStore.list(id, false), "events", memoryStore.events(id, 12));
    }

    @PatchMapping("/memory/{id}")
    public Map<String, Object> correctMemory(@PathVariable String id, @RequestBody MemoryCorrection body, HttpSession session) {
        long userId = userId(session);
        if (body.statement() != null && body.statement().length() > 200) bad("观察内容最多 200 个字符");
        Observation item = memoryStore.correct(userId, id, body.statement(), body.active());
        memory.event(userId, "memory", (Boolean.FALSE.equals(body.active()) ? "停用观察：" : "更正观察：") + item.statement);
        return Map.of("observations", memoryStore.list(userId, false), "events", memoryStore.events(userId, 12));
    }

    @DeleteMapping("/memory/{id}")
    public Map<String, Object> deleteMemory(@PathVariable String id, HttpSession session) {
        long userId = userId(session);
        memoryStore.remove(userId, id);
        return Map.of("deleted", id);
    }

    // ---------------------------------------------------------------- 能力测评

    @GetMapping("/assessment")
    public AssessmentService.State assessment(HttpSession session) {
        return assessments.state(sessionAccount(session).id());
    }

    @PostMapping("/assessment")
    public AssessmentService.State startAssessment(HttpSession session) {
        return assessments.start(codeWorkspaceAccount(session).id());
    }

    @PostMapping("/assessment/{id}/end")
    public AssessmentService.State endAssessment(@PathVariable String id, HttpSession session) {
        return assessments.end(codeWorkspaceAccount(session).id(), id);
    }

    @PutMapping("/assessment/{id}/reflection")
    public AssessmentService.State reflectAssessment(@PathVariable String id,
            @RequestBody AssessmentService.Reflection body, HttpSession session) {
        return assessments.reflect(codeWorkspaceAccount(session).id(), id, body);
    }

    @PostMapping("/assessment/{id}/cancel")
    public AssessmentService.State cancelAssessment(@PathVariable String id, HttpSession session) {
        return assessments.cancel(codeWorkspaceAccount(session).id(), id);
    }

    @PostMapping("/assessment/{id}/settle")
    public AssessmentService.State settleAssessment(@PathVariable String id, HttpSession session) {
        return assessments.settle(codeWorkspaceAccount(session).id(), id);
    }

    // ---------------------------------------------------------------- 代码工作区

    @PostMapping("/code/local")
    public LocalCodeFiles.FolderInfo openLocalCode(@RequestBody LocalCodeFiles.OpenFolder body, HttpServletRequest request) {
        return localFiles.open(localAiAccount(request).id(), body.path());
    }

    @GetMapping("/code/local")
    public Map<String, Object> currentLocalCode(HttpServletRequest request) {
        Account account = sessionAccount(request.getSession());
        if (account.demo()) return Collections.singletonMap("folder", null);
        return Collections.singletonMap("folder", localFiles.current(account.id()));
    }

    @GetMapping("/code/local/search")
    public List<LocalCodeFiles.Hit> searchLocalCode(@RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "false") boolean content, @RequestParam(defaultValue = "0") int offset,
            HttpServletRequest request) {
        return localFiles.search(localAiAccount(request).id(), q, content, offset);
    }

    @GetMapping("/code/local/file")
    public LocalCodeFiles.Source viewLocalCode(@RequestParam String file, @RequestParam(defaultValue = "1") int line,
            HttpServletRequest request) {
        return localFiles.view(localAiAccount(request).id(), file, line);
    }

    @PostMapping("/code/local/scan")
    public LocalCodeFiles.JobState scanLocalCode(@RequestParam(defaultValue = "false") boolean useModel,
            HttpServletRequest request) {
        return localFiles.start(localAiAccount(request), useModel);
    }

    @GetMapping("/code/local/scan")
    public LocalCodeFiles.JobState localCodeScanStatus(HttpServletRequest request) {
        return localFiles.status(localAiAccount(request).id());
    }

    @GetMapping("/code/workspace")
    public Map<String, Object> codeWorkspace(HttpSession session) {
        return Collections.singletonMap("report", codeWorkspaces.current(sessionAccount(session).id()));
    }

    @PostMapping("/code/workspace")
    public CodeWorkspaceService.Report analyzeWorkspace(@RequestBody CodeWorkspaceService.Analyze body, HttpSession session) {
        return codeWorkspaces.analyze(codeWorkspaceAccount(session), body);
    }

    @PostMapping("/code/workspace/scans")
    public CodeWorkspaceService.ScanProgress startCodeScan(@RequestBody CodeWorkspaceService.StartScan body, HttpSession session) {
        return codeWorkspaces.startFolderScan(codeWorkspaceAccount(session).id(), body);
    }

    @PostMapping("/code/workspace/scans/{id}/batches")
    public CodeWorkspaceService.ScanProgress scanCodeBatch(@PathVariable String id, @RequestBody CodeWorkspaceService.ScanBatch body, HttpSession session) {
        return codeWorkspaces.scanBatch(codeWorkspaceAccount(session).id(), id, body);
    }

    @PostMapping("/code/workspace/scans/{id}/finish")
    public CodeWorkspaceService.Report finishCodeScan(@PathVariable String id, HttpSession session) {
        return codeWorkspaces.finishFolderScan(codeWorkspaceAccount(session), id);
    }

    @DeleteMapping("/code/workspace/scans/{id}")
    public void cancelCodeScan(@PathVariable String id, HttpSession session) {
        codeWorkspaces.cancelFolderScan(codeWorkspaceAccount(session).id(), id);
    }

    @PostMapping("/code/workspace/chat")
    public CodeWorkspaceService.Report chatAboutWorkspace(@RequestBody CodeWorkspaceService.Ask body, HttpServletRequest request) {
        Account account = codeWorkspaceAccount(request.getSession());
        LocalCodeFiles.Source source = body.useModel() && body.sourceFile() != null
                ? localFiles.view(localAiAccount(request).id(), body.sourceFile(), Objects.requireNonNullElse(body.sourceLine(), 1))
                : null;
        if (source != null) source = new LocalCodeFiles.Source(source.file(), source.firstLine(),
                source.lines().stream().limit(40).map(line -> line.substring(0, Math.min(300, line.length()))).toList(), true);
        return codeWorkspaces.ask(account, body, source);
    }

    @DeleteMapping("/code/workspace/{id}")
    public Map<String, Object> clearCodeWorkspace(@PathVariable String id, @RequestParam long revision, HttpSession session) {
        codeWorkspaces.clear(codeWorkspaceAccount(session).id(), id, revision);
        return Collections.singletonMap("report", null);
    }

    private Account codeWorkspaceAccount(HttpSession session) {
        Account account = store.account(userId(session));
        if (account.demo()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请登录个人账号后使用代码工作区");
        return account;
    }

    /** 只读账户：不拦截演示空间，用于读取演示数据（如短测历史、代码报告）。写操作仍走 codeWorkspaceAccount 拦截。 */
    private Account sessionAccount(HttpSession session) {
        return store.account(userId(session));
    }

    @PostMapping("/code/review")
    public CodeReview review(@RequestBody CodeReviewRequest body, HttpSession session) {
        return reviewer.review(userId(session), body);
    }

    @GetMapping("/code/review")
    public List<CodeReview> reviews(@RequestParam(defaultValue = "6") int limit, HttpSession session) {
        return reviewer.history(userId(session), Math.max(1, Math.min(20, limit)));
    }

    /** 桌宠 / 主页毛怪速问思路提示（自动识别提问里的 CF/洛谷题号，优先走模型、离线走规则兜底）。 */
    @PostMapping("/pet/hint")
    public Map<String, Object> petHint(@RequestBody Map<String, String> body, HttpSession session) {
        long id = userId(session);
        Account account = store.account(id);
        Workspace workspace = store.snapshot(id).workspace();
        String question = Objects.toString(body.get("question"), "").strip();
        if (question.isBlank() || question.length() > 400) bad("请输入 1～400 字的问题或题号");
        Problem problem = null;
        String upper = question.toUpperCase(Locale.ROOT);
        for (Problem candidate : store.problems()) {
            if (candidate.code != null && candidate.code.length() >= 3
                    && upper.contains(candidate.code.toUpperCase(Locale.ROOT))) {
                problem = candidate;
                break;
            }
        }
        String explicitId = Objects.toString(body.get("problemId"), "").strip();
        if (problem == null && !explicitId.isEmpty()) {
            problem = store.problem(explicitId);
        }
        return ai.petHint(account, workspace, question, problem);
    }

    /** 读取桌宠当前成长状态、小鱼干库存与已解锁外观。 */
    @GetMapping("/pet/state")
    public Map<String, Object> petState(HttpSession session) {
        long id = userId(session);
        return PetService.view(store.snapshot(id).workspace());
    }

    /** 投喂小鱼干：消耗库存并增加伴侣经验与元气，支持升级与形态进化。 */
    @PostMapping("/pet/feed")
    public Map<String, Object> petFeed(@RequestBody(required = false) Map<String, Object> body, HttpSession session) {
        long id = userId(session);
        int count = 1;
        if (body != null && body.get("count") instanceof Number num) {
            count = num.intValue();
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            Snapshot snapshot = store.snapshot(id);
            Workspace workspace = snapshot.workspace();
            Map<String, Object> res = PetService.feed(workspace, count);
            if (!Boolean.TRUE.equals(res.get("ok"))) {
                return res;
            }
            try {
                store.save(id, snapshot.revision(), workspace);
                return res;
            } catch (ResponseStatusException ex) {
                if (attempt >= 2 || !HttpStatus.CONFLICT.equals(ex.getStatusCode())) throw ex;
            }
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "投喂过于频繁，请稍后重试");
    }

    /** 保存毛怪桌宠偏好设置（已解锁的气球配色）。 */
    @PostMapping("/pet/customize")
    public Map<String, Object> petCustomize(@RequestBody Map<String, String> body, HttpSession session) {
        long id = userId(session);
        String theme = body == null ? null : body.get("theme");
        String balloonColor = body == null ? null : body.get("balloonColor");
        for (int attempt = 0; attempt < 3; attempt++) {
            Snapshot snapshot = store.snapshot(id);
            Workspace workspace = snapshot.workspace();
            Map<String, Object> res = PetService.customize(workspace, theme, balloonColor);
            try {
                store.save(id, snapshot.revision(), workspace);
                return res;
            } catch (ResponseStatusException ex) {
                if (attempt >= 2 || !HttpStatus.CONFLICT.equals(ex.getStatusCode())) throw ex;
            }
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "保存偏好失败，请稍后重试");
    }

    private void archive(Workspace workspace) {
        if (workspace.plan != null) workspace.history.add(store.copy(workspace.plan, Plan.class));
        if (workspace.history.size() > 15) workspace.history.remove(0);
    }

    private Snapshot checked(long userId, long revision) {
        Snapshot snapshot = store.snapshot(userId);
        if (revision != snapshot.revision()) throw new ResponseStatusException(HttpStatus.CONFLICT, "数据已有更新，请刷新后重试");
        return snapshot;
    }

    private long userId(HttpSession session) {
        Object value = session.getAttribute("userId");
        if (!(value instanceof Long)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请登录或进入演示空间");
        return (Long) value;
    }

    private void authenticate(HttpServletRequest request, Account account) {
        HttpSession session = request.getSession();
        request.changeSessionId();
        session.setAttribute("userId", account.id());
        Workspace workspace = store.snapshot(account.id()).workspace();
        memory.observeGoal(account.id(), workspace.profile);
        // 演示空间首次进入时，用示例复盘补上观察，方便课堂直接看到记忆与引用效果。
        if (account.demo() && memory.active(account.id()).stream().noneMatch(item -> "error_pattern".equals(item.kind))) {
            for (Feedback item : workspace.feedback) {
                Problem problem = store.problems().stream().filter(problem2 -> problem2.id.equals(item.problemId)).findFirst().orElse(null);
                memory.observeFeedback(account.id(), item, problem);
                memory.event(account.id(), "feedback", "记录复盘：" + (problem == null ? item.problemId : problem.code) + "（" + outcomeLabel(item.outcome) + "）");
            }
        }
    }

    /** 与前端复盘列表保持同一套说法，事件时间线里不出现原始枚举值。 */
    private static String outcomeLabel(String outcome) {
        if ("independent".equals(outcome)) return "独立完成";
        if ("editorial".equals(outcome)) return "参考题解";
        return "仍在探索";
    }

    private void validateCredentials(Credentials credentials) {
        if (credentials.username() == null || !credentials.username().matches("[A-Za-z0-9_]{3,24}")) bad("用户名需为 3～24 位字母、数字或下划线");
        if (credentials.password() == null || credentials.password().length() < 8 || credentials.password().getBytes(StandardCharsets.UTF_8).length > 72) bad("密码至少 8 个字符，最多 72 字节");
    }

    private void bad(String message) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
}
