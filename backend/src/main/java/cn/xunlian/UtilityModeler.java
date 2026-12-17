package cn.xunlian;

import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

import static cn.xunlian.Models.*;

/**
 * 训练效用建模：把「练了这一题到底有没有用」量化，并聚合成趋势与回执。
 *
 * 单题效用 TUS = 掌握度增益 + 难度效价 − 成本惩罚，逐项可解释、无外部依赖：
 * <ul>
 *   <li>掌握度增益：outcome 映射（independent=1.0 / editorial=0.4 / stuck=0.15）</li>
 *   <li>难度效价：题目 rating 相对当前训练等级的「最近发展区命中度」，越贴近 ZPD 效价越高</li>
 *   <li>成本惩罚：实际用时相对估计用时的超支比例，用时越久单位效用越低</li>
 * </ul>
 */
@Service
public class UtilityModeler {
    /** outcome 到掌握度增益的映射。 */
    private static double gain(String outcome) {
        return switch (Objects.toString(outcome, "")) {
            case "independent" -> 1.0;
            case "editorial", "assisted" -> 0.4;
            case "stuck" -> 0.15;
            default -> 0.0;
        };
    }

    /** 难度效价：题目难度相对训练等级的 ZPD 命中度（0~1），越贴近当前水平效价越高。 */
    private static double valence(Integer rating, int level) {
        if (rating == null) return 0.5;
        double gap = Math.abs((double) rating - level);
        // 200 分内视为最贴近的最近发展区，超过 800 分基本无价。
        double closeness = Math.max(0.0, 1.0 - gap / 800.0);
        return closeness;
    }

    /** 成本惩罚：实际用时相对估计用时的超支比例，封顶 1.0，不惩罚「比预估快」。 */
    private static double cost(int minutes, int estimate) {
        if (estimate <= 0) return 0.0;
        double over = (double) (minutes - estimate) / estimate;
        return Math.max(0.0, Math.min(1.0, over));
    }

    private static double utility(String outcome, Integer rating, int level, int minutes, int estimate) {
        return gain(outcome) + valence(rating, level) - cost(minutes, estimate);
    }

    /**
     * 构建某工作区的训练效用总览。需要题库索引以取 rating 与估计用时。
     */
    public UtilitySummary build(Workspace workspace, List<Problem> problems, int level) {
        Map<String, Problem> byId = new HashMap<>();
        problems.forEach(problem -> byId.put(problem.id, problem));

        List<Feedback> feedback = new ArrayList<>(workspace.feedback);
        feedback.sort(Comparator.comparing(item -> Objects.toString(item.createdAt, "")));

        UtilitySummary summary = new UtilitySummary();
        summary.samples = feedback.size();

        double total = 0;
        Map<String, double[]> topicAgg = new HashMap<>(); // [totalUtility, samples]
        for (Feedback item : feedback) {
            Problem problem = byId.get(item.problemId);
            int estimate = problem == null ? item.minutes : problem.minutes;
            Integer rating = problem == null ? null : problem.rating;
            double u = utility(item.outcome, rating, level, item.minutes, estimate);
            total += u;

            UtilityPoint point = new UtilityPoint(item.problemId,
                    problem == null || problem.tags.isEmpty() ? "未分类" : problem.tags.get(0),
                    gain(item.outcome), valence(rating, level), cost(item.minutes, estimate), u,
                    item.outcome, item.minutes, estimate, item.createdAt);
            summary.points.add(point);

            String topic = point.topic();
            double[] agg = topicAgg.computeIfAbsent(topic, key -> new double[2]);
            agg[0] += u;
            agg[1] += 1;
        }

        summary.totalUtility = total;
        summary.avgUtility = feedback.isEmpty() ? 0 : total / feedback.size();

        for (Map.Entry<String, double[]> entry : topicAgg.entrySet()) {
            TopicUtility topic = new TopicUtility();
            topic.name = entry.getKey();
            topic.totalUtility = entry.getValue()[0];
            topic.samples = (int) entry.getValue()[1];
            topic.avgUtility = topic.samples == 0 ? 0 : topic.totalUtility / topic.samples;
            summary.topics.add(topic);
        }
        summary.topics.sort(Comparator.comparingDouble((TopicUtility item) -> item.avgUtility).reversed());

        summary.trend = trend(feedback, byId, level);
        summary.slope = slope(summary.trend);
        // 专题趋势方向：把每个专题的样本按周切，比较后两周与再前两周的平均效用。
        for (TopicUtility topic : summary.topics) {
            topic.slope = topicSlope(summary.points, topic.name);
        }
        summary.receipt = receipt(summary);
        return summary;
    }

