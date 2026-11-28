package com.lucasmaciel404.pdv_api.database;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * V2__order_card_integrity aplicada sobre dados no modelo antigo (cartão na
 * mesa), em PostgreSQL 16.15 descartável.
 */
@Testcontainers(disabledWithoutDocker = true)
class V2MigrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    private static final AtomicInteger DATABASES = new AtomicInteger();

    // Estabelecimentos, cartões, mesas e pedidos de exemplo (UUIDs fixos).
    static final String EST_A = "'00000000-0000-0000-0000-00000000000a'";
    static final String EST_B = "'00000000-0000-0000-0000-00000000000b'";
    static final String CARD_A = "'00000000-0000-0000-0000-0000000000c1'";
    static final String CARD_B = "'00000000-0000-0000-0000-0000000000c2'";
    static final String CARD_FREE = "'00000000-0000-0000-0000-0000000000c3'";
    static final String TABLE_1 = "'00000000-0000-0000-0000-0000000000a1'";
    static final String TABLE_2 = "'00000000-0000-0000-0000-0000000000a2'";
    static final String TABLE_3 = "'00000000-0000-0000-0000-0000000000a3'";
    static final String TABLE_4 = "'00000000-0000-0000-0000-0000000000a4'";

    @Test
    void migratesOpenOrderCardsPreservesDataAndEnforcesTheRules() throws Exception {
        String db = createDatabase();
        flyway(db, "1").migrate();

        execute(db,
                establishment(EST_A, "Bar A"),
                establishment(EST_B, "Bar B"),
                card(CARD_A, "NFC-A", EST_A),
                card(CARD_B, "NFC-B", EST_B),
                card(CARD_FREE, "NFC-FREE", EST_A),
                // Mesa 1: comanda aberta com cartão (caso normal).
                table(TABLE_1, 1, CARD_A, EST_A),
                // Mesa 2: comanda aberta sem cartão.
                table(TABLE_2, 2, "NULL", EST_A),
                // Mesa 3: cartão de outro estabelecimento.
                table(TABLE_3, 3, CARD_B, EST_A),
                // Mesa 4: vínculo antigo, sem comanda aberta.
                table(TABLE_4, 4, CARD_FREE, EST_A),
                order("'00000000-0000-0000-0000-0000000000d1'", "OPEN", TABLE_1, EST_A),
                order("'00000000-0000-0000-0000-0000000000d2'", "OPEN", TABLE_2, EST_A),
                order("'00000000-0000-0000-0000-0000000000d3'", "OPEN", TABLE_3, EST_A),
                order("'00000000-0000-0000-0000-0000000000d4'", "CLOSED", TABLE_1, EST_A)
        );

        assertThat(flyway(db, null).migrate().migrationsExecuted).isEqualTo(1);

        // Migração dos vínculos.
        assertThat(query(db, "SELECT right(id::text, 2) || ':' || coalesce(right(card_id::text, 2), '-') "
                + "FROM orders ORDER BY id"))
                .containsExactly(
                        "d1:c1",   // cartão da mesa copiado para a comanda aberta
                        "d2:-",    // mesa sem cartão
                        "d3:-",    // cartão de outro estabelecimento: não migrado
                        "d4:-"     // pedido encerrado: sem histórico de cartão
                );

        // tables.card_id preservada para conferência e rollback.
        assertThat(query(db, "SELECT number || ':' || coalesce(right(card_id::text, 2), '-') "
                + "FROM tables ORDER BY number"))
                .containsExactly("1:c1", "2:-", "3:c2", "4:c3");

        // Uma comanda OPEN por mesa.
        assertThatThrownBy(() -> execute(db,
                order("'00000000-0000-0000-0000-0000000000e1'", "OPEN", TABLE_1, EST_A)))
                .hasMessageContaining("ux_orders_open_table");

        // Um cartão em no máximo uma comanda OPEN.
        assertThatThrownBy(() -> execute(db,
                orderWithCard("'00000000-0000-0000-0000-0000000000e2'", "OPEN", TABLE_4, EST_A, CARD_A)))
                .hasMessageContaining("ux_orders_open_card");

        // Cartão de outro estabelecimento não pode ser associado ao pedido.
        assertThatThrownBy(() -> execute(db,
                orderWithCard("'00000000-0000-0000-0000-0000000000e3'", "OPEN", TABLE_4, EST_A, CARD_B)))
                .hasMessageContaining("fk_orders_card_same_establishment");

        // Pedidos encerrados não ocupam: o mesmo cartão e a mesma mesa podem se repetir.
        execute(db,
                orderWithCard("'00000000-0000-0000-0000-0000000000e4'", "CLOSED", TABLE_1, EST_A, CARD_A),
                orderWithCard("'00000000-0000-0000-0000-0000000000e5'", "CLOSED", TABLE_1, EST_A, CARD_A));

        // Depois de encerrar, a mesa e o cartão ficam livres para uma nova comanda.
        execute(db,
                "UPDATE orders SET status = 'CLOSED' WHERE id = '00000000-0000-0000-0000-0000000000d1'",
                orderWithCard("'00000000-0000-0000-0000-0000000000e6'", "OPEN", TABLE_1, EST_A, CARD_A));
    }

    @Test
    void duplicatedOpenOrdersAbortV2WithoutChangingAnything() throws Exception {
        String db = createDatabase();
        flyway(db, "1").migrate();

        execute(db,
                establishment(EST_A, "Bar A"),
                table(TABLE_1, 1, "NULL", EST_A),
                order("'00000000-0000-0000-0000-0000000000d1'", "OPEN", TABLE_1, EST_A),
                order("'00000000-0000-0000-0000-0000000000d2'", "OPEN", TABLE_1, EST_A));

        assertThatThrownBy(() -> flyway(db, null).migrate())
                .isInstanceOf(FlywayException.class)
                .hasMessageContaining("V2 abortada");

        // A transação da V2 foi desfeita: schema e histórico continuam na V1.
        assertThat(query(db, "SELECT column_name FROM information_schema.columns "
                + "WHERE table_name = 'orders' AND column_name = 'card_id'"))
                .isEmpty();
        assertThat(query(db, "SELECT version || ':' || success FROM flyway_schema_history "
                + "WHERE version IS NOT NULL ORDER BY installed_rank"))
                .containsExactly("1:true");
        assertThat(query(db, "SELECT count(*) FROM orders WHERE status = 'OPEN'")).containsExactly("2");
    }

    // ---------- dados no modelo antigo ----------

    private static String establishment(String id, String name) {
        return "INSERT INTO establishments (id, active, created_at, name) VALUES (" + id + ", true, now(), '" + name + "')";
    }

    private static String card(String id, String code, String establishment) {
        return "INSERT INTO cards (id, active, card_code, created_at, establishment_id) VALUES ("
                + id + ", true, '" + code + "', now(), " + establishment + ")";
    }

    private static String table(String id, int number, String card, String establishment) {
        return "INSERT INTO tables (id, created_at, number, status, card_id, establishment_id) VALUES ("
                + id + ", now(), " + number + ", 'CLOSED', " + card + ", " + establishment + ")";
    }

    private static String order(String id, String status, String table, String establishment) {
        return "INSERT INTO orders (id, created_at, status, establishment_id, table_id) VALUES ("
                + id + ", now(), '" + status + "', " + establishment + ", " + table + ")";
    }

    private static String orderWithCard(String id, String status, String table, String establishment, String card) {
        return "INSERT INTO orders (id, created_at, status, establishment_id, table_id, card_id) VALUES ("
                + id + ", now(), '" + status + "', " + establishment + ", " + table + ", " + card + ")";
    }

    // ---------- helpers ----------

    private static Flyway flyway(String database, String target) {
        var config = Flyway.configure()
                .dataSource(jdbcUrl(database), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .baselineOnMigrate(false)
                .cleanDisabled(true);
        if (target != null) {
            config.target(target);
        }
        return config.load();
    }

    private static String createDatabase() throws SQLException {
        String name = "v2_" + DATABASES.incrementAndGet();
        try (Connection connection = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        }
        return name;
    }

    private static String jdbcUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    private static void execute(String database, String... statements) throws SQLException {
        try (Connection connection = DriverManager.getConnection(
                jdbcUrl(database), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement statement = connection.createStatement()) {
            for (String sql : statements) {
                statement.execute(sql);
            }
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
