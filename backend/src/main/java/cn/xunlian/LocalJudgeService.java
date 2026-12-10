package cn.xunlian;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import static cn.xunlian.Models.Account;
import static cn.xunlian.Models.SourceFile;
import static cn.xunlian.SessionSupport.bad;

@Service
public class LocalJudgeService {
    private static final Logger LOG = LoggerFactory.getLogger(LocalJudgeService.class);
    private static final int OUTPUT_LIMIT = 64 * 1024;
    private static final int COMPILE_LIMIT_MS = 15000;
    private static final boolean WINDOWS = File.separatorChar == '\\';
    private static final DateTimeFormatter TIMESTAMP = new DateTimeFormatterBuilder().appendInstant(9).toFormatter();
    private static final Set<String> CHILD_ENV = Set.of("PATH", "SYSTEMROOT", "WINDIR", "COMSPEC", "PATHEXT");

    public record Status(boolean available, String compiler, String version, String standard, boolean localhostOnly) {}
    public record TestCase(String input, String expectedOutput) {}
    public record RunRequest(String code, String language, String problemId, String taskId,
                             Integer timeLimitMs, List<TestCase> cases) {}
    public record CaseResult(int caseNumber, String verdict, String stdout, String stderr, int timeMs,
                             Integer exitCode, String message, boolean outputTruncated) {}
    public record RunResult(String verdict, String compileOutput, List<CaseResult> cases,
                            int maxTimeMs, int passedCount, int totalCount) {}
    public record StressRequest(String bruteCode, String fastCode, String generatorCode, String problemId,
                                Integer rounds, Integer timeLimitMs) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record StressResult(String verdict, int roundsCompleted, int totalRounds, String failedProgram,
                               String compileOutput, String failingInput, String bruteOutput, String fastOutput,
                               Integer fastTimeMs, Integer bruteTimeMs, String diagnosis, String engine) {}
    public record HistoryEntry(String id, String mode, String problemId, String taskId, String verdict,
                               String summary, int elapsedMs, String createdAt) {}

    private record Compiler(Path path, String version) {}
    private record Compilation(Path binary, String error) {}
    private record Counterexample(String verdict, int round, String program, String input, Execution brute, Execution fast) {}
    private record Execution(int exitCode, boolean timedOut, int timeMs, Capture stdout, Capture stderr) {
        String failure() {
            if (timedOut) return "TLE";
            return exitCode == 0 ? null : "RE";
        }
    }

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final CoachStore store;
    private final CoachMemory memory;
    private final CodeReviewer reviewer;
    private final AiCoach ai;
    private final String compilerOverride;
    private volatile Optional<Compiler> compiler;

    public LocalJudgeService(JdbcTemplate db, TransactionTemplate tx, CoachStore store, CoachMemory memory,
                             CodeReviewer reviewer, AiCoach ai, @Value("${xunlian.judge.compiler:}") String compilerOverride) {
        this.db = db;
        this.tx = tx;
        this.store = store;
        this.memory = memory;
        this.reviewer = reviewer;
        this.ai = ai;
        this.compilerOverride = compilerOverride.strip();
    }

    public Status status() {
        return compiler().map(found -> new Status(true, found.path.toString(), found.version, "C++17", true))
                .orElseGet(() -> new Status(false, "", "", "C++17", true));
    }

    public RunResult run(Account account, RunRequest request) {
        validateCode(request.code, "提交代码");
        validateId(request.problemId);
        validateId(request.taskId);
        if (request.language != null && !"cpp17".equals(request.language)) bad("仅支持 cpp17");
        int limit = inRange(request.timeLimitMs, 2000, 200, 5000, "限时必须在 200～5000 毫秒之间");
        if (request.cases == null || request.cases.isEmpty() || request.cases.size() > 20) bad("需要 1～20 组测试");
        for (TestCase test : request.cases) {
            if (test == null || test.input == null || bytes(test.input).length > OUTPUT_LIMIT) {
                bad("每组输入必须提供且最多 64KB");
            }
        }

        long started = System.nanoTime();
        RunResult result = inTempDirectory((dir, found) -> runCases(dir, found, request, limit));
        record(account.id(), "run", request.problemId, request.taskId, result.verdict,
                "本地判题 " + result.verdict + "，通过 " + result.passedCount + "/" + result.totalCount + " 组", started);
        return result;
    }

