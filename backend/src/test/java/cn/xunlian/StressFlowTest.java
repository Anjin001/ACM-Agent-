package cn.xunlian;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StressFlowTest {
    @Test void stopsAtFirstMismatchAndScopeIsPrivate() throws Exception {
        StressService stress=new StressService(new Fixture());
        try{
            var req=new StressService.Request("compare",new StressService.Parts("gen","reference","candidate"),
                    5,11,8,List.of(),"",List.of(),true);
            var job=stress.start(1,"task-a",req);
            assertThrows(ResponseStatusException.class,()->stress.get(2,"task-a",job.id(),false));
            assertThrows(ResponseStatusException.class,()->stress.get(1,"other",job.id(),false));
            var finished=finished(stress,job);
            assertThat(finished.status()).isEqualTo("found");
            assertThat(finished.done()).isEqualTo(2);
            assertThat(finished.example().seed()).isEqualTo(12);
            assertThat(finished.example().input()).isEqualTo("12 8\n");
            assertThat(finished.example().expected()).isEqualTo("8\n");
            assertThat(finished.example().actual()).isEqualTo("7\n");
            assertThat(finished.files()).isEqualTo(req.files());
        } finally { stress.close(); }
    }

    @Test void completeBudgetAndSeparateEmpiricalMetrics() throws Exception {
        StressService stress=new StressService(new Fixture());
        try{
            var req=new StressService.Request("compare",new StressService.Parts("gen","reference","candidate"),
                    2,5,8,List.of(),null,List.of(),true);
            var pass=finished(stress,stress.start(1,"task-a",req));
            assertThat(pass.status()).isEqualTo("budget_done");
            assertThat(pass.done()).isEqualTo(2);
            var load=new StressService.Request("stress",new StressService.Parts("gen","","candidate"),
                    null,1,null,List.of(10,20,40),null,List.of(),true);
            var result=finished(stress,stress.start(1,"task-a",load));
            assertThat(result.status()).isEqualTo("stress_done");
            assertThat(result.done()).isEqualTo(9);
            assertThat(result.rows()).extracting(StressService.Row::size).containsExactly(10,20,40);
            assertThat(result.rows()).extracting(StressService.Row::medianCpuMs).containsExactly(20d,40d,80d);
            assertThat(result.trend().timeExponent()).isEqualTo(1d);
        } finally {stress.close();}
    }

    @Test void wrongOracleAndUnreviewedCodeDontBecomeValidRuns() throws Exception {
        StressService stress=new StressService(new Fixture());
        try {
            var req=new StressService.Request("compare",new StressService.Parts("gen","reference","candidate"),
                    5,11,8,List.of(),null,List.of(new StressService.Sample("11 8","999")),false);
            assertThrows(ResponseStatusException.class,()->stress.start(1,"task-a",req));
            var good=new StressService.Request(req.mode(),req.files(),req.rounds(),req.seed(),req.size(),req.scales(),req.extraInput(),req.samples(),true);
            var result=finished(stress,stress.start(1,"task-a",good));
            assertThat(result.status()).isEqualTo("reference_failed");
            assertThat(result.done()).isZero();
            assertThat(result.example().kind()).isEqualTo("reference_sample");
            assertThat(StressService.same("1\r\n2\n","1   2")).isTrue();
            assertThat(StressService.same("1 2","2 1")).isFalse();
        } finally { stress.close(); }
    }

    @Test
    @EnabledIfEnvironmentVariable(named="XUNLIAN_TEST_DOCKER",matches="1")
    void actualDockerCompilesAndReportsMetricsWithoutWritableProgramMount(@TempDir Path dir) throws Exception {
        var docker=new DockerStressRunner();
        try {
            var ready=docker.check();
            assertThat(ready.ready()).as(ready.message()).isTrue();
            String source="""
                    #include <unistd.h>
                    #include <fstream>
                    #include <iostream>
                    int main(){
                      int n; std::cin>>n;
                      std::ofstream file("/work/should-not-exist");
                      std::cout << 2*n << " " << (getuid()!=0) << " " << file.is_open() << "\\n";
                    }
                    """;
            var built=docker.compile(dir,source,()->false);
            assertThat(built.status()).as(built.detail()).isEqualTo("ok");
            var result=docker.run(dir,"7\n",()->false);
            assertThat(result.status()).as(result.detail()).isEqualTo("ok");
            assertThat(result.stdout().strip()).isEqualTo("14 1 0");
            assertThat(result.metrics()).isNotNull();
            assertThat(result.metrics().peakKiB()).isGreaterThan(0);
        } finally {docker.cleanupConfig();}
    }

    private static StressService.JobView finished(StressService service,StressService.JobView job) throws InterruptedException {
        StressService.JobView result=job;
        for(int i=0;i<200;i++){
            result=service.get(1,"task-a",job.id(),false);
            if(!List.of("queued","running").contains(result.status())) return result;
            Thread.sleep(10);
        }
        throw new AssertionError(result.message());
    }
    static class Fixture implements StressRunner {
        public Readiness check(){ return new Readiness(true,"fixtures"); }
        public Output compile(Path folder,String source,BooleanSupplier cancelled){return new Output("ok","","",null);}
        public Output run(Path folder,String input,BooleanSupplier cancelled){
            String[] parts=input.strip().split(" ");
            int seed=Integer.parseInt(parts[0]), size=Integer.parseInt(parts[1]);
            return switch(folder.getFileName().toString()){
                case "generator"->new Output("ok",seed+" "+size+"\n","",null);
                case "reference"->new Output("ok",size+"\n","",null);
                default->new Output("ok",(seed==12 ? size-1 : size)+"\n","",new Metrics(size*3,size*2,900+size*100L));
            };
        }
    }
}
