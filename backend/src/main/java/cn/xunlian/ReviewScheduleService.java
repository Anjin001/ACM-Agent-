package cn.xunlian;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static cn.xunlian.Models.*;
import static cn.xunlian.SessionSupport.bad;

@Service
public class ReviewScheduleService {
    private static final int[] INTERVALS = {1, 3, 7, 14, 30};
    private static final Set<String> OUTCOMES = Set.of("remembered", "fuzzy", "forgot");

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final CoachStore store;
    private final CoachMemory memory;
    private final Clock clock;

    public ReviewScheduleService(JdbcTemplate db, TransactionTemplate tx, CoachStore store, CoachMemory memory, Clock clock) {
        this.db = db;
        this.tx = tx;
        this.store = store;
        this.memory = memory;
        this.clock = clock;
    }

    public record Item(Problem problem, int stage, int intervalDays, String dueAt, long overdueDays,
                       String lastOutcome, List<String> causes, String note, int reviewCount, String status) {}
    public record Due(int dueCount, int upcomingCount, int masteredCount, List<Item> dueItems, List<Item> upcomingItems) {}
    public record Mistakes(Map<String, Integer> causeCounts, List<Item> items) {}
    public record Checkin(String outcome, Integer minutes, String note) {}

    public Due due(long userId) {
        return tx.execute(status -> {
            Instant now = clock.instant();
            return summarize(load(userId, now), now);
        });
    }

    public Mistakes mistakes(long userId, String cause, String status) {
        return tx.execute(transaction -> {
            List<Item> scoped = load(userId, clock.instant()).stream()
                    .filter(item -> "all".equals(status) || status.equals(item.status()))
                    .toList();
            Map<String, Integer> counts = new TreeMap<>();
            scoped.forEach(item -> item.causes().forEach(tag -> counts.merge(tag, 1, Integer::sum)));
            List<Item> filtered = scoped.stream().filter(item -> "all".equals(cause) || item.causes().contains(cause)).toList();
            return new Mistakes(counts, filtered);
        });
    }

    public Due checkin(long userId, String problemId, Checkin request) {
        String outcome = Objects.toString(request.outcome(), "");
        if (!OUTCOMES.contains(outcome)) bad("请选择有效的复习结果");
        if (request.minutes() != null && (request.minutes() < 0 || request.minutes() > 600)) bad("复习用时需在 0～600 分钟之间");
        String note = request.note() == null ? null : request.note().strip();
        if (note != null && note.length() > 1500) bad("复习笔记最多 1500 个字符");
        return tx.execute(transaction -> {
            Instant now = clock.instant();
            Item item = load(userId, now).stream().filter(entry -> problemId.equals(entry.problem().id)).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到这道复习题"));
            int stage = item.stage();
            int interval = item.intervalDays();
            String status = "active";
            switch (outcome) {
                case "remembered" -> {
                    if (stage == INTERVALS.length) status = "mastered";
                    else stage++;
                    interval = INTERVALS[stage - 1];
                }
                case "fuzzy" -> { /* Retain the stage's interval for future check-ins. */ }
                case "forgot" -> {
                    stage = 1;
                    interval = INTERVALS[0];
                }
                default -> throw new IllegalStateException("Invalid check-in outcome");
            }
            int waitDays = "fuzzy".equals(outcome) ? Math.max(1, interval / 2) : interval;
            db.update("""
                    UPDATE review_schedules SET stage=?, interval_days=?, due_at=?, last_outcome=?, note=?,
                        review_count=review_count+1, status=?, last_reviewed_at=?, updated_at=?
                    WHERE user_id=? AND problem_id=?
                    """, stage, interval, now.plus(waitDays, ChronoUnit.DAYS).toString(), outcome,
                    note == null ? item.note() : note, status, now.toString(), now.toString(), userId, problemId);
            String label = switch (outcome) {
                case "remembered" -> "记得解法";
                case "fuzzy" -> "记忆模糊";
                default -> "忘记解法";
            };
            memory.event(userId, "review_checkin", "复习 " + item.problem().title + "：" + label
                    + (request.minutes() == null ? "" : "，用时 " + request.minutes() + " 分钟"));
            return summarize(items(userId, now), now);
        });
    }

