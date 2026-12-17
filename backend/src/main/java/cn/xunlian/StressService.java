package cn.xunlian;

import jakarta.annotation.PreDestroy;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

@Service
class StressService {
    static final int MAX_SOURCE = 24_000;
    static final int MAX_INPUT = 768 * 1024;
    record Parts(String generator, String reference, String candidate) {}
    record Sample(String input, String expected) {}
    record Request(String mode, Parts files, Integer rounds, Integer seed, Integer size, List<Integer> scales,
                   String extraInput, List<Sample> samples, boolean reviewed) {}
    record Progress(String step, String text, long at) {}
    record Counterexample(String kind, int round, int seed, int size, String input, String expected, String actual, String note) {}
    record Row(int size, int samples, Double medianMs, Double medianCpuMs, Long peakKiB) {}
    record Trend(Double timeExponent, Double memoryExponent, String note) {}
    record Settings(int seed, Integer rounds, Integer size, List<Integer> scales, int sampleCount,
                    String customInput, String environment) {}
    record JobView(String id, String mode, String status, int done, int total, String message, List<Progress> events,
                   Counterexample example, List<Row> rows, Trend trend, Parts files, Settings settings) {}
    private final StressRunner runner;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r,"acm-stress-job"); t.setDaemon(true); return t;
    });
    private final LinkedHashMap<String,Job> jobs = new LinkedHashMap<>();

    StressService(StressRunner runner) { this.runner=runner; }

    @PreDestroy void close() {
        synchronized (this) { jobs.values().forEach(j -> j.cancelled.set(true)); }
        worker.shutdown();
    }

    StressRunner.Readiness readiness() { return runner.check(); }

    JobView start(long user, String task, Request request) {
        return start(user,task,request,null);
    }

    synchronized JobView start(long user, String task, Request request, Consumer<JobView> onDone) {
        validate(request);
        if (jobs.values().stream().anyMatch(Job::active))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"已有任务在运行，请先等待或取消");
        var state = runner.check();
        if (!state.ready()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,state.message());
        if (jobs.size() >= 24) jobs.remove(jobs.keySet().iterator().next());
        Job job=new Job(user,task,request,onDone);
        jobs.put(job.id,job);
        worker.submit(() -> execute(job));
        return job.view();
    }

    synchronized JobView latest(long user,String task) {
        return jobs.values().stream().filter(j -> j.user==user && j.task.equals(task)).reduce((a,b)->b)
                .map(Job::view).orElse(null);
    }

    synchronized JobView get(long user,String task,String id,boolean stop) {
        Job j=jobs.get(id);
        if (j==null || j.user!=user || !j.task.equals(task))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"找不到本次运行");
        if (stop && j.active()) j.cancelled.set(true);
        return j.view();
    }

    private static final class Job {
        final long user;
        final String task,id=UUID.randomUUID().toString();
        final Request request;
        final AtomicBoolean cancelled=new AtomicBoolean();
        final long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(4);
        String status="queued",message="等待隔离执行";
        int done,total;
        final List<Progress> events=new ArrayList<>();
        final List<Row> rows=new ArrayList<>();
        Counterexample example;
        Trend trend;
        Consumer<JobView> onDone;
        Job(long user,String task,Request req,Consumer<JobView> onDone) {
            this.onDone=onDone;
            this.user=user;this.task=task;request=req;
            total="stress".equals(req.mode()) ? req.scales().size()*3 : req.rounds()+(extra(req)?1:0);
        }
        synchronized boolean active() { return status.equals("queued") || status.equals("running"); }
        synchronized void update(String next,String text) {
            status="running";message=text;
            events.add(new Progress(next,text,System.currentTimeMillis()));
            if (events.size()>26) events.remove(0);
        }
        synchronized void stageDone() { done++; }
        synchronized void add(Row row) { rows.add(row); }
        synchronized void finish(String s,String text,Counterexample ce) {
            if ("stress_done".equals(s) || !rows.isEmpty()) trend=estimate(rows);
            status=s;message=text;example=ce;
            // A poll that sees terminal state can immediately read the corresponding summary.
            var listener=onDone;
            onDone=null;
            if (listener==null) return;
            try { listener.accept(view()); }
            catch (RuntimeException ex) {
                org.slf4j.LoggerFactory.getLogger(StressService.class).warn("Could not save practice summary ({})",
                        ex.getClass().getSimpleName());
            }
        }
        synchronized JobView view() {
            return new JobView(id,request.mode(),status,done,total,message,List.copyOf(events),example,
                    List.copyOf(rows),trend,request.files(),new Settings(request.seed(),request.rounds(),request.size(),
                            request.scales(),request.samples()==null?0:request.samples().size(),request.extraInput(),"C++17 / -O2 / Linux Docker"));
        }
        boolean expired() { return System.nanoTime()>deadline; }
        boolean interrupted() { return cancelled.get() || expired(); }
    }

    private void execute(Job job) {
        Path root=null;
        BooleanSupplier cancelled=job::interrupted;
        try {
            root=Files.createTempDirectory("xunlian-stress-");
            var req=job.request;
            Path gen=root.resolve("generator"), ref=root.resolve("reference"), candidate=root.resolve("candidate");
            if (!compile(job,gen,"生成器",req.files().generator(),cancelled)) return;
            boolean needsReference = "compare".equals(req.mode()) || (req.samples()!=null && !req.samples().isEmpty());
            if (needsReference && req.files().reference()!=null && !req.files().reference().isBlank()
                    && !compile(job,ref,"参考程序",req.files().reference(),cancelled)) return;
            if (!compile(job,candidate,"待测程序",req.files().candidate(),cancelled)) return;
            if (!samples(job,ref,candidate,cancelled)) return;
            if ("stress".equals(req.mode())) stress(job,gen,candidate,cancelled);
            else differential(job,gen,ref,candidate,cancelled);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            job.finish("cancelled","运行被中断",null);
        } catch (IOException | RuntimeException e) {
            job.finish("runner_error","隔离执行器出错。请检查 Docker、临时目录与运行环境。",null);
        } finally {
            if (root!=null) deleteScratch(root);
        }
    }

    private boolean compile(Job j,Path folder,String role,String source,BooleanSupplier cancelled)
            throws IOException,InterruptedException {
        j.update("compile","正在编译"+role);
        var result=runner.compile(folder,source,cancelled);
        if (j.interrupted()) { stop(j); return false; }
        if (result.ok()) return true;
        String error = role+"编译失败："+statusLabel(result.status());
        j.finish(result.status(),error,new Counterexample("compile",0,0,0,"","","",result.detail()));
        return false;
    }

    private boolean samples(Job j,Path ref,Path candidate,BooleanSupplier stop)
            throws IOException,InterruptedException {
        if (j.request.samples()==null) return true;
        for (Sample sample : j.request.samples()) {
            j.update("samples","正在用已提供的样例检查执行配置");
            if (j.request.files().reference()!=null && !j.request.files().reference().isBlank()) {
                var r=runner.run(ref,sample.input(),stop);
                if (j.interrupted()) { stop(j); return false; }
                if (!r.ok() || !same(r.stdout(),sample.expected())) {
                    j.finish("reference_failed","参考程序与样例不一致，不继续拿它判定对错",
                            new Counterexample("reference_sample",0,0,0,sample.input(),sample.expected(),r.stdout(),statusLabel(r.status())));
                    return false;
                }
            }
            var a=runner.run(candidate,sample.input(),stop);
            if (j.interrupted()) { stop(j); return false; }
            if (!a.ok() || !same(a.stdout(),sample.expected())) {
                j.finish("found","待测程序未通过已提供的样例",
                        new Counterexample("candidate_sample",0,0,0,sample.input(),sample.expected(),a.stdout(),statusLabel(a.status())));
                return false;
            }
        }
        return true;
    }

    private void differential(Job j,Path gen,Path ref,Path candidate,BooleanSupplier cancelled)
            throws IOException,InterruptedException {
        Request r=j.request;
        if (extra(r) && !compare(j,ref,candidate,r.extraInput(),0,0,0,cancelled)) return;
        for (int i=0;i<r.rounds();i++) {
            if (j.interrupted()) { stop(j); return; }
            int seed=r.seed()+i;
            j.update("case","第 "+(i+1)+" / "+r.rounds()+" 组，种子 "+seed+"，规模 "+r.size());
            String input=generate(j,gen,seed,r.size(),cancelled);
            if (input==null || !compare(j,ref,candidate,input,i+1,seed,r.size(),cancelled)) return;
        }
        j.finish("budget_done","已跑完本次预算，没有发现反例；这不证明程序正确",null);
    }

    private boolean compare(Job j,Path ref,Path candidate,String input,int round,int seed,int size,BooleanSupplier cancelled)
            throws IOException,InterruptedException {
        var expected=runner.run(ref,input,cancelled);
        if (j.interrupted()) { stop(j); return false; }
        if (!expected.ok()) {
            j.finish("reference_failed","参考程序运行失败，不能据此评价待测程序",
                    new Counterexample("reference",round,seed,size,input,"",expected.stdout(),statusLabel(expected.status())));
            return false;
        }
        var actual=runner.run(candidate,input,cancelled);
        if (j.interrupted()) { stop(j); return false; }
        j.stageDone();
        if (!actual.ok()) {
            j.finish("candidate_failed","待测程序在这一组运行失败",
                    new Counterexample("runtime",round,seed,size,input,expected.stdout(),actual.stdout(),statusLabel(actual.status())));
            return false;
        }
        if (!same(expected.stdout(),actual.stdout())) {
            j.finish("found","发现第一个不同输出，已停止",
                    new Counterexample("mismatch",round,seed,size,input,expected.stdout(),actual.stdout(),
                            "两程序输出不同；请先核对参考程序与输入是否合法。"));
            return false;
        }
        return true;
    }
    private void stress(Job j,Path generator,Path candidate,BooleanSupplier cancelled)
            throws IOException,InterruptedException {
        if (extra(j.request)) {
            j.update("sample","运行自定义输入（不计入复杂度统计）");
            var result=runner.run(candidate,j.request.extraInput(),cancelled);
            if (j.interrupted()) { stop(j); return; }
            if (!result.ok()) {
                j.finish("candidate_failed","自定义输入运行失败",
                        new Counterexample("runtime",0,0,0,j.request.extraInput(),"",result.stdout(),statusLabel(result.status())));
                return;
            }
        }
        for (int size : j.request.scales()) {
            List<StressRunner.Metrics> data=new ArrayList<>();
            for (int i=0;i<3;i++) {
                if (j.interrupted()) { stop(j); return; }
                int seed=j.request.seed()+i;
                j.update("stress","规模 "+size+"，第 "+(i+1)+" / 3 次");
                String input=generate(j,generator,seed,size,cancelled);
                if (input==null) return;
                var result=runner.run(candidate,input,cancelled);
                if (j.interrupted()) { stop(j); return; }
                j.stageDone();
                if (!result.ok()) {
                    j.finish("candidate_failed","压测在规模 "+size+" 时运行失败",
                            new Counterexample("runtime",i+1,seed,size,input,"",result.stdout(),statusLabel(result.status())));
                    return;
                }
                if (result.metrics()!=null) data.add(result.metrics());
            }
            j.add(new Row(size,data.size(),data.isEmpty()?null:median(data.stream().map(StressRunner.Metrics::elapsedMs).toList()),
                    data.isEmpty()?null:median(data.stream().map(StressRunner.Metrics::cpuMs).toList()),
                    data.stream().mapToLong(StressRunner.Metrics::peakKiB).max().stream().boxed().findFirst().orElse(null)));
        }
        j.finish("stress_done","压测完成；仅反映这些输入下的耗时和内存，不保证正确性或理论复杂度",null);
    }

    private String generate(Job j,Path gen,int seed,int size,BooleanSupplier cancelled) throws IOException,InterruptedException {
        var result=runner.run(gen,seed+" "+size+"\n",cancelled);
        if (j.interrupted()) { stop(j); return null; }
        if (!result.ok() || result.stdout().isBlank() || bytes(result.stdout())>MAX_INPUT) {
            j.finish("generator_failed","生成器失败、输入为空或超过容量限制",
                    new Counterexample("generator",0,seed,size,"","",result.stdout(),statusLabel(result.status())));
            return null;
        }
        return result.stdout();
    }

    private static void stop(Job j) {
        if (j.cancelled.get()) j.finish("cancelled","已取消",null);
        else j.finish("timeout","本次任务运行时间达到上限，已停止",null);
    }

    private static boolean extra(Request request) { return request.extraInput()!=null && !request.extraInput().isBlank(); }

    static boolean same(String a,String b) {
        return Arrays.equals(a.strip().split("(?U)\\s+"),b.strip().split("(?U)\\s+"));
    }

    private static double median(List<Double> values) {
        var sorted=values.stream().sorted().toList();
        int n=sorted.size();
        return n%2==1 ? sorted.get(n/2) : (sorted.get(n/2-1)+sorted.get(n/2))/2.0;
    }

    static Trend estimate(List<Row> rows) {
        return new Trend(slope(rows,r -> r.medianCpuMs(),20,1.5),slope(rows,r -> r.peakKiB()==null?null:r.peakKiB().doubleValue(),512,1.25),
                "指数拟合只描述本次规模区间。小输入、测量精度、生成器覆盖和固定开销都会影响结果；没有足够稳定的测量时不显示指数。");
    }
    private static Double slope(List<Row> rows, java.util.function.Function<Row,Double> select, double floor,double variation) {
        if (rows.size()<3 || rows.stream().anyMatch(r->r.samples()<2 || select.apply(r)==null || select.apply(r)<floor)
                || rows.get(rows.size()-1).size()/(double)rows.get(0).size()<4) return null;
        double min=rows.stream().mapToDouble(select::apply).min().orElse(0), max=rows.stream().mapToDouble(select::apply).max().orElse(0);
        if (max/min<variation) return null;
        double mx=rows.stream().mapToDouble(r->Math.log(r.size())).average().orElse(0);
        double my=rows.stream().mapToDouble(r->Math.log(select.apply(r))).average().orElse(0);
        double xx=0,xy=0,yy=0;
        for (Row r:rows) {
            double x=Math.log(r.size())-mx,y=Math.log(select.apply(r))-my;
            xx+=x*x;xy+=x*y;yy+=y*y;
        }
        if (xx==0 || yy==0 || xy<=0 || xy*xy/(xx*yy)<.85) return null;
        return Math.round(100*xy/xx)/100.0;
    }

    static String statusLabel(String value) {
        return switch(value) {
            case "ok" -> "输出可用";
            case "timeout" -> "运行或启动超时";
            case "output_limit" -> "程序输出或执行日志超过安全上限";
            case "terminated" -> "进程被终止，可能触发资源上限";
            case "compile_error" -> "编译错误";
            case "runner_error" -> "Docker 启动失败";
            case "cancelled" -> "已取消";
            default -> "程序运行出错";
        };
    }

    static int bytes(String s) { return s.getBytes(StandardCharsets.UTF_8).length; }
    static void sized(String code,boolean required) {
        if (code==null || code.isBlank()) { if (required) bad("请填写所需的 C++ 程序"); return; }
        if (bytes(code)>MAX_SOURCE || code.indexOf(0)!=-1) bad("单个程序最多 24 KB，且不能含空字节");
    }
    static void validate(Request r) {
        if (r==null || !r.reviewed()) bad("请先审查本次运行的 C++ 代码");
        if (!Set.of("compare","stress").contains(Objects.toString(r.mode(),"")) || r.files()==null) bad("运行模式或程序不完整");
        sized(r.files().generator(),true); sized(r.files().candidate(),true); sized(r.files().reference(),"compare".equals(r.mode()));
        if (r.seed()==null || r.seed()<0 || r.seed()>Integer.MAX_VALUE-100) bad("起始种子超出范围");
        if (r.extraInput()!=null && bytes(r.extraInput())>MAX_INPUT) bad("自定义输入最多 768 KiB");
        if ("compare".equals(r.mode())) {
            if (r.rounds()==null || r.rounds()<1 || r.rounds()>30 || r.size()==null || r.size()<1 || r.size()>100_000)
                bad("对拍允许 1–30 组，规模参数必须为 1–100000");
        } else {
            if (r.scales()==null || r.scales().size()<3 || r.scales().size()>5) bad("压测请填写 3–5 个从小到大的规模");
            int last=0;
            for (Integer n:r.scales()) { if(n==null || n<=last || n>100_000) bad("规模须严格递增且不超过 100000"); last=n; }
        }
        if (r.samples()!=null) {
            if (r.samples().size()>3) bad("最多附三组样例");
            for (Sample s:r.samples()) if (s==null || s.input()==null || s.expected()==null || bytes(s.input())>MAX_INPUT
                    || bytes(s.expected())>MAX_INPUT || s.input().endsWith("…") || s.expected().endsWith("…"))
                bad("不能用不完整的样例判定");
        }
    }
    private static void bad(String text) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,text); }

    private static void deleteScratch(Path root) {
        try {
            Path resolved=root.toRealPath(LinkOption.NOFOLLOW_LINKS);
            if (!resolved.getFileName().toString().startsWith("xunlian-stress-") || !resolved.getParent().equals(
                    Path.of(System.getProperty("java.io.tmpdir")).toRealPath()) || !Files.isDirectory(resolved,LinkOption.NOFOLLOW_LINKS)) return;
            try (var paths=Files.walk(resolved)) {
                for (Path p:paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        } catch(IOException ignored) { /* retain the private temporary directory if cleanup fails */ }
    }
}