    private RunResult runCases(Path dir, Compiler found, RunRequest request, int limit) throws IOException, InterruptedException {
        Compilation program = compile(dir, found, "submission", request.code);
        int total = request.cases.size();
        if (program.error != null) return new RunResult("CE", program.error, List.of(), 0, 0, total);

        List<CaseResult> results = new ArrayList<>();
        int passed = 0;
        int maxTime = 0;
        boolean ran = false;
        String firstFailure = null;
        for (TestCase test : request.cases) {
            Execution execution = execute(dir, found, List.of(program.binary.toString()), bytes(test.input), limit, false);
            String output = execution.stdout.text();
            String verdict = execution.failure();
            String message = "";
            if ("TLE".equals(verdict)) {
                message = "运行超过 " + limit + " 毫秒";
            } else if ("RE".equals(verdict)) {
                message = "进程退出码 " + execution.exitCode;
            } else if (test.expectedOutput == null || test.expectedOutput.isBlank()) {
                verdict = "RAN";
                ran = true;
            } else {
                message = difference(test.expectedOutput, output);
                if (message.isEmpty() && execution.stdout.truncated) message = "标准输出超过 64KB，无法完整比对";
                verdict = message.isEmpty() ? "AC" : "WA";
            }
            if ("AC".equals(verdict)) passed++;
            if (firstFailure == null && !"AC".equals(verdict) && !"RAN".equals(verdict)) firstFailure = verdict;
            maxTime = Math.max(maxTime, execution.timeMs);
            results.add(new CaseResult(results.size() + 1, verdict, output, execution.stderr.text(), execution.timeMs,
                    execution.timedOut ? null : execution.exitCode, message, execution.stdout.truncated || execution.stderr.truncated));
        }
        String verdict = firstFailure != null ? firstFailure : ran ? "RAN" : "AC";
        return new RunResult(verdict, "", results, maxTime, passed, total);
    }

    public StressResult stress(Account account, StressRequest request) {
        validateCode(request.bruteCode, "暴力程序");
        validateCode(request.fastCode, "快速程序");
        validateCode(request.generatorCode, "生成器");
        validateId(request.problemId);
        int rounds = inRange(request.rounds, 50, 1, 200, "对拍轮数必须在 1～200 之间");
        int limit = inRange(request.timeLimitMs, 1500, 200, 5000, "限时必须在 200～5000 毫秒之间");

        long started = System.nanoTime();
        StressResult result = inTempDirectory((dir, found) -> stressRounds(dir, found, account, request, rounds, limit));
        String stage = result.failedProgram == null ? "" : "（" + result.failedProgram + "）";
        record(account.id(), "stress", request.problemId, null, result.verdict,
                "对拍 " + result.verdict + stage + "，执行 " + result.roundsCompleted + "/" + rounds + " 轮", started);
        return result;
    }

