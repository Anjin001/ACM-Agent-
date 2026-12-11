package cn.xunlian;

import org.springframework.stereotype.Service;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

import static cn.xunlian.Models.*;

@Service
public class Planner {
    private final CoachStore store;
    private final TopicService topics;

    public Planner(CoachStore store, TopicService topics) { this.store = store; this.topics = topics; }

    public static int trainingLevel(Workspace workspace) {
        return !workspace.profile.manualLevel && hasSyncedRating(workspace)
                ? workspace.sync.rating : workspace.profile.level;
    }

    private static boolean hasSyncedRating(Workspace workspace) {
        return !workspace.profile.handle.isBlank() && workspace.sync.rating != null
                && workspace.profile.handle.equalsIgnoreCase(workspace.sync.handle);
    }

    public List<Problem> candidates(long userId, Workspace workspace) {
        Set<String> excluded = store.excluded(userId, workspace);
        if (workspace.assessment != null) excluded.addAll(workspace.assessment.problemIds);
        workspace.assessmentHistory.forEach(test -> excluded.addAll(test.problemIds));
        int target = trainingLevel(workspace);
        Map<String, double[]> topicStats = topicStats(workspace);
        return store.problems().stream()
                .filter(problem -> !problem.historicalOnly && !excluded.contains(problem.id))
                .filter(problem -> workspace.profile.topics.stream().anyMatch(topic -> topics.matches(problem, topic)))
                .filter(problem -> {
                    if (problem.rating != null) {
                        int[] band = zpdBand(problem, topicStats, target);
                        return problem.rating >= band[0] && problem.rating <= band[1];
                    }
                    if (target >= problem.minLevel && target <= problem.maxLevel) return true;
                    return target < 1600 || "计算几何".equals(String.join("", workspace.profile.topics));
                })
                .sorted(Comparator.comparingInt((Problem problem) -> problem.minutes).thenComparing(problem -> problem.id))
                .toList();
    }

    /**
     * 按专题的独立完成率统计，为每个专题计算「最近发展区」难度带宽。
     * 独立率高的专题上移加难（+100~+300），反复参考题解/卡住的专题下移补基础（−200~0），样本不足维持默认 ±200。
     */
    private Map<String, double[]> topicStats(Workspace workspace) {
        Map<String, double[]> stats = new HashMap<>(); // [independent, samples]
        for (Feedback feedback : workspace.feedback) {
            Problem problem = store.problem(feedback.problemId);
            if (problem == null) continue;
            for (String tag : problem.tags) {
                double[] agg = stats.computeIfAbsent(tag, key -> new double[2]);
                agg[1] += 1;
                if ("independent".equals(feedback.outcome)) agg[0] += 1;
            }
        }
        return stats;
    }

    /** 返回 [minOffset, maxOffset]，相对训练等级的难度带宽偏移。 */
    private int[] zpdBand(Problem problem, Map<String, double[]> topicStats, int target) {
        double independent = 0;
        double samples = 0;
        for (String tag : problem.tags) {
            double[] agg = topicStats.get(tag);
            if (agg == null) continue;
            independent += agg[0];
            samples += agg[1];
        }
        if (samples < 3) return new int[]{target - 200, target + 200};
        double rate = independent / samples;
        if (rate >= 0.75) return new int[]{target - 100, target + 300}; // 掌握良好，主动加难
        if (rate <= 0.4) return new int[]{target - 200, target + 50};   // 反复卡住，补基础
        return new int[]{target - 200, target + 200};
    }

    public Plan generate(long userId, Workspace workspace, String instruction) {
        return generate(userId, workspace, instruction, List.of());
    }

