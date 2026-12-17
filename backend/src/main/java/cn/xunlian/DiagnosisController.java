package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

import cn.xunlian.PracticeSignals.Event;
import cn.xunlian.PracticeDiagnosis.Proposal;
import cn.xunlian.PracticeDiagnosis.Evidence;
import static cn.xunlian.Models.*;
import static cn.xunlian.PracticeDiagnosis.*;
import static cn.xunlian.PracticeSignals.*;

/** The UI can submit a decision but cannot supply the text, category or topic to remember. */
@RestController
@RequestMapping("/api/diagnosis")
class DiagnosisController {
    private final CoachStore store;
    private final PracticeSignals signals;
    private final MemoryStore memory;
    private final CoachMemory coach;
    private final CounterexampleStore experiments;
    private final AiCoach ai;

    DiagnosisController(CoachStore store, PracticeSignals signals, MemoryStore memory, CoachMemory coach,
                        CounterexampleStore experiments, AiCoach ai) {
        this.store=store;
        this.signals=signals;
        this.memory=memory;
        this.coach=coach;
        this.experiments=experiments;
        this.ai=ai;
    }

    record Decision(String action,String token) {}
    record Card(String status,String token,Proposal proposal,List<Evidence> evidence,
                String message,boolean mayConsult,boolean inProgress,int records) {}
    record Target(long user, String key, Problem problem, PracticeController.Practice practice, Workspace workspace,
                  List<Submission> rows) {}
    record State(Target target,Snap snapshot,Analysis analysis,String signature) {}

