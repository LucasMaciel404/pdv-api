package com.lucasmaciel404.pdv_api.database;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Sobe a aplicação inteira com o schema criado SOMENTE pelas migrações e
 * com {@code ddl-auto=validate}: o Hibernate não cria nem altera nada, apenas
 * confere que todas as entidades são compatíveis com a baseline. Se alguma
 * tabela, coluna ou tipo divergir, o contexto não sobe e o teste falha.
 *
 * Os valores aqui valem só para este teste. Em produção o Flyway continua
 * desligado (FLYWAY_ENABLED=false) e ddl-auto continua update.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-with-at-least-256-bits-0123456789abcdef",
        "jwt.expiration=3600000",
        "stripe.secret-key=sk_test_dummy",
        "stripe.webhook-secret=whsec_dummy",
        "resend.api.key=re_dummy"
})
@Testcontainers(disabledWithoutDocker = true)
class BaselineHibernateValidateTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private Flyway flyway;

    @Value("${spring.jpa.hibernate.ddl-auto}")
    private String ddlAuto;

    @Test
    void hibernateValidatesEveryEntityAgainstTheBaselineSchema() throws Exception {
        assertThat(ddlAuto).isEqualTo("validate");

        // O schema é exatamente o da V1: o validate não acrescentou nada.
        assertThat(SchemaCatalog.snapshot(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .stream().filter(line -> line.startsWith("column-order|")))
                // 10 tabelas da V1 + establishment_subscriptions e stripe_events (V3) + order_payments (V5) + order_audit_events (V6) + establishment_infinitepay_configs (V8) + order_payment_device_incidents (V10) + order_payment_refunds (V13) + kitchens, kitchen_tickets, kitchen_ticket_items e notifications (V15)
                .hasSize(21);
    }

    @Test
    void flywayAppliedEveryMigrationFromTheProductionLocation() {
        assertThat(flyway.getConfiguration().getLocations())
                .extracting(Object::toString)
                .containsExactly("classpath:db/migration");
        assertThat(flyway.getConfiguration().isBaselineOnMigrate()).isFalse();

        assertThat(flyway.info().applied())
                .extracting(MigrationInfo::getScript)
                .containsExactly(
                        "V1__baseline.sql",
                        "V2__order_card_integrity.sql",
                        "V3__establishment_subscription.sql",
                        "V4__migrate_legacy_subscriptions.sql",
                        "V5__order_payments.sql",
                        "V6__payment_lifecycle_and_audit.sql",
                        "V7__infinitetap_contract.sql",
                        "V8__establishment_infinitepay_config.sql",
                        "V9__encrypt_documents.sql",
                        "V10__tap_device_report_incidents.sql",
                        "V11__card_code_unique_per_establishment.sql",
                        "V12__order_cancellation.sql",
                        "V13__order_payment_refunds.sql",
                        "V14__user_password_changed_at.sql",
                        "V15__kitchen_and_notifications.sql"
                );
        assertThat(flyway.info().pending()).isEmpty();
    }
}
