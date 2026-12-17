package cn.xunlian;

import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

import static cn.xunlian.Models.*;

@Service
public class Planner {
    private final CoachStore store;
    private final TopicService topics;
    private final CoachMemory memoryService;

    public Planner(CoachStore store, TopicService topics, CoachMemory memoryService) {
        this.store = store;
        this.topics = topics;
        this.memoryService = memoryService;
    }

    public static int trainingLevel(Workspace workspace) {
        return !workspace.profile.manualLevel && hasSyncedRating(workspace)
                ? workspace.sync.rating : workspace.profile.level;
    }

    private static boolean hasSyncedRating(Workspace workspace) {
        return !workspace.profile.handle.isBlank() && workspace.sync.rating != null
                && workspace.profile.handle.equalsIgnoreCase(workspace.sync.handle);
    }

    public List<Problem> candidates(long userId, Workspace workspace) {
        return candidates(userId, workspace, workspace.profile.topics);
    }

    List<Problem> candidates(long userId, Workspace workspace, List<String> requested) {
        Set<String> excluded = store.excluded(userId, workspace);
        if (workspace.assessment != null) excluded.addAll(workspace.assessment.problemIds);
        workspace.assessmentHistory.forEach(test -> excluded.addAll(test.problemIds));
        int target = trainingLevel(workspace);
        Map<String, double[]> topicStats = topicStats(workspace);
        return store.problems().stream()
                .filter(problem -> !problem.historicalOnly && !excluded.contains(problem.id))
                .filter(problem -> requested.stream().anyMatch(topic -> topics.matches(problem, topic)))
                .filter(problem -> {
                    if (problem.rating != null) {
                        int[] band = zpdBand(problem, topicStats, target);
                        return problem.rating >= band[0] && problem.rating <= band[1];
                    }
                    return target >= problem.minLevel && target <= problem.maxLevel;
                })
                .sorted(Comparator.comparingLong((Problem p) -> distance(p, target))
                        .thenComparingInt(p -> p.minutes).thenComparing(p -> p.id))
                .toList();
    }

    record RetestSlot(String problemId, String code, String title, Integer rating, int minutes,
                      int day, String date, int available, int extraMinutes, String topic, String cause) {}

    /** Prefer a free slot. Offer a single-day extension only when no suitable problem fits.
     * A preview never writes the workspace. Zero-minute days remain rest days. */
    RetestSlot retestSlot(long user, Workspace w, Observation claim) {
        if (w.plan == null || !claim.active || claim.dueOn.isBlank() || claim.topic.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该记忆暂时没有可复测的专题");
        LocalDate today = LocalDate.now(Nlp.ZONE);
        LocalDate monday = LocalDate.parse(w.plan.weekStart);
        LocalDate due = LocalDate.parse(claim.dueOn);
        if (due.isAfter(monday.plusDays(6))) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "建议从 " + due + " 开始换题验证，下周可在待复测中安排。");
        Set<String> seen = new HashSet<>(store.attempted(user, w.profile.handle));
        claim.evidence.forEach(e -> seen.add(e.problemId()));
        w.feedback.forEach(row -> seen.add(row.problemId));
        w.plan.tasks.forEach(t -> seen.add(t.problemId));
        w.practices.values().forEach(p -> seen.add(p.problemId));
        List<Problem> choices = candidates(user, w, List.of(claim.topic)).stream()
                .filter(p -> !seen.contains(p.id)).toList();
        if (choices.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "「" + claim.topic + "」在当前训练起点附近没有合适的新题，复测会保留。");
        Map<String, Double> calibration = calibration(w);
        RetestSlot best = null;
        for (int d = 0; d < 7; d++) {
            LocalDate date = monday.plusDays(d);
            int limit = w.plan.dailyMinutes.get(d);
            if (date.isBefore(today) || date.isBefore(due) || limit <= 0) continue;
            final int day = d;
            int left = limit - w.plan.tasks.stream().filter(t -> t.day == day).mapToInt(t -> t.minutes).sum();
            for (Problem p : choices) {
                int minutes = estimate(p, calibration);
                int extra = Math.max(0, minutes - left);
                if (limit + extra > 480 || best != null && extra >= best.extraMinutes()) continue;
                best = new RetestSlot(p.id, p.code, p.title, p.rating, minutes, d, date.toString(),
                        Math.max(0, left), extra, claim.topic, claim.cause);
                if (extra == 0) return best;
            }
        }
        if (best == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "从 " + (due.isBefore(today) ? today : due) + " 到周日没有可排的训练日。可先调整时间，复测会保留。");
        return best;
    }

