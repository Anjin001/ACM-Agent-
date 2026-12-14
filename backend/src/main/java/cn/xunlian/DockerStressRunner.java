package cn.xunlian;

import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.regex.Pattern;

@Component
final class DockerStressRunner implements StressRunner {
    static final String IMAGE = "xunlian-stress:1";
    static final int RUN_OUTPUT_LIMIT = 768 * 1024;
    private static final int LOG_LIMIT = 48 * 1024;
    private static final Pattern TIME = Pattern.compile("(?m)^XUNLIAN_TIME ([0-9.]+) ([0-9.]+) ([0-9.]+) ([0-9]+)\\s*$");
    private final boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
    private final Path config;

    DockerStressRunner() throws IOException {
        config = Files.createTempDirectory("acm-docker-client-");
    }

    @PreDestroy void cleanupConfig() {
        try { Files.deleteIfExists(config); } catch (IOException ignored) { /* may contain Docker internal metadata */ }
    }

    @Override public Readiness check() {
        try {
            Raw info = invoke(List.of("version", "--format", "{{.Server.Os}}"), "", () -> false, 5);
            if (!info.success() || !info.out.strip().equals("linux"))
                return new Readiness(false, "Docker 的 Linux 引擎未就绪。请启动 Docker Desktop，使用 Linux 容器。");
            Raw image = invoke(List.of("image","inspect","--format","{{json .Config.Labels}}",IMAGE),
                    "", () -> false, 5);
            if (!image.success() || !image.out.replaceAll("\\s+","").contains("\"org.xunlian.runner\":\"1\""))
                return new Readiness(false, "缺少隔离镜像。在项目目录运行：docker build -t xunlian-stress:1 scripts/stress-runner");
            return new Readiness(true, "隔离运行环境可用");
        } catch (IOException e) {
            return new Readiness(false, "找不到可用的 Docker。不会回退到宿主机运行。");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Readiness(false, "运行环境检查被中断");
        }
    }

