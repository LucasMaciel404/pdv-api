package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.enums.model.TableStatusEnum;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.model.CardModel;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.EstablishmentSubscription;
import com.lucasmaciel404.pdv_api.model.ProductModel;
import com.lucasmaciel404.pdv_api.model.TableModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.realtime.RealtimeDestinations;
import com.lucasmaciel404.pdv_api.repository.CardRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.EstablishmentSubscriptionRepository;
import com.lucasmaciel404.pdv_api.repository.ProductRepository;
import com.lucasmaciel404.pdv_api.repository.TableRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.jwt.JwtUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Fluxo real ponta a ponta com o servidor HTTP em porta aleatória,
 * PostgreSQL 16.15 descartável e um cliente STOMP sobre WebSocket: o garçom
 * envia itens pela API, a cozinha recebe o ticket em tempo real, marca como
 * pronto, e o garçom que enviou recebe a notificação. Inclui autenticação e
 * autorização dos frames STOMP e a recuperação do estado pela API.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=test-secret-with-at-least-256-bits-0123456789abcdef",
        "jwt.expiration=3600000",
        "stripe.secret-key=sk_test_dummy",
        "stripe.webhook-secret=whsec_dummy",
        "resend.api.key=re_dummy",
        "documents.encryption.keys=v1:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "documents.encryption.active-key=v1"
})
@Testcontainers(disabledWithoutDocker = true)
class KitchenRealtimeIntegrationTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final Duration WAIT = Duration.ofSeconds(5);
    private static final Duration SILENCE = Duration.ofMillis(800);

    @LocalServerPort private int port;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private JsonMapper json;
    @Autowired private SimpUserRegistry userRegistry;
    @Autowired private EstablishmentRepository establishmentRepository;
    @Autowired private EstablishmentSubscriptionRepository subscriptionRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserEstablishmentRepository linkRepository;
    @Autowired private TableRepository tableRepository;
    @Autowired private CardRepository cardRepository;
    @Autowired private ProductRepository productRepository;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<StompSession> sessions = new ArrayList<>();
    private final List<org.springframework.web.socket.WebSocketSession> rawSessions = new ArrayList<>();

    @AfterEach
    void disconnect() throws Exception {
        sessions.forEach(s -> {
            if (s.isConnected()) {
                s.disconnect();
            }
        });
        for (org.springframework.web.socket.WebSocketSession raw : rawSessions) {
            if (raw.isOpen()) {
                raw.close();
            }
        }
    }

    // ---------------------------------------------------------------------
    // Fluxo completo
    // ---------------------------------------------------------------------

    @Test
    void waiterSendsKitchenReceivesMarksReadyAndOnlyThatWaiterIsNotified() throws Exception {
        Shop s = shop();
        createKitchen(s);

        Client kitchen = connect(s.cook);
        BlockingQueue<JsonNode> kitchenEvents = kitchen.subscribe(RealtimeDestinations.kitchenTopic(s.id()));
        Client waiter1 = connect(s.waiter1);
        BlockingQueue<JsonNode> waiter1Events = waiter1.subscribe(RealtimeDestinations.USER_NOTIFICATIONS);
        Client waiter2 = connect(s.waiter2);
        BlockingQueue<JsonNode> waiter2Events = waiter2.subscribe(RealtimeDestinations.USER_NOTIFICATIONS);
        awaitSubscriptions(3);

        // 1. Garçom envia 2 hambúrgueres e 1 refrigerante.
        HttpResponse<String> sent = post(s.waiter1, "/order/items", """
                {"cardCode":"%s","tableId":"%s","items":[
                  {"productId":"%s","quantity":2,"notes":"sem cebola"},
                  {"productId":"%s","quantity":1}]}
                """.formatted(s.card.getCardCode(), s.table.getId(), s.burger.getId(), s.soda.getId()));
        assertThat(sent.statusCode()).isEqualTo(200);

        JsonNode created = kitchenEvents.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(created).as("TICKET_CREATED na cozinha").isNotNull();
        assertThat(created.get("event").asString()).isEqualTo("TICKET_CREATED");
        assertThat(created.get("establishmentId").asString()).isEqualTo(s.id().toString());
        JsonNode ticket = created.get("ticket");
        assertThat(ticket.get("ticketNumber").asLong()).isEqualTo(1);
        assertThat(ticket.get("tableNumber").asInt()).isEqualTo(4);
        assertThat(ticket.get("status").asString()).isEqualTo("RECEIVED");
        assertThat(ticket.get("sentByName").asString()).isEqualTo(s.waiter1Name);
        assertThat(ticket.get("sentAt").isString()).as("data em ISO-8601").isTrue();
        assertThat(ticket.get("items")).hasSize(2);
        assertThat(ticket.get("items").get(0).get("notes").asString()).isEqualTo("sem cebola");
        String ticketId = ticket.get("id").asString();

        // 2. Batata enviada depois: segundo ticket só com ela.
        post(s.waiter1, "/order/items", """
                {"cardCode":"%s","tableId":"%s","items":[{"productId":"%s","quantity":1}]}
                """.formatted(s.card.getCardCode(), s.table.getId(), s.fries.getId()));
        JsonNode second = kitchenEvents.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(second.get("ticket").get("ticketNumber").asLong()).isEqualTo(2);
        assertThat(second.get("ticket").get("items")).hasSize(1);

        // 3. Cozinha inicia o preparo e marca como pronto pela API.
        HttpResponse<String> preparing = patch(s.cook,
                "/establishments/" + s.id() + "/kitchen/tickets/" + ticketId + "/status", "{\"status\":\"IN_PREPARATION\"}");
        assertThat(preparing.statusCode()).isEqualTo(200);
        JsonNode updated = kitchenEvents.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(updated.get("event").asString()).isEqualTo("TICKET_UPDATED");
        assertThat(updated.get("ticket").get("status").asString()).isEqualTo("IN_PREPARATION");

        HttpResponse<String> ready = patch(s.cook,
                "/establishments/" + s.id() + "/kitchen/tickets/" + ticketId + "/status", "{\"status\":\"READY\"}");
        assertThat(ready.statusCode()).isEqualTo(200);
        assertThat(kitchenEvents.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS).get("ticket").get("status").asString())
                .isEqualTo("READY");

        // 4. Só o garçom que enviou recebe a notificação.
        JsonNode notification = waiter1Events.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(notification).as("NOTIFICATION_CREATED para o garçom 1").isNotNull();
        assertThat(notification.get("event").asString()).isEqualTo("NOTIFICATION_CREATED");
        assertThat(notification.get("unreadCount").asLong()).isEqualTo(1);
        assertThat(notification.get("notification").get("type").asString()).isEqualTo("ORDER_READY");
        assertThat(notification.get("notification").get("ticketId").asString()).isEqualTo(ticketId);
        assertThat(notification.get("notification").get("cardCode").asString()).isEqualTo(s.card.getCardCode());
        assertThat(waiter2Events.poll(SILENCE.toMillis(), TimeUnit.MILLISECONDS)).isNull();

        // 5. Repetir o READY não gera outra notificação.
        assertThat(patch(s.cook, "/establishments/" + s.id() + "/kitchen/tickets/" + ticketId + "/status",
                "{\"status\":\"READY\"}").statusCode()).isEqualTo(200);
        assertThat(waiter1Events.poll(SILENCE.toMillis(), TimeUnit.MILLISECONDS)).isNull();

        // 6. A notificação persiste na API e a leitura é avisada aos dispositivos do garçom.
        JsonNode list = body(get(s.waiter1, "/notifications"));
        assertThat(list.get("unreadCount").asLong()).isEqualTo(1);
        String notificationId = list.get("content").get(0).get("id").asString();
        assertThat(post(s.waiter1, "/notifications/" + notificationId + "/read", "").statusCode()).isEqualTo(200);
        JsonNode read = waiter1Events.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(read.get("event").asString()).isEqualTo("NOTIFICATION_READ");
        assertThat(read.get("unreadCount").asLong()).isZero();
        assertThat(body(get(s.waiter1, "/notifications/unread-count")).get("unreadCount").asLong()).isZero();
    }

    @Test
    void afterAReconnectionTheQueueAndNotificationsAreRecoveredFromTheApi() throws Exception {
        Shop s = shop();
        createKitchen(s);

        // Ninguém conectado: o envio e o READY acontecem sem tempo real.
        post(s.waiter1, "/order/items", """
                {"cardCode":"%s","tableId":"%s","items":[{"productId":"%s","quantity":1}]}
                """.formatted(s.card.getCardCode(), s.table.getId(), s.burger.getId()));
        post(s.waiter1, "/order/items", """
                {"cardCode":"%s","tableId":"%s","items":[{"productId":"%s","quantity":1}]}
                """.formatted(s.card.getCardCode(), s.table.getId(), s.soda.getId()));
        JsonNode queue = body(get(s.cook, "/establishments/" + s.id() + "/kitchen/tickets"));
        String first = queue.get("content").get(0).get("id").asString();
        patch(s.cook, "/establishments/" + s.id() + "/kitchen/tickets/" + first + "/status", "{\"status\":\"READY\"}");

        // Reconecta: a fila ativa e a notificação vêm da API, sem duplicar.
        Client kitchen = connect(s.cook);
        kitchen.subscribe(RealtimeDestinations.kitchenTopic(s.id()));
        JsonNode active = body(get(s.cook, "/establishments/" + s.id() + "/kitchen/tickets"));
        assertThat(active.get("content")).hasSize(1);
        assertThat(active.get("content").get(0).get("ticketNumber").asLong()).isEqualTo(2);
        JsonNode ready = body(get(s.cook, "/establishments/" + s.id() + "/kitchen/tickets?status=READY&direction=DESC"));
        assertThat(ready.get("content")).hasSize(1);

        Client waiter = connect(s.waiter1);
        waiter.subscribe(RealtimeDestinations.USER_NOTIFICATIONS);
        JsonNode notifications = body(get(s.waiter1, "/notifications"));
        assertThat(notifications.get("content")).hasSize(1);
        assertThat(notifications.get("unreadCount").asLong()).isEqualTo(1);
    }

    @Test
    void aFailedSendPublishesNothing() throws Exception {
        Shop s = shop();
        createKitchen(s);
        ProductModel inactive = product(s.establishment, "Inativo", "1.00");
        inactive.setActive(false);
        productRepository.save(inactive);

        Client kitchen = connect(s.cook);
        BlockingQueue<JsonNode> events = kitchen.subscribe(RealtimeDestinations.kitchenTopic(s.id()));
        awaitSubscriptions(1);

        HttpResponse<String> response = post(s.waiter1, "/order/items", """
                {"cardCode":"%s","tableId":"%s","items":[{"productId":"%s","quantity":1},{"productId":"%s","quantity":1}]}
                """.formatted(s.card.getCardCode(), s.table.getId(), s.burger.getId(), inactive.getId()));

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(events.poll(SILENCE.toMillis(), TimeUnit.MILLISECONDS)).isNull();
        assertThat(body(get(s.cook, "/establishments/" + s.id() + "/kitchen/tickets")).get("content")).isEmpty();
    }

    @Test
    void cancelingTheOrderIsPublishedToTheKitchen() throws Exception {
        Shop s = shop();
        createKitchen(s);
        JsonNode order = body(post(s.waiter1, "/order/items", """
                {"cardCode":"%s","tableId":"%s","items":[{"productId":"%s","quantity":1}]}
                """.formatted(s.card.getCardCode(), s.table.getId(), s.burger.getId())));

        Client kitchen = connect(s.cook);
        BlockingQueue<JsonNode> events = kitchen.subscribe(RealtimeDestinations.kitchenTopic(s.id()));
        awaitSubscriptions(1);

        assertThat(post(s.waiter1, "/order/cancel/" + order.get("orderId").asString(), "{}").statusCode()).isEqualTo(200);

        JsonNode canceled = events.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(canceled).isNotNull();
        assertThat(canceled.get("ticket").get("status").asString()).isEqualTo("CANCELED");
    }

    // ---------------------------------------------------------------------
    // Autenticação e autorização do STOMP
    // ---------------------------------------------------------------------

    @Test
    void connectWithoutTokenOrWithAnInvalidOneIsRefused() throws Exception {
        assertThat(connectExpectingError(null)).isEqualTo("TOKEN_MISSING");
        assertThat(connectExpectingError("Bearer not-a-jwt")).isEqualTo("TOKEN_INVALID");
        assertThat(connectExpectingError("Basic abc")).isEqualTo("TOKEN_INVALID");
    }

    @Test
    void inactiveUserCannotConnect() throws Exception {
        Shop s = shop();
        UserModel waiter = userRepository.findByEmail(s.waiter1).orElseThrow();
        waiter.setActive(false);
        userRepository.save(waiter);

        assertThat(connectExpectingError("Bearer " + jwtUtil.generateToken(s.waiter1))).isEqualTo("USER_INACTIVE");
    }

    @Test
    void waiterCannotSubscribeToTheKitchenQueue() throws Exception {
        Shop s = shop();
        createKitchen(s);

        assertThat(subscribeExpectingError(s.waiter1, RealtimeDestinations.kitchenTopic(s.id())))
                .isEqualTo("PERMISSION_DENIED");
    }

    @Test
    void kitchenOfAnotherEstablishmentCannotSubscribe() throws Exception {
        Shop a = shop();
        Shop b = shop();
        createKitchen(a);

        assertThat(subscribeExpectingError(b.cook, RealtimeDestinations.kitchenTopic(a.id())))
                .isEqualTo("PERMISSION_DENIED");
        assertThat(subscribeExpectingError(b.owner, RealtimeDestinations.kitchenTopic(a.id())))
                .isEqualTo("PERMISSION_DENIED");
    }

    @Test
    void onlyTheKnownDestinationsAreAccepted() throws Exception {
        Shop s = shop();

        assertThat(subscribeExpectingError(s.waiter1, "/queue/notifications")).isEqualTo("DESTINATION_NOT_ALLOWED");
        assertThat(subscribeExpectingError(s.waiter1, "/queue/notifications-user123")).isEqualTo("DESTINATION_NOT_ALLOWED");
        assertThat(subscribeExpectingError(s.waiter1, "/topic/establishments")).isEqualTo("DESTINATION_NOT_ALLOWED");
        assertThat(subscribeExpectingError(s.owner, "/user/" + s.waiter1 + "/queue/notifications"))
                .isEqualTo("DESTINATION_NOT_ALLOWED");
    }

    @Test
    void clientsCannotSendMessages() throws Exception {
        Shop s = shop();
        Client owner = connect(s.owner);

        owner.session.send(RealtimeDestinations.kitchenTopic(s.id()), "{\"fake\":true}");

        assertThat(owner.errors.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS)).isEqualTo("SEND_NOT_ALLOWED");
    }

    @Test
    void kitchenRoleIsRefusedOnThePdvRoutes() throws Exception {
        Shop s = shop();
        createKitchen(s);

        assertThat(post(s.cook, "/order/items", """
                {"cardCode":"%s","tableId":"%s","items":[{"productId":"%s","quantity":1}]}
                """.formatted(s.card.getCardCode(), s.table.getId(), s.burger.getId())).statusCode()).isEqualTo(403);
        assertThat(get(s.cook, "/dashboard/establishment/" + s.id()).statusCode()).isEqualTo(403);
        assertThat(get(s.cook, "/tables/establishment/" + s.id()).statusCode()).isEqualTo(403);
        assertThat(get(s.cook, "/products").statusCode()).isEqualTo(403);
        assertThat(get(s.cook, "/establishments/" + s.id() + "/members").statusCode()).isEqualTo(403);
        assertThat(get(s.cook, "/establishments/" + s.id() + "/kitchen/tickets").statusCode()).isEqualTo(200);

        JsonNode me = body(get(s.cook, "/me"));
        assertThat(me.get("establishments").get(0).get("role").asString()).isEqualTo("KITCHEN");
    }

    @Test
    void ticketStatusValidationErrorsUseTheApiContract() throws Exception {
        Shop s = shop();
        createKitchen(s);
        post(s.waiter1, "/order/items", """
                {"cardCode":"%s","tableId":"%s","items":[{"productId":"%s","quantity":1}]}
                """.formatted(s.card.getCardCode(), s.table.getId(), s.burger.getId()));
        String ticketId = body(get(s.cook, "/establishments/" + s.id() + "/kitchen/tickets"))
                .get("content").get(0).get("id").asString();
        String path = "/establishments/" + s.id() + "/kitchen/tickets/" + ticketId + "/status";

        HttpResponse<String> missing = patch(s.cook, path, "{}");
        assertThat(missing.statusCode()).isEqualTo(400);
        assertThat(body(missing).get("code").asString()).isEqualTo("VALIDATION_ERROR");

        assertThat(patch(s.cook, path, "{\"status\":\"COOKING\"}").statusCode()).isEqualTo(400);
        assertThat(body(patch(s.cook, path, "{\"status\":\"CANCELED\"}")).get("code").asString())
                .isEqualTo("INVALID_TICKET_STATUS");
        assertThat(patch(s.waiter1, path, "{\"status\":\"READY\"}").statusCode()).isEqualTo(403);

        assertThat(patch(s.cook, path, "{\"status\":\"READY\"}").statusCode()).isEqualTo(200);
        HttpResponse<String> back = patch(s.cook, path, "{\"status\":\"IN_PREPARATION\"}");
        assertThat(back.statusCode()).isEqualTo(409);
        assertThat(body(back).get("code").asString()).isEqualTo("INVALID_TICKET_TRANSITION");

        HttpResponse<String> second = post(s.owner, "/establishments/" + s.id() + "/kitchen", "{}");
        assertThat(second.statusCode()).isEqualTo(409);
        assertThat(body(second).get("code").asString()).isEqualTo("KITCHEN_ALREADY_EXISTS");
    }

    // ---------------------------------------------------------------------
    // Formato no fio usado pelo cliente do Mobile (stompFrames.ts)
    // ---------------------------------------------------------------------

    /*
     * O Mobile não usa biblioteca STOMP: ele envia frames de texto montados à
     * mão e lê cada mensagem de texto até o NUL (sem TextDecoder, ausente em
     * parte dos motores do React Native). Estes testes falam STOMP cru, com os
     * frames exatamente como src/features/realtime/stompFrames.ts os codifica,
     * e conferem o que o parser do Mobile espera receber.
     */

    @Test
    void mobileRawFramesConnectSubscribeAndReceiveTextFramesWithUtf8Json() throws Exception {
        Shop s = shop();
        createKitchen(s);
        RawClient cook = rawConnect();

        cook.send("CONNECT\naccept-version:1.2\nheart-beat:10000,10000\nAuthorization:Bearer "
                + jwtUtil.generateToken(s.cook) + "\n\n\u0000");
        String connected = cook.nextFrame();
        assertThat(connected).startsWith("CONNECTED\n").contains("\nheart-beat:10000,10000").endsWith("\u0000");

        cook.send("SUBSCRIBE\nid:sub-0\ndestination:" + RealtimeDestinations.kitchenTopic(s.id()) + "\nack:auto\n\n\u0000");
        awaitSubscriptions(1);

        post(s.waiter1, "/order/items", """
                {"cardCode":"%s","tableId":"%s","items":[{"productId":"%s","quantity":2,"notes":"sem cebola, bem passado"}]}
                """.formatted(s.card.getCardCode(), s.table.getId(), s.burger.getId()));

        String message = cook.nextFrame();
        // Um frame completo por mensagem de texto, terminado em NUL.
        assertThat(message).startsWith("MESSAGE\n").endsWith("\u0000");
        assertThat(message.indexOf('\u0000')).isEqualTo(message.length() - 1);
        assertThat(message).contains("\nsubscription:sub-0\n");
        String json = message.substring(message.indexOf("\n\n") + 2, message.length() - 1);
        JsonNode event = json.isEmpty() ? null : this.json.readTree(json);
        assertThat(event).isNotNull();
        assertThat(event.get("event").asString()).isEqualTo("TICKET_CREATED");
        assertThat(event.get("ticket").get("items").get(0).get("productName").asString()).isEqualTo("Hambúrguer");
        assertThat(event.get("ticket").get("items").get(0).get("notes").asString()).isEqualTo("sem cebola, bem passado");
    }

    @Test
    void mobileRawFramesReceiveServerHeartbeatsAsNewlines() throws Exception {
        Shop s = shop();
        RawClient waiter = rawConnect();
        waiter.send("CONNECT\naccept-version:1.2\nheart-beat:10000,10000\nAuthorization:Bearer "
                + jwtUtil.generateToken(s.waiter1) + "\n\n\u0000");
        assertThat(waiter.nextFrame()).startsWith("CONNECTED\n");

        // Heartbeat do servidor (broker simples: checagem a cada 10 s, envio em até ~20 s
        // sem outras mensagens). O watchdog do Mobile tolera 3 intervalos (30 s).
        String heartbeat = waiter.messages.poll(25, TimeUnit.SECONDS);
        assertThat(heartbeat).isNotNull();
        assertThat(heartbeat.replace("\r", "")).matches("\n+");
    }

    @Test
    void mobileRawFramesGetTheRefusalCodeInTheErrorMessageHeader() throws Exception {
        RawClient anonymous = rawConnect();
        anonymous.send("CONNECT\naccept-version:1.2\nheart-beat:10000,10000\n\n\u0000");

        String error = anonymous.nextFrame();
        assertThat(error).startsWith("ERROR\n").contains("\nmessage:TOKEN_MISSING\n").endsWith("\u0000");
        assertThat(anonymous.closed.await(WAIT.toSeconds(), TimeUnit.SECONDS)).as("servidor encerra a sessão").isTrue();
    }

    /** Cliente WebSocket de texto, sem STOMP: o mesmo que o Mobile faz. */
    private final class RawClient {
        final BlockingQueue<String> messages = new LinkedBlockingQueue<>();
        final java.util.concurrent.CountDownLatch closed = new java.util.concurrent.CountDownLatch(1);
        org.springframework.web.socket.WebSocketSession session;

        void send(String frame) throws Exception {
            session.sendMessage(new org.springframework.web.socket.TextMessage(frame));
        }

        /** Próxima mensagem que não é heartbeat. */
        String nextFrame() throws InterruptedException {
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (System.nanoTime() < deadline) {
                String message = messages.poll(200, TimeUnit.MILLISECONDS);
                if (message != null && !message.isBlank()) {
                    return message;
                }
            }
            throw new AssertionError("Nenhum frame recebido");
        }
    }

    private RawClient rawConnect() throws Exception {
        RawClient client = new RawClient();
        client.session = new StandardWebSocketClient().execute(
                new org.springframework.web.socket.handler.TextWebSocketHandler() {
                    @Override
                    protected void handleTextMessage(org.springframework.web.socket.WebSocketSession session,
                                                     org.springframework.web.socket.TextMessage message) {
                        client.messages.add(message.getPayload());
                    }

                    @Override
                    public void afterConnectionClosed(org.springframework.web.socket.WebSocketSession session,
                                                      org.springframework.web.socket.CloseStatus status) {
                        client.closed.countDown();
                    }
                },
                url()
        ).get(WAIT.toSeconds(), TimeUnit.SECONDS);
        rawSessions.add(client.session);
        return client;
    }

    // ---------------------------------------------------------------------
    // Cliente STOMP
    // ---------------------------------------------------------------------

    private final class Client {
        final StompSession session;
        final BlockingQueue<String> errors;

        Client(StompSession session, BlockingQueue<String> errors) {
            this.session = session;
            this.errors = errors;
        }

        BlockingQueue<JsonNode> subscribe(String destination) {
            BlockingQueue<JsonNode> received = new LinkedBlockingQueue<>();
            session.subscribe(destination, new StompSessionHandlerAdapter() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return JsonNode.class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    received.add((JsonNode) payload);
                }
            });
            return received;
        }
    }

    private WebSocketStompClient stompClient() {
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new JacksonJsonMessageConverter());
        return client;
    }

    private Client connect(String email) throws Exception {
        BlockingQueue<String> errors = new LinkedBlockingQueue<>();
        StompHeaders headers = new StompHeaders();
        headers.add("Authorization", "Bearer " + jwtUtil.generateToken(email));
        StompSession session = stompClient()
                .connectAsync(url(), new WebSocketHttpHeaders(), headers, errorCollector(errors))
                .get(WAIT.toSeconds(), TimeUnit.SECONDS);
        sessions.add(session);
        return new Client(session, errors);
    }

    private String connectExpectingError(String authorization) throws Exception {
        BlockingQueue<String> errors = new LinkedBlockingQueue<>();
        StompHeaders headers = new StompHeaders();
        if (authorization != null) {
            headers.add("Authorization", authorization);
        }
        CompletableFuture<StompSession> future = stompClient()
                .connectAsync(url(), new WebSocketHttpHeaders(), headers, errorCollector(errors));
        String code = errors.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
        assertThat(future.isDone() && !future.isCompletedExceptionally() && future.getNow(null) != null
                && future.getNow(null).isConnected() && code == null).isFalse();
        return code;
    }

    private String subscribeExpectingError(String email, String destination) throws Exception {
        Client client = connect(email);
        client.subscribe(destination);
        return client.errors.poll(WAIT.toMillis(), TimeUnit.MILLISECONDS);
    }

    private static StompSessionHandlerAdapter errorCollector(BlockingQueue<String> errors) {
        return new StompSessionHandlerAdapter() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                // Frames ERROR chegam ao handler da sessão: o código vem no header "message".
                String message = headers.getFirst("message");
                errors.add(message != null ? message : "ERROR");
            }

            @Override
            public void handleException(StompSession session, StompCommand command, StompHeaders headers,
                                        byte[] payload, Throwable exception) {
                errors.add("EXCEPTION:" + exception.getMessage());
            }
        };
    }

    private void awaitSubscriptions(int expected) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (userRegistry.findSubscriptions(sub -> true).size() < expected && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }
        // O registro é atualizado ao receber o SUBSCRIBE; o broker registra logo depois.
        Thread.sleep(150);
    }

    private String url() {
        return "ws://localhost:" + port + RealtimeDestinations.ENDPOINT;
    }

    // ---------------------------------------------------------------------
    // HTTP
    // ---------------------------------------------------------------------

    private HttpResponse<String> get(String email, String path) throws Exception {
        return send(email, HttpRequest.newBuilder(uri(path)).GET());
    }

    private HttpResponse<String> post(String email, String path, String body) throws Exception {
        return send(email, HttpRequest.newBuilder(uri(path)).POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private HttpResponse<String> patch(String email, String path, String body) throws Exception {
        return send(email, HttpRequest.newBuilder(uri(path)).method("PATCH", HttpRequest.BodyPublishers.ofString(body)));
    }

    private HttpResponse<String> send(String email, HttpRequest.Builder builder) throws Exception {
        return http.send(builder
                        .header("Authorization", "Bearer " + jwtUtil.generateToken(email))
                        .header("Content-Type", "application/json")
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode body(HttpResponse<String> response) {
        return json.readTree(response.body());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private void createKitchen(Shop s) throws Exception {
        HttpResponse<String> response = post(s.owner, "/establishments/" + s.id() + "/kitchen", "{\"name\":\"Cozinha\"}");
        assertThat(response.statusCode()).isEqualTo(201);
    }

    // ---------------------------------------------------------------------
    // Dados
    // ---------------------------------------------------------------------

    private Shop shop() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Shop s = new Shop();

        Establishment e = new Establishment();
        e.setName("Bar " + suffix);
        e.setDefaultServiceFeePercentage(BigDecimal.TEN);
        s.establishment = establishmentRepository.save(e);

        EstablishmentSubscription subscription = new EstablishmentSubscription();
        subscription.setEstablishment(s.establishment);
        subscription.setStripeSubscriptionId("sub_" + suffix);
        subscription.setStripeStatus("active");
        subscription.setStatusEventAt(Instant.now());
        subscription.setUpdatedAt(Instant.now());
        subscriptionRepository.save(subscription);

        s.owner = member(s.establishment, "owner-" + suffix, UserRoleEnum.OWNER);
        s.waiter1Name = "Ana " + suffix;
        s.waiter1 = member(s.establishment, s.waiter1Name, UserRoleEnum.WAITER);
        s.waiter2 = member(s.establishment, "Bruno " + suffix, UserRoleEnum.WAITER);
        s.cook = member(s.establishment, "cook-" + suffix, UserRoleEnum.KITCHEN);

        TableModel table = new TableModel();
        table.setNumber(4);
        table.setStatus(TableStatusEnum.OPEN);
        table.setEstablishment(s.establishment);
        s.table = tableRepository.save(table);

        CardModel card = new CardModel();
        card.setCardCode("NFC-" + suffix);
        card.setEstablishment(s.establishment);
        s.card = cardRepository.save(card);

        s.burger = product(s.establishment, "Hambúrguer", "30.00");
        s.soda = product(s.establishment, "Refrigerante", "8.00");
        s.fries = product(s.establishment, "Batata", "18.00");
        return s;
    }

    private String member(Establishment e, String name, UserRoleEnum role) {
        UserModel user = new UserModel();
        user.setName(name);
        user.setEmail(name.replace(' ', '.').toLowerCase() + "@test.com");
        user.setPassword("not-used");
        user.setRole(UserRoleEnum.USER);
        user = userRepository.save(user);

        UserEstablishment link = new UserEstablishment();
        link.setUser(user);
        link.setEstablishment(e);
        link.setRole(role);
        linkRepository.save(link);
        return user.getEmail();
    }

    private ProductModel product(Establishment e, String name, String price) {
        ProductModel product = new ProductModel();
        product.setName(name);
        product.setPrice(new BigDecimal(price));
        product.setEstablishment(e);
        return productRepository.save(product);
    }

    private static final class Shop {
        Establishment establishment;
        String owner;
        String waiter1;
        String waiter1Name;
        String waiter2;
        String cook;
        TableModel table;
        CardModel card;
        ProductModel burger;
        ProductModel soda;
        ProductModel fries;

        UUID id() {
            return establishment.getId();
        }
    }
}
