package com.lucasmaciel404.pdv_api.database;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Valida a V1__baseline contra o snapshot do PostgreSQL local
 * (database/baseline/local-docker-schema.sql), num PostgreSQL 16.15
 * descartável. O banco Docker local do desenvolvedor não é usado.
 */
@Testcontainers(disabledWithoutDocker = true)
class LocalBaselineSchemaTest {

    static final Path LOCAL_SNAPSHOT = Path.of("database", "baseline", "local-docker-schema.sql");
    static final String SNAPSHOT_IN_CONTAINER = "/tmp/local-docker-schema.sql";

    private static final AtomicInteger DATABASES = new AtomicInteger();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    /** Retrato do schema local, restaurado a partir do snapshot. */
    private static List<String> expectedCatalog;

    @BeforeAll
    static void restoreLocalSnapshot() throws Exception {
        POSTGRES.copyFileToContainer(MountableFile.forHostPath(LOCAL_SNAPSHOT), SNAPSHOT_IN_CONTAINER);

        String expected = createDatabase("expected");
        restoreSnapshotInto(expected);
        expectedCatalog = SchemaCatalog.snapshot(jdbcUrl(expected), POSTGRES.getUsername(), POSTGRES.getPassword());

        // Sanidade: o snapshot tem as 10 tabelas da aplicação.
        assertThat(expectedCatalog.stream().filter(line -> line.startsWith("column-order|")))
                .hasSize(10);
    }

    @Test
    void v1ReproducesTheLocalSchemaExactly() throws Exception {
        String fresh = createDatabase("fresh");

        MigrateResult result = flyway(fresh).migrate();

        assertThat(result.success).isTrue();
        assertThat(result.migrationsExecuted).isEqualTo(1);

        List<String> v1Catalog = SchemaCatalog.snapshot(jdbcUrl(fresh), POSTGRES.getUsername(), POSTGRES.getPassword());
        assertThat(v1Catalog).containsExactlyElementsOf(expectedCatalog);

        // As diferenças conhecidas em relação às entidades foram preservadas.
        assertThat(v1Catalog).contains(
                "column|establishments|default_service_fee_percentage|numeric(5,2)|NOT NULL|0.00",
                "column|tables|active|boolean|NOT NULL|true",
                "column-order|tables|id,created_at,number,status,card_id,establishment_id,active"
        );
    }

    /** Garante que a comparação acima é sensível: uma única diferença é detectada. */
    @Test
    void catalogComparisonDetectsASingleDifference() throws Exception {
        String changed = createDatabase("changed");
        flyway(changed).migrate();
        execute(changed, "ALTER TABLE public.tables ALTER COLUMN active DROP DEFAULT");

        List<String> changedCatalog =
                SchemaCatalog.snapshot(jdbcUrl(changed), POSTGRES.getUsername(), POSTGRES.getPassword());

        assertThat(changedCatalog).isNotEqualTo(expectedCatalog);
        assertThat(changedCatalog).contains("column|tables|active|boolean|NOT NULL|-");
        assertThat(new ArrayList<>(changedCatalog) {{ removeAll(expectedCatalog); }})
                .containsExactly("column|tables|active|boolean|NOT NULL|-");
    }

    @Test
    void v1IsRecordedOnceAndNeverReapplied() throws Exception {
        String fresh = createDatabase("fresh");
        Flyway flyway = flyway(fresh);

        flyway.migrate();

        assertThat(query(fresh, "SELECT version || ':' || type || ':' || success FROM flyway_schema_history"))
                .containsExactly("1:SQL:true");
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
    }

    /**
     * Ensaio do procedimento aprovado para o banco local: registrar a
     * baseline sobre o banco existente, preservando os dados, sem executar a
     * V1.
     */
    @Test
    void baselineRegistersAnExistingLocalDatabaseWithoutRunningV1OrTouchingData() throws Exception {
        String existing = createDatabase("existing");
        restoreSnapshotInto(existing);
        execute(existing, "INSERT INTO public.establishments (id, active, created_at, name) "
                + "VALUES ('00000000-0000-0000-0000-000000000001', true, now(), 'Bar existente')");

        Flyway flyway = flyway(existing);

        // Sem baseline explícita, o Flyway recusa um banco com tabelas e sem histórico.
        assertThatThrownBy(flyway::migrate)
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("non-empty schema");

        Flyway baselined = Flyway.configure()
                .configuration(flyway.getConfiguration())
                .baselineVersion("1")
                .baselineDescription("baseline do banco local existente")
                .load();
        baselined.baseline();

        assertThat(baselined.migrate().migrationsExecuted).isZero();
        assertThat(query(existing, "SELECT version || ':' || type FROM flyway_schema_history"))
                .containsExactly("1:BASELINE");

        // Schema inalterado e dado preservado (com o default 0.00 aplicado).
        assertThat(SchemaCatalog.snapshot(jdbcUrl(existing), POSTGRES.getUsername(), POSTGRES.getPassword()))
                .containsExactlyElementsOf(expectedCatalog);
        assertThat(query(existing, "SELECT name || ':' || default_service_fee_percentage FROM public.establishments"))
                .containsExactly("Bar existente:0.00");
    }

    // ---------- helpers ----------

    private static Flyway flyway(String database) {
        return Flyway.configure()
                .dataSource(jdbcUrl(database), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                // Este teste valida só a V1 contra o snapshot local.
                .target("1")
                .baselineOnMigrate(false)
                .cleanDisabled(true)
                .load();
    }

    private static String createDatabase(String prefix) throws SQLException {
        String name = prefix + "_" + DATABASES.incrementAndGet();
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        }
        return name;
    }

    /** Restaura o snapshot com o psql do próprio container, como um pg_dump é restaurado. */
    private static void restoreSnapshotInto(String database) throws Exception {
        // O dump recria o schema public; num banco novo ele já existe.
        execute(database, "DROP SCHEMA public CASCADE");

        ExecResult restore = POSTGRES.execInContainer(
                "psql", "-q", "-X",
                "-v", "ON_ERROR_STOP=1",
                "-U", POSTGRES.getUsername(),
                "-d", database,
                "-f", SNAPSHOT_IN_CONTAINER
        );
        assertThat(restore.getExitCode()).as(restore.getStderr()).isZero();
    }

    private static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    private static void execute(String database, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                jdbcUrl(database), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static List<String> query(String database, String sql) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(
                jdbcUrl(database), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            while (result.next()) {
                rows.add(result.getString(1));
            }
        }
        return rows;
    }
}