    private StressResult stressRounds(Path dir, Compiler found, Account account, StressRequest request, int rounds, int limit)
            throws IOException, InterruptedException {
        Map<String, Path> programs = new HashMap<>();
        // The order also determines which compiler error is reported first.
        List<String> names = List.of("brute", "fast", "generator");
        List<String> sources = List.of(request.bruteCode, request.fastCode, request.generatorCode);
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            Compilation program = compile(dir, found, name, sources.get(i));
            if (program.error != null) {
                return new StressResult("CE", 0, rounds, name, program.error, null, null, null, null, null, null, null);
            }
            programs.put(name, program.binary);
        }
        for (int round = 1; round <= rounds; round++) {
            String seed = Long.toString(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
            Execution generator = execute(dir, found, List.of(programs.get("generator").toString(), seed),
                    bytes(seed + "\n"), limit, false);
            String input = generator.stdout.text();
            if (generator.failure() != null || generator.stdout.truncated) {
                return referenceFailure(generator, "generator", round, rounds, input);
            }
            Execution brute = execute(dir, found, List.of(programs.get("brute").toString()), generator.stdout.bytes(), limit, false);
            if (brute.failure() != null || brute.stdout.truncated) {
                return referenceFailure(brute, "brute", round, rounds, input);
            }
            Execution fast = execute(dir, found, List.of(programs.get("fast").toString()), generator.stdout.bytes(), limit, false);
            String verdict = fast.failure();
            if (verdict == null && (fast.stdout.truncated || !difference(brute.stdout.text(), fast.stdout.text()).isEmpty())) {
                verdict = "WA";
            }
            if (verdict != null) {
                return diagnose(account, request.fastCode, rounds, new Counterexample(verdict, round, "fast", input, brute, fast));
            }
        }
        return new StressResult("AC", rounds, rounds, null, null, null, null, null, null, null,
                "全部 " + rounds + " 组随机数据对拍一致，未发现反例。", "rules");
    }

    private StressResult referenceFailure(Execution execution, String program, int round, int rounds, String input) {
        String verdict = execution.failure() == null ? "RE" : execution.failure();
        String name = "generator".equals(program) ? "生成器" : "暴力程序";
        String detail = execution.timedOut ? "运行超时" : execution.exitCode != 0 ? "退出码 " + execution.exitCode : "标准输出超过 64KB";
        return new StressResult(verdict, round, rounds, program, null, input,
                "brute".equals(program) ? execution.stdout.text() : null, null, null,
                "brute".equals(program) ? execution.timeMs : null,
                name + detail + "，请先修正该程序后再对拍。", "rules");
    }

    private StressResult diagnose(Account account, String fastCode, int rounds, Counterexample failure) {
        SourceFile source = new SourceFile();
        source.name = "fast.cpp";
        source.content = fastCode;
        List<String> findings = reviewer.rules(List.of(source)).stream().limit(3)
                .map(item -> "第 " + item.line + " 行：" + item.message + "。" + item.suggestion).toList();
        String brute = failure.brute.stdout.text();
        String fast = failure.fast.stdout.text();
        String model = ai.diagnoseStress(account, Map.of("verdict", failure.verdict,
                "testInput", clip(failure.input, 4000), "bruteOutput", clip(brute, 3000),
                "fastOutput", clip(fast, 3000), "fastCode", clip(fastCode, 8000), "staticFindings", findings));
        String diagnosis = model.isBlank() ? ruleDiagnosis(failure, brute, fast, fastCode) : model;
        if (!findings.isEmpty()) diagnosis += "\n静态检查：" + String.join("\n", findings);
        return new StressResult(failure.verdict, failure.round, rounds, failure.program, null, failure.input, brute, fast,
                failure.fast.timeMs, failure.brute.timeMs, diagnosis, model.isBlank() ? "rules" : "model");
    }

    private String ruleDiagnosis(Counterexample failure, String brute, String fast, String fastCode) {
        String detail = switch (failure.verdict) {
            case "TLE" -> "快速程序超时，检查循环退出条件与实际复杂度。";
            case "RE" -> "快速程序退出码 " + failure.fast.exitCode + "，沿反例检查数组越界、除零和递归深度。";
            default -> {
                String diff = difference(brute, fast);
                yield diff.isEmpty() ? "快速程序标准输出超过 64KB，检查输出循环的退出条件。" : diff + "。";
            }
        };
        String stripped = failure.input.strip();
        String first = stripped.split("\\s+", 2)[0];
        String focus = switch (first) {
            case "" -> "反例输入为空，检查读取失败后的初始化与退出分支。";
            case "0", "1" -> "反例首项为 " + first + "，若它是规模，手推空集或单元素分支，检查首尾下标与循环是否执行。";
            default -> "反例有 " + failure.input.lines().count() + " 行，首项为「" + clip(first, 30)
                    + "」，按题意确认规模与读入项数，再逐步比较中间状态。";
        };
        if (fastCode.matches("(?s).*\\bint\\s+\\w+.*")) {
            focus += "检查 int 中间值，特别是乘法、累加和移位是否需要在运算前提升到 long long。";
        }
        return detail + focus;
    }