    // Called inside PlanController's workspace transaction.
    void enrollFromFeedback(long userId, Feedback feedback) {
        if (!eligible(feedback)) return;
        Instant now = clock.instant();
        Schedule schedule = schedule(feedback, now);
        int changed = db.update("""
                UPDATE review_schedules SET stage=?, interval_days=?, due_at=?, last_outcome=?, causes=?, note=?,
                    status='active', updated_at=? WHERE user_id=? AND problem_id=?
                """, schedule.stage(), schedule.interval(), schedule.dueAt(), feedback.outcome,
                schedule.causes(), schedule.note(), now.toString(), userId, feedback.problemId);
        if (changed == 0 && !db.queryForList("SELECT problem_id FROM review_schedules WHERE user_id=? AND problem_id=?",
                String.class, userId, feedback.problemId).contains(feedback.problemId)) {
            insert(userId, feedback, schedule, now);
        }
    }

    private List<Item> load(long userId, Instant now) {
        Workspace workspace = store.lockWorkspace(userId).workspace();
        Set<String> known = new HashSet<>(db.queryForList("SELECT problem_id FROM review_schedules WHERE user_id=?", String.class, userId));
        workspace.feedback.stream().filter(ReviewScheduleService::eligible)
                .sorted(Comparator.comparing((Feedback feedback) -> feedbackTime(feedback, now)).reversed())
                .filter(feedback -> known.add(feedback.problemId))
                .forEach(feedback -> insert(userId, feedback, schedule(feedback, feedbackTime(feedback, now)), now));
        return items(userId, now);
    }

    private void insert(long userId, Feedback feedback, Schedule schedule, Instant now) {
        db.update("""
                INSERT INTO review_schedules(user_id,problem_id,stage,interval_days,due_at,last_outcome,causes,note,updated_at)
                VALUES(?,?,?,?,?,?,?,?,?)
                """, userId, feedback.problemId, schedule.stage(), schedule.interval(), schedule.dueAt(),
                feedback.outcome, schedule.causes(), schedule.note(), now.toString());
    }

    private static boolean eligible(Feedback feedback) {
        return feedback.problemId != null && feedback.outcome != null
                && ("stuck".equals(feedback.outcome) || "editorial".equals(feedback.outcome)
                || !causes(feedback).isEmpty() || !Objects.toString(feedback.mistakeNote, "").isBlank());
    }

    private static List<String> causes(Feedback feedback) {
        return feedback.causes == null ? List.of() : feedback.causes.stream()
                .filter(Objects::nonNull).map(String::strip).filter(tag -> !tag.isEmpty()).distinct().toList();
    }

    private record Schedule(int stage, int interval, String dueAt, String causes, String note) {}

    private Schedule schedule(Feedback feedback, Instant enrolledAt) {
        int stage = switch (feedback.outcome) {
            case "stuck" -> 1;
            case "editorial" -> 2;
            default -> 3;
        };
        int interval = INTERVALS[stage - 1];
        Instant due = enrolledAt.plus(interval, ChronoUnit.DAYS);
        String note = Objects.toString(feedback.mistakeNote, "");
        if (note.isBlank()) note = Objects.toString(feedback.note, "");
        return new Schedule(stage, interval, due.toString(), store.encode(causes(feedback)), note);
    }

    private static Instant feedbackTime(Feedback feedback, Instant fallback) {
        if (feedback.createdAt == null) return fallback;
        try {
            return Instant.parse(feedback.createdAt);
        } catch (DateTimeParseException ex) {
            return fallback;
        }
    }

    private List<Item> items(long userId, Instant now) {
        return db.query("SELECT * FROM review_schedules WHERE user_id=?", (row, index) -> {
            String id = row.getString("problem_id");
            Problem problem = store.problem(id);
            if (problem == null) {
                problem = new Problem();
                problem.id = id;
                problem.title = id;
                problem.code = id;
            }
            Instant due = Instant.parse(row.getString("due_at"));
            String causes = row.getString("causes");
            String status = row.getString("status");
            long overdue = "active".equals(status) ? Math.max(0, ChronoUnit.DAYS.between(due, now)) : 0;
            return new Item(problem, row.getInt("stage"), row.getInt("interval_days"), due.toString(),
                    overdue, row.getString("last_outcome"),
                    causes == null ? List.of() : Arrays.asList(store.decode(causes, String[].class)),
                    Objects.toString(row.getString("note"), ""), row.getInt("review_count"), status);
        }, userId).stream().sorted(Comparator.comparing((Item item) -> Instant.parse(item.dueAt()))
                .thenComparing(item -> item.problem().id)).toList();
    }

    private static Due summarize(List<Item> items, Instant now) {
        List<Item> due = new ArrayList<>();
        List<Item> upcoming = new ArrayList<>();
        int mastered = 0;
        for (Item item : items) {
            if ("mastered".equals(item.status())) mastered++;
            else if (Instant.parse(item.dueAt()).isAfter(now)) upcoming.add(item);
            else due.add(item);
        }
        return new Due(due.size(), upcoming.size(), mastered, due, upcoming);
    }
}
