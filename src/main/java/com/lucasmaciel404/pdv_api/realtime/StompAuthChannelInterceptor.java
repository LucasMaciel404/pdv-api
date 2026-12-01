package com.lucasmaciel404.pdv_api.realtime;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.jwt.JwtTokenAuthenticator;
import com.lucasmaciel404.pdv_api.service.kitchen.KitchenService;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.security.Principal;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Autenticação e autorização de todos os frames STOMP recebidos.
 *
 * <ul>
 *   <li><b>CONNECT</b>: exige {@code Authorization: Bearer <jwt>} nos headers
 *       do próprio frame (nunca na URL). Mesma validação do HTTP: assinatura,
 *       expiração, usuário ativo e revogação pela troca de senha. O principal
 *       da sessão é o e-mail (subject do token).</li>
 *   <li><b>SUBSCRIBE</b>: somente os destinos de {@link RealtimeDestinations}.
 *       A fila da cozinha exige vínculo OWNER ou KITCHEN com aquele
 *       estabelecimento, conferido no banco a cada inscrição. Token expirado
 *       desde o CONNECT: recusado.</li>
 *   <li><b>SEND</b>: sempre recusado. O cliente não publica nada; as
 *       operações passam pela API REST.</li>
 * </ul>
 *
 * Qualquer recusa gera um frame ERROR com o código e encerra a sessão.
 */
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    static final String EXPIRES_AT_ATTRIBUTE = StompAuthChannelInterceptor.class.getName() + ".EXPIRES_AT";

    public static final String CODE_DESTINATION_NOT_ALLOWED = "DESTINATION_NOT_ALLOWED";
    public static final String CODE_SEND_NOT_ALLOWED = "SEND_NOT_ALLOWED";

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenAuthenticator authenticator;
    private final UserRepository userRepository;
    private final UserEstablishmentRepository linkRepository;
    private final Clock clock;

    public StompAuthChannelInterceptor(
            JwtTokenAuthenticator authenticator,
            UserRepository userRepository,
            UserEstablishmentRepository linkRepository,
            Clock clock
    ) {
        this.authenticator = authenticator;
        this.userRepository = userRepository;
        this.linkRepository = linkRepository;
        this.clock = clock;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        StompCommand command = accessor.getCommand();
        switch (command) {
            case CONNECT, STOMP -> connect(accessor);
            case SUBSCRIBE -> subscribe(accessor);
            case SEND -> throw new RealtimeAccessException(CODE_SEND_NOT_ALLOWED,
                    "O cliente não publica mensagens; use a API REST.");
            default -> {
                // UNSUBSCRIBE, DISCONNECT, ACK, NACK: sem efeito sobre dados.
            }
        }
        return message;
    }

    private void connect(StompHeaderAccessor accessor) {
        String header = accessor.getFirstNativeHeader("Authorization");
        if (header == null || header.isBlank()) {
            throw new RealtimeAccessException(ErrorCodes.TOKEN_MISSING, "Token de autenticação ausente.");
        }
        if (!header.startsWith(BEARER_PREFIX)) {
            throw new RealtimeAccessException(ErrorCodes.TOKEN_INVALID, "Token de autenticação inválido.");
        }

        JwtTokenAuthenticator.Result result =
                authenticator.authenticate(header.substring(BEARER_PREFIX.length()).trim());
        if (!result.authenticated()) {
            throw new RealtimeAccessException(result.errorCode(), "Autenticação recusada.");
        }

        accessor.setUser(new UsernamePasswordAuthenticationToken(
                result.user().getUsername(), null, result.user().getAuthorities()));

        Map<String, Object> attributes = accessor.getSessionAttributes();
        if (attributes != null && result.expiresAt() != null) {
            attributes.put(EXPIRES_AT_ATTRIBUTE, result.expiresAt());
        }
    }

    private void subscribe(StompHeaderAccessor accessor) {
        Principal user = accessor.getUser();
        if (user == null) {
            throw new RealtimeAccessException(ErrorCodes.UNAUTHENTICATED, "Sessão não autenticada.");
        }

        Map<String, Object> attributes = accessor.getSessionAttributes();
        Object expiresAt = attributes != null ? attributes.get(EXPIRES_AT_ATTRIBUTE) : null;
        if (expiresAt instanceof Instant instant && !instant.isAfter(Instant.now(clock))) {
            throw new RealtimeAccessException(ErrorCodes.TOKEN_EXPIRED, "Token expirado. Conecte novamente.");
        }

        String destination = accessor.getDestination();
        if (RealtimeDestinations.USER_NOTIFICATIONS.equals(destination)) {
            requireActiveUser(user.getName());
            return;
        }

        Optional<UUID> establishmentId = RealtimeDestinations.kitchenEstablishment(destination);
        if (establishmentId.isPresent()) {
            requireKitchenOperator(user.getName(), establishmentId.get());
            return;
        }

        throw new RealtimeAccessException(CODE_DESTINATION_NOT_ALLOWED, "Destino não permitido.");
    }

    private UserModel requireActiveUser(String email) {
        UserModel user = userRepository.findByEmail(email)
                .orElseThrow(() -> new RealtimeAccessException(ErrorCodes.UNAUTHENTICATED,
                        "Usuário não encontrado."));
        if (!Boolean.TRUE.equals(user.getActive())) {
            throw new RealtimeAccessException(ErrorCodes.USER_INACTIVE, "Usuário inativo.");
        }
        return user;
    }

    private void requireKitchenOperator(String email, UUID establishmentId) {
        UserModel user = requireActiveUser(email);
        UserRoleEnum role = linkRepository.findByUser_IdAndEstablishment_Id(user.getId(), establishmentId)
                .map(UserEstablishment::getRole)
                .orElse(null);
        if (role == null || !KitchenService.KITCHEN_OPERATORS.contains(role)) {
            throw new RealtimeAccessException(ErrorCodes.PERMISSION_DENIED,
                    "Sem permissão para a fila desta cozinha.");
        }
    }
}
