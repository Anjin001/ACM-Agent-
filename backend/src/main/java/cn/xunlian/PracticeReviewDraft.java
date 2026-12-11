package cn.xunlian;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class PracticeReviewDraft {
    private PracticeReviewDraft() {}

    record Evidence(int reports, int hints, int submissions, Map<String, Long> verdictCounts, List<String> recentVerdicts) {
        boolean empty() { return reports == 0 && hints == 0 && submissions == 0; }
    }
    record Draft(String engine, Evidence evidence, String mistakeNote, String nextCheck) {}

    static Evidence evidence(PracticeController.Practice practice, List<Models.Submission> rows) {
        var counts = new LinkedHashMap<String, Long>();
        var verdicts = rows.stream().map(row -> verdict(row.verdict())).toList();
        verdicts.forEach(v -> counts.merge(v, 1L, Long::sum));
        return new Evidence(practice.reports.size(), practice.hints.size(), rows.size(), counts,
                List.copyOf(verdicts.subList(Math.max(0, verdicts.size() - 8), verdicts.size())));
    }

    static String verdict(String raw) {
        return switch (Objects.toString(raw, "")) {
            case "OK" -> "AC";
            case "WRONG_ANSWER" -> "WA";
            case "TIME_LIMIT_EXCEEDED" -> "TLE";
            case "MEMORY_LIMIT_EXCEEDED" -> "MLE";
            case "RUNTIME_ERROR" -> "RE";
            case "COMPILATION_ERROR" -> "CE";
            case "TESTING", "PENDING", "SUBMITTED", "" -> "待判";
            default -> "其他判定";
        };
    }

    static Draft workingDraft(String engine, Evidence evidence, PracticeController.Practice practice) {
        if (evidence.empty()) return new Draft("no_evidence", evidence, "", "");
        String lastError = "";
        for (String v : evidence.recentVerdicts()) {
            if (List.of("WA", "TLE", "MLE", "RE", "CE").contains(v)) lastError = v;
        }
        final String target = lastError;
        var matching = practice.reports.stream().filter(r -> target.isEmpty() || target.equals(r.kind()))
                .filter(r -> !"statement".equals(r.kind())).findFirst().orElse(null);
        String finding = matching == null ? "" : matching.diagnosis();
        String check = matching == null ? "" : matching.nextCheck();
        String note;
        if (!target.isEmpty()) {
            note = "这次提交出现了 " + target + "（" + evidence.verdictCounts().get(target) + " 次）。判题只说明现象，具体原因未确认。";
            if (!finding.isBlank()) note += " 陪练待验证的线索：" + finding;
            if (check.isBlank()) check = switch (target) {
                case "WA" -> "写一个最小边界输入，手算预期输出；记录程序输出和第一处不一致的变量。";
                case "TLE" -> "取题目允许的最大输入，数最内层操作执行多少次，再据此估算时间复杂度。";
                case "MLE" -> "按最大输入规模算出最大容器的元素数和总字节数，与题目内存限制比较。";
                case "RE" -> "用最小和最大合法下标手推访问范围，核对空容器、空输入与越界分支。";
                default -> "先看编译器报告的第一条错误，对照该行的类型、声明和评测语言标准。";
            };
        } else if (matching != null) {
            note = "陪练留下的待验证线索：" + finding;
        } else if (evidence.verdictCounts().containsKey("AC")) {
            note = "本次有 AC，现有记录不足以确认是否有其他卡点。";
            check = "不看原实现，用一句话写下关键条件，再手推一个原样例没覆盖的边界输入。";
        } else if (evidence.reports() > 0 || evidence.hints() > 0) {
            note = "本次有题面讲解或提示，但没有足够证据确认具体失误。";
            check = "先用自己的话写下输入和输出，再做一个最小合法样例并写出期望结果。";
        } else {
            note = "已看到提交，但没有足够证据确认具体失误。";
            check = "等判题结果出来后同步提交，再针对最先出现的结果写一个最小检查用例。";
        }
        return new Draft(engine, evidence, note.length() > 400 ? note.substring(0, 399) + "…" : note, check);
    }

    static List<Map<String, String>> modelReports(PracticeController.Practice practice) {
        return practice.reports.stream().limit(10)
                .map(r -> Map.of("kind", r.kind(), "source", r.engine(), "observation", r.diagnosis(), "check", r.nextCheck()))
                .toList();
    }
}