    /** 按周聚合效用序列（ISO 周一为界）。 */
    private List<UtilityBucket> trend(List<Feedback> feedback, Map<String, Problem> byId, int level) {
        Map<String, List<Feedback>> byWeek = new LinkedHashMap<>();
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        for (Feedback item : feedback) {
            Instant instant = parse(item.createdAt);
            if (instant == null) continue;
            String week = LocalDate.ofInstant(instant, zone)
                    .with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).toString();
            byWeek.computeIfAbsent(week, key -> new ArrayList<>()).add(item);
        }
        List<UtilityBucket> result = new ArrayList<>();
        for (Map.Entry<String, List<Feedback>> entry : byWeek.entrySet()) {
            List<Feedback> rows = entry.getValue();
            double utility = 0;
            int independent = 0;
            for (Feedback item : rows) {
                Problem problem = byId.get(item.problemId);
                utility += utility(item.outcome, problem == null ? null : problem.rating, level, item.minutes,
                        problem == null ? item.minutes : problem.minutes);
                if ("independent".equals(item.outcome)) independent++;
            }
            double avg = rows.isEmpty() ? 0 : utility / rows.size();
            result.add(new UtilityBucket(entry.getKey(), rows.size(), avg,
                    (double) independent / Math.max(1L, rows.stream().filter(item -> !"unverified".equals(item.outcome)).count())));
        }
        return result;
    }

    /** 用最近半段与前半段周均效用比较判断上升/下降/持平；2 周时直接比较最新周与前一周。 */
    private int slope(List<UtilityBucket> trend) {
        if (trend.size() < 2) return 0;
        int n = trend.size();
        double delta;
        if (n == 2) {
            delta = trend.get(1).utility() - trend.get(0).utility();
        } else {
            int split = n / 2;
            double earlier = trend.subList(0, split).stream().mapToDouble(UtilityBucket::utility).average().orElse(0);
            double recent = trend.subList(n - split, n).stream().mapToDouble(UtilityBucket::utility).average().orElse(0);
            delta = recent - earlier;
        }
        if (delta > 0.05) return 1;
        if (delta < -0.05) return -1;
        return 0;
    }

    private int topicSlope(List<UtilityPoint> points, String topic) {
        List<UtilityPoint> rows = points.stream().filter(point -> point.topic().equals(topic)).toList();
        if (rows.size() < 4) return 0;
        double recent = rows.subList(rows.size() - 2, rows.size()).stream().mapToDouble(UtilityPoint::utility).average().orElse(0);
        double earlier = rows.subList(0, 2).stream().mapToDouble(UtilityPoint::utility).average().orElse(0);
        double delta = recent - earlier;
        if (delta > 0.05) return 1;
        if (delta < -0.05) return -1;
        return 0;
    }

    /** 生成一句面向学员的效用回执。 */
    private String receipt(UtilitySummary summary) {
        if (summary.samples == 0) {
            return "还没有训练记录。完成一次练习并写下复盘，这里会给出每次训练的效用回执。";
        }
        StringBuilder text = new StringBuilder();
        text.append("累计 ").append(summary.samples).append(" 次训练，平均单题效用 ")
                .append(fmt(summary.avgUtility)).append("。");
        if (!summary.topics.isEmpty()) {
            TopicUtility top = summary.topics.get(0);
            text.append("效用最高的专题是 ").append(top.name).append("（").append(fmt(top.avgUtility)).append("）。");
        }
        if (!summary.trend.isEmpty()) {
            UtilityBucket last = summary.trend.get(summary.trend.size() - 1);
            if (summary.trend.size() >= 2) {
                UtilityBucket prev = summary.trend.get(summary.trend.size() - 2);
                double rateDelta = last.independentRate() - prev.independentRate();
                text.append("本周独立完成率 ").append(pct(last.independentRate()));
                if (rateDelta >= 0.05) text.append("，较上周提升，建议下一题难度上探。");
                else if (rateDelta <= -0.05) text.append("，较上周回落，建议先巩固当前难度。");
                else text.append("，与上周持平。");
            } else {
                text.append("本周独立完成率 ").append(pct(last.independentRate())).append("。");
            }
        }
        return text.toString();
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%+.2f", value);
    }

    private static String pct(double value) {
        return Math.round(value * 100) + "%";
    }

    private static Instant parse(String text) {
        try { return Instant.parse(Objects.toString(text, "")); }
        catch (java.time.format.DateTimeParseException ex) { return null; }
    }
}