    public List<HistoryEntry> history(long userId) {
        return db.query("""
                SELECT id,mode,problem_id,task_id,verdict,summary,elapsed_ms,created_at
                FROM judge_runs WHERE user_id=? ORDER BY created_at DESC,id DESC LIMIT 15
                """, (rs, row) -> new HistoryEntry(rs.getString("id"), rs.getString("mode"), rs.getString("problem_id"),
                rs.getString("task_id"), rs.getString("verdict"), rs.getString("summary"), rs.getInt("elapsed_ms"),
                rs.getString("created_at")), userId);
    }

    private void record(long userId, String mode, String problemId, String taskId, String verdict, String summary, long started) {
        tx.executeWithoutResult(status -> {
            // The workspace lock serializes this write with ephemeral demo deletion.
            store.lockWorkspace(userId);
            db.update("""
                    INSERT INTO judge_runs(id,user_id,mode,problem_id,task_id,verdict,summary,elapsed_ms,created_at)
                    VALUES(?,?,?,?,?,?,?,?,?)
                    """, UUID.randomUUID().toString(), userId, mode, problemId, taskId, verdict, summary,
                    elapsed(started), TIMESTAMP.format(Instant.now()));
            memory.event(userId, "judge", summary);
        });
    }

    private Compilation compile(Path dir, Compiler found, String name, String code) throws IOException, InterruptedException {
        String sourceName = name + ".cpp";
        Path binary = dir.resolve(name + (WINDOWS ? ".exe" : ""));
        Files.writeString(dir.resolve(sourceName), code, StandardCharsets.UTF_8);
        Execution result = execute(dir, found, List.of(found.path.toString(), "-std=c++17", "-O2", "-pipe",
                sourceName, "-o", binary.getFileName().toString()), new byte[0], COMPILE_LIMIT_MS, true);
        if (result.failure() == null && Files.isRegularFile(binary)) return new Compilation(binary, null);
        String output = result.stdout.text();
        if (result.timedOut) output = "编译超过 15 秒\n" + output;
        return new Compilation(null, clip(output.isBlank() ? "编译器未生成可执行文件" : output, 4000));
    }

