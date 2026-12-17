package cn.xunlian;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;

/** A bounded log of typed facts. Neither program text nor raw test data belongs here. */
@Service
class PracticeSignals {
    static final int LIMIT = 20;
    static final Set<String> CHANGES = Set.of(
            "BOUND_UP","BOUND_DOWN","BISECT_UP","BISECT_DOWN","INCLUDE","EXCLUDE","WIDEN","PRODUCT",
            "MIDPOINT","STALE_QUEUE","CLEAR","MODULO","FLUSH","FAST_IO","SORT","INDEX","EPSILON","ALTERED",
            "MIN_TO_MAX","MAX_TO_MIN","AND_TO_OR","OR_TO_AND","COMPARE_FLIP");
    private static final Set<String> OUTCOMES = Set.of("edit","wa","pass","tle","re","mle","ce","unchecked","slow");
    private static final Set<String> DIFFS = Set.of("","short","long","less","more","unequal","wrap32","oneLess","oneMore");

    record Patch(String kind, int before, int after) {}
    record Event(String id, String source, String result, List<Patch> patches, int total,
                 int first, String difference, String suite) {}
    record Fact(long at, Event event) {}
    record Accepted(String sourceId, String signature, String time, PracticeDiagnosis.Proposal proposal) {}
    static final class Log {
        public List<Fact> facts = new ArrayList<>();
        public String dismissed = "";
        public String dismissedToken = "";
        public Accepted accepted;
        public String reviewed = "";
        public String modelRule = "";
        public String modelReason = "";
        public DiagnosisModel.Outcome diagnosis;
    }
    record Snap(long revision, Log log) {}
    private final JdbcTemplate db;
    private final CoachStore store;

    record Changed(long user,String scope,String problem) {}
    private final ApplicationEventPublisher events;

    PracticeSignals(JdbcTemplate db, CoachStore store, ApplicationEventPublisher events) {
        this.events = events;
        this.db = db;
        this.store = store;
    }

    Snap read(long user, String key) {
        return db.query("SELECT revision,payload FROM practice_signals WHERE user_id=? AND scope_key=?",
                (rs,i) -> new Snap(rs.getLong(1),store.decode(rs.getString(2),Log.class)),user,key)
                .stream().findFirst().orElseGet(() -> new Snap(-1, new Log()));
    }

    record Recent(String key, String problem, long updated, Snap snap) {}
    List<Recent> recent(long user) {
        return db.query("SELECT scope_key,problem_id,updated_at,revision,payload FROM practice_signals "
                +"WHERE user_id=? ORDER BY updated_at DESC,scope_key LIMIT 60",
                (rs,i) -> new Recent(rs.getString(1),rs.getString(2),rs.getLong(3),
                        new Snap(rs.getLong(4),store.decode(rs.getString(5),Log.class))),user);
    }

    void save(long user, String key, String problem, Snap snap) {
        long now=System.currentTimeMillis();
        String json = store.encode(snap.log());
        if (snap.revision() < 0) {
            try {
                db.update("INSERT INTO practice_signals(user_id,scope_key,problem_id,updated_at,revision,payload) VALUES(?,?,?,?,0,?)",user,key,problem,now,json);
            } catch (DuplicateKeyException e) { throw stale(); }
        } else if (db.update("UPDATE practice_signals SET payload=?,updated_at=?,revision=revision+1 WHERE user_id=? AND scope_key=? AND revision=?",
                json,now,user,key,snap.revision()) != 1) throw stale();
    }

    static ResponseStatusException stale() {
        return new ResponseStatusException(HttpStatus.CONFLICT,"练习证据已经变化，请查看更新后的分析再确认");
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    static void validate(Event e, boolean internal) {
        if (e == null || e.id()==null || !e.id().matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
                || e.source()==null || !(internal ? Set.of("docker","bench") : Set.of("editor","samples","pair","ide","judge")).contains(e.source())
                || e.result()==null || !OUTCOMES.contains(e.result()) || e.total()<0 || e.total()>1000000
                || e.first()<0 || e.first()>1000000 || e.difference()==null || !DIFFS.contains(e.difference())
                || e.suite()==null || !e.suite().matches("(?:[a-f0-9]{64})?")
                || e.patches()==null || e.patches().size()>3
                || "editor".equals(e.source()) != "edit".equals(e.result())
                || ("editor".equals(e.source()) && e.patches().isEmpty())
                || ("judge".equals(e.source()) && (!e.patches().isEmpty() || !e.suite().isBlank() || e.total()!=1))
                || (!"wa".equals(e.result()) && (!e.difference().isEmpty() || e.first()!=0))
                || (!Set.of("samples","ide").contains(e.source()) && !e.suite().isBlank())
                || ("slow".equals(e.result()) && !"bench".equals(e.source()))) throw invalid();
        for (Patch edit : e.patches()) {
            if (edit == null || edit.kind()==null || !CHANGES.contains(edit.kind())
                    || edit.before()<0 || edit.after()<0 || edit.before()>100000 || edit.after()>100000) throw invalid();
        }
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,"调试摘要格式不正确，请重试");
    }