    /**
     * 生成周计划。时间要求交给 Nlp 解析成槽位；排期用时按历史实际用时校准；
     * 计划会带上依据（记忆原文），便于在界面上说明「为什么这样排」。
     */
    public Plan generate(long userId, Workspace workspace, String instruction, List<String> memory) {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        String monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString();
        Plan plan = new Plan();
        plan.weekStart = monday;
        plan.createdAt = Instant.now().toString();
        plan.dailyMinutes = new ArrayList<>(workspace.profile.dailyMinutes);
        plan.version = workspace.plan == null ? 1 : workspace.plan.version + 1;
        if (workspace.plan != null && workspace.plan.weekStart.equals(monday)) {
            plan.tasks = workspace.plan.tasks.stream().filter(task -> !task.status.equals("todo"))
                    .map(task -> store.copy(task, Task.class)).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        }
        plan.timeEcho = applyTimeInstruction(plan.dailyMinutes, instruction);

        Map<String, Double> calibration = calibration(workspace);
        Set<String> used = new HashSet<>();
        plan.tasks.forEach(task -> used.add(task.problemId));
        Map<String, Problem> catalog = new HashMap<>();
        store.problems().forEach(problem -> catalog.put(problem.id, problem));
        var assessment = workspace.assessment != null && !workspace.assessment.results.isEmpty()
                ? workspace.assessment : workspace.assessmentHistory.stream().filter(test -> !test.results.isEmpty()).findFirst().orElse(null);
        String assessmentFocus = assessment == null ? "" : assessment.results.stream()
                .filter(result -> "attempted".equals(result.status()))
                .map(result -> catalog.get(result.problemId())).filter(Objects::nonNull)
                .flatMap(problem -> problem.tags.stream()).filter(workspace.profile.topics::contains)
                .findFirst().orElse("");
        String focus = !assessmentFocus.isEmpty() ? assessmentFocus : workspace.feedback.stream()
                .filter(feedback -> !feedback.outcome.equals("independent"))
                .reduce((first, second) -> second)
                .map(feedback -> catalog.get(feedback.problemId))
                .map(problem -> problem.tags.isEmpty() ? "" : problem.tags.get(0)).orElse("");
        List<Problem> ranked = new ArrayList<>(candidates(userId, workspace));
        ranked.sort(Comparator.comparingInt((Problem problem) -> problem.tags.contains(focus) ? 0 : 1)
                .thenComparingLong(problem -> problem.rating == null ? Long.MAX_VALUE
                        : Math.abs((long) problem.rating - trainingLevel(workspace)))
                .thenComparingInt(problem -> problem.minutes));
        // 候选排序仍然保证「专题优先、难度接近」，但同一输入不再永远选中前几道：
        // 每次生成按版本号换一个种子，在靠前的候选池内洗牌，池外仍按原顺序兜底。
        int seed = Objects.hash(userId, monday, plan.version, workspace.feedback.size(),
                workspace.assessment == null ? 0 : workspace.assessment.results.size(),
                workspace.assessmentHistory.size(), instruction);
        int poolSize = Math.min(ranked.size(), 24);
        List<Problem> focusPool = new ArrayList<>();
        List<Problem> normalPool = new ArrayList<>();
        for (Problem problem : ranked.subList(0, poolSize)) {
            (problem.tags.contains(focus) ? focusPool : normalPool).add(problem);
        }
        Collections.shuffle(focusPool, new Random(seed));
        Collections.shuffle(normalPool, new Random(seed + 1));
        List<Problem> available = new ArrayList<>(focusPool);
        available.addAll(normalPool);
        if (poolSize < ranked.size()) available.addAll(ranked.subList(poolSize, ranked.size()));
        int firstDay = today.getDayOfWeek().getValue() - 1;
        int added = 0;
        boolean usedAssessment = false;
        for (int day = firstDay; day < 7; day++) {
            final int taskDay = day;
            int usedMinutes = plan.tasks.stream().filter(task -> task.day == taskDay).mapToInt(task -> task.minutes).sum();
            int remaining = plan.dailyMinutes.get(day) - usedMinutes;
            for (Problem problem : available) {
                if (used.contains(problem.id) || added >= 6) continue;
                int minutes = estimate(problem, calibration);
                if (minutes > remaining) continue;
                Task task = new Task();
                task.id = UUID.randomUUID().toString();
                task.problemId = problem.id;
                task.day = day;
                task.minutes = minutes;
                task.reason = problem.tags.contains(focus)
                        ? (!assessmentFocus.isEmpty() ? "最近短测中该专题有尝试但未通过，安排一道不同题目复核。"
                            : "针对最近参考题解或卡住的专题，再安排一次独立练习。")
                        : "符合你选择的" + String.join("、", problem.tags.stream().filter(workspace.profile.topics::contains).toList()) + "专题，预计用时适合当天安排。";
                if (minutes != problem.minutes) {
                    task.reason += "用时按你在这个专题的实际记录校准为 " + minutes + " 分钟。";
                }
                usedAssessment |= !assessmentFocus.isEmpty() && problem.tags.contains(focus);
                plan.tasks.add(task);
                used.add(problem.id);
                remaining -= minutes;
                added++;
            }
        }
        // 间隔重复：为「曾独立通过但久未练习」的专题混入一道复习题，对抗遗忘曲线。
        if (added < 6) {
            Task review = reviewTask(workspace, plan, available, used, firstDay, calibration);
            if (review != null) {
                plan.tasks.add(review);
                used.add(review.problemId);
                added++;
            }
        }
        plan.tasks.sort(Comparator.comparingInt(task -> task.day));
        plan.explanation = added == 0
                ? "当前难度带内没有能排入本周的候选题，请检查题库覆盖、训练专题与剩余时间。"
                : "已保留有训练记录的任务，从符合条件的前 " + poolSize + " 道候选中轮换安排 " + added + " 道新题（每次生成换一批）。"
                + (focus.isEmpty() ? "" : "优先巩固近期需要帮助的" + focus + "专题。");
        plan.basis = new ArrayList<>(memory.stream().limit(2).toList());
        AbilityDetails.mistakes(workspace.feedback).stream().filter(item -> item.count() >= 2).limit(2)
                .forEach(item -> plan.basis.add("训练前检查 · " + item.name() + "：" + item.reminder()));
        if (usedAssessment) {
            plan.basis.add(0, "最近限时短测中，" + assessmentFocus + "有提交但未通过");
            String reflection = Objects.toString(assessment.reflection, "").strip();
            if (!reflection.isEmpty()) {
                plan.basis.add(1, "学员自述的短测卡点：" + reflection.substring(0, Math.min(160, reflection.length())));
            }
        }
        return plan;
    }

