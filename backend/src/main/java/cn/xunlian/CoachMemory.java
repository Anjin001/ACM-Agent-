package cn.xunlian;

import org.springframework.stereotype.Service;

import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;

import static cn.xunlian.Models.*;

/** 把复盘、代码审查与目标设置沉淀成「有出处的观察」，供画像与计划引用。 */
@Service
public class CoachMemory {
    private final MemoryStore memory;
    private final CoachStore store;
    private final TopicService topics;
    private final RecallExamples examples;

    public CoachMemory(MemoryStore memory, CoachStore store, TopicService topics, RecallExamples examples) {
        this.examples = examples;
        this.topics = topics;
        this.memory = memory;
        this.store = store;
    }

    /** Once per account. Only replay current, dated feedback, never issue rewards on migration. */
    @Transactional
    public synchronized void initialize(long userId) {
        if (!memory.beginImport(userId)) return;
        Workspace w = store.snapshot(userId).workspace();
        observeGoal(userId, w.profile);
        for (Feedback row : w.feedback) {
            if (row.id != null && row.createdAt != null && row.problemId != null)
                observeFeedback(userId, row, store.problem(row.problemId));
        }
    }

    public void observeGoal(long userId, Profile profile) {
        String goal = Objects.toString(profile.goal, "").strip();
        String handle = Objects.toString(profile.handle, "").strip();
        memory.syncProfile(userId, "goal", goal.isEmpty() ? "" : "训练目标：" + goal, "来自个人设置");
        memory.syncProfile(userId, "constraint", handle.isEmpty() ? "" : "CF handle 关联：" + handle, "用于同步公开提交记录");
    }

    // Only a confirmed server-generated diagnosis reaches this path. A separate evidence id
    // lets the learner undo the decision without rewriting original feedback or test results.
    @Transactional
    public void confirmDiagnosis(long user, Problem problem, PracticeSignals.Accepted accepted) {
        var p = accepted.proposal();
        Feedback row = new Feedback();
        row.id = accepted.sourceId();
        row.problemId = problem.id;
        row.createdAt = accepted.time();
        String label = p.topic().isEmpty() ? "近期" : "「" + p.topic() + "」";
        String detail = "来自 " + problem.code + " 的已确认分析 · " + p.summary() + "\n下次检查 · " + p.check();
        memory.linkExample(user,row,problem,p.topic(),p.category(),"error_pattern",
                label + "训练中容易在" + p.category() + "上出错",detail);
    }

    @Transactional
    public void undoDiagnosis(long user, String id) {
        if (!id.startsWith("diag-")) throw new IllegalArgumentException();
        var previous = memory.detach(user,id);
        examples.reconcile(user,id,previous);
    }

    /** Reuse the evidence pipeline, without adding a scored feedback row or a validation. */
    @Transactional
    public void observeProblemNote(long userId, ProblemNote note, Problem problem) {
        Feedback source = new Feedback();
        source.id = note.id();
        source.problemId = problem.id;
        source.createdAt = note.createdAt();
        source.confirmedTopic = note.topic();
        source.confirmedCause = note.text();
        observeFeedback(userId, source, problem);
    }