    static Task scheduleRetest(Plan plan, String claimId, RetestSlot slot) {
        if (slot.extraMinutes() > 0) {
            plan.dailyMinutes.set(slot.day(), plan.dailyMinutes.get(slot.day()) + slot.extraMinutes());
            plan.temporaryBudget = true;
        }
        Task task = new Task();
        task.id = UUID.randomUUID().toString();
        task.day = slot.day();
        task.problemId = slot.problemId();
        task.minutes = slot.minutes();
        task.reviewClaimId = claimId;
        task.reason = "换题复测 · " + slot.topic() + " / " + slot.cause() + "。先独立作答，复盘时再核对检查项。";
        plan.tasks.add(task);
        plan.tasks.sort(Comparator.comparingInt(row -> row.day));
        return task;
    }

    private static long distance(Problem problem, int level) {
        return problem.rating == null ? Long.MAX_VALUE : Math.abs((long) problem.rating - level);
    }

    /** One rule for the baseline, model and accept paths. An open attempt or a planned
     * verification keeps its original ID, day and budget even if it is still marked todo. */
    static boolean retained(Workspace w, Task t) {
        return !"todo".equals(t.status) || t.reviewClaimId != null || w.practices.containsKey(t.practiceKey());
    }

    /** Only eligible baseline IDs are pinned. Reserve adjacent difficulty bands before filling by distance. */
    static List<Problem> modelPool(Workspace workspace, Plan plan, List<Problem> candidates) {
        int firstDay = LocalDate.now(Nlp.ZONE).getDayOfWeek().getValue() - 1;
        int[] remaining = plan.dailyMinutes.stream().mapToInt(Integer::intValue).toArray();
        Map<String, Integer> baseline = new LinkedHashMap<>();
        Set<String> done = new HashSet<>();
        for (Task task : plan.tasks) {
            if (!retained(workspace, task)) baseline.put(task.problemId, task.minutes);
            else {
                remaining[task.day] -= task.minutes;
                done.add(task.problemId);
            }
        }
        int maxSlot = Arrays.stream(remaining, firstDay, 7).max().orElse(0);
        Map<String, Problem> eligible = new LinkedHashMap<>();
        for (Problem p : candidates) {
            if (!done.contains(p.id) && baseline.getOrDefault(p.id, p.minutes) <= maxSlot) eligible.put(p.id, p);
        }
        Map<String, Problem> pool = new LinkedHashMap<>();
        for (String id : baseline.keySet()) if (eligible.containsKey(id)) pool.put(id, eligible.get(id));
        int target = trainingLevel(workspace);
        for (int band : new int[]{0, -1, 1}) {
            eligible.values().stream().filter(p -> p.rating != null && Integer.compare(p.rating, target) == band)
                    .limit(band == 0 ? 20 : 12).forEach(p -> pool.putIfAbsent(p.id, p));
        }
        for (Problem p : eligible.values()) {
            if (pool.size() >= 60) break;
            pool.putIfAbsent(p.id, p);
        }
        return pool.values().stream().limit(60).toList();
    }

    /** Restrict only explicitly requested topics. A passing mention or an exclusion must not narrow a plan silently. */
    private List<String> requestedTopics(String text) {
        if (text == null) return List.of();
        String compact = text.replace(" ", "").replaceAll("(?i)(?<![a-zA-Z])dp(?![a-zA-Z])", "动态规划");
        Set<String> found = new LinkedHashSet<>();
        for (String clause : compact.split("[，。；,;！!\n]")) {
            if (!clause.matches(".*(只做|只要|只练|只安排|仅练|只想练|专练|专攻|集中练|重点练|改练|换成|只学|专项|专门练|只训练|只刷|只出).*")) continue;
            if (clause.matches(".*(不练|不做|不要|除了|排除|别练|不只|取消).*")) continue;
            String remaining = clause;
            for (String name : topics.names().stream().sorted(Comparator.comparingInt(String::length).reversed()).toList()) {
                if (remaining.contains(name)) {
                    found.add(name);
                    remaining = remaining.replace(name, "");
                }
            }
        }
        return List.copyOf(found);
    }