    /**
     * 间隔重复：找出「曾独立通过但已超过 14 天未再练习」的专题，从中挑一道未用过的候选题作为复习，
     * 优先排在本周较早且仍有时间预算的一天。对抗遗忘曲线，样本不足时返回 null。
     */
    private Task reviewTask(Workspace workspace, Plan plan, List<Problem> available, Set<String> used, int firstDay,
                            Map<String, Double> calibration) {
        Instant now = Instant.now();
        Map<String, Instant> lastIndependent = new HashMap<>();
        Map<String, Problem> byId = new HashMap<>();
        store.problems().forEach(problem -> byId.put(problem.id, problem));
        List<Feedback> feedback = new ArrayList<>(workspace.feedback);
        feedback.sort(Comparator.comparing(item -> Objects.toString(item.createdAt, "")));
        for (Feedback item : feedback) {
            if (!"independent".equals(item.outcome)) continue;
            Instant when = parse(item.createdAt);
            if (when == null) continue;
            Problem problem = byId.get(item.problemId);
            if (problem == null) continue;
            for (String tag : problem.tags) {
                lastIndependent.merge(tag, when, (a, b) -> a.isAfter(b) ? a : b);
            }
        }
        List<Problem> reviewCandidates = available.stream()
                .filter(problem -> !used.contains(problem.id))
                .filter(problem -> problem.tags.stream().anyMatch(tag -> {
                    Instant last = lastIndependent.get(tag);
                    return last != null && Duration.between(last, now).toDays() >= 14;
                }))
                .sorted(Comparator.comparingInt((Problem problem) -> problem.tags.stream()
                        .mapToInt(tag -> (int) Duration.between(lastIndependent.getOrDefault(tag, now), now).toDays())
                        .max().orElse(0)).reversed())
                .toList();
        if (reviewCandidates.isEmpty()) return null;
        for (Problem problem : reviewCandidates) {
            int minutes = estimate(problem, calibration);
            for (int day = firstDay; day < 7; day++) {
                final int slot = day;
                int remaining = plan.dailyMinutes.get(day) - plan.tasks.stream()
                        .filter(task -> task.day == slot).mapToInt(task -> task.minutes).sum();
                if (minutes > remaining) continue;
                long days = problem.tags.stream()
                        .mapToLong(tag -> Duration.between(lastIndependent.getOrDefault(tag, now), now).toDays())
                        .max().orElse(0);
                Task task = new Task();
                task.id = UUID.randomUUID().toString();
                task.problemId = problem.id;
                task.day = day;
                task.minutes = minutes;
                task.reason = "距离上次独立通过该专题已 " + days + " 天，安排一道同类题巩固，对抗遗忘。";
                return task;
            }
        }
        return null;
    }

    private static Instant parse(String text) {
        try { return Instant.parse(Objects.toString(text, "")); }
        catch (java.time.format.DateTimeParseException ex) { return null; }
    }

    /** 同一专题的历史「实际用时 / 估计用时」中位数，用于把排期从拍脑袋变成按证据估算。 */
    private Map<String, Double> calibration(Workspace workspace) {        Map<String, List<Double>> ratios = new HashMap<>();
        Map<String, Problem> byId = new HashMap<>();
        store.problems().forEach(problem -> byId.put(problem.id, problem));
        for (Feedback feedback : workspace.feedback) {
            Problem problem = byId.get(feedback.problemId);
            if (problem == null || problem.minutes <= 0 || feedback.minutes <= 0 || problem.tags.isEmpty()) continue;
            double ratio = (double) feedback.minutes / problem.minutes;
            ratios.computeIfAbsent(problem.tags.get(0), key -> new ArrayList<>()).add(ratio);
        }
        Map<String, Double> result = new HashMap<>();
        ratios.forEach((tag, values) -> {
            if (values.size() < 2) return;
            Collections.sort(values);
            double median = values.size() % 2 == 1
                    ? values.get(values.size() / 2)
                    : (values.get(values.size() / 2 - 1) + values.get(values.size() / 2)) / 2;
            result.put(tag, Math.max(0.5, Math.min(2.0, median)));
        });
        return result;
    }

    private int estimate(Problem problem, Map<String, Double> calibration) {
        double ratio = problem.tags.stream().map(calibration::get).filter(Objects::nonNull)
                .findFirst().orElse(1.0);
        return (int) Math.max(10, Math.min(240, Math.round(problem.minutes * ratio)));
    }

    private String applyTimeInstruction(List<Integer> budgets, String instruction) {
        Nlp.TimeIntent intent = Nlp.timeIntent(instruction);
        intent.overrides().forEach(budgets::set);
        return Nlp.echo(intent);
    }
}
