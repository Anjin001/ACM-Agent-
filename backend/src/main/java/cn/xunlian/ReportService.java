package cn.xunlian;

import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static cn.xunlian.Models.*;
import static cn.xunlian.SessionSupport.bad;

@Service
public class ReportService {
    private final CoachStore store;
    private final ProfileModeler modeler;
    private final UtilityModeler utility;
    private final ReviewScheduleService reviews;
    private final AtCoderService atcoder;
    private final AiCoach ai;
    private final PromptTemplates prompts;
    private final Clock clock;

    public ReportService(CoachStore store, ProfileModeler modeler, UtilityModeler utility, ReviewScheduleService reviews,
                         AtCoderService atcoder, AiCoach ai, PromptTemplates prompts, Clock clock) {
        this.store = store;
        this.modeler = modeler;
        this.utility = utility;
        this.reviews = reviews;
        this.atcoder = atcoder;
        this.ai = ai;
        this.prompts = prompts;
        this.clock = clock;
    }

    public record Radar(String area, Integer level, double independentRate, int samples) {}
    public record ReviewStats(int dueCount, int masteredCount) {}
    public record MistakeSummary(Map<String, Integer> causeCounts, List<AbilityDetails.Mistake> recurringMistakes) {}

    public static class Growth {
        public String period;
        public String generatedAt;
        public String learnerName;
        public int trainingLevel;
        public int solvedCount;
        public int cfSolvedTotal;
        public int atcoderSolvedTotal;
        public int trainedMinutes;
        public double independentRate;
        public double utilityDelta;
        public List<UtilityBucket> utilityTrend;
        public List<Radar> topicRadar;
        public MistakeSummary mistakeSummary;
        public ReviewStats reviewStats;
        public List<String> highlights;
        public List<String> nextFocus;
        public String coachSummary;
        public String markdown;
    }

    public Growth growth(Account account, String period) {
        if (!Set.of("weekly", "monthly").contains(period)) bad("请选择周报或月报");
        int days = "weekly".equals(period) ? 7 : 30;
        long userId = account.id();
        Instant now = clock.instant();
        Instant start = now.minus(days, ChronoUnit.DAYS);
        Workspace workspace = store.snapshot(userId).workspace();
        Workspace current = scope(workspace, start, now.plusNanos(1));
        Workspace previous = scope(workspace, start.minus(days, ChronoUnit.DAYS), start);
        List<Problem> problems = store.problems();

        Growth result = new Growth();
        result.period = period;
        result.generatedAt = now.toString();
        result.learnerName = workspace.profile.name;
        result.trainingLevel = Planner.trainingLevel(workspace);
        Map<String, long[]> cfAccepted = store.acceptedStats(userId, workspace.profile.handle);
        Set<String> cfNew = new HashSet<>();
        cfAccepted.forEach((problem, dates) -> {
            if (dates[0] >= start.getEpochSecond() && dates[0] <= now.getEpochSecond()) cfNew.add(problem);
        });
        Set<String> atcoderNew = atcoder.newSolves(userId, start.getEpochSecond(), now.getEpochSecond());
        Set<String> solved = new HashSet<>(cfNew);
        current.feedback.stream().filter(item -> item.problemId != null && Set.of("independent", "editorial").contains(Objects.toString(item.outcome, "")))
                .forEach(item -> solved.add(item.problemId));
        result.solvedCount = solved.size() + atcoderNew.size();
        result.cfSolvedTotal = cfAccepted.size();
        result.atcoderSolvedTotal = atcoder.solvedTotal(userId);
        result.trainedMinutes = TrainingStats.minutes(current.feedback);
        result.independentRate = TrainingStats.independentRate(current.feedback);
        UtilitySummary currentUtility = utility.build(current, problems, result.trainingLevel);
        UtilitySummary previousUtility = utility.build(previous, problems, result.trainingLevel);
        result.utilityDelta = currentUtility.avgUtility - previousUtility.avgUtility;
        result.utilityTrend = currentUtility.trend;

        ProfileModel profile = modeler.build(current, problems);
        profile.abilityAreas = modeler.abilityAreas(current, problems, Set.of(), Set.of());
        result.topicRadar = profile.abilityAreas.stream().map(area -> new Radar(area.name(), area.level(),
                area.samples() == 0 ? 0 : (double) area.independent() / area.samples(), area.samples())).toList();
        Map<String, Integer> causes = new TreeMap<>();
        current.feedback.stream().filter(item -> item.causes != null).forEach(item -> item.causes.stream()
                .filter(Objects::nonNull).filter(tag -> !tag.isBlank()).distinct().forEach(tag -> causes.merge(tag, 1, Integer::sum)));
        result.mistakeSummary = new MistakeSummary(causes, AbilityDetails.mistakes(current.feedback));
        ReviewScheduleService.Due due = reviews.due(userId);
        result.reviewStats = new ReviewStats(due.dueCount(), due.masteredCount());
        result.highlights = highlights(result, currentUtility, cfNew.size(), atcoderNew.size());
        result.nextFocus = focus(result, profile);
        result.coachSummary = narrative(result, currentUtility, previousUtility, days);
        String model = ai.featureCompletion(account, prompts.growthReport, result).path("coachSummary").asText("").strip();
        if (!model.isBlank()) result.coachSummary = model.substring(0, Math.min(model.length(), 2000));
        result.markdown = markdown(result, days);
        return result;
    }

