package com.lucasmaciel404.pdv_api.database;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Comportamento do Flyway contra um PostgreSQL real e descartável.
 *
 * Usa apenas migrações de teste (src/test/resources/db/test-migrations). Cada
 * teste roda num schema próprio, no mesmo container.
 */
@Testcontainers(disabledWithoutDocker = true)
class FlywayMigrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @Test
    void postgresContainerStartsAndAcceptsConnections() throws SQLException {
        assertThat(POSTGRES.isRunning()).isTrue();

        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT version()")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString(1)).startsWith(TestPostgres.EXPECTED_VERSION + " ");
        }
    }

    @Test
    void migrationsRunInOrderAndAreRecordedInHistory() throws SQLException {
        String schema = newSchema();
        Flyway flyway = flyway(schema, "valid");

        MigrateResult result = flyway.migrate();

        assertThat(result.success).isTrue();
        assertThat(result.migrationsExecuted).isEqualTo(2);
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("2");
        assertThat(flyway.info().applied())
                .extracting(info -> info.getVersion().getVersion(), MigrationInfo::getState)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("1", MigrationState.SUCCESS),
                        org.assertj.core.groups.Tuple.tuple("2", MigrationState.SUCCESS)
                );

        // Histórico persistido na tabela padrão do Flyway.
        assertThat(query(schema,
                "SELECT version || ':' || success FROM flyway_schema_history ORDER BY installed_rank"))
                .containsExactly("1:true", "2:true");

        // As migrações realmente alteraram o schema.
        assertThat(query(schema,
                "SELECT column_name FROM information_schema.columns "
                        + "WHERE table_schema = '" + schema + "' AND table_name = 'migration_probe' "
                        + "ORDER BY ordinal_position"))
                .containsExactly("id", "name", "created_at");

        // Rodar de novo não reaplica nada.
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @Test
    void failingMigrationIsRolledBackAndNotMarkedAsApplied() throws SQLException {
        String schema = newSchema();
        Flyway flyway = flyway(schema, "failing");

        assertThatThrownBy(flyway::migrate)
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("V2__broken_migration.sql");

        // V1 ficou aplicada; V2 não consta como sucesso e continua pendente.
        assertThat(query(schema,
                "SELECT version || ':' || success FROM flyway_schema_history "
                        + "WHERE version IS NOT NULL ORDER BY installed_rank"))
                .containsExactly("1:true");
        assertThat(flyway.info().pending())
                .extracting(info -> info.getVersion().getVersion())
                .containsExactly("2");

        // A transação da V2 foi desfeita: a tabela criada antes do erro não existe.
        assertThat(query(schema,
                "SELECT table_name FROM information_schema.tables "
                        + "WHERE table_schema = '" + schema + "' AND table_name = 'partial_table'"))
                .isEmpty();
    }

    @Test
    void changingAnAppliedMigrationFailsValidation() {
        String schema = newSchema();
        flyway(schema, "valid").migrate();

        Flyway changed = flyway(schema, "changed");

        assertThatThrownBy(changed::validate)
                .isInstanceOf(FlywayValidateException.class)
                .hasMessageContaining("checksum mismatch");

        // Com validate-on-migrate (padrão), o migrate também recusa.
        assertThatThrownBy(changed::migrate)
                .isInstanceOf(FlywayValidateException.class);
    }

    @Test
    void existingSchemaWithoutHistoryIsNeverMigratedAutomatically() throws SQLException {
        String schema = newSchema();
        execute(schema, "CREATE TABLE legacy_table (id BIGINT PRIMARY KEY)");

        // Mesmo cenário da produção hoje: tabelas criadas pelo Hibernate e sem
        // flyway_schema_history. Sem baseline explícita, o Flyway recusa.
        Flyway flyway = flyway(schema, "valid");

        assertThatThrownBy(flyway::migrate)
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("non-empty schema");

        assertThat(query(schema,
                "SELECT table_name FROM information_schema.tables "
                        + "WHERE table_schema = '" + schema + "' ORDER BY table_name"))
                .containsExactly("legacy_table");
    }

    // ---------- helpers ----------

    private static Flyway flyway(String schema, String migrationSet) {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .schemas(schema)
                .defaultSchema(schema)
                .createSchemas(false)
                .locations("classpath:db/test-migrations/" + migrationSet)
                .baselineOnMigrate(false)
                .cleanDisabled(true)
                .load();
    }

    private static String newSchema() {
        String schema = "t_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        try {
            try (Connection connection = connect(); Statement statement = connection.createStatement()) {
                statement.execute("CREATE SCHEMA " + schema);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return schema;
    }

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static void execute(String schema, String sql) throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("SET search_path TO " + schema);
            statement.execute(sql);
        }
    }

    private static List<String> query(String schema, String sql) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("SET search_path TO " + schema);
            try (ResultSet result = statement.executeQuery(sql)) {
                while (result.next()) {
                    rows.add(result.getString(1));
                }
            }
        }
        return rows;
    }
}
