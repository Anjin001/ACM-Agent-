package cn.xunlian;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

import static cn.xunlian.Models.*;
import static cn.xunlian.SessionSupport.bad;

@Service
public class TeamService {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final CoachStore store;
    private final CfVerificationService verification;
    private final ProfileModeler modeler;
    private final UtilityModeler utility;
    private final AtCoderService atcoder;
    private final Clock clock;

    public TeamService(JdbcTemplate db, TransactionTemplate tx, CoachStore store, CfVerificationService verification,
                       ProfileModeler modeler, UtilityModeler utility, AtCoderService atcoder, Clock clock) {
        this.db = db;
        this.tx = tx;
        this.store = store;
        this.verification = verification;
        this.modeler = modeler;
        this.utility = utility;
        this.atcoder = atcoder;
        this.clock = clock;
    }

    public record Create(String name, String description) {}
    public record Join(String inviteCode) {}
    public record Assign(String title, String description, List<String> problemIds, String dueDate) {}
    public record Teams(List<Summary> teams) {}
    public record Summary(String id, String name, String inviteCode, String description, String myRole, int memberCount) {}
    public record Member(long userId, String name, String handle, boolean handleVerified, String role, String joinedAt) {}
    public record Leader(long userId, String name, String handle, boolean handleVerified, int solvedCount, int weeklyMinutes,
                         double avgUtility, double independentRate) {}
    public record HeatmapRow(long userId, String name, Map<String, Integer> levels) {}
    public record Assignment(String id, String title, String description, String dueDate,
                             List<Problem> problems, Map<String, Integer> completionByMember) {}
    public record Detail(String id, String name, String inviteCode, String description, String myRole, List<Member> members,
                         List<Leader> leaderboard, List<String> heatmapTopics, List<HeatmapRow> heatmap, List<Assignment> assignments) {}
    private record Membership(long userId, String role, String joinedAt) {}
    private record TeamRow(String id, String name, String inviteCode, String description) {}

    public Teams list(long userId) {
        return new Teams(db.query("""
                SELECT t.*, mine.role, (SELECT COUNT(*) FROM team_members roster WHERE roster.team_id=t.id) AS member_count
                FROM teams t JOIN team_members mine ON mine.team_id=t.id
                WHERE mine.user_id=? ORDER BY t.created_at DESC,t.id
                """, (row, index) -> new Summary(row.getString("id"), row.getString("name"), row.getString("invite_code"),
                row.getString("description"), row.getString("role"), row.getInt("member_count")), userId));
    }

    public Detail create(long userId, Create request) {
        String name = required(request.name(), 80, "队伍名称");
        String description = optional(request.description(), 300, "队伍描述");
        String id = tx.execute(transaction -> {
            store.lockWorkspace(userId);
            return store.insertTeam(userId, name, description);
        });
        return detail(userId, id);
    }

