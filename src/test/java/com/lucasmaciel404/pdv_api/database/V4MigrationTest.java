package com.lucasmaciel404.pdv_api.database;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V4: assinaturas antigas (users.subscription_id) migradas para a assinatura
 * do estabelecimento, em PostgreSQL 16.15 descartável.
 */
@Testcontainers(disabledWithoutDocker = true)
class V4MigrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    static final String U_SINGLE = "'00000000-0000-0000-0000-0000000000f1'";
    static final String U_NONE = "'00000000-0000-0000-0000-0000000000f2'";
    static final String U_MULTI = "'00000000-0000-0000-0000-0000000000f3'";
    static final String U_NO_SUB = "'00000000-0000-0000-0000-0000000000f4'";
    static final String E_1 = "'00000000-0000-0000-0000-0000000000e1'";
    static final String E_2 = "'00000000-0000-0000-0000-0000000000e2'";
    static final String E_3 = "'00000000-0000-0000-0000-0000000000e3'";

    @Test
    void migratesUnambiguousSubscriptionsAndReportsTheRest() throws Exception {
        flyway("3").migrate();

        execute(
                user(U_SINGLE, "single@test.com", "'sub_single'", true),
                user(U_NONE, "none@test.com", "'sub_none'", false),
                user(U_MULTI, "multi@test.com", "'sub_multi'", true),
                user(U_NO_SUB, "nosub@test.com", "NULL", false),
                establishment(E_1), establishment(E_2), establishment(E_3),
                owner(U_SINGLE, E_1),
                owner(U_MULTI, E_2),
                owner(U_MULTI, E_3)
        );

        assertThat(flyway(null).migrate().migrationsExecuted).isEqualTo(1);

        // Exatamente um estabelecimento OWNER: associada a ele.
        // Sem estabelecimento: pendente, com o dono.
        // Mais de um estabelecimento: não migrada.
        assertThat(query("SELECT stripe_subscription_id || ':' || coalesce(right(establishment_id::text, 2), 'pendente')"
                + " || ':' || right(owner_user_id::text, 2) || ':' || stripe_status"
                + " FROM establishment_subscriptions ORDER BY stripe_subscription_id"))
                .containsExactly(
                        "sub_none:pendente:f2:legacy_inactive",
                        "sub_single:e1:f1:active"
                );

        // Qualquer evento real da Stripe prevalece sobre o status migrado.
        assertThat(query("SELECT DISTINCT status_event_at = TIMESTAMPTZ '1970-01-01 00:00:00+00'"
                + " FROM establishment_subscriptions"))
                .containsExactly("t");

        // Relatório de revisão manual lista o caso ambíguo.
        String report = Files.readString(Path.of("database", "checks", "V4-ambiguous-subscriptions.sql"));
        String firstQuery = report.substring(report.indexOf("SELECT"), report.indexOf(";") + 1);
        assertThat(query(firstQuery.replace("SELECT u.id AS usuario", "SELECT u.email || '' AS usuario_email, u.id AS usuario")))
                .containsExactly("multi@test.com");

        // Colunas antigas intactas.
        assertThat(query("SELECT count(*) FROM users WHERE subscription_id IS NOT NULL")).containsExactly("3");
    }

    // ---------- dados ----------

    private static String user(String id, String email, String subscriptionId, boolean active) {
        return "INSERT INTO users (id, created_at, email, name, password, role, active, stripe_customer_id,"
                + " subscription_active, subscription_id) VALUES (" + id + ", now(), '" + email + "', 'n', 'p', 'USER',"
                + " true, 'cus_" + email.charAt(0) + "', " + active + ", " + subscriptionId + ")";
    }

    private static String establishment(String id) {
        return "INSERT INTO establishments (id, active, created_at, name) VALUES (" + id + ", true, now(), 'Bar')";
    }

    private static String owner(String user, String establishment) {
        return "INSERT INTO user_establishments (id, role, establishment_id, user_id) VALUES (gen_random_uuid(),"
                + " 'OWNER', " + establishment + ", " + user + ")";
    }

    // ---------- helpers ----------

    private static Flyway flyway(String target) {
        var config = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .cleanDisabled(true);
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    private static void execute(String... statements) throws SQLException {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            for (String sql : statements) {
                s.execute(sql);
            }
        }
    }

    private static List<String> query(String sql) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement();
             ResultSet r = s.executeQuery(sql)) {
            while (r.next()) {
                rows.add(r.getString(1));
            }
        }
        return rows;
    }
}