    @Transactional
    public List<String> observeFeedback(long userId, Feedback f, Problem problem) {
        var previous = memory.detach(userId, f.id);
        String text = f.confirmedCause;
        if (text == null) {
            text = Objects.toString(f.mistakeNote, "").strip();
            if (text.isEmpty() && !"independent".equals(f.outcome)) text = Objects.toString(f.note, "");
        }
        String causeText = text;
        String topic = problem == null ? "" : problem.tags.stream()
                .filter(causeText::contains).max(Comparator.comparingInt(String::length))
                .orElse(problem.tags.isEmpty() ? "" : problem.tags.get(0));
        if (problem != null && f.confirmedTopic != null && !f.confirmedTopic.isBlank()
                && problem.tags.contains(f.confirmedTopic)) topic = f.confirmedTopic;
        // On a scheduled retest the original tag can be the second or third tag of the new problem.
        Observation target = f.reviewClaimId == null || problem == null ? null : memory.list(userId, false).stream()
                .filter(o -> o.id.equals(f.reviewClaimId) && topics.matches(problem, o.topic)).findFirst().orElse(null);
        String label = topic.isEmpty() ? "近期" : "「" + topic + "」";
        List<String> tags = new ArrayList<>();
        for (Nlp.Cause cause : Nlp.causes(text)) {
            tags.add(cause.tag());
            String detail = "来自 " + (problem == null ? f.problemId : problem.code)
                    + (f.id.startsWith("note-") ? " 的卡点 · " : " 的复盘 · ") + clamp(text, 100);
            String causeTopic = target != null && target.cause.equals(cause.tag()) ? target.topic : topic;
            String causeLabel = causeTopic.isEmpty() ? "近期" : "「" + causeTopic + "」";
            memory.linkExample(userId, f, problem, causeTopic, cause.tag(), "error_pattern",
                    causeLabel + "训练中容易在" + cause.tag() + "上出错", detail);
        }
        if (problem != null && f.minutes > 0 && "independent".equals(f.outcome) && f.minutes <= problem.minutes * 0.7) {
            memory.linkExample(userId, f, problem, topic, "", "strength", label + "题目可以明显快于预估时间独立完成",
                    "来自 " + problem.code + " · 预估 " + problem.minutes + " 分钟，实际 " + f.minutes + " 分钟");
        }
        examples.reconcile(userId, f.id, previous);
        return tags;
    }

    // A verification must be scheduled on a fresh task and explicitly checked in its review.
    public boolean recordValidation(long user, Feedback f, Problem p) {
        if (p == null || f.reviewClaimId == null) return false;
        Observation current = memory.list(user, false).stream().filter(o -> o.id.equals(f.reviewClaimId)
                && o.active && !o.cause.isEmpty()).findFirst().orElse(null);
        if (current == null || f.causes.contains(current.cause)
                || current.evidence.stream().anyMatch(e -> p.id.equals(e.problemId()))) return false;
        // Re-confirmation and edits are evaluated at the date of the original attempt. A later
        // check must not retroactively move an earlier attempt's due date.
        Instant date = Instant.parse(f.createdAt);
        Observation claim = new Observation();
        claim.id = current.id;
        claim.kind = current.kind;
        claim.cause = current.cause;
        claim.evidence = current.evidence.stream().filter(e -> !Instant.parse(e.createdAt()).isAfter(date)).toList();
        MemoryStore.summarize(claim, date.atZone(Nlp.ZONE).toLocalDate());
        if (!claim.due || date.isAfter(Instant.now())) return false;
        boolean verified = f.checkedTarget && "independent".equals(f.outcome);
        memory.link(user, claim.id, f, p, verified ? "verified" : "assisted",
                verified ? "独立通过并确认已检查 · " + claim.cause : "本次跟练或尚未确认检查项，未计入独立复测");
        return verified;
    }

    public long firstHelp(long user, String task, String problem) {
        return memory.firstHelp(user, task, problem);
    }

    public void recordHelp(long user, Workspace w, Problem p, String channel) {
        memory.recordHelp(user, w, p, channel);
    }

    public Problem questionProblem(String question, String explicit) {
        var m = Pattern.compile("(?i)(?<![a-z0-9])(?:(?:CF[- ]?)?(\\d{1,5})[- ]?([A-Z]\\d?)|(?:LG[- ]?)?(P\\d{3,6}))(?![a-z0-9])").matcher(question);
        while (m.find()) {
            String id = m.group(3) != null ? "LG-" + m.group(3) : "CF-" + m.group(1) + "-" + m.group(2);
            Problem p = store.problem(id.toUpperCase(Locale.ROOT));
            if (p != null) return p;
        }
        return explicit == null || explicit.isBlank() ? null : store.problem(explicit);
    }