    @Override public Output compile(Path folder, String source, BooleanSupplier cancelled) throws IOException, InterruptedException {
        Files.createDirectories(folder);
        if (Files.getFileStore(folder).supportsFileAttributeView("posix"))
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwxrwxrwx"));
        Files.writeString(folder.resolve("entry.cpp"), source, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        var args = List.of("22s","/usr/bin/g++","-std=c++17","-O2","-pipe","/work/entry.cpp","-o","/work/program");
        Raw raw = container(folder, false, "/usr/bin/timeout", args, "", cancelled, 32);
        if (!raw.success()) return failure(raw, "compile_error");
        Path binary = folder.resolve("program");
        if (!Files.isRegularFile(binary, LinkOption.NOFOLLOW_LINKS) || Files.size(binary) > 12L * 1024 * 1024)
            return new Output("compile_error","","编译未生成可用的可执行文件",null);
        return new Output("ok","","",null);
    }

    @Override public Output run(Path folder, String input, BooleanSupplier cancelled) throws IOException, InterruptedException {
        var args = List.of("-f","XUNLIAN_TIME %e %U %S %M","/usr/bin/timeout","-k","1s","5s","/bin/sh","-c","exec /work/program 2>/dev/null");
        Raw raw = container(folder, true, "/usr/bin/time", args, input, cancelled, 15);
        if (!raw.success()) return failure(raw, raw.exit == 124 ? "timeout" : raw.exit == 137 ? "terminated" : "runtime_error");
        var m = TIME.matcher(raw.err);
        Metrics metrics = m.find() ? new Metrics(Double.parseDouble(m.group(1))*1000,
                (Double.parseDouble(m.group(2))+Double.parseDouble(m.group(3)))*1000, Long.parseLong(m.group(4))) : null;
        return new Output("ok", raw.out, "", metrics);
    }

    private Raw container(Path folder, boolean readonly, String entrypoint, List<String> after, String input,
                          BooleanSupplier cancelled, int seconds) throws IOException, InterruptedException {
        if (cancelled.getAsBoolean()) return new Raw(-1,"","","cancelled");
        String name = "xunlian-stress-" + UUID.randomUUID();
        String mount = "type=bind,source="+folder.toAbsolutePath()+",target=/work"+(readonly?",readonly":"");
        if (folder.toString().contains(",") || folder.toString().contains("\n"))
            throw new IOException("系统临时目录不能含逗号或换行");
        var args = new ArrayList<>(List.of("run","--rm","--pull=never","-i","--name",name,"--network=none",
                "--read-only","--cap-drop=ALL","--security-opt=no-new-privileges","--user=65534:65534",
                "--pids-limit=32","--memory=256m","--memory-swap=256m","--cpus=1",
                "--ulimit","nofile=64:64","--ulimit","fsize=16777216:16777216",
                "--tmpfs","/tmp:rw,nosuid,nodev,size=64m","--env","LC_ALL=C","--mount",mount,
                "--entrypoint",entrypoint,IMAGE));
        args.addAll(after);
        try {
            return invoke(args,input,cancelled,seconds,readonly ? RUN_OUTPUT_LIMIT : LOG_LIMIT);
        } finally {
            cleanupContainer(name);
        }
    }

    private void cleanupContainer(String name) {
        try {
            Process p = builder(List.of("rm","-f",name)).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (IOException ignored) { /* engine offline; inner timeout still bounds the container */ }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private ProcessBuilder builder(List<String> args) {
        String binary = windows
                ? Paths.get(System.getenv().getOrDefault("ProgramFiles","C:\\Program Files"),"Docker","Docker","resources","bin","docker.exe").toString()
                : "/usr/bin/docker";
        String host = windows ? "npipe:////./pipe/dockerDesktopLinuxEngine" : "unix:///var/run/docker.sock";
        var command = new ArrayList<>(List.of(binary, "--config",config.toString(),"--host",host));
        command.addAll(args);
        ProcessBuilder p = new ProcessBuilder(command);
        Map<String,String> env=p.environment();
        env.keySet().removeIf(key -> !Set.of("PATH","PATHEXT","SYSTEMROOT","WINDIR","TEMP","TMP","HOME","USERPROFILE","SYSTEMDRIVE")
                .contains(key.toUpperCase(Locale.ROOT)));
        return p;
    }

    private record Raw(int exit, String out, String err, String stop) {
        boolean success() { return exit == 0 && stop == null; }
    }

    private static Output failure(Raw r, String fallback) {
        String status = r.stop == null ? fallback : r.stop;
        String detail = r.err.replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]","").strip();
        if (detail.length() > 2400) detail = detail.substring(0,2400);
        if (r.exit == 125 && r.stop == null) status = "runner_error";
        return new Output(status, r.out, detail, null);
    }

    private Raw invoke(List<String> args, String input, BooleanSupplier cancelled, int seconds)
            throws IOException, InterruptedException {
        return invoke(args,input,cancelled,seconds,LOG_LIMIT);
    }

    private Raw invoke(List<String> args, String input, BooleanSupplier cancelled, int seconds, int limit)
            throws IOException, InterruptedException {
        Process p = builder(args).start();
        var full = new AtomicBoolean(false);
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        Thread stdout = pump(p.getInputStream(),out,full,limit);
        Thread stderr = pump(p.getErrorStream(),err,full,LOG_LIMIT);
        Thread writer = new Thread(() -> {
            try (var stream = p.getOutputStream()) { stream.write(input.getBytes(StandardCharsets.UTF_8)); }
            catch (IOException ignored) { /* process can legitimately exit without reading input */ }
        },"acm-stress-stdin");
        writer.setDaemon(true);
        writer.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        String stop=null;
        try {
            while (!p.waitFor(100,TimeUnit.MILLISECONDS)) {
                if (cancelled.getAsBoolean()) { stop="cancelled"; break; }
                if (full.get()) { stop="output_limit"; break; }
                if (System.nanoTime() >= deadline) { stop="timeout"; break; }
            }
        } finally {
            if (p.isAlive()) { p.destroyForcibly(); p.waitFor(1,TimeUnit.SECONDS); }
        }
        stdout.join(1200); stderr.join(1200); writer.join(100);
        if (full.get() && stop==null) stop="output_limit";
        return new Raw(p.isAlive() ? -1 : p.exitValue(),out.toString(StandardCharsets.UTF_8),err.toString(StandardCharsets.UTF_8),stop);
    }

    private static Thread pump(InputStream source,ByteArrayOutputStream dest,AtomicBoolean full,int limit) {
        Thread t=new Thread(() -> {
            byte[] buf=new byte[4096];
            try(source) {
                for (int n; (n=source.read(buf))!=-1;) {
                    int left=limit-dest.size();
                    if (left>0) dest.write(buf,0,Math.min(left,n));
                    if (n>left) { full.set(true); break; }
                }
            } catch(IOException ignored) { /* process may have been killed on limit */ }
        },"acm-stress-output");
        t.setDaemon(true);
        t.start();
        return t;
    }
}