    private static Workspace scope(Workspace source, Instant from, Instant to) {
        Workspace scoped = new Workspace();
        scoped.profile = source.profile;
        scoped.feedback = TrainingStats.feedbackBetween(source.feedback, from, to);
        return scoped;
    }

    private static List<String> highlights(Growth report, UtilitySummary utility, int cf, int atcoder) {
        List<String> highlights = new ArrayList<>();
        if (report.solvedCount > 0) highlights.add("完成 " + report.solvedCount + " 道题，其中 Codeforces 首次通过 " + cf + " 道，AtCoder 首次通过 " + atcoder + " 道。");
        if (utility.samples > 0) {
            highlights.add("记录 " + utility.samples + " 次复盘，累计训练 " + report.trainedMinutes + " 分钟，独立完成率 " + percent(report.independentRate) + "。");
            highlights.add("平均单题效用最高的专题是" + utility.topics.get(0).name + "（" + signed(utility.topics.get(0).avgUtility) + "）。");
        }
        if (report.reviewStats.masteredCount() > 0) highlights.add("错题本累计掌握 " + report.reviewStats.masteredCount() + " 道题。");
        if (highlights.isEmpty()) highlights.add("本期尚未记录完成题目或训练复盘。");
        return highlights;
    }

    private static List<String> focus(Growth report, ProfileModel profile) {
        List<String> focus = new ArrayList<>();
        if (report.reviewStats.dueCount() > 0) {
            focus.add("下一次训练先留出 15 分钟，从 " + report.reviewStats.dueCount() + " 道到期题中挑最早到期的 1～2 道闭卷重做。");
        }
        if (!report.mistakeSummary.recurringMistakes().isEmpty()) {
            AbilityDetails.Mistake top = report.mistakeSummary.recurringMistakes().get(0);
            focus.add("针对「" + top.name() + "」增加提交前检查。" + top.reminder());
        }
        if (!profile.weaknesses.isEmpty()) {
            String topic = profile.weaknesses.get(0).split("：", 2)[0];
            focus.add("补练" + topic + "，挑两道接近当前等级的题，各限时 30 分钟，随后记录卡点。");
        }
        if (focus.isEmpty()) focus.add("安排一次 30 分钟限时独立练习，提交后记录用时、完成方式和一个可复查的细节。");
        return focus;
    }

