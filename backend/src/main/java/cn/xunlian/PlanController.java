package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

import static cn.xunlian.Models.*;
import static cn.xunlian.SessionSupport.bad;

@RestController
@RequestMapping("/api")
public class PlanController {
    private final SessionSupport sessions;
    private final StateService stateService;
    private final CoachStore store;
    private final TopicService topics;
    private final Planner planner;
    private final AiCoach ai;
    private final CodeforcesClient cf;
    private final CoachMemory memory;
    private final ProfileModeler modeler;
    private final UtilityModeler utility;
    private final HintService hints;
    private final ReviewScheduleService reviews;

    private record RecordedFeedback(Workspace workspace, Feedback feedback) {}

    public PlanController(SessionSupport sessions,
            StateService stateService,
            CoachStore store,
            TopicService topics,
            Planner planner,
            AiCoach ai,
            CodeforcesClient cf,
            CoachMemory memory,
            ProfileModeler modeler,
            UtilityModeler utility,
            HintService hints,
            ReviewScheduleService reviews) {
        this.sessions = sessions;
        this.stateService = stateService;
        this.store = store;
        this.topics = topics;
        this.planner = planner;
        this.ai = ai;
        this.cf = cf;
        this.memory = memory;
        this.modeler = modeler;
        this.utility = utility;
        this.hints = hints;
        this.reviews = reviews;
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
        long id = sessions.userId(session);
        Snapshot snapshot = sessions.checked(id, body.revision());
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
        return stateService.state(session);
    }

    @PostMapping("/plan/generate")
    public Map<String, Object> generate(@RequestBody RevisionRequest body, HttpSession session) {
        long id = sessions.userId(session);
        Snapshot snapshot = sessions.checked(id, body.revision());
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
        archive(workspace);
        workspace.plan = plan;
        workspace.proposal = null;
        store.save(id, snapshot.revision(), workspace);
        memory.event(id, "plan", "生成本周计划 v" + plan.version + "，共 " + plan.tasks.size() + " 个任务");
        return stateService.state(session);
    }

    @PostMapping("/feedback")
    public Map<String, Object> feedback(@RequestBody FeedbackRequest body, HttpSession session) {
        if (!Set.of("independent", "editorial", "stuck").contains(Objects.toString(body.outcome(), ""))) bad("请选择完成情况");
        if (body.minutes() < 1 || body.minutes() > 600) bad("训练用时需在 1～600 分钟之间");
        if (body.note() == null || body.note().length() > 1500) bad("复盘最多 1500 个字符");
        long id = sessions.userId(session);
        RecordedFeedback recorded = store.updateLatest(id, snapshot -> recordFeedback(id, snapshot, body));
        Workspace workspace = recorded.workspace();
        Map<String, Object> result = stateService.state(session);
        String receipt = utility.build(workspace, store.problems(), Planner.trainingLevel(workspace)).receipt;
        if ("independent".equals(body.outcome()) && "editorial".equals(recorded.feedback().outcome)) {
            receipt += "（使用了第 " + recorded.feedback().hintLevelUsed + " 级提示，按参考题解计入画像）";
        }
        result.put("utilityReceipt", receipt);
        return result;
    }

    private RecordedFeedback recordFeedback(long id, Snapshot snapshot, FeedbackRequest body) {
        Workspace workspace = snapshot.workspace();
        Task task = workspace.plan == null ? null : workspace.plan.tasks.stream()
                .filter(item -> item.id.equals(body.taskId())).findFirst().orElse(null);
        if (task == null) {
            if (body.revision() != snapshot.revision()) throw SessionSupport.revisionConflict();
            if (workspace.plan == null) bad("请先生成训练计划");
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "训练任务已变化，请刷新");
        }
        Feedback feedback = new Feedback();
        feedback.id = UUID.randomUUID().toString();
        feedback.taskId = task.id;
        feedback.problemId = task.problemId;
        feedback.hintLevelUsed = hints.maxLevel(id, task.problemId);
        feedback.outcome = feedback.hintLevelUsed >= 3 && "independent".equals(body.outcome()) ? "editorial" : body.outcome();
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
        task.status = feedback.outcome;
        workspace.proposal = null;
        Problem problem = store.problem(feedback.problemId);
        feedback.causes = memory.observeFeedback(id, feedback, problem);
        reviews.enrollFromFeedback(id, feedback);
        memory.event(id, "feedback", "记录复盘：" + (problem == null ? feedback.problemId : problem.code)
                + "（" + CoachMemory.outcomeLabel(feedback.outcome) + "）");
        return new RecordedFeedback(workspace, feedback);
    }

    @PostMapping("/plan/proposal")
    public Map<String, Object> propose(@RequestBody AdjustRequest body, HttpSession session) {
        if (body.instruction() == null || body.instruction().length() > 1500) bad("调整要求最多 1500 个字符");
        long id = sessions.userId(session);
        Snapshot snapshot = sessions.checked(id, body.revision());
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
        return stateService.state(session);
    }

    @PostMapping("/plan/accept")
    public Map<String, Object> accept(@RequestBody AcceptRequest body, HttpSession session) {
        long id = sessions.userId(session);
        Snapshot snapshot = sessions.checked(id, body.revision());
        Workspace workspace = snapshot.workspace();
        Proposal proposal = workspace.proposal;
        if (proposal == null || !proposal.id.equals(body.proposalId()) || proposal.baseVersion != workspace.plan.version) bad("方案已失效，请重新生成");
        archive(workspace);
        workspace.plan = proposal.plan;
        workspace.profile.dailyMinutes = new ArrayList<>(proposal.plan.dailyMinutes);
        workspace.proposal = null;
        store.save(id, snapshot.revision(), workspace);
        memory.event(id, "accept", "接受调整方案，计划更新到 v" + proposal.plan.version);
        return stateService.state(session);
    }

    @PostMapping("/plan/undo")
    public Map<String, Object> undo(@RequestBody RevisionRequest body, HttpSession session) {
        long id = sessions.userId(session);
        Snapshot snapshot = sessions.checked(id, body.revision());
        Workspace workspace = snapshot.workspace();
        if (workspace.history.isEmpty()) bad("暂无可撤销的计划修改");
        Plan previous = workspace.history.remove(workspace.history.size() - 1);
        Map<String, Task> recorded = new LinkedHashMap<>();
        if (workspace.plan != null && previous.weekStart.equals(workspace.plan.weekStart)) {
            workspace.plan.tasks.stream().filter(task -> !task.status.equals("todo")).forEach(task -> recorded.put(task.id, task));
        }
        for (int i = 0; i < previous.tasks.size(); i++) {
            Task current = recorded.remove(previous.tasks.get(i).id);
            if (current != null) previous.tasks.set(i, current);
        }
        previous.tasks.addAll(recorded.values());
        previous.tasks.sort(Comparator.comparingInt(task -> task.day));
        previous.version = workspace.plan.version + 1;
        previous.explanation = "已撤销上次计划修改，并保留之后产生的训练反馈。";
        workspace.plan = previous;
        store.alignSyncedTasks(id, workspace);
        if (!previous.dailyMinutes.isEmpty()) workspace.profile.dailyMinutes = new ArrayList<>(previous.dailyMinutes);
        workspace.proposal = null;
        store.save(id, snapshot.revision(), workspace);
        memory.event(id, "undo", "撤销上次计划修改，保留新增复盘");
        return stateService.state(session);
    }

    private void archive(Workspace workspace) {
        if (workspace.plan != null) workspace.history.add(store.copy(workspace.plan, Plan.class));
        if (workspace.history.size() > 15) workspace.history.remove(0);
    }

}
