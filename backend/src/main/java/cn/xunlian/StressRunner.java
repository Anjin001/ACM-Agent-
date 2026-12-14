package cn.xunlian;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;

interface StressRunner {
    record Readiness(boolean ready, String message) {}
    record Metrics(double elapsedMs, double cpuMs, long peakKiB) {}
    record Output(String status, String stdout, String detail, Metrics metrics) {
        boolean ok() { return "ok".equals(status); }
    }

    Readiness check();
    Output compile(Path folder, String source, BooleanSupplier cancelled) throws IOException, InterruptedException;
    Output run(Path folder, String input, BooleanSupplier cancelled) throws IOException, InterruptedException;
}