    private static String narrative(Growth report, UtilitySummary current, UtilitySummary previous, int days) {
        String opening = "最近 " + days + " 天完成 " + report.solvedCount + " 道题。";
        if (current.samples == 0) return opening + "本期还没有训练复盘，暂时无法估计独立完成率及单题效用。"
                + String.join("", report.nextFocus);
        String comparison = previous.samples == 0 ? "上一期暂无效用样本。"
                : "与上一期相比，平均单题效用变化 " + signed(report.utilityDelta) + "。";
        return opening + "已记录 " + report.trainedMinutes + " 分钟训练，独立完成率为 " + percent(report.independentRate)
                + "，平均单题效用为 " + signed(current.avgUtility) + "。" + comparison + String.join("", report.nextFocus);
    }

    private static String markdown(Growth report, int days) {
        String title = ("weekly".equals(report.period) ? "训练成长周报" : "训练成长月报");
        StringBuilder md = new StringBuilder("# ").append(title).append("\n\n")
                .append(escape(report.learnerName)).append(" · 最近 ").append(days).append(" 天 · ").append(report.generatedAt)
                .append("\n\n## 成长概览\n\n| 指标 | 数值 |\n| --- | ---: |\n")
                .append("| 训练等级 | ").append(report.trainingLevel).append(" |\n")
                .append("| 本期完成题数 | ").append(report.solvedCount).append(" |\n")
                .append("| Codeforces 累计通过 | ").append(report.cfSolvedTotal).append(" |\n")
                .append("| AtCoder 累计通过 | ").append(report.atcoderSolvedTotal).append(" |\n")
                .append("| 训练用时 | ").append(report.trainedMinutes).append(" 分钟 |\n")
                .append("| 独立完成率 | ").append(percent(report.independentRate)).append(" |\n")
                .append("| 平均单题效用变化 | ").append(signed(report.utilityDelta)).append(" |\n")
                .append("| 到期复习 | ").append(report.reviewStats.dueCount()).append(" |\n")
                .append("| 累计掌握 | ").append(report.reviewStats.masteredCount()).append(" |\n")
                .append("\n## 专题能力\n\n| 专题 | 等级 | 独立完成率 | 样本 |\n| --- | ---: | ---: | ---: |\n");
        report.topicRadar.forEach(area -> md.append("| ").append(escape(area.area())).append(" | ")
                .append(area.level() == null ? "待评估" : area.level()).append(" | ")
                .append(area.samples() == 0 ? "—" : percent(area.independentRate())).append(" | ").append(area.samples()).append(" |\n"));
        md.append("\n## 效用趋势\n\n| 周起始日 | 训练次数 | 累计效用 | 独立完成率 |\n| --- | ---: | ---: | ---: |\n");
        report.utilityTrend.forEach(bucket -> md.append("| ").append(bucket.weekStart()).append(" | ").append(bucket.samples())
                .append(" | ").append(signed(bucket.utility())).append(" | ").append(percent(bucket.independentRate())).append(" |\n"));
        if (report.utilityTrend.isEmpty()) md.append("| 暂无样本 | — | — | — |\n");
        md.append("\n## 错因复盘\n\n");
        Map<String, Integer> causes = report.mistakeSummary.causeCounts();
        if (!causes.isEmpty()) {
            md.append("| 错因标签 | 次数 |\n| --- | ---: |\n");
            causes.forEach((cause, count) -> md.append("| ").append(escape(cause)).append(" | ").append(count).append(" |\n"));
            md.append("\n");
        }
        report.mistakeSummary.recurringMistakes().forEach(mistake -> md.append("- ").append(mistake.name()).append("（")
                .append(mistake.count()).append(" 次）。").append(mistake.reminder()).append("\n"));
        if (causes.isEmpty() && report.mistakeSummary.recurringMistakes().isEmpty()) md.append("本期暂无错因记录。\n");
        md.append("\n## 训练亮点\n\n");
        report.highlights.forEach(item -> md.append("- ").append(item).append("\n"));
        md.append("\n## 下周重点\n\n");
        report.nextFocus.forEach(item -> md.append("- ").append(item).append("\n"));
        return md.append("\n## 教练总结\n\n").append(report.coachSummary).append("\n").toString();
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }

    private static String percent(double value) { return Math.round(value * 100) + "%"; }

    private static String signed(double value) { return String.format(Locale.ROOT, "%+.2f", value); }
}