    @Transactional
    public void append(long user, String key, String problem, Event e) {
        validate(e,false);
        appendChecked(user,key,problem,e);
    }

    private void appendChecked(long user,String key,String problem,Event e) {
        Snap snap = read(user,key);
        List<Fact> facts = snap.log().facts;
        if (facts.stream().anyMatch(f -> f.event().id().equals(e.id()))) return;
        facts.add(new Fact(Instant.now().toEpochMilli(),e));
        if (facts.size()>LIMIT) facts.subList(0,facts.size()-LIMIT).clear();
        save(user,key,problem,snap);
        events.publishEvent(new Changed(user,key,problem));
    }

    /** Background job completion also runs when the learner has left the page. Failed references,
     * setup errors and cancellation give us no evidence about the learner's program. */
    @Transactional
    public void docker(long user, String task, String problem, StressService.JobView job, List<Patch> changes) {
        Event e = dockerEvent(job,changes);
        if (e==null) return;
        validate(e,true);
        appendChecked(user,task,problem,e);
    }

    static Event dockerEvent(StressService.JobView job, List<Patch> patches) {
        var example = job.example();
        boolean bench = "stress".equals(job.mode());
        String result;
        if (example!=null && ("Docker 启动失败".equals(example.note()) || "已取消".equals(example.note()))) return null;
        if (example!=null && "candidate_sample".equals(example.kind()) && !"输出可用".equals(example.note())) {
            if ("found".equals(job.status()) && Objects.toString(example.note(),"").contains("超时")) result="tle";
            else if ("found".equals(job.status()) && "程序运行出错".equals(example.note())) result="re";
            else return null;
        } else if ("found".equals(job.status()) && example!=null && Set.of("mismatch","candidate_sample").contains(example.kind())) {
            result="wa";
        } else if ("candidate_failed".equals(job.status()) && example!=null && "runtime".equals(example.kind())) {
            String note=Objects.toString(example.note(),"");
            result=note.contains("超时") ? "tle" : note.contains("内存") ? "mle" : "re";
        } else if ("budget_done".equals(job.status())) result="pass";
        else if ("stress_done".equals(job.status()) && job.trend()!=null && job.trend().timeExponent()!=null
                && job.trend().timeExponent()>=1.8 && job.rows().size()>=3) result="slow";
        else return null;
        int first=0;
        String difference="";
        if ("wa".equals(result)) {
            var mismatch = diff(example.expected(),example.actual());
            first=mismatch.first();
            difference=mismatch.difference();
        }
        // Passing randomized runs are not proof of having replayed a particular counterexample.
        return new Event(job.id(),bench ? "bench" : "docker",result,patches==null ? List.of() : List.copyOf(patches),
                Math.max(job.done(),1),first,difference,"");
    }

    record Difference(int first,String difference) {}
    static Difference diff(String expected,String actual) {
        String a = Objects.toString(expected,"").strip(), b = Objects.toString(actual,"").strip();
        var left = a.isEmpty() ? new String[0] : a.split("\\s+",2049);
        var right = b.isEmpty() ? new String[0] : b.split("\\s+",2049);
        int n=Math.min(left.length,right.length);
        for(int i=0;i<n;i++) {
            if(left[i].equals(right[i])) continue;
            if (i>=2048) return new Difference(0,"unequal");
            String type="unequal";
            if(left[i].matches("-?[0-9]{1,18}") && right[i].matches("-?[0-9]{1,18}")) {
                long x=Long.parseLong(right[i]), y=Long.parseLong(left[i]);
                if(left.length==right.length && x!=y && x==(int)y) return new Difference(i+1,"wrap32");
                if(i==0 && left.length==right.length && left.length>=3 && left.length<=2048 && Math.abs(x-y)==1) {
                    boolean offset=true;
                    for(int j=1;j<left.length && offset;j++) {
                        offset=left[j].matches("-?[0-9]{1,18}") && right[j].matches("-?[0-9]{1,18}")
                                && Long.parseLong(right[j])-Long.parseLong(left[j])==x-y;
                    }
                    if (offset) return new Difference(1,x<y ? "oneLess" : "oneMore");
                }
                int cmp=Long.compare(x,y);
                if(cmp!=0) type=cmp<0 ? "less" : "more";
            }
            return new Difference(i+1,type);
        }
        return n>=2048 || left.length==right.length ? new Difference(0,"unequal")
                : new Difference(n+1,right.length<left.length ? "short" : "long");
    }
}