    public Detail join(long userId, Join request) {
        String code = Objects.toString(request.inviteCode(), "").strip().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z0-9]{8}")) bad("请输入 8 位队伍邀请码");
        String id = tx.execute(transaction -> {
            store.lockWorkspace(userId);
            TeamRow team = db.query("SELECT * FROM teams WHERE invite_code=?", TeamService::team, code).stream()
                    .findFirst().orElseThrow(TeamService::missingTeam);
            // Serialize new members with cleanup of a team in an expired demo session.
            if (db.update("UPDATE teams SET invite_code=invite_code WHERE id=?", team.id()) == 0) throw missingTeam();
            if (role(userId, team.id()) == null) {
                db.update("INSERT INTO team_members(team_id,user_id,role,joined_at) VALUES(?,?,'member',?)",
                        team.id(), userId, clock.instant().toString());
            }
            return team.id();
        });
        return detail(userId, id);
    }

    public Detail assign(long userId, String teamId, Assign request) {
        String title = required(request.title(), 120, "作业标题");
        String description = optional(request.description(), 500, "作业说明");
        String dueDate = Objects.toString(request.dueDate(), "").strip();
        if (!dueDate.isEmpty()) {
            if (!dueDate.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) bad("截止日期需为 YYYY-MM-DD");
            try {
                LocalDate.parse(dueDate);
            } catch (java.time.format.DateTimeParseException ex) {
                bad("请输入有效的截止日期");
            }
        }
        List<String> ids = request.problemIds();
        if (ids == null || ids.isEmpty() || ids.size() > 15 || ids.stream().anyMatch(id -> id == null || store.problem(id) == null)
                || new HashSet<>(ids).size() != ids.size()) {
            bad("请选择 1～15 道不重复的题库题目");
        }
        tx.executeWithoutResult(transaction -> {
            store.lockWorkspace(userId);
            requireTeam(teamId);
            String role = requireRole(userId, teamId);
            if (!"coach".equals(role)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只有本队教练可以布置作业");
            db.update("""
                    INSERT INTO team_assignments(id,team_id,title,description,problem_ids,due_date,created_at)
                    VALUES(?,?,?,?,?,?,?)
                    """, UUID.randomUUID().toString(), teamId, title, description, store.encode(ids),
                    dueDate.isEmpty() ? null : dueDate, clock.instant().toString());
        });
        return detail(userId, teamId);
    }

    public Detail detail(long userId, String teamId) {
        return tx.execute(transaction -> {
            TeamRow team = requireTeam(teamId);
            String myRole = requireRole(userId, teamId);
            List<Membership> roster = db.query("""
                    SELECT user_id,role,joined_at FROM team_members WHERE team_id=? ORDER BY role,joined_at,user_id
                    """, (row, index) -> new Membership(row.getLong(1), row.getString(2), row.getString(3)), teamId);
            List<Member> members = new ArrayList<>();
            List<Leader> leaders = new ArrayList<>();
            List<HeatmapRow> heatmap = new ArrayList<>();
            Set<String> heatmapTopics = new LinkedHashSet<>();
            Map<String, Set<String>> solvedByMember = new LinkedHashMap<>();
            List<Problem> catalog = store.problems();
            Instant now = clock.instant();
            for (Membership entry : roster) {
                Workspace workspace = store.snapshot(entry.userId()).workspace();
                String name = workspace.profile.name;
                String handle = workspace.profile.handle;
                boolean verified = verification.isVerified(entry.userId(), handle);
                members.add(new Member(entry.userId(), name, handle, verified, entry.role(), entry.joinedAt()));
                Set<String> accepted = store.solved(entry.userId(), handle);
                Set<String> solved = new HashSet<>(accepted);
                workspace.feedback.stream().filter(item -> item.problemId != null
                                && ("independent".equals(item.outcome) || "editorial".equals(item.outcome)))
                        .forEach(item -> solved.add(item.problemId));
                solvedByMember.put(Long.toString(entry.userId()), solved);
                UtilitySummary summary = utility.build(workspace, catalog, Planner.trainingLevel(workspace));
                List<Feedback> weekly = TrainingStats.feedbackBetween(workspace.feedback, now.minus(7, ChronoUnit.DAYS), now.plusNanos(1));
                leaders.add(new Leader(entry.userId(), name, handle, verified, solved.size() + atcoder.solvedTotal(entry.userId()),
                        TrainingStats.minutes(weekly), summary.avgUtility, TrainingStats.independentRate(workspace.feedback)));
                Map<String, Integer> levels = new LinkedHashMap<>();
                for (AbilityArea area : modeler.abilityAreas(workspace, catalog, Set.of(), accepted)) {
                    heatmapTopics.add(area.name());
                    levels.put(area.name(), area.level() == null ? Objects.requireNonNullElse(area.cfReferenceLevel(), 0) : area.level());
                }
                heatmap.add(new HeatmapRow(entry.userId(), name, levels));
            }
            leaders.sort(Comparator.comparingInt(Leader::solvedCount).reversed()
                    .thenComparing(Comparator.comparingDouble(Leader::avgUtility).reversed()).thenComparingLong(Leader::userId));
            return new Detail(team.id(), team.name(), team.inviteCode(), team.description(), myRole, members,
                    leaders, List.copyOf(heatmapTopics), heatmap, assignments(teamId, solvedByMember));
        });
    }

    private List<Assignment> assignments(String teamId, Map<String, Set<String>> solvedByMember) {
        return db.query("SELECT * FROM team_assignments WHERE team_id=? ORDER BY created_at DESC,id", (row, index) -> {
            List<String> ids = Arrays.asList(store.decode(row.getString("problem_ids"), String[].class));
            Map<String, Integer> completion = new LinkedHashMap<>();
            solvedByMember.forEach((member, solved) -> completion.put(member, (int) ids.stream().filter(solved::contains).count()));
            List<Problem> problems = ids.stream().map(store::problem).filter(Objects::nonNull).toList();
            return new Assignment(row.getString("id"), row.getString("title"), row.getString("description"),
                    row.getString("due_date"), problems, completion);
        }, teamId);
    }

    private TeamRow requireTeam(String teamId) {
        return db.query("SELECT * FROM teams WHERE id=?", TeamService::team, teamId).stream()
                .findFirst().orElseThrow(TeamService::missingTeam);
    }

    private static TeamRow team(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new TeamRow(row.getString("id"), row.getString("name"), row.getString("invite_code"), row.getString("description"));
    }

    private String role(long userId, String teamId) {
        return db.queryForList("SELECT role FROM team_members WHERE team_id=? AND user_id=?", String.class, teamId, userId)
                .stream().findFirst().orElse(null);
    }

    private String requireRole(long userId, String teamId) {
        String role = role(userId, teamId);
        if (role == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅队伍成员可以查看");
        return role;
    }

    private static ResponseStatusException missingTeam() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到对应队伍");
    }

    private static String required(String value, int limit, String label) {
        String clean = optional(value, limit, label);
        if (clean.isEmpty()) bad("请填写" + label);
        return clean;
    }

    private static String optional(String value, int limit, String label) {
        String clean = Objects.toString(value, "").strip();
        if (clean.length() > limit) bad(label + "最多 " + limit + " 个字符");
        return clean;
    }
}
