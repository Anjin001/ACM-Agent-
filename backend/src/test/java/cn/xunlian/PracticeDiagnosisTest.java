package cn.xunlian;

import cn.xunlian.Models.Problem;
import cn.xunlian.Models.Submission;
import cn.xunlian.PracticeSignals.Event;
import cn.xunlian.PracticeSignals.Fact;
import cn.xunlian.PracticeSignals.Patch;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

import static org.assertj.core.api.Assertions.*;

class PracticeDiagnosisTest {
    private static final String SUITE="0".repeat(64);
    private static final Patch UP=new Patch("BOUND_UP",4,5);
    private static final Problem P=new Problem();
    static { P.id="CF-706-B"; P.code="706B"; P.tags=List.of("排序","二分"); }

    private static Fact sample(String source,String result,String suite,String difference,Patch... changes) {
        var e=new Event(UUID.randomUUID().toString(),source,result,List.of(changes),"judge".equals(source)?1:3,
                difference.isEmpty() ? 0 : 1,difference,suite);
        PracticeSignals.validate(e,false);
        return new Fact(1,e);
    }

    private static PracticeDiagnosis.Analysis trace(Fact... facts) {
        return PracticeDiagnosis.analyze(P,null,List.of(),List.of(facts),null);
    }

    @Test void evidenceLinksOnlyAnActualReplayToTheRightChange() {
        var a=sample("samples","wa",SUITE,"less");
        var b=sample("samples","pass",SUITE,"",UP);
        var unrelated=sample("pair","re","","");
        var proposal=trace(a,b,unrelated).options().get(0);
        assertThat(proposal.strength()).isEqualTo("同组重跑");
        assertThat(proposal.topic()).isEqualTo("二分");
        assertThat(proposal.evidence().toString()).contains("第 5 行","小于预期","同组重跑").doesNotContain("本地对拍");
        assertThat(trace(a,sample("samples","pass","1".repeat(64),"",UP)).options().get(0).strength()).isNotEqualTo("同组重跑");
        assertThat(trace(a,sample("pair","pass","","",UP)).options().get(0).strength()).isNotEqualTo("同组重跑");
        assertThat(trace(b).options()).isEmpty();
        assertThat(trace(a).options()).isEmpty();
        assertThat(trace(a,sample("samples","pass",SUITE,"")).options()).isEmpty();
    }

    @Test void syncedVerdictsReplaceProvisionalReportsAndEndAtFirstAC() {
        var history=List.of(new Submission(2,P.id,"OK",5),new Submission(1,P.id,"WRONG_ANSWER",5),
                new Submission(3,P.id,"MEMORY_LIMIT_EXCEEDED",8),new Submission(0,P.id,"TESTING",4));
        var facts=List.of(sample("judge","tle","",""),sample("editor","edit","","",UP));
        var result=PracticeDiagnosis.analyze(P,null,history,facts,null);
        assertThat(result.options()).hasSize(1);
        assertThat(result.options().get(0).evidence().toString()).contains("WA → AC","lower_bound")
                .doesNotContain("原站回传","TLE","MLE","TESTING");
        assertThat(PracticeDiagnosis.analyze(P,null,history,List.of(),null).options()).isEmpty();
        var ide=trace(sample("ide","wa",SUITE,"less"),sample("ide","pass",SUITE,"",UP));
        assertThat(ide.options().get(0).evidence().toString()).contains("IDE 样例","同组重跑");
    }

    @Test void strongOutputSignaturesCanSuggestACheckWithoutAPatch() {
        assertThat(trace(sample("pair","wa","","short")).options().get(0).rule()).isEqualTo("OUTPUT");
        assertThat(trace(sample("samples","wa",SUITE,"wrap32")).options().get(0).rule()).isEqualTo("INT_WRAP");
        assertThat(trace(sample("pair","wa","","oneMore")).options().get(0).rule()).isEqualTo("OFFSET");
        assertThat(trace(sample("pair","wa","","unequal")).options()).isEmpty();
        assertThat(trace(sample("editor","edit","","",new Patch("FAST_IO",0,4))).options()).isEmpty();
        assertThat(trace(sample("ide","tle","",""),sample("editor","edit","","",new Patch("FAST_IO",0,4)))
                .options().get(0).category()).isEqualTo("复杂度");
    }

    @Test void adversarialOrInconsistentFactsAreRejected() {
        for (Patch bad : List.of(new Patch("secret",1,1),new Patch("BOUND_UP",-1,3),new Patch("INCLUDE",0,100001))) {
            assertThatThrownBy(() -> sample("editor","edit","","",bad)).isInstanceOf(ResponseStatusException.class);
        }
        for (String bogus : List.of("internal","docker","bench","code")) {
            assertThatThrownBy(() -> sample(bogus,"wa","","")).isInstanceOf(ResponseStatusException.class);
        }
        assertThatThrownBy(() -> sample("editor","edit","","")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> sample("pair","pass",SUITE,"")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> sample("samples","pass","","short")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> sample("samples","wa","secret","less")).isInstanceOf(ResponseStatusException.class);
    }

    private static Event docker(String status,String kind,String note) {
        var row=new StressService.Counterexample(kind,1,12,100,"PRIVATE TEST","3 5 7","2 4 6",note);
        var job=new StressService.JobView(UUID.randomUUID().toString(),"compare",status,1,5,"",List.of(),row,
                List.of(),null,null,null);
        return PracticeSignals.dockerEvent(job,List.of());
    }

    @Test void dockerRejectsFailuresOfTheHarnessAndNeverStoresRawInput() {
        assertThat(docker("reference_failed","reference_sample","不一致")).isNull();
        assertThat(docker("generator_failed","generator","编译错误")).isNull();
        assertThat(docker("candidate_failed","runtime","Docker 启动失败")).isNull();
        assertThat(docker("cancelled","candidate_sample","已取消")).isNull();
        assertThat(docker("found","candidate_sample","运行或启动超时").result()).isEqualTo("tle");
        assertThat(docker("candidate_failed","runtime","程序运行出错").result()).isEqualTo("re");
        Event e=docker("found","mismatch","different");
        PracticeSignals.validate(e,true);
        assertThat(e.result()).isEqualTo("wa");
        assertThat(e.difference()).isEqualTo("oneLess");
        assertThat(e.toString()).doesNotContain("PRIVATE","3 5 7","2 4 6");
        assertThat(trace(new Fact(1,e)).options().get(0).evidence().toString()).contains("需核对参考程序");
    }

    @Test void outputSignaturesRequireExactSmallIntegerWitnesses() {
        assertThat(PracticeSignals.diff("2500000000","-1794967296").difference()).isEqualTo("wrap32");
        assertThat(PracticeSignals.diff("2500000000","-1794967295").difference()).isEqualTo("less");
        assertThat(PracticeSignals.diff("1 2 3","2 3 4").difference()).isEqualTo("oneMore");
        assertThat(PracticeSignals.diff("1 2 3","2 3 5").difference()).isEqualTo("more");
        assertThat(PracticeSignals.diff("1 2","2 3").difference()).isEqualTo("more");
        assertThat(PracticeSignals.diff("1 2","1").first()).isEqualTo(2);
        assertThat(PracticeSignals.diff("1","1 2").difference()).isEqualTo("long");
        assertThat(PracticeSignals.diff("1e20","-7").difference()).isEqualTo("unequal");
    }
}
