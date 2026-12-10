package cn.xunlian;

import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Component
@DependsOnDatabaseInitialization
public class DatabaseMigrator {
    private static final String CREATE_HISTORY = """
            CREATE TABLE IF NOT EXISTS schema_migrations (
                version VARCHAR(32) PRIMARY KEY,
                description VARCHAR(200) NOT NULL,
                checksum VARCHAR(64) NOT NULL,
                installed_at VARCHAR(40) NOT NULL
            )
            """;
    private static final Pattern FILENAME = Pattern.compile("V([1-9][0-9]{0,31})__(.+)\\.sql");
    private static final String MYSQL_LOCK = "SHA2(CONCAT('xunlian-schema:', DATABASE()), 256)";
    private final DataSource dataSource;

    public DatabaseMigrator(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public void migrate() {
        try (Connection connection = dataSource.getConnection()) {
            String url = connection.getMetaData().getURL().toLowerCase(Locale.ROOT);
            String dialect;
            if (url.startsWith("jdbc:sqlite:")) dialect = "sqlite";
            else if (url.startsWith("jdbc:mysql:")) dialect = "mysql";
            else throw new IllegalStateException("Unsupported database dialect");

            List<Migration> migrations = loadMigrations(dialect);
            if (dialect.equals("mysql")) migrateMySql(connection, migrations);
            else migrateSqlite(connection, migrations);
        } catch (SQLException | IOException ex) {
            throw new IllegalStateException("Database migration failed", ex);
        }
    }

    private List<Migration> loadMigrations(String dialect) throws IOException {
        var resolver = new PathMatchingResourcePatternResolver();
        List<Migration> migrations = new ArrayList<>();
        for (var resource : resolver.getResources("classpath*:db/migration/" + dialect + "/V*.sql")) {
            String filename = resource.getFilename();
            var matcher = FILENAME.matcher(filename);
            if (!matcher.matches()) throw new IllegalStateException("Invalid migration filename: " + filename);
            try (var stream = resource.getInputStream()) {
                migrations.add(new Migration(matcher.group(1), matcher.group(2).replace('_', ' '), stream.readAllBytes()));
            }
        }
        migrations.sort(Comparator.comparingInt((Migration migration) -> migration.version().length())
                .thenComparing(Migration::version));
        if (migrations.isEmpty()) throw new IllegalStateException("No migrations for " + dialect);
        for (int i = 1; i < migrations.size(); i++) {
            if (migrations.get(i - 1).version().equals(migrations.get(i).version())) {
                throw new IllegalStateException("Duplicate migration version: " + migrations.get(i).version());
            }
        }
        return migrations;
    }

    private void migrateSqlite(Connection connection, List<Migration> migrations) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try (var statement = connection.createStatement()) {
            statement.execute(CREATE_HISTORY);
            // Take the writer lock before checking versions to avoid upgrading a stale WAL snapshot.
            statement.executeUpdate("UPDATE schema_migrations SET checksum=checksum WHERE 1=0");
            for (Migration migration : migrations) apply(connection, migration);
            connection.commit();
        } catch (SQLException | RuntimeException ex) {
            connection.rollback();
            throw ex;
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    private void migrateMySql(Connection connection, List<Migration> migrations) throws SQLException {
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(true);
        try (var statement = connection.createStatement()) {
            try (var locked = statement.executeQuery("SELECT GET_LOCK(" + MYSQL_LOCK + ", 30)")) {
                if (!locked.next() || locked.getInt(1) != 1) throw new SQLException("Could not lock schema migrations");
            }
            try {
                statement.execute(CREATE_HISTORY);
                // MySQL commits DDL implicitly. Idempotent scripts can resume before the history insert.
                for (Migration migration : migrations) apply(connection, migration);
            } finally {
                statement.execute("SELECT RELEASE_LOCK(" + MYSQL_LOCK + ")");
            }
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    private void apply(Connection connection, Migration migration) throws SQLException {
        String checksum = migration.checksum();
        try (var query = connection.prepareStatement("SELECT checksum FROM schema_migrations WHERE version=?")) {
            query.setString(1, migration.version());
            try (var rows = query.executeQuery()) {
                if (rows.next()) {
                    if (!checksum.equals(rows.getString(1))) {
                        throw new IllegalStateException("Migration checksum mismatch for V" + migration.version());
                    }
                    return;
                }
            }
        }
        var resource = new ByteArrayResource(migration.sql(), "migration V" + migration.version());
        ScriptUtils.executeSqlScript(connection, new EncodedResource(resource, StandardCharsets.UTF_8));
        try (var insert = connection.prepareStatement("""
                INSERT INTO schema_migrations(version,description,checksum,installed_at) VALUES(?,?,?,?)
                """)) {
            insert.setString(1, migration.version());
            insert.setString(2, migration.description());
            insert.setString(3, checksum);
            insert.setString(4, Instant.now().toString());
            insert.executeUpdate();
        }
    }

    private record Migration(String version, String description, byte[] sql) {
        String checksum() {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(sql));
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }
}