    private Target resolve(HttpSession session,String id,String task,String owner) {
        if (!(session.getAttribute("userId") instanceof Long user)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"请先登录");
        var account=store.account(user);
        if (!owner.isEmpty() && !owner.equals(account.username())) throw stale();
        if (account.demo()) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"请使用个人空间保存训练线索");
        return target(user,store.snapshot(user).workspace(),id,task);
    }

    private static String historyKey(String id,String handle) {
        return "history-"+hash(id+"|"+handle.toLowerCase(Locale.ROOT));
    }

    private static Task planned(Workspace w,String id,String task) {
        if (w.plan==null || w.plan.tasks==null) return null;
        return w.plan.tasks.stream().filter(t -> id.equals(t.problemId) && (task.isBlank() || task.equals(t.id)))
                .findFirst().orElse(null);
    }

    private Target target(long user,Workspace w,String id,String task) {
        Problem problem=store.problem(id);
        if (problem==null) throw missing();
        String handle=Objects.toString(w.profile.handle,"");
        boolean synced=!handle.isBlank() && handle.equalsIgnoreCase(w.sync.handle) && w.sync.syncedAt!=null;
        if (!task.isBlank()) {
            var p=w.practices.get(task);
            if (p==null || !id.equals(p.problemId) || !task.equals(p.taskId)) throw missing();
            List<Submission> rows=p.finishedAt==null || p.submissions==null ? List.of() : p.submissions.stream()
                    .filter(r -> id.equals(r.problemId()) && !PracticeController.overlapsAnotherPractice(w,p,r)).toList();
            if (p.finishedAt==null && synced && handle.equalsIgnoreCase(p.handle)) {
                rows=store.problemSubmissions(user,handle,id).stream()
                        .filter(r -> r.createdAt()>p.startedAt/1000 && r.createdAt()<=Instant.now().getEpochSecond())
                        .filter(r -> !PracticeController.overlapsAnotherPractice(w,p,r)).toList();
            }
            return new Target(user,task,problem,p,w,rows);
        }
        // A profile-only run can exist before a practice session (e.g. a CF submission).
        List<Submission> rows=synced ? store.problemSubmissions(user,handle,id) : List.of();
        if (rows.stream().noneMatch(PracticeProfile::judged) && !w.problemNotes.containsKey(id)
                && w.feedback.stream().noneMatch(f -> id.equals(f.problemId)) && planned(w,id,"")==null
                && signals.read(user,historyKey(id,handle)).revision()<0) throw missing();
        return new Target(user,historyKey(id,handle),problem,null,w,rows);
    }

    private ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND,"本账号还没有这道题的练习记录");
    }

    private State analyze(Target t) {
        return analyze(t,signals.read(t.user(),t.key()));
    }

    private State analyze(Target t,Snap snap) {
        var lab="CF-706-B".equals(t.problem().id) && t.practice()!=null ?
                experiments.read(t.user()).study().entries.get(t.key()) : null;
        var a=PracticeDiagnosis.analyze(t.problem(),t.practice(),t.rows(),snap.log().facts,lab);
        // Stable across reloads, but changes if the actual evidence changes. Bind to this learner and attempt.
        String signature=hash(t.user()+"|"+t.key()+"|"+store.encode(a)+"|"+store.encode(snap.log().facts));
        return new State(t,snap,a,signature);
    }

    private Proposal selected(State state) {
        var log=state.snapshot().log();
        if (state.analysis().options().isEmpty()) return null;
        if (state.signature().equals(log.reviewed)) {
            for (Proposal option:state.analysis().options()) {
                if (option.rule().equals(log.modelRule)) return new Proposal(option.rule(),option.topic(),option.category(),
                        option.summary(),option.check(),option.strength(),option.evidence(),"model",log.modelReason);
            }
        }
        return state.analysis().options().get(0);
    }

    // Retrying an identical test gets a new event id. Do not re-open a dismissed
    // suggestion until something the learner can actually see has changed.
    private String dismissalKey(State state) {
        return hash(state.target().key()+"|"+store.encode(state.analysis()));
    }

    private Card card(State state) {
        Target t=state.target();
        Log log=state.snapshot().log();
        int n=log.facts.size();
        var plan=planned(t.workspace(),t.problem().id,"");
        boolean hasTask=plan!=null && "todo".equals(plan.status);
        boolean open=(t.practice()==null ? hasTask : t.practice().finishedAt==null)
                && t.rows().stream().noneMatch(r->"OK".equals(r.verdict()));
        boolean retest=t.practice()==null ? hasTask && plan.reviewClaimId!=null
                : t.practice().finishedAt==null && t.practice().reviewClaimId!=null;
        if (retest && (t.practice()==null || open))
            return new Card("locked",state.signature(),null,List.of(),"本次为独立复测，完成后再展示错因。",false,true,n);
        if (log.accepted!=null) {
            var a=log.accepted;
            var claim=memory.list(t.user(),false).stream().filter(o -> o.evidence.stream()
                    .anyMatch(e -> e.feedbackId().equals(a.sourceId()))).findFirst().orElse(null);
            if (claim==null) return new Card("removed",a.signature(),null,List.of(),"这条记忆已移除，不会自动恢复。",false,open,n);
            if (!claim.active || "stable".equals(claim.status)) return new Card("muted",a.signature(),null,List.of(),
                    claim.active ? "这项错因已通过换题验证。" : "这条记忆已停用。",false,open,n);
            return new Card("confirmed",a.signature(),a.proposal(),a.proposal().evidence(),"已加入长期记忆",false,open,n);
        }
        var p=selected(state);
        if (p==null) return new Card("insufficient",state.signature(),null,state.analysis().evidence(),state.analysis().missing(),false,open,n);
        String token=hash(state.signature()+"|"+p.rule()+"|"+p.engine());
        if (dismissalKey(state).equals(log.dismissed))
            return new Card("dismissed",token,null,List.of(),"已忽略本次推断",false,open,n);
        return new Card("pending",token,p,p.evidence(),"",!"model".equals(p.engine()),open,n);
    }

    record Binding(String username,String taskId) {}
    // An IDE file can name a planned task or a standalone exercise. Do not silently attach
    // a file from another account or a previous completed task to a new open exercise.
    @GetMapping("/{problemId}/ide-target")
    Binding ide(@PathVariable String problemId,@RequestParam(defaultValue="") String task,HttpSession session) {
        if (!(session.getAttribute("userId") instanceof Long user)) throw missing();
        var account=store.account(user);
        if (account.demo()) throw missing();
        var w=store.snapshot(user).workspace();
        String key="";
        if (!task.isBlank()) {
            var plan=planned(w,problemId,task);
            String candidate=plan==null ? task : plan.practiceKey();
            var p=w.practices.get(candidate);
            if (p!=null) {
                if (p.finishedAt!=null || !problemId.equals(p.problemId)) throw missing();
                key=p.taskId;
            } else if (plan==null || !"todo".equals(plan.status)) throw missing();
        } else {
            var matches=w.practices.values().stream().filter(p -> p.finishedAt==null && problemId.equals(p.problemId)).toList();
            if (matches.size()!=1) throw missing();
            key=matches.get(0).taskId;
        }
        target(user,w,problemId,key);
        return new Binding(account.username(),key);
    }

    record Notice(String problemId,String taskId,long updated,boolean pending) {}
    @GetMapping("/inbox")
    List<Notice> inbox(HttpSession session) {
        if (!(session.getAttribute("userId") instanceof Long user) || store.account(user).demo()) return List.of();
        var w=store.snapshot(user).workspace();
        String handle=Objects.toString(w.profile.handle,"");
        var notices=new ArrayList<Notice>();
        for (var row:signals.recent(user)) {
            boolean history=row.key().equals(historyKey(row.problem(),handle));
            if (!history && !w.practices.containsKey(row.key())) continue;
            String task=history ? "" : row.key();
            if (store.problem(row.problem())==null) continue;
            boolean pending=false;
            if (row.snap().log().accepted==null) {
                Target t=target(user,w,row.problem(),task);
                pending="pending".equals(card(analyze(t,row.snap())).status());
            }
            notices.add(new Notice(row.problem(),task,row.updated(),pending));
        }
        return notices;
    }

    @GetMapping("/{problemId}")
    Card current(@PathVariable String problemId,@RequestParam(defaultValue="") String task,
            @RequestParam(defaultValue="") String owner,HttpSession session) {
        return card(analyze(resolve(session,problemId,task,owner)));
    }

    @PostMapping("/{problemId}/events")
    Map<String,Boolean> capture(@PathVariable String problemId,@RequestParam(defaultValue="") String task,
            @RequestParam(defaultValue="") String owner,
                                @RequestBody PracticeSignals.Event event,HttpSession session) {
        Target t=resolve(session,problemId,task,owner);
        signals.append(t.user(),t.key(),t.problem().id,event);
        return Map.of("saved",true);
    }

    @PostMapping("/{problemId}/decision")
    @Transactional
    public Card decide(@PathVariable String problemId,@RequestParam(defaultValue="") String task,
            @RequestParam(defaultValue="") String owner,
                       @RequestBody Decision decision,HttpSession session) {
        Target t=resolve(session,problemId,task,owner);
        State state=analyze(t);
        Card before=card(state);
        var snap=state.snapshot();
        var log=snap.log();
        if (!before.token().equals(decision.token())) throw stale();
        switch (Objects.toString(decision.action(),"")) {
            case "confirm" -> {
                if ("confirmed".equals(before.status())) return before;
                if (!"pending".equals(before.status())) throw stale();
                // The claim starts at confirmation, not the historical CF submission time.
                var item=new Accepted("diag-"+UUID.randomUUID(),before.token(),Instant.now().toString(),before.proposal());
                log.accepted=item;
                coach.confirmDiagnosis(t.user(),t.problem(),item);
            }
            case "dismiss" -> {
                if ("dismissed".equals(before.status())) return before;
                if (!"pending".equals(before.status())) throw stale();
                log.dismissed=dismissalKey(state);
            }
            case "restore" -> {
                if (!"dismissed".equals(before.status())) throw stale();
                log.dismissed="";
            }
            case "undo" -> {
                if (log.accepted==null || !Set.of("confirmed","muted").contains(before.status())) throw stale();
                coach.undoDiagnosis(t.user(),log.accepted.sourceId());
                log.accepted=null;
                log.dismissed=dismissalKey(state);
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"无法识别这次操作");
        }
        signals.save(t.user(),t.key(),t.problem().id,snap);
        return card(state);
    }

    // No network call during collection, page load or confirmation. The optional model can
    // prioritize an observed explanation, but cannot invent a category or write memory.
    @PostMapping("/{problemId}/consult")
    Card consult(@PathVariable String problemId,@RequestParam(defaultValue="") String task,
            @RequestParam(defaultValue="") String owner,
                 @RequestBody Decision request,HttpSession session) {
        var t=resolve(session,problemId,task,owner);
        var state=analyze(t);
        var before=card(state);
        if (!before.token().equals(request.token()) || !before.mayConsult()) throw stale();
        var reply=ai.workspaceReply(store.account(t.user()),"""
                你是 ACM 调试教练。只根据给出的判题、局部改动和测试摘要评估本次卡点，不能假装看到了完整源码或隐藏测试。
                从 options 中选一个证据最强的 rule。若只有弱相关或互相冲突则返回 unknown。
                reason 用一句中文交代依据和不确定性，不提供题解、代码或新事实。仅输出 JSON {"rule":"候选编号","reason":"简短依据"}。
                """,Map.of("topic",t.problem().tags,"options",state.analysis().options().stream().map(p ->
                    Map.of("rule",p.rule(),"hypothesis",p.summary(),"evidence",p.evidence())).toList()));
        if (reply==null) return withMessage(before,"AI 未返回复核意见，仍显示本机分析。");
        String chosen=reply.path("rule").asText("");
        String reason=reply.path("reason").asText("").strip();
        var fresh=analyze(resolve(session,problemId,task,owner));
        if (!fresh.signature().equals(state.signature()) || !card(fresh).equals(before)) throw stale();
        if ("unknown".equals(chosen)) return withMessage(before,"AI 认为证据还不充分，保留本机推断供你判断。");
        if (state.analysis().options().stream().noneMatch(p -> p.rule().equals(chosen)) || reason.isEmpty()
                || reason.length()>160 || reason.indexOf(96)>=0 || reason.contains("\n") || reason.contains("://"))
            return withMessage(before,"AI 暂未给出可用复核意见，仍显示本机分析。");
        var snap=fresh.snapshot();
        snap.log().reviewed=fresh.signature();
        snap.log().modelRule=chosen;
        snap.log().modelReason=reason;
        signals.save(t.user(),t.key(),t.problem().id,snap);
        if (before.inProgress()) memory.recordHelp(t.user(),t.workspace(),t.problem(),"diagnosis");
        return card(fresh);
    }

    private static Card withMessage(Card c,String text) {
        return new Card(c.status(),c.token(),c.proposal(),c.evidence(),text,c.mayConsult(),c.inProgress(),c.records());
    }
}
