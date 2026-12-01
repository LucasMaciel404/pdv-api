package com.lucasmaciel404.pdv_api.realtime;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Destinos STOMP. São os únicos aceitos em SUBSCRIBE; qualquer outro é
 * recusado pelo {@link StompAuthChannelInterceptor}.
 *
 * <ul>
 *   <li>{@value #KITCHEN_TOPIC_PREFIX}{establishmentId}{@value #KITCHEN_TOPIC_SUFFIX}:
 *       fila da cozinha do estabelecimento. Somente OWNER e KITCHEN daquele
 *       estabelecimento.</li>
 *   <li>{@value #USER_NOTIFICATIONS}: notificações do próprio usuário
 *       (destino de usuário do Spring: cada sessão recebe só as suas).</li>
 * </ul>
 */
public final class RealtimeDestinations {

    public static final String ENDPOINT = "/ws";

    public static final String KITCHEN_TOPIC_PREFIX = "/topic/establishments/";
    public static final String KITCHEN_TOPIC_SUFFIX = "/kitchen";

    /** Destino assinado pelo cliente. */
    public static final String USER_NOTIFICATIONS = "/user/queue/notifications";

    /** Destino usado no envio pelo servidor (convertAndSendToUser). */
    public static final String NOTIFICATIONS_QUEUE = "/queue/notifications";

    private static final Pattern KITCHEN_TOPIC = Pattern.compile(
            "^/topic/establishments/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})/kitchen$");

    private RealtimeDestinations() {
    }

    public static String kitchenTopic(UUID establishmentId) {
        return KITCHEN_TOPIC_PREFIX + establishmentId + KITCHEN_TOPIC_SUFFIX;
    }

    /** Estabelecimento de um destino de cozinha, ou vazio se o destino não for de cozinha. */
    public static Optional<UUID> kitchenEstablishment(String destination) {
        if (destination == null) {
            return Optional.empty();
        }
        Matcher matcher = KITCHEN_TOPIC.matcher(destination);
        return matcher.matches() ? Optional.of(UUID.fromString(matcher.group(1))) : Optional.empty();
    }
}
