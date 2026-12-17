package cn.xunlian;

import java.util.*;

import static cn.xunlian.Models.*;

/** Read-only evidence for the practical profile. A verdict is never a diagnosis or proof of independence. */
final class PracticeProfile {
    private PracticeProfile() {}

    private static final Set<String> REJECTIONS = Set.of("WRONG_ANSWER", "TIME_LIMIT_EXCEEDED",
            "MEMORY_LIMIT_EXCEEDED", "RUNTIME_ERROR", "COMPILATION_ERROR", "PRESENTATION_ERROR",
            "IDLENESS_LIMIT_EXCEEDED", "CHALLENGED", "PARTIAL");
    private static final int TRAIL_LIMIT = 12;

    record View(List<Attempt> attempts, CodeSignals code) {}
    record Attempt(String problemId, Problem problem, long lastAt, boolean accepted,
                   int errors, List<String> trail) {}
    record CodeSignals(String analyzedAt, int files, List<Clue> clues, List<CodeWorkspaceService.TopicCount> topics) {}
    record Clue(String kind, String file, int line, String observation, int affectedFiles) {}

    static boolean judged(Submission row) {
        return row.verdict() != null && ("OK".equals(row.verdict()) || REJECTIONS.contains(row.verdict()));
    }

    // Keep only the last few relevant verdicts before the first AC. A later experiment on a solved
    // problem must not turn it back into an unsolved one. Ties are ordered by the CF submission id.
    static List<Attempt> attempts(List<Submission> rows, CoachStore store) {
        Map<String, List<Submission>> byProblem = new LinkedHashMap<>();
        for (Submission row : rows) {
            if (!judged(row)) continue;
            byProblem.computeIfAbsent(row.problemId(), ignored -> new ArrayList<>()).add(row);
        }
        List<Attempt> result = new ArrayList<>();
        byProblem.forEach((id, entries) -> {
            entries.sort(Comparator.comparingLong(Submission::createdAt).thenComparingLong(Submission::id));
            int end = 0;
            for (Submission entry : entries) {
                end++;
                if ("OK".equals(entry.verdict())) break;
            }
            Submission last = entries.get(end - 1);
            boolean accepted = "OK".equals(last.verdict());
            int errors = accepted ? end - 1 : end;
            var trail = entries.subList(Math.max(0, end - TRAIL_LIMIT), end).stream().map(Submission::verdict).toList();
            result.add(new Attempt(id, store.problem(id), last.createdAt(), accepted, errors, trail));
        });
        result.sort(Comparator.comparingLong(Attempt::lastAt).reversed().thenComparing(Attempt::problemId));
        return result;
    }

    // No source text, chat history, full directory path or topic-only matches in this projection.
    static CodeSignals code(CodeWorkspaceService.Report report) {
        if (report == null || report.folder == null || report.folder.isBlank()) return null;
        Map<String, Integer> repeats = new HashMap<>();
        for (var item : report.recurringIssues) repeats.put(item.name(), item.files());
        List<Clue> clues = report.evidence.stream()
                .filter(e -> Set.of("实现", "复杂度", "边界").contains(e.topic()) && e.line() > 0)
                .map(e -> new Clue(e.topic(), e.file(), e.line(), e.observation(), repeats.getOrDefault(e.topic(), 1)))
                .distinct().limit(8).toList();
        return new CodeSignals(report.analyzedAt, Math.max(report.scannedFiles, report.files.size()), clues,
                report.topics.stream().limit(6).toList());
    }
}
