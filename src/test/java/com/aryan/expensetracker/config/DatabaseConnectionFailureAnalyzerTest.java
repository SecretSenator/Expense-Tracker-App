package com.aryan.expensetracker.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.mysql.cj.jdbc.exceptions.CommunicationsException;
import java.net.ConnectException;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.boot.diagnostics.FailureAnalysis;

class DatabaseConnectionFailureAnalyzerTest {

    private final DatabaseConnectionFailureAnalyzer analyzer = new DatabaseConnectionFailureAnalyzer();

    @Test
    void producesActionableAnalysisForMysqlConnectFailure() {
        ConnectException connectEx = new ConnectException("Connection refused");
        CommunicationsException commsEx = new CommunicationsException("Communications link failure", connectEx);
        BeanCreationException root = new BeanCreationException("flywayInitializer", "Unable to connect", commsEx);

        FailureAnalysis analysis = analyzer.analyze(root);

        assertThat(analysis).isNotNull();
        assertThat(analysis.getDescription()).contains("Connection refused");
        assertThat(analysis.getAction())
                .contains("brew services start mysql@8.4")
                .contains("docker compose up -d mysql redis")
                .contains("init-local-mysql.sql");
    }

    @Test
    void producesActionableAnalysisForMysqlAuthFailure() {
        SQLException authEx = new SQLException("Access denied for user 'expense_user'@'localhost'", "28000", 1045);
        BeanCreationException root = new BeanCreationException("flywayInitializer", "Auth failed", authEx);

        FailureAnalysis analysis = analyzer.analyze(root);

        assertThat(analysis).isNotNull();
        assertThat(analysis.getDescription()).contains("Access denied");
        assertThat(analysis.getAction()).contains("init-local-mysql.sql");
    }

    @Test
    void returnsNullForUnrelatedFailures() {
        IllegalStateException unrelated = new IllegalStateException("Some unrelated bean wiring error");

        assertThat(analyzer.analyze(unrelated)).isNull();
    }
}