    private Execution execute(Path dir, Compiler found, List<String> command, byte[] input, int timeout, boolean mergeError)
            throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(mergeError);
        if (dir != null) builder.directory(dir.toFile());
        Map<String, String> env = builder.environment();
        env.keySet().removeIf(key -> !CHILD_ENV.contains(key.toUpperCase(Locale.ROOT)));
        String pathKey = env.keySet().stream().filter("PATH"::equalsIgnoreCase).findFirst().orElse("PATH");
        String path = Objects.toString(env.get(pathKey), "");
        env.put(pathKey, found.path.getParent() + (path.isEmpty() ? "" : File.pathSeparator + path));
        if (dir != null) {
            env.put("TEMP", dir.toString());
            env.put("TMP", dir.toString());
            env.put("TMPDIR", dir.toString());
        }
        long started = System.nanoTime();
        Process process = builder.start();
        Capture stdout = new Capture();
        Capture stderr = new Capture();
        CountDownLatch drained = new CountDownLatch(mergeError ? 1 : 2);
        drain(process.getInputStream(), stdout, drained);
        if (!mergeError) drain(process.getErrorStream(), stderr, drained);
        startPipe("judge-stdin", () -> {
            try (var stdin = process.getOutputStream()) {
                stdin.write(input);
            } catch (IOException ignored) {
                // A program can exit before consuming its entire input.
            }
        });
        try {
            boolean exited = process.waitFor(timeout, TimeUnit.MILLISECONDS);
            int time = elapsed(started);
            if (!exited) stop(process);
            drained.await(1, TimeUnit.SECONDS);
            return new Execution(exited ? process.exitValue() : -1, !exited, time, stdout, stderr);
        } finally {
            if (process.isAlive()) stop(process);
        }
    }

    private static void stop(Process process) {
        List<ProcessHandle> children = process.descendants().toList();
        children.forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            process.waitFor(500, TimeUnit.MILLISECONDS);
            if (!children.isEmpty()) {
                var exits = children.stream().map(ProcessHandle::onExit).toArray(java.util.concurrent.CompletableFuture[]::new);
                java.util.concurrent.CompletableFuture.allOf(exits).get(500, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ignored) {
            // The temp-directory cleanup retries any files still held by the OS.
        }
    }

    private static void drain(InputStream stream, Capture capture, CountDownLatch drained) {
        startPipe("judge-output", () -> {
            try (stream) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = stream.read(buffer)) != -1) capture.add(buffer, count);
            } catch (IOException ignored) {
                // Terminating a process can close its output pipes during a read.
            } finally {
                drained.countDown();
            }
        });
    }

    private static void startPipe(String name, Runnable task) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        thread.start();
    }

    private static final class Capture {
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        private volatile boolean truncated;

        void add(byte[] buffer, int count) {
            int accepted = Math.min(count, OUTPUT_LIMIT - output.size());
            output.write(buffer, 0, accepted);
            if (accepted < count) truncated = true;
        }

        byte[] bytes() { return output.toByteArray(); }
        String text() { return output.toString(StandardCharsets.UTF_8); }
    }

    private Optional<Compiler> compiler() {
        if (compiler != null) return compiler;
        synchronized (this) {
            if (compiler != null) return compiler;
            for (Path path : compilerCandidates()) {
                try {
                    Compiler candidate = new Compiler(path, "");
                    Execution probe = execute(null, candidate, List.of(path.toString(), "--version"), new byte[0], 2500, true);
                    String version = probe.stdout.text().lines().findFirst().orElse("").strip();
                    if (probe.failure() == null && !version.isBlank()) return compiler = Optional.of(new Compiler(path, version));
                } catch (IOException ignored) {
                    // Try the next installation.
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return Optional.empty();
                }
            }
            return compiler = Optional.empty();
        }
    }

    private Set<Path> compilerCandidates() {
        Set<Path> candidates = new LinkedHashSet<>();
        if (!compilerOverride.isEmpty()) addCandidate(candidates, compilerOverride);
        List<String> names = compilerOverride.isEmpty() ? List.of("g++", "clang++") : List.of(compilerOverride);
        String path = Objects.toString(System.getenv("PATH"), "");
        for (String name : names) {
            // A configured absolute path is handled directly, while a bare name is resolved on PATH.
            if (name.contains("/") || name.contains("\\")) continue;
            for (String dir : path.split(Pattern.quote(File.pathSeparator))) {
                if (!dir.isBlank()) addCandidate(candidates, dir.replace("\"", "") + File.separator + executable(name));
            }
        }
        if (WINDOWS && compilerOverride.isEmpty()) {
            for (String dir : List.of("C:/msys64/ucrt64/bin", "C:/msys64/mingw64/bin", "C:/msys64/clang64/bin",
                    "C:/mingw64/bin", "C:/MinGW/bin", "C:/Program Files/LLVM/bin")) {
                for (String name : names) addCandidate(candidates, dir + "/" + executable(name));
            }
            for (String root : List.of("ProgramFiles", "ProgramFiles(x86)")) {
                String installed = System.getenv(root);
                if (installed == null) continue;
                try (var dirs = Files.newDirectoryStream(Path.of(installed, "JetBrains"))) {
                    for (Path dir : dirs) {
                        addCandidate(candidates, dir.resolve("bin/mingw/bin/g++.exe").toString());
                    }
                } catch (IOException ignored) {
                    // JetBrains is optional.
                }
            }
        }
        return candidates;
    }

    private static String executable(String name) {
        return WINDOWS && !name.toLowerCase(Locale.ROOT).endsWith(".exe") ? name + ".exe" : name;
    }

    private static void addCandidate(Set<Path> candidates, String path) {
        try {
            Path file = Path.of(path).toAbsolutePath().normalize();
            if (Files.isRegularFile(file)) candidates.add(file);
        } catch (InvalidPathException ignored) {
            // Ignore malformed PATH entries.
        }
    }

    @FunctionalInterface
    private interface TempWork<T> {
        T run(Path directory, Compiler compiler) throws IOException, InterruptedException;
    }

    private <T> T inTempDirectory(TempWork<T> work) {
        Compiler found = compiler().orElseThrow(() -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "未找到可用的 g++ 或 clang++ 编译器"));
        Path dir = null;
        try {
            dir = Files.createTempDirectory("xunlian-judge-");
            dir = dir.toRealPath();
            return work.run(dir, found);
        } catch (IOException ex) {
            LOG.warn("Local judge process or workspace failed", ex);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "本地判题进程启动或读写失败");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "本地判题已中断");
        } finally {
            if (dir != null) cleanup(dir);
        }
    }

    private static void cleanup(Path dir) {
        IOException failure = null;
        for (int attempt = 0; attempt < 4 && Files.exists(dir, LinkOption.NOFOLLOW_LINKS); attempt++) {
            try {
                Files.walkFileTree(dir, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attrs) throws IOException {
                        if (!path.toRealPath().equals(path)) {
                            Files.delete(path);
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path path, BasicFileAttributes attrs) throws IOException {
                        Files.deleteIfExists(path);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path path, IOException error) throws IOException {
                        if (error != null) throw error;
                        Files.deleteIfExists(path);
                        return FileVisitResult.CONTINUE;
                    }
                });
                return;
            } catch (IOException ex) {
                failure = ex;
                try {
                    Thread.sleep(75);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) LOG.warn("Could not remove judge temp directory {}", dir, failure);
    }

    private static String difference(String expected, String actual) {
        List<String> left = normalized(expected);
        List<String> right = normalized(actual);
        for (int i = 0; i < Math.max(left.size(), right.size()); i++) {
            String a = i < left.size() ? left.get(i) : null;
            String b = i < right.size() ? right.get(i) : null;
            if (!Objects.equals(a, b)) {
                return "第 " + (i + 1) + " 行不同：期望 " + showLine(a) + "，实际 " + showLine(b);
            }
        }
        return "";
    }

    private static String showLine(String line) {
        return line == null ? "（无此行）" : "「" + clip(line, 160) + "」";
    }

    private static List<String> normalized(String text) {
        List<String> lines = text.lines().map(String::stripTrailing).toList();
        int end = lines.size();
        while (end > 0 && lines.get(end - 1).isEmpty()) end--;
        return lines.subList(0, end);
    }

    private static int inRange(Integer value, int fallback, int min, int max, String message) {
        int number = value == null ? fallback : value;
        if (number < min || number > max) bad(message);
        return number;
    }

    private static void validateCode(String code, String label) {
        if (code == null || code.isEmpty() || code.length() > 60000) bad(label + "需要 1～60000 个字符");
    }

    private static void validateId(String id) {
        if (id != null && id.length() > 64) bad("题目或任务编号最多 64 个字符");
    }

    private static int elapsed(long started) {
        return (int) Math.min(Integer.MAX_VALUE, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
    }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private static String clip(String value, int limit) { return value.substring(0, Math.min(value.length(), limit)); }
}
