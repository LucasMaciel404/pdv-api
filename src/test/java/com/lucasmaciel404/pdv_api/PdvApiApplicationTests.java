package com.lucasmaciel404.pdv_api;

import com.lucasmaciel404.pdv_api.database.TestPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sobe a aplicação inteira contra um PostgreSQL descartável.
 *
 * As credenciais externas (JWT, Stripe, Resend) recebem valores de teste; nada
 * é chamado fora do container.
 *
 * Roda como produção roda hoje: Flyway desligado (FLYWAY_ENABLED=false) e
 * ddl-auto=update. Por isso o schema exportado aqui é o gerado pelas
 * entidades. A integração do Flyway com a baseline é verificada em
 * BaselineHibernateValidateTest.
 */
@SpringBootTest(properties = {
        "jwt.secret=test-secret-with-at-least-256-bits-0123456789abcdef",
        "jwt.expiration=3600000",
        "stripe.secret-key=sk_test_dummy",
        "stripe.webhook-secret=whsec_dummy",
        "resend.api.key=re_dummy"
})
@Testcontainers(disabledWithoutDocker = true)
class PdvApiApplicationTests {

    static final Path ENTITY_SCHEMA_SNAPSHOT =
            Path.of("target", "schema-snapshots", "entities-schema.sql");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoadsAndConnectsToTheTestDatabase() throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT current_database()")) {
            assertThat(result.next()).isTrue();
            assertThat(result.getString(1)).isEqualTo(POSTGRES.getDatabaseName());
        }
    }

    @Test
    void flywayStaysDisabledByDefault() {
        // Sem FLYWAY_ENABLED, nenhuma migração roda: a V1 nunca é executada
        // contra o banco existente por acidente.
        assertThat(context.getBeanNamesForType(Flyway.class)).isEmpty();
    }

    /**
     * O Hibernate (ddl-auto=update) continua criando o schema, como em
     * produção. O resultado é exportado para comparar com o dump real de
     * produção na definição da baseline (veja database/README.md).
     */
    @Test
    void entitySchemaIsCreatedAndExportedForComparison() throws Exception {
        assertThat(publicTables()).contains(
                "cards", "establishment_join_requests", "establishments", "order_items",
                "orders", "password_reset_tokens", "products", "tables",
                "user_establishments", "users"
        );

        ExecResult dump = POSTGRES.execInContainer(
                "pg_dump",
                "--username", POSTGRES.getUsername(),
                "--dbname", POSTGRES.getDatabaseName(),
                "--schema-only", "--no-owner", "--no-privileges", "--schema=public",
                // Só existe aqui porque o teste liga o Flyway; não faz parte das entidades.
                "--exclude-table=public.flyway_schema_history"
        );
        assertThat(dump.getExitCode()).as(dump.getStderr()).isZero();

        Files.createDirectories(ENTITY_SCHEMA_SNAPSHOT.getParent());
        Files.writeString(ENTITY_SCHEMA_SNAPSHOT, dump.getStdout(), StandardCharsets.UTF_8);

        assertThat(dump.getStdout()).contains("CREATE TABLE public.users");
    }

    private List<String> publicTables() throws Exception {
        List<String> tables = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(
                     "SELECT table_name FROM information_schema.tables "
                             + "WHERE table_schema = 'public' ORDER BY table_name")) {
            while (result.next()) {
                tables.add(result.getString(1));
            }
        }
        return tables;
    }
}
