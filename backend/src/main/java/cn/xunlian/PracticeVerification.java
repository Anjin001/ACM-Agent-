package cn.xunlian;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Comparator;
import java.util.regex.Pattern;

final class PracticeVerification {
    private static final Pattern LOOP = Pattern.compile("\\b(?:for|while)\\s*\\(");
    record Example(String input, String expected, String source, String reason) {}
    record Check(Integer line, String lineSource, String constraint, String estimate, Example candidate, Example sample, String note) {}

    private PracticeVerification() {}

    static Check build(String kind, String code, Integer ruleLine, PracticeProblemContext.Statement statement, JsonNode verification) {
        if (!"WA".equals(kind) && !"TLE".equals(kind)) return null;
        String[] lines = code.split("\\R", -1);
        int modelLine = verification == null ? -1 : verification.path("line").asInt(-1);
        Integer line = null;
        String lineSource = "";
        if (!code.isBlank() && modelLine > 0 && modelLine <= lines.length && !lines[modelLine - 1].isBlank()) {
            line = modelLine;
            lineSource = "model";
        } else if ("TLE".equals(kind)) {
            for (int i = 0; i < lines.length; i++) {
                String text = lines[i].split("//", 2)[0];
                if (LOOP.matcher(text).find()) {
                    line = i + 1;
                    lineSource = "rules";
                    break;
                }
            }
        } else if (ruleLine != null && ruleLine > 0 && ruleLine <= lines.length) {
            line = ruleLine;
            lineSource = "rules";
        }
        if ("WA".equals(kind)) {
            Example sample = statement == null ? null : statement.samples().stream()
                    .filter(s -> !s.input().isBlank() && !s.output().isBlank()
                            && !s.input().endsWith("…") && !s.output().endsWith("…"))
                    .min(Comparator.comparingInt(s -> s.input().length()))
                    .map(s -> new Example(s.input(), s.output(), statement.source(), "题面给出的样例输出；多解题以题意为准。"))
                    .orElse(null);
            String input = field(verification, "input", 350);
            String expected = field(verification, "expectedOutput", 250);
            String reason = field(verification, "reason", 250);
            Example candidate = statement != null && !input.isBlank() && !expected.isBlank() && !reason.isBlank()
                    ? new Example(input, expected, "model", reason) : null;
            String note = candidate == null && sample == null
                    ? "没有可核对的题面样例。先选一个只触发当前边界的合法输入，手算预期输出，再与实际输出对照。"
                    : "先核对输入是否合法和预期输出，再对照实际结果；这里没有运行你的代码。";
            return new Check(line, lineSource, "", "", candidate, sample, note);
        }

        String quote = field(verification, "constraintQuote", 200);
        boolean grounded = statement != null && !quote.isBlank() && quote.codePoints().anyMatch(Character::isDigit)
                && (mentions(statement.input(), quote) || mentions(statement.description(), quote));
        String estimate = grounded && "model".equals(lineSource) ? field(verification, "estimate", 300) : "";
        String note = !estimate.isBlank()
                ? "这是按代码和题面做的静态估算，不是实测耗时。请核对循环边界、测试组数和提前退出条件。"
                : line != null
                    ? "先数标出的循环每层最多进入多少次；嵌套相乘，再考虑测试组数。缺少可核对的上限或对应循环时不猜数值。"
                    : "还不能定位热点行。贴上主要的循环或递归，结合题面最大输入核对执行次数。";
        return new Check(line, lineSource, grounded ? quote : "", estimate, null, null, note);
    }

    private static boolean mentions(String text, String quote) {
        return text.replaceAll("\\s+", " ").contains(quote.replaceAll("\\s+", " "));
    }

    private static String field(JsonNode data, String name, int max) {
        if (data == null || !data.path(name).isTextual()) return "";
        String value = data.path(name).asText().strip();
        return value.length() <= max && !value.contains("\u0060\u0060\u0060") ? value : "";
    }
}
