package com.aryan.expensetracker.config;

import java.net.ConnectException;
import java.sql.SQLException;
import java.sql.SQLInvalidAuthorizationSpecException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLTransientConnectionException;
import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/**
 * Replaces verbose Flyway/Hikari stack traces with actionable startup instructions
 * when MySQL is unreachable or local database credentials have not been initialized.
 */
public class DatabaseConnectionFailureAnalyzer extends AbstractFailureAnalyzer<Throwable> {

    private static final int MYSQL_ACCESS_DENIED_ERROR_CODE = 1045;

    @Override
    protected FailureAnalysis analyze(Throwable rootFailure, Throwable cause) {
        if (isAuthenticationFailure(rootFailure)) {
            SQLException sqlEx = findCause(rootFailure, SQLException.class);
            String detail = sqlEx != null && sqlEx.getMessage() != null
                    ? sqlEx.getMessage()
                    : rootFailure.getMessage();
            String description = "MySQL rejected the configured database credentials (" + detail + ").";
            String action = """
                    Initialize the local database user or override credentials:
                      1. For a fresh Homebrew MySQL 8.4 install, run once:
                         /opt/homebrew/opt/mysql@8.4/bin/mysql -u root < src/main/resources/db/bootstrap/init-local-mysql.sql
                      2. Or pass your existing MySQL credentials via MYSQL_USER and MYSQL_PASSWORD (see .env.example).""";
            return new FailureAnalysis(description, action, rootFailure);
        }

        if (!isDatabaseConnectivityFailure(rootFailure)) {
            return null;
        }

        ConnectException connectEx = findCause(rootFailure, ConnectException.class);
        String detail = connectEx != null && connectEx.getMessage() != null
                ? connectEx.getMessage()
                : rootFailure.getMessage();

        String description = "Application failed to connect to MySQL at startup (" + detail + ").";
        String action = """
                Verify MySQL is running and accessible with your configured credentials:
                  1. Homebrew (native): brew services start mysql@8.4 && brew services start redis
                     (or Docker): docker compose up -d mysql redis
                  2. On a brand-new Homebrew MySQL install, bootstrap the local user once:
                     /opt/homebrew/opt/mysql@8.4/bin/mysql -u root < src/main/resources/db/bootstrap/init-local-mysql.sql
                  3. Confirm MySQL is listening on port 3306: lsof -iTCP:3306 -sTCP:LISTEN""";

        return new FailureAnalysis(description, action, rootFailure);
    }

    private boolean isAuthenticationFailure(Throwable rootFailure) {
        if (findCause(rootFailure, SQLInvalidAuthorizationSpecException.class) != null) {
            return true;
        }
        SQLException sqlEx = findCause(rootFailure, SQLException.class);
        return sqlEx != null && sqlEx.getErrorCode() == MYSQL_ACCESS_DENIED_ERROR_CODE;
    }

    private boolean isDatabaseConnectivityFailure(Throwable rootFailure) {
        boolean hasConnectFailure = findCause(rootFailure, ConnectException.class) != null
                || findCause(rootFailure, SQLTransientConnectionException.class) != null
                || findCause(rootFailure, SQLNonTransientConnectionException.class) != null;

        if (!hasConnectFailure) {
            return false;
        }

        return hasCauseClassName(rootFailure, "org.flywaydb.core.internal.exception.FlywaySqlException")
                || hasCauseClassName(rootFailure, "com.mysql.cj.jdbc.exceptions.CommunicationsException")
                || hasCauseClassName(rootFailure, "org.hibernate.exception.JDBCConnectionException")
                || hasCauseClassName(rootFailure, "com.zaxxer.hikari.pool.HikariPool");
    }

    private boolean hasCauseClassName(Throwable root, String targetClassName) {
        Throwable current = root;
        while (current != null) {
            if (current.getClass().getName().equals(targetClassName)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
