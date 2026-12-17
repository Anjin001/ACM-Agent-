package cn.xunlian;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class Models {
    private Models() {}

    public static class Profile {
        public String name = "新同学";
        public String handle = "";
        public String competitionDate = "";
        public String achievements = "";
        public String goal = "巩固算法基础，形成稳定训练节奏";
        public List<String> topics = new ArrayList<>(List.of("二分", "搜索"));
        public int level = 1000;
        public boolean manualLevel;
        public List<Integer> dailyMinutes = new ArrayList<>(List.of(45, 60, 45, 60, 60, 90, 0));
    }

    public static class Problem {
        public String id;
        public String platform;
        public String code;
        public String title;
        public String url;
        public List<String> tags = new ArrayList<>();
        public List<String> sourceTags = new ArrayList<>();
        public int minLevel = 800;
        public int maxLevel = 1600;
        public Integer rating;
        public boolean historicalOnly;
        public String difficulty;
        public int minutes = 40;
        public String provenance = "人工精选";
    }

    public static class Task {
        public String id;
        public String problemId;
        /** 换计划后从此任务续练时，保留原练习的链接和复盘归属。 */
        public String resumedPracticeId;
        public String reviewClaimId;
        public String practiceKey() { return resumedPracticeId == null ? id : resumedPracticeId; }
        public int day;
        public int minutes;
        public String status = "todo";
        public String reason;
    }

    public static class Plan {
        public String weekStart;
        /** 生成、采用或恢复的时间，用于历史版本列表展示；旧数据可能为空。 */
        public String createdAt = "";
        public List<Integer> dailyMinutes = new ArrayList<>();
        public int version = 1;
        public String engine = "rules";
        public String modelMessage;
        public String explanation = "根据目标专题、题目难度和可用时间安排训练。";
        /** 计划所依据的记忆条目或画像结论，逐条可在界面上核对。 */
        public List<String> basis = new ArrayList<>();
        /** 本次对自然语言时间要求的解析回显，例如「周六 30 分钟；周四休息」。 */
        public String timeEcho = "";
        public List<String> requestedTopics = new ArrayList<>();
        public List<String> context = new ArrayList<>();
        public String constraintNotice = "";
        public boolean temporaryBudget;
        public List<Task> tasks = new ArrayList<>();
    }

    public static class Feedback {
        public String id;
        public String taskId;
        public String problemId;
        public String outcome;
        public int minutes;
        public String note;
        public String editorialNotes;
        public String mistakeNote;
        /** 单题陪练：仅学员已核实的错因；空串表示未确认，null 表示旧版反馈。 */
        public String confirmedCause;
        public String confirmedTopic; // Optional disambiguation among this problem’s own tags.
        public String reviewClaimId;
        public boolean checkedTarget;
        public long firstHelpAt;
        public String createdAt;
        /** 由复盘文字抽取出的错因标签，用于画像与记忆。 */
        public List<String> causes = new ArrayList<>();
    }

    public static class Proposal {
        public String id;
        public int baseVersion;
        public String instruction = "";
        public String memoryVersion = "";
        public String applyBlockedReason = "";
        public Plan plan;
        public String reason;
        public String engine;
        public String modelMessage;
        public List<String> basis = new ArrayList<>();
    }

    /** 学员保存下来的可复用训练方案，供其他学员在方案库中直接采用。 */
    public static class PlanTemplate {
        public String id;
        /** 方案名称，由保存者命名。 */
        public String title;
        /** 使用心得或适用说明。 */
        public String description = "";
        public long authorId;
        /** 保存时的昵称快照，避免展示账号 ID。 */
        public String author = "";
        public String createdAt;
        /** 被其他学员采用的次数。 */
        public int useCount;
        /** 保存时的训练专题，作为浏览筛选线索。 */
        public List<String> topics = new ArrayList<>();
        /** 保存时的难度参考。 */
        public Integer level;
        /** 方案本体，复用时按任务重新生成 ID、重置状态。 */
        public Plan plan;
        /** 任务数，列表展示用，读取时由服务端回填，不单独入库。 */
        public int taskCount;
        /** 当前登录者是否为作者，读取列表时回填，不入库。 */
        public boolean mine;
        /** 任务题目展示名映射（problemId -> "code · title"），读取列表时回填，不入库。 */
        public Map<String, String> problemTitles = new java.util.LinkedHashMap<>();
    }

    public static class SyncInfo {
        public String handle = "";
        public String syncedAt;
        public int submissionCount;
        public int solvedCount;
        public int newAcceptedCount;
        public int fishEarned;
        public boolean truncated;
        public Long coverageStartsAt;
        public Long fetchStartedAt;
        public boolean fullHistory;
        public String lastFullSyncAt;
        public long lastSubmissionId;
        public Integer rating;
    }

    public static class PetLog {
        public String action;
        public int deltaFish;
        public int deltaSnacks;
        public int deltaStars;
        public int deltaExp;
        public String reason;
        public String createdAt;

        public PetLog() {}

        public PetLog(String action, int deltaFish, int deltaExp, String reason, String createdAt) {
            this.action = action;
            this.deltaFish = deltaFish;
            this.deltaExp = deltaExp;
            this.reason = reason;
            this.createdAt = createdAt;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class PetState {
        public int fish = 3;
        public int totalFishEarned = 3;
        public int totalFishFed = 0;
        public int exp = 0;
        public int level = 1;
        public int energy = 80;
        public String theme = "light";
        public String balloonColor = "green";
        public String lastFedAt = "";
        public int snacks, stars;
        public java.util.Set<String> rewardedProblemIds = new java.util.LinkedHashSet<>();
        public java.util.Set<String> bonusKeys = new java.util.LinkedHashSet<>();
        public List<PetLog> recentLogs = new ArrayList<>();
    }

    /** A short personal annotation is distinct from a scored or timed training session. */
    /** User-supplied debugging fixture. Excluded from memory extraction and coach prompts. */
    public record DebugSample(String input, String expected, String actual) {}
    public record ProblemNote(String id, String problemId, String text, String topic, String createdAt, DebugSample sample) {}

    public static class Workspace {
        public Profile profile = new Profile();
        public Plan plan;
        public List<Feedback> feedback = new ArrayList<>();
        public Map<String, ProblemNote> problemNotes = new java.util.HashMap<>();
        public Map<String, PracticeController.Practice> practices = new java.util.HashMap<>();
        public List<Plan> history = new ArrayList<>();
        public Proposal proposal;
        public SyncInfo sync = new SyncInfo();
        public AssessmentService.Assessment assessment;
        public List<AssessmentService.Assessment> assessmentHistory = new ArrayList<>();
        public Map<String, Integer> learningHints = new java.util.HashMap<>();
        public List<Assessment> assessments = new ArrayList<>();
        public List<ChallengeResult> challenges = new ArrayList<>();
        @com.fasterxml.jackson.annotation.JsonIgnore public PetState pet = new PetState();
    }

    // ---------------------------------------------------------------- 教练记忆

    public static class Observation {
        public String id;
        /** goal 有效目标 / error_pattern 易错点 / code_issue 代码问题 / strength 优势 / constraint 约束 */
        public String kind;
        public String statement;
        public String detail;
        /** feedback / review / profile / sync / manual */
        public String sourceType;
        public String sourceId;
        public double weight = 1;
        public boolean active = true;
        public String createdAt;
        public String updatedAt;
        public String topic = "", cause = "", status = "recorded", dueOn = "", reminder = "";
        public int practiceCount, problemCount, validations;
        public boolean due;
        public List<MemoryEvidence> evidence = new ArrayList<>();
    }

    public record MemoryEvidence(String feedbackId, String problemId, String code, String createdAt,
                                 String role, String detail) {}

    public static class Event {
        public String id;
        public String type;
        public String summary;
        public String createdAt;
    }

    // ---------------------------------------------------------------- 能力画像

    public static class Evidence {
        public String problemId;
        public String code;
        public String title;
        public String outcome;
        public int minutes;
        public int estimate;
        public String date;
        public List<String> tags = new ArrayList<>();
    }

    public static class TopicStat {
        public String name;
        /** 1～5 级；样本不足时为 null。 */
        public Integer level;
        public int samples;
        public int independent;
        public int editorial;
        public int stuck;
        public double independentRate;
        public Integer avgRating;
        public int avgMinutes;
        public int avgEstimate;
        /** 实际用时 − 排期估计，正数表示比预估更慢。 */
        public int bias;
        public List<Evidence> evidence = new ArrayList<>();
    }

    public static class BucketStat {
        public String label;
        public Integer minRating;
        public Integer maxRating;
        public int attempts;
        public int independent;
        public double rate;
    }

    public record PlatformCoverage(String topic, int attempted, int accepted) {}

    public record RatingBucket(int rating, int accepted, int attempted) {}

    public record DifficultyCell(String band, int minRating, int solved, int attempted, int independent, int assisted) {}

    public record AreaDifficultyRow(String area, List<DifficultyCell> cells, int totalSolved) {}

    public record ActivityDay(String date, int cfSubmissions, int cfAccepted, int reviews) {}

    public record UpsolvingItem(Problem problem, String problemId, int attempts, String lastVerdict,
                                long lastSubmittedAt, boolean inPlan) {}

    // ---------------------------------------------------------------- 训练效用

    /** 单题训练效用：一次反馈对能力发展的贡献，可逐项解释。 */
    public record UtilityPoint(String problemId, String topic, double gain, double valence, double cost, double utility,
                               String outcome, int minutes, int estimate, String createdAt) {}

    /** 某专题的效用聚合：累计效用、样本数、平均单题效用、近期趋势方向。 */
    public static class TopicUtility {
        public String name;
        public double totalUtility;
        public int samples;
        public double avgUtility;
        /** +1 上升 / 0 持平 / -1 下降 */
        public int slope;
    }

    /** 按周聚合的效用序列，用于画成长曲线。 */
    public record UtilityBucket(String weekStart, int samples, double utility, double independentRate) {}

    /** 效用总览：全局趋势、斜率、专题效用、近期回执文案。 */
    public static class UtilitySummary {
        public double totalUtility;
        public int samples;
        public double avgUtility;
        /** +1 上升 / 0 持平 / -1 下降 */
        public int slope;
        public List<UtilityPoint> points = new ArrayList<>();
        public List<UtilityBucket> trend = new ArrayList<>();
        public List<TopicUtility> topics = new ArrayList<>();
        /** 一句面向学员的效用回执，例如「本周效用 +0.32，独立完成率由 40% → 55%」。 */
        public String receipt = "";
    }

    public record TimedEvidence(String problemId, String title, String status, int submissions,
                                Long firstAcceptedSeconds, long assessedAt) {}

    public record AbilityArea(String name, List<String> topics, Integer level, int samples,
                              int independent, int codeforcesAttempted, int codeforcesAccepted,
                              Integer cfReferenceLevel) {}

    public static class ProfileModel {
        public List<AbilityDetails.Group> skillGroups = new ArrayList<>();
        public List<AbilityDetails.Mistake> recurringMistakes = new ArrayList<>();
        public List<AbilityArea> abilityAreas = new ArrayList<>();
        public List<PlatformCoverage> codeforcesCoverage = new ArrayList<>();
        public boolean codeforcesCoverageTruncated;
        public List<TimedEvidence> timedEvidence = new ArrayList<>();
        public List<TopicStat> topics = new ArrayList<>();
        public List<BucketStat> buckets = new ArrayList<>();
        public int samples;
        public double independentRate;
        public int pendingConfirmation;
        public int trainedMinutes;
        public List<String> strengths = new ArrayList<>();
        public List<String> weaknesses = new ArrayList<>();
        public String summary = "";
        public String engine = "rules";
        public List<String> basis = new ArrayList<>();
        /** 训练效用总览，来自 UtilityModeler，随画像一起返回。 */
        public UtilitySummary utility;
        /** CF 已同步题目的按分值段分布（800, 900, ...），冷启动即可展示。 */
        public List<RatingBucket> cfRatingBuckets = new ArrayList<>();
        /** 近 182 天（26 周）每日活跃热力图（CF 提交 + 站内复盘）。 */
        public List<ActivityDay> activityHeatmap = new ArrayList<>();
        /** 领域 × CF 难度段掌握矩阵（参考 AtCoder Problems）。 */
        public List<AreaDifficultyRow> areaDifficultyMatrix = new ArrayList<>();
        public int currentStreak;
        public int activeDays90;
    }

    // ---------------------------------------------------------------- 代码审查

    public static class SourceFile {
        public String name;
        public String content;
    }

    public static class ReviewedFile {
        public String name;
        public int lines;
        public int chars;

        public ReviewedFile() {}

        public ReviewedFile(String name, int lines, int chars) {
            this.name = name;
            this.lines = lines;
            this.chars = chars;
        }
    }

    public static class Finding {
        public String file;
        public int line;
        /** high / medium / low */
        public String severity = "low";
        public String kind;
        public String message;
        public String suggestion;
        public String excerpt;
    }

    public static class CodeReview {
        public String id;
        public String taskId;
        public String problemId;
        public String problemTitle;
        public String engine = "rules";
        public String createdAt;
        public List<ReviewedFile> files = new ArrayList<>();
        public List<Finding> findings = new ArrayList<>();
        public String summary = "";
        public int high;
        public int medium;
        public int low;
    }

    public record Question(String id, String route, String topic, String prompt, List<String> options, int answer, String explanation, List<String> hints) {}
    public record AssessmentItem(String questionId, String topic, int chosen, int answer, boolean correct, int hintLevel, String explanation) {}
    public record Assessment(String id, String route, int correct, int total, String createdAt, List<AssessmentItem> items, List<String> suggestedTopics) {}
    public record AssessmentRequest(long revision, String route, Map<String, Integer> answers) {}
    public record HintRequest(long revision, String questionId) {}
    public record ChallengeRequest(long revision, String challengeId, List<Integer> numbers, Integer target, int fix, String explanation) {}
    public record ChallengeResult(String id, String challengeId, List<Integer> numbers, Integer target, String buggyOutput, String referenceOutput, boolean counterexample, boolean correctFix, String explanation, String createdAt) {}

    public record Account(long id, String username, String passwordHash, boolean demo) {}
    public record Snapshot(long revision, Workspace workspace) {}
    public record Credentials(String username, String password, boolean remember) {}
    public record ProfileRequest(long revision, Profile profile) {}
    public record RevisionRequest(long revision) {}
    public record AddTaskRequest(long revision, String problemId, Integer day, Integer minutes, String reason, boolean allowOvertime) {}
    public record RestoreRequest(long revision, int version) {}
    public record FeedbackRequest(long revision, String taskId, String outcome, int minutes, String note, String editorialNotes, String mistakeNote, boolean checkedTarget) {}
    public record AdjustRequest(long revision, String instruction) {}
    public record AcceptRequest(long revision, String proposalId, String instruction, boolean updateDefaults) {}
    public record TemplateSaveRequest(String title, String description) {}
    public record TemplateUseRequest(long revision) {}
    public record Submission(long id, String problemId, String verdict, long createdAt) {}
    public record CodeReviewRequest(String problemId, String taskId, List<SourceFile> files) {}
    public record MemoryRequest(String kind, String statement, String detail) {}
    public record MemoryCorrection(String statement, Boolean active) {}
    public record SyncRequest(String mode) {}
    public record ProblemRow(Problem problem, String completion, Long firstAcceptedAt, Long lastAcceptedAt, int acceptedSubmissions) {}
    public record ProblemPage(List<ProblemRow> items, int total, int page, int pageSize, int pages) {}

    public static class Topic {
        public String name;
        public String category;
        public String cfTag;
        public String summary;
        public List<String> prerequisites = new ArrayList<>();
        public List<String> steps = new ArrayList<>();
        public List<String> examples = new ArrayList<>();
    }
}
