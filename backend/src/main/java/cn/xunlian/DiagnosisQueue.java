package cn.xunlian;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.util.*;
import java.util.concurrent.*;

/** One debounced job per account and attempt. Never block the IDE, hold a DB transaction
 * across an inference, or spawn a second model request on each status poll. */
@Component
final class DiagnosisQueue {
    private final ScheduledThreadPoolExecutor pool=new ScheduledThreadPoolExecutor(2);
    private final Map<PracticeSignals.Changed,Job> jobs=new HashMap<>();
    private final long delay;

    DiagnosisQueue(@Value("${xunlian.diagnosis.delay-ms:1500}") long delay) {
        this.delay=Math.max(10,delay);
        pool.setRemoveOnCancelPolicy(true);
    }

    private static final class Job {
        ScheduledFuture<?> future;
        boolean running, dirty;
    }

    synchronized boolean active(PracticeSignals.Changed target) { return jobs.containsKey(target); }

    synchronized boolean request(PracticeSignals.Changed target,boolean changed,Runnable work) {
        if (pool.isShutdown()) return false;
        var job=jobs.get(target);
        if (job!=null) {
            if (!changed) return true;
            if (job.running) { job.dirty=true; return true; }
            if (!job.future.cancel(false)) { job.dirty=true; return true; }
        } else if (jobs.size()>=64) return false;
        schedule(target,work);
        return true;
    }

    private void schedule(PracticeSignals.Changed target,Runnable work) {
        var job=new Job();
        jobs.put(target,job);
        job.future=pool.schedule(()->{
            synchronized (this) {
                if (jobs.get(target)!=job) return;
                job.running=true;
            }
            try { work.run(); }
            finally {
                synchronized (this) {
                    jobs.remove(target,job);
                    if (job.dirty && !pool.isShutdown()) schedule(target,work);
                }
            }
        },delay,TimeUnit.MILLISECONDS);
    }

    @jakarta.annotation.PreDestroy
    synchronized void close() {
        pool.shutdownNow();
        jobs.clear();
    }
}
