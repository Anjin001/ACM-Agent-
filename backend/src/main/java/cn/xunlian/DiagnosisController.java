package cn.xunlian;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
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
    private final DiagnosisQueue queue;

    DiagnosisController(CoachStore store, PracticeSignals signals, MemoryStore memory, CoachMemory coach,
                        CounterexampleStore experiments, AiCoach ai, DiagnosisQueue queue) {
        this.store=store;
        this.signals=signals;
        this.memory=memory;
        this.coach=coach;
        this.experiments=experiments;
        this.ai=ai;
        this.queue=queue;
    }

    record Decision(String action,String token) {}
    record Card(String status,String token,Proposal proposal,List<Evidence> evidence,
                String message,String provider,boolean inProgress,int records) {}
    record Target(long user, String key, Problem problem, PracticeController.Practice practice, Workspace workspace,
                  List<Submission> rows) {}
    record State(Target target,Snap snapshot,Analysis analysis,String signature,DiagnosisModel.Input input) {
        String modelKey(AiCoach.DiagnosisConfig config) {
            return hash(target.user()+"|"+target.key()+"|"+config.version()+"|"+input);
        }
    }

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
        return new State(t,snap,a,signature,DiagnosisModel.input(t.problem(),a,snap.log().facts));
    }

    private Proposal local(State state) {
        return state.analysis().options().isEmpty() ? null : state.analysis().options().get(0);
    }

    // Retrying an identical test gets a new event id. Do not re-open a dismissed
    // suggestion until something the learner can actually see has changed.
    private String dismissalKey(State state) {
        return hash(state.target().key()+"|"+store.encode(state.analysis()));
    }

    private Card card(State state) {
        return card(state,ai.diagnosisConfig(store.account(state.target().user())));
    }

    private Card card(State state,AiCoach.DiagnosisConfig config) {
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
            return new Card("locked",state.signature(),null,List.of(),"本次为独立复测，完成后再展示错因。","",true,n);
        if (log.accepted!=null) {
            var a=log.accepted;
            var claim=memory.list(t.user(),false).stream().filter(o -> o.evidence.stream()
                    .anyMatch(e -> e.feedbackId().equals(a.sourceId()))).findFirst().orElse(null);
            if (claim==null) return new Card("removed",a.signature(),null,List.of(),"这条记忆已移除，不会自动恢复。","",open,n);
            if (!claim.active || "stable".equals(claim.status)) return new Card("muted",a.signature(),null,List.of(),
                    claim.active ? "这项错因已通过换题验证。" : "这条记忆已停用。","",open,n);
            String provider="model".equals(a.proposal().engine()) ? (log.diagnosis!=null ? log.diagnosis.provider() : "AI") : "";
            return new Card("confirmed",a.signature(),a.proposal(),a.proposal().evidence(),"已加入长期记忆",provider,open,n);
        }
        String dismiss=dismissalKey(state);
        if (dismiss.equals(log.dismissed))
            return new Card("dismissed",log.dismissedToken.isBlank()?dismiss:log.dismissedToken,null,List.of(),"已忽略本次推断","",open,n);
        var p=local(state);
        String note="", provider="";
        if (state.input()!=null && config!=null) {
            provider=config.provider();
            if (config.unreadable()) {
                note="读取本机模型配置失败，请在设置中重新保存。";
            } else {
                String key=state.modelKey(config);
                var outcome=log.diagnosis;
                if (outcome==null || !key.equals(outcome.key()))
                    return new Card("analyzing",key,null,state.analysis().evidence(),
                            provider+" 正在分析调试记录…",provider,open,n);
                if (outcome.proposal()!=null) p=outcome.proposal();
                else if (outcome.error().isBlank())
                    return new Card("insufficient",key,null,state.analysis().evidence(),
                            provider+" 认为现有证据不足。保留原输入再跑一次，我会自动对比。",provider,open,n);
                else note=outcome.error();
            }
        }
        if (p==null) {
            String message=!note.isBlank() ? note+"新线索到达或重新保存模型配置后会再分析。" : state.analysis().missing();
            return new Card("insufficient",state.signature(),null,state.analysis().evidence(),message,provider,open,n);
        }
        String token=hash(state.signature()+"|"+store.encode(p)+"|"+note);
        return new Card("pending",token,p,p.evidence(),note,provider,open,n);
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

    record Notice(String problemId,String taskId,long updated,boolean pending,boolean analyzing) {}
    @GetMapping("/inbox")
    List<Notice> inbox(HttpSession session) {
        if (!(session.getAttribute("userId") instanceof Long user) || store.account(user).demo()) return List.of();
        var w=store.snapshot(user).workspace();
        String handle=Objects.toString(w.profile.handle,"");
        var notices=new ArrayList<Notice>();
        var config=ai.diagnosisConfig(store.account(user));
        for (var row:signals.recent(user)) {
            boolean history=row.key().equals(historyKey(row.problem(),handle));
            if (!history && !w.practices.containsKey(row.key())) continue;
            String task=history ? "" : row.key();
            if (store.problem(row.problem())==null) continue;
            boolean pending=false, analyzing=false;
            if (row.snap().log().accepted==null) {
                Target t=target(user,w,row.problem(),task);
                String status=card(analyze(t,row.snap()),config).status();
                pending="pending".equals(status);
                analyzing="analyzing".equals(status) && queue.active(new Changed(user,row.key(),row.problem()));
            }
            notices.add(new Notice(row.problem(),task,row.updated(),pending,analyzing));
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
                log.dismissedToken=before.token();
            }
            case "restore" -> {
                if (!"dismissed".equals(before.status())) throw stale();
                log.dismissed="";
                log.dismissedToken="";
            }
            case "undo" -> {
                if (log.accepted==null || !Set.of("confirmed","muted").contains(before.status())) throw stale();
                coach.undoDiagnosis(t.user(),log.accepted.sourceId());
                log.accepted=null;
                log.dismissed=dismissalKey(state);
                log.dismissedToken=before.token();
            }
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"无法识别这次操作");
        }
        signals.save(t.user(),t.key(),t.problem().id,snap);
        return card(state);
    }

    // An edit from the IDE or a completed background comparison can arrive with no card mounted.
    // Schedule only after commit. Capture the identity of the attempt, never its code or credentials.
    @TransactionalEventListener
    public void onEvidence(Changed ref) {
        queue.request(ref,true,()->analyzeLatest(ref));
    }

    // Also handles a just-configured model, a freshly synced verdict, or a returning learner.
    // Status polling joins the same job. Reading the inbox alone cannot generate paid calls.
    @PostMapping("/{problemId}/analyze")
    Card automatic(@PathVariable String problemId,@RequestParam(defaultValue="") String task,
                   @RequestParam(defaultValue="") String owner,HttpSession session) {
        Target t=resolve(session,problemId,task,owner);
        Card result=card(analyze(t));
        if ("analyzing".equals(result.status())) {
            var ref=new Changed(t.user(),t.key(),t.problem().id);
            if (!queue.request(ref,false,()->analyzeLatest(ref)))
                return new Card("insufficient",result.token(),null,List.of(),"分析任务较多，稍后会在下次更新时再试。",
                        result.provider(),result.inProgress(),result.records());
        }
        return result;
    }

    private State load(Changed ref) {
        Workspace w=store.snapshot(ref.user()).workspace();
        String handle=Objects.toString(w.profile.handle,"");
        boolean history=ref.scope().equals(historyKey(ref.problem(),handle));
        // Do not rebind a queued IDE message after the user switches handles.
        if (!history && !w.practices.containsKey(ref.scope())) return null;
        return analyze(target(ref.user(),w,ref.problem(),history ? "" : ref.scope()));
    }

    private void analyzeLatest(Changed ref) {
        var account=store.account(ref.user());
        var config=ai.diagnosisConfig(account);
        if (config==null || config.unreadable()) return;
        var state=load(ref);
        if (state==null) return;
        var before=card(state,config);
        if (!"analyzing".equals(before.status())) return;
        var result=ai.diagnose(account,config,before.token(),state.input());
        if (result==null) return;
        // Network work is outside the transaction. Re-read the owner, evidence and model.
        // A late response must neither replace a newer analysis nor reopen a dismissed card.
        for (int attempt=0;attempt<2;attempt++) {
            if (!config.equals(ai.diagnosisConfig(store.account(ref.user())))) return;
            var fresh=load(ref);
            if (fresh==null) return;
            var now=card(fresh,config);
            if (!"analyzing".equals(now.status())) return;
            if (!before.token().equals(now.token())) {
                onEvidence(ref);
                return;
            }
            var snap=fresh.snapshot();
            snap.log().diagnosis=result;
            try {
                signals.save(ref.user(),ref.scope(),ref.problem(),snap);
                return;
            } catch (ResponseStatusException ex) {
                if (ex.getStatusCode()!=HttpStatus.CONFLICT) throw ex;
            }
        }
    }
}