    /**
     * 按专题的独立完成率统计，为每个专题计算「最近发展区」难度带宽。
     * 独立率高的专题上移加难（+100~+300），反复参考题解/卡住的专题下移补基础（−200~0），样本不足维持默认 ±200。
     */
    private Map<String, double[]> topicStats(Workspace workspace) {
        Map<String, double[]> stats = new HashMap<>(); // [independent, samples]
        for (Feedback feedback : workspace.feedback) {
            if ("unverified".equals(feedback.outcome)) continue;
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
            plan.tasks = workspace.plan.tasks.stream().filter(task -> retained(workspace, task))
                    .map(task -> store.copy(task, Task.class)).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        }
        if (workspace.plan != null && monday.equals(workspace.plan.weekStart) && workspace.plan.temporaryBudget) {
            plan.dailyMinutes = new ArrayList<>(workspace.plan.dailyMinutes);
            plan.temporaryBudget = true;
        }
        plan.timeEcho = applyTimeInstruction(plan.dailyMinutes, instruction);
        plan.temporaryBudget |= !plan.timeEcho.isEmpty();
        List<String> specific = requestedTopics(instruction);
        plan.requestedTopics = specific.isEmpty() ? new ArrayList<>(workspace.profile.topics) : specific;
        if (!specific.isEmpty()) {
            plan.timeEcho += (plan.timeEcho.isBlank() ? "" : " · ") + "本次限定 " + String.join("、", specific);
        }
        if (instruction != null && !instruction.isBlank() && (plan.timeEcho.isBlank()
                || (specific.isEmpty() && instruction.matches("(?s).*(只做|只练|不练|不要|排除|专项|只刷|只安排).*")))) {
            plan.constraintNotice = "部分要求无法自动核实，请逐项检查专题、难度和时间后再应用。";
        }
        plan.context = new ArrayList<>(memory);

        Map<String, Double> calibration = calibration(workspace);
        Set<String> used = new HashSet<>();
        plan.tasks.forEach(task -> used.add(task.problemId));
        Map<String, Problem> catalog = new HashMap<>();
        store.problems().forEach(problem -> catalog.put(problem.id, problem));
        var assessment = workspace.assessment != null && !workspace.assessment.results.isEmpty()
                ? workspace.assessment : workspace.assessmentHistory.stream().filter(test -> !test.results.isEmpty()).findFirst().orElse(null);
        List<Feedback> usableFeedback = memoryService.visibleFeedback(userId, workspace);
        String assessmentFocus = assessment == null ? "" : assessment.results.stream()
                .filter(result -> "attempted".equals(result.status()))
                .map(result -> catalog.get(result.problemId())).filter(Objects::nonNull)
                .flatMap(problem -> problem.tags.stream()).filter(plan.requestedTopics::contains)
                .findFirst().orElse("");
        String focus = !assessmentFocus.isEmpty() ? assessmentFocus : usableFeedback.stream()
                .filter(feedback -> !"independent".equals(feedback.outcome) && !"unverified".equals(feedback.outcome))
                .sorted(Comparator.comparing((Feedback f) -> Objects.toString(f.createdAt, "")).reversed())
                .map(feedback -> catalog.get(feedback.problemId)).filter(Objects::nonNull)
                .flatMap(p -> p.tags.stream()).filter(plan.requestedTopics::contains).findFirst().orElse("");
        List<Problem> ranked = new ArrayList<>(candidates(userId, workspace, plan.requestedTopics));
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
        // Only shuffle within equal difficulty tiers, so unrated tasks cannot displace available target tasks.
        Comparator<Problem> distanceOrder = Comparator.comparingLong(p -> distance(p, trainingLevel(workspace)));
        focusPool.sort(distanceOrder);
        normalPool.sort(distanceOrder);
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
                        : "符合你选择的" + String.join("、", plan.requestedTopics.stream().filter(topic -> topics.matches(problem, topic)).toList()) + "专题，预计用时适合当天安排。";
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
        boolean focused = !focus.isBlank() && plan.tasks.stream().filter(t -> !retained(workspace, t))
                .map(t -> catalog.get(t.problemId)).filter(Objects::nonNull).anyMatch(p -> p.tags.contains(focus));
        plan.explanation = added == 0
                ? "当前难度带内没有能排入本周的候选题，请检查题库覆盖、训练专题与剩余时间。"
                : "本周安排 " + added + " 道新题，按 " + trainingLevel(workspace) + " 分附近的难度和每天可用时间筛选。"
                + (focused ? "结合近期记录，优先巩固" + focus + "。" : "")
                + (plan.tasks.size() > added ? "已保留有训练记录的任务。" : "");
        plan.basis = new ArrayList<>(List.of("训练起点 " + trainingLevel(workspace) + " · " + String.join("、", plan.requestedTopics)));
        if (plan.dailyMinutes.stream().allMatch(m -> m == 0) && explicitPause(instruction)) {
            plan.explanation = "本周暂停新练习，已有训练记录全部保留。";
        } else if (added == 0) {
            plan.constraintNotice = "本周没有能排入的候选题。可放宽专题、增加可用时间或保留原计划。";
        }
        var kept = plan.tasks.stream().filter(t -> "todo".equals(t.status) && retained(workspace, t)).toList();
        if (!kept.isEmpty()) {
            int reserved = kept.stream().mapToInt(t -> t.minutes).sum();
            boolean overflow = kept.stream().anyMatch(t -> plan.tasks.stream().filter(other -> other.day == t.day)
                    .mapToInt(other -> other.minutes).sum() > plan.dailyMinutes.get(t.day));
            plan.constraintNotice = (plan.constraintNotice + " 已保留进行中或已约复测的 " + kept.size()
                    + " 题，共 " + reserved + " 分钟。新要求只作用于新增题。"
                    + (overflow ? "保留任务超出新预算，请调整当天时间或移除尚未开始的复测。" : "")).strip();
        }
        // A general check can still help on another topic. Do not promote repeats of one problem
        // into a cross-problem claim, even when those were separate real practice sessions.
        Set<String> crossProblem = new HashSet<>();
        AbilityDetails.mistakes(distinctProblems(usableFeedback)).stream().filter(item -> item.count() >= 2)
                .forEach(item -> crossProblem.add(item.name()));
        AbilityDetails.mistakes(usableFeedback).stream().filter(item -> item.count() >= 2).limit(2)
                .forEach(item -> plan.basis.add("训练前检查 · " + item.name()
                        + (crossProblem.contains(item.name()) ? "（多道题）" : "（来自复练记录）") + item.reminder()));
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

    static List<Feedback> distinctProblems(List<Feedback> feedback) {
        Map<String,Feedback> byProblem = new LinkedHashMap<>();
        feedback.stream().sorted(Comparator.comparing(f -> Objects.toString(f.createdAt, "")))
                .forEach(f -> byProblem.put(f.problemId, f));
        return byProblem.values().stream().sorted(Comparator.comparing(f -> Objects.toString(f.createdAt, ""))).toList();
    }

    /** 同一专题的历史「实际用时 / 估计用时」中位数，用于把排期从拍脑袋变成按证据估算。 */
    private Map<String, Double> calibration(Workspace workspace) {
        Map<String, List<Double>> ratios = new HashMap<>();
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

    private static boolean explicitPause(String instruction) {
        var requested = Nlp.timeIntent(instruction).overrides();
        return requested.size() == 7 && requested.values().stream().allMatch(m -> m == 0);
    }

    /** An unsuccessful search may be inspected, but must never erase a week of work. */
    static String applyBlockedReason(Workspace workspace, Plan plan, String instruction) {
        if (plan.tasks.stream().anyMatch(task -> !retained(workspace, task)) || explicitPause(instruction)) return "";
        boolean losesTasks = workspace.plan != null && workspace.plan.tasks.stream()
                .anyMatch(task -> !retained(workspace, task));
        if (plan.tasks.isEmpty() || losesTasks)
            return "未排入新题，无法应用。请增加时间或放宽专题，原计划会保留。";
        return "";
    }

    private String applyTimeInstruction(List<Integer> budgets, String instruction) {
        Nlp.TimeIntent intent = Nlp.timeIntent(instruction);
        intent.overrides().forEach(budgets::set);
        return Nlp.echo(intent);
    }
}
