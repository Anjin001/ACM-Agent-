package cn.xunlian;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.SQLExceptionOverride;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.sqlite.SQLiteException;

import java.sql.SQLException;

import static org.sqlite.SQLiteErrorCode.SQLITE_BUSY;
import static org.sqlite.SQLiteErrorCode.SQLITE_LOCKED;

/** SQLite-specific transaction setup. Spring Boot still configures MySQL normally. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "spring.datasource.driver-class-name", havingValue = "org.sqlite.JDBC")
class SqliteTransactions implements SQLExceptionOverride {
    @Bean
    @ConfigurationProperties("spring.datasource.hikari")
    HikariDataSource dataSource(DataSourceProperties properties) {
        var source = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        // All explicit transactions in this app write. Reserve the SQLite writer before
        // reading a snapshot that another session could invalidate. WAL readers stay available.
        source.addDataSourceProperty("transaction_mode", "IMMEDIATE");
        source.setExceptionOverride(this);
        return source;
    }

    static boolean busy(SQLException error) {
        if (!(error instanceof SQLiteException sqlite)) return false;
        // The low byte is the primary result code, also for BUSY_SNAPSHOT and BUSY_TIMEOUT.
        int reason = sqlite.getResultCode().code & 0xff;
        return reason == SQLITE_BUSY.code || reason == SQLITE_LOCKED.code;
    }

    @java.lang.Override
    public SQLExceptionOverride.Override adjudicate(SQLException error) {
        // sqlite-jdbc changes its auto-commit flag before executing BEGIN. If the writer
        // times out, reusing that connection can commit without a live transaction.
        return busy(error) ? SQLExceptionOverride.Override.MUST_EVICT : SQLExceptionOverride.Override.CONTINUE_EVICT;
    }
}