    public void observeReview(long userId, CodeReview review) {
        for (Finding finding : review.findings) {
            if ("low".equals(finding.severity)) continue;
            String statement = "代码审查提示" + finding.kind + "问题：" + clamp(finding.message, 40);
            memory.upsert(userId, "code_issue", statement,
                    finding.file + " 第 " + finding.line + " 行", "review", review.id, "high".equals(finding.severity) ? 1.2 : 0.7);
        }
        memory.event(userId, "code_review", "审查 " + review.files.size() + " 个文件，发现 " + review.findings.size() + " 处问题", review);
    }

    /** Shared by planning, conversation, the companion and the practice coach. */
    public List<String> context(long user, String focus, int limit) {
        return memory.list(user, true).stream()
                .filter(o -> !"profile".equals(o.sourceType))
                .sorted(Comparator.comparingInt((Observation o) -> priority(o, focus)).reversed()
                        .thenComparing(o -> o.updatedAt, Comparator.reverseOrder()))
                .limit(limit)
                .map(o -> {
                    if ("exposure".equals(o.kind)) return "接触过，独立能力未验证 · " + o.statement;
                    if (o.problemCount == 0) return o.statement;
                    String proof = o.evidence.stream().filter(e -> "example".equals(e.role()))
                            .map(MemoryEvidence::code).distinct().limit(3).collect(java.util.stream.Collectors.joining("、"));
                    return o.statement + "（" + o.problemCount + " 道题 · " + proof
                            + (o.dueOn.isBlank() ? "" : " · 复测 " + o.validations + "/2 · " + o.dueOn) + "）"
                            + ((o.problemCount >= 2 || o.sourceId != null && o.sourceId.startsWith("diag-")) && o.validations == 0 ? o.reminder : "");
                }).toList();
    }

    private int priority(Observation o, String focus) {
        int score = switch (o.sourceType) {
            case "manual", "code_workspace" -> 6;
            case "feedback" -> o.validations > 0 ? 3 : Math.min(6, 3 + o.problemCount);
            default -> 1;
        };
        if (o.due) score += 4;
        if (!o.topic.isBlank() && focus.contains(o.topic)) score += 5;
        if (!o.cause.isBlank() && focus.contains(o.cause)) score += 6;
        return score;
    }

    public String version(long user) {
        StringBuilder key = new StringBuilder();
        for (Observation o : memory.list(user, true)) key.append(o.id).append(o.updatedAt).append(o.status).append(o.due);
        return UUID.nameUUIDFromBytes(key.toString().getBytes(StandardCharsets.UTF_8)).toString();
    }

    public List<Feedback> visibleFeedback(long user, Workspace w) {
        Set<String> ignored = new HashSet<>();
        Map<String,Set<String>> kept = new HashMap<>();
        for (Observation o : memory.list(user, false)) {
            for (MemoryEvidence e : o.evidence) {
                if (!o.active || "stable".equals(o.status)) ignored.add(e.feedbackId());
                else if (!o.cause.isEmpty() && "example".equals(e.role()))
                    kept.computeIfAbsent(e.feedbackId(), k -> new LinkedHashSet<>()).add(o.cause);
            }
        }
        List<Feedback> visible = new ArrayList<>();
        for (Feedback f : w.feedback) {
            if (!ignored.contains(f.id)) { visible.add(f); continue; }
            // Free-form notes can mention several causes. For a partially muted review keep
            // the dated outcome and the remaining labels only, never the original prose.
            if (kept.containsKey(f.id)) {
                Feedback row = store.copy(f, Feedback.class);
                row.causes = new ArrayList<>(kept.get(f.id));
                row.confirmedCause = String.join("、", row.causes);
                row.note = row.mistakeNote = row.editorialNotes = "";
                visible.add(row);
            }
        }
        return visible;
    }

    public void event(long userId, String type, String summary) {
        memory.event(userId, type, summary, null);
    }

    private String clamp(String text, int limit) {
        if (text == null) return "";
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() <= limit ? flat : flat.substring(0, limit) + "…";
    }
}
