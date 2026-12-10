package cn.xunlian;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;
import java.util.UUID;

import static cn.xunlian.Models.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DatabaseMigratorTest {
    @Test
    void recordsAndChecksTheSha256OfEachVersion() throws Exception {
        SQLiteDataSource source = dataSource();
        DatabaseMigrator migrator = new DatabaseMigrator(source);
        JdbcTemplate db = new JdbcTemplate(source);

        migrator.migrate();
        var installed = db.queryForList("SELECT * FROM schema_migrations ORDER BY version");
        assertThat(installed).hasSize(4);
        assertThat(installed.get(0)).containsEntry("version", "1").containsEntry("description", "baseline");
        assertThat(installed.get(1)).containsEntry("version", "2").containsEntry("description", "normalized and security");
        assertThat(installed.get(2)).containsEntry("version", "3").containsEntry("description", "judge and hints");
        assertThat(installed.get(3)).containsEntry("version", "4").containsEntry("description", "contests reviews atcoder teams");
        for (var row : installed) {
            String script = "db/migration/sqlite/V" + row.get("version") + "__"
                    + row.get("description").toString().replace(' ', '_') + ".sql";
            try (var bytes = new ClassPathResource(script).getInputStream()) {
                String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.readAllBytes()));
                assertThat(row).containsEntry("checksum", expected);
            }
        }
        assertThat(db.queryForList("SELECT name FROM sqlite_master WHERE type='index'", String.class))
                .contains("idx_workspace_tasks_user_status", "idx_workspace_feedback_user",
                        "idx_review_schedules_user_status_due", "idx_virtual_contests_user_started");
        migrator.migrate();
        assertThat(db.queryForList("SELECT * FROM schema_migrations ORDER BY version")).isEqualTo(installed);

        db.update("UPDATE schema_migrations SET checksum='tampered' WHERE version='2'");
        assertThatThrownBy(migrator::migrate).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("checksum mismatch for V2");
    }

    @Test
    void rollsBackSqliteDdlAndHistoryTogetherWhenAMigrationFails() {
        SQLiteDataSource source = dataSource();
        DatabaseMigrator migrator = new DatabaseMigrator(source);
        JdbcTemplate db = new JdbcTemplate(source);
        db.execute("CREATE VIEW workspace_feedback AS SELECT 1 AS user_id");

        assertThatThrownBy(migrator::migrate).hasMessageContaining("migration V2");
        assertThat(db.queryForList("SELECT name FROM sqlite_master WHERE type='table'", String.class))
                .doesNotContain("accounts", "workspace_tasks", "schema_migrations");

        db.execute("DROP VIEW workspace_feedback");
        migrator.migrate();
        assertThat(db.queryForList("SELECT version FROM schema_migrations ORDER BY version", String.class))
                .containsExactly("1", "2", "3", "4");
    }

    @Test
    void backfillsLegacyWorkspacesWithoutChangingTheirRevisionOrJson() throws Exception {
        SQLiteDataSource source = dataSource();
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(source);
        JdbcTemplate db = new JdbcTemplate(source);
        var store = new CoachStore(db, new ObjectMapper(), new TransactionTemplate(new DataSourceTransactionManager(source)),
                new DatabaseMigrator(source), Clock.systemUTC());

        Workspace workspace = new Workspace();
        workspace.plan = new Plan();
        workspace.plan.weekStart = "2026-12-07";
        Task task = new Task();
        task.id = "legacy-task";
        task.problemId = "CF-4-A";
        task.status = "independent";
        workspace.plan.tasks.add(task);
        Feedback feedback = new Feedback();
        feedback.taskId = task.id;
        feedback.problemId = task.problemId;
        feedback.outcome = task.status;
        workspace.feedback.add(feedback);
        String payload = store.encode(workspace);
        db.update("INSERT INTO accounts(id,username,password_hash) VALUES(1,'legacy','unused')");
        db.update("INSERT INTO workspaces(user_id,revision,payload) VALUES(1,7,?)", payload);

        store.initialize();
        assertThat(store.snapshot(1).revision()).isEqualTo(7);
        assertThat(db.queryForObject("SELECT payload FROM workspaces WHERE user_id=1", String.class)).isEqualTo(payload);
        assertThat(store.queryTaskRows(1)).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("task_id", task.id).containsEntry("status", task.status));
        assertThat(store.queryFeedbackRows(1)).singleElement().satisfies(row -> assertThat(row)
                .containsEntry("task_id", task.id).containsEntry("outcome", feedback.outcome));
    }

    private SQLiteDataSource dataSource() {
        SQLiteDataSource source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + Path.of("target", "migration-" + UUID.randomUUID() + ".db").toAbsolutePath()
                + "?busy_timeout=5000&foreign_keys=on");
        return source;
    }
}
