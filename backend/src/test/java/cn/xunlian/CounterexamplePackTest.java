package cn.xunlian;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.function.ToIntFunction;
import static cn.xunlian.CounterexamplePack.*;
import static cn.xunlian.Models.*;
import static org.assertj.core.api.Assertions.assertThat;

class CounterexamplePackTest {
    @Test void contrastPreservesAllDistinctionsAndDoesNotForceUnknownCause() {
        var probes = ordered(null);
        var actual = probes.stream().map(p -> p.predicted(Cause.COMBINED)).toList();
        var checked = check(probes, actual);
        assertThat(checked.candidate()).isEqualTo(Cause.COMBINED);
        var signatures = new ArrayList<List<Integer>>();
        signatures.add(checked.expected());
        for (Cause c : Cause.values()) signatures.add(probes.stream().map(p -> p.predicted(c)).toList());
        assertThat(new HashSet<>(signatures)).hasSize(5);
        assertThat(signatures.stream().map(sig -> checked.contrastNumbers().stream().map(i -> sig.get(i-1)).toList()).distinct().count())
                .isEqualTo(5L);
        int total = 1 << probes.size();
        for (int mask = 1; mask < total; mask++) {
            if (Integer.bitCount(mask) >= checked.contrastNumbers().size()) continue;
            final int selected = mask;
            long partitions = signatures.stream().map(sig -> {
                var reduced = new ArrayList<Integer>();
                for (int i = 0; i < sig.size(); i++) if ((selected & (1 << i)) != 0) reduced.add(sig.get(i));
                return reduced;
            }).distinct().count();
            assertThat(partitions).isLessThan(5);
        }
        assertThat(check(probes, List.of(99,99,99,99,99,99)).candidate()).isNull();
    }

    // Independently written fault fixtures. This is a mechanism check, not learner data.
    @Test void samePoolOrderingEvaluationAndCorrectControl() {
        var families = List.of(Cause.STRICT_LIMIT, Cause.DUPLICATES, Cause.COMBINED, Cause.FIRST_OVER);
        List<ToIntFunction<Probe>> programs = List.of(
                p -> { int count=0; for(int x:p.prices()) if(x < p.budget()) count++; return count; },
                p -> { Set<Integer> values = new HashSet<>(); for(int x:p.prices()) if(x <= p.budget()) values.add(x); return values.size(); },
                p -> { var sorted=new TreeSet<>(p.prices()); return sorted.headSet(p.budget(), false).size(); },
                p -> { var sorted=p.prices().stream().sorted().toList(); int i=0; while(i<sorted.size() && sorted.get(i)<=p.budget()) i++; return i==sorted.size()?i:i+1; }
        );
        int budget = 3;
        List<Integer> fixed = new ArrayList<>(), informed = new ArrayList<>(), shuffled = new ArrayList<>();
        for (int i=0; i<families.size(); i++) {
            var prior = families.get(i);
            var reordered = ordered(prior);
            assertThat(reordered).containsExactlyInAnyOrderElementsOf(ordered(null));
            fixed.add(firstWitness(ordered(null), programs.get(i), budget));
            informed.add(firstWitness(reordered, programs.get(i), budget));
            shuffled.add(firstWitness(ordered(families.get((i+1) % families.size())), programs.get(i), budget));
        }
        assertThat(fixed).containsExactly(3,2,2,1);
        assertThat(informed).containsExactly(1,1,1,1);
        assertThat(shuffled).containsExactly(3,1,3,2);
        for (Cause c : families) {
            assertThat(firstWitness(ordered(c), p -> {
                List<Integer> a = p.prices().stream().sorted().toList();
                int left=0, right=a.size();
                while (left < right) {
                    int mid=(left+right)/2;
                    if (a.get(mid) <= p.budget()) left=mid+1; else right=mid;
                }
                return left;
            }, budget)).isEqualTo(budget+1);
        }
    }

    @Test void targetCaseActuallyDiscriminatesAndAcceptsAnyTiedOptimalWindow() {
        var p = TransferStudyController.prompt();
        assertThat(TransferStudyController.best(p, false)).containsExactly(3,2,4);
        assertThat(TransferStudyController.best(p, true)[0]).isEqualTo(2);
        var tie = new TransferStudyController.Prompt("tie", List.of(4,4,4), 8);
        assertThat(TransferStudyController.grade(tie, new TransferStudyController.Answer(2,2,3,true),true,0).outcome())
                .isEqualTo("target_pass");
        assertThat(TransferStudyController.grade(p, new TransferStudyController.Answer(3,2,4,false),false,0).outcome())
                .isEqualTo("inconclusive");
    }

    @Test void batchedInputCanBeRunOnceAndPreservesAllNamedDistinctions() {
        var probes = ordered(VERSION, null);
        assertThat(batchInput(probes)).isEqualTo("5\n2 4 4 5 9\n6\n1\n6\n2\n4\n5\n9\n");
        assertThat(parseOutput("+0\r\n4 0\t1 3 4\n",6)).containsExactly(0,4,0,1,3,4);
        var result = check(probes, parseOutput("0 4 0 1 3 4",6));
        assertThat(result.candidate()).isEqualTo(Cause.STRICT_LIMIT);
        assertThat(result.expected()).containsExactly(0,4,1,3,4,5);
        assertThat(result.contrastNumbers()).hasSize(2);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> parseOutput("0 4 WA 1 3 4",6));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> parseOutput("0 4 0 1 3",6));
        assertThat(check(probes, parseOutput("0 4 -1 1 3 4",6)).status()).isEqualTo("unattributed");
        var p = TransferStudyController.prompt(TransferStudyController.Target.WATER);
        assertThat(TransferStudyController.bestHeight(p,false)).isEqualTo(4);
        assertThat(TransferStudyController.bestHeight(p,true)).isEqualTo(3);
    }

    @Test void aFinishedCompetitorStillMakesAnOldOverlapAmbiguous() {
        var w = new Workspace();
        var a = new PracticeController.Practice();
        a.taskId = "a"; a.problemId = SOURCE; a.handle = "Tester"; a.startedAt = 100_125; a.finishedAt = 170_000L;
        var b = new PracticeController.Practice();
        b.taskId = "b"; b.problemId = SOURCE; b.handle = "tester"; b.startedAt = 150_125;
        w.practices.put("a",a); w.practices.put("b",b);
        assertThat(PracticeController.overlapsAnotherPractice(w,a,new Submission(82,SOURCE,"OK",160))).isTrue();
        assertThat(PracticeController.overlapsAnotherPractice(w,b,new Submission(82,SOURCE,"OK",160))).isTrue();
        assertThat(PracticeController.overlapsAnotherPractice(w,b,new Submission(83,SOURCE,"OK",171))).isFalse();
    }
}
