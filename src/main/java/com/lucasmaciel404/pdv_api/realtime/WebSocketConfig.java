package com.lucasmaciel404.pdv_api.realtime;

import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.jwt.JwtTokenAuthenticator;
import com.lucasmaciel404.pdv_api.security.jwt.JwtUtil;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;

import java.nio.charset.StandardCharsets;
import java.time.Clock;

/**
 * STOMP sobre WebSocket nativo em {@value RealtimeDestinations#ENDPOINT}.
 *
 * <ul>
 *   <li>Broker simples em memória: só entrega eventos aos dispositivos
 *       conectados nesta instância. Nada depende dele: a fila e as
 *       notificações são persistidas e recuperadas pela API REST.</li>
 *   <li>Heartbeat de 10 s nos dois sentidos para detectar conexões mortas.</li>
 *   <li>O handshake HTTP é público; a autenticação acontece no frame CONNECT
 *       ({@link StompAuthChannelInterceptor}). O token nunca vai na URL.</li>
 *   <li>Origens: o token não é um cookie, então uma página de outra origem não
 *       consegue se autenticar sozinha. A lista pode ser restringida por
 *       {@code realtime.allowed-origin-patterns}.</li>
 * </ul>
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private static final long[] HEARTBEAT = {10_000, 10_000};

    private final UserDetailsService userDetailsService;
    private final JwtUtil jwtUtil;
    private final UserRepository userRepository;
    private final UserEstablishmentRepository linkRepository;
    private final Clock clock;
    private final String[] allowedOriginPatterns;

    public WebSocketConfig(
            UserDetailsService userDetailsService,
            JwtUtil jwtUtil,
            UserRepository userRepository,
            UserEstablishmentRepository linkRepository,
            Clock clock,
            @Value("${realtime.allowed-origin-patterns:*}") String[] allowedOriginPatterns
    ) {
        this.userDetailsService = userDetailsService;
        this.jwtUtil = jwtUtil;
        this.userRepository = userRepository;
        this.linkRepository = linkRepository;
        this.clock = clock;
        this.allowedOriginPatterns = allowedOriginPatterns;
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint(RealtimeDestinations.ENDPOINT)
                .setAllowedOriginPatterns(allowedOriginPatterns);
        registry.setErrorHandler(new CodeErrorHandler());
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("ws-heartbeat-");
        scheduler.initialize();

        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(HEARTBEAT)
                .setTaskScheduler(scheduler);
        // Sem prefixo de aplicação: não há @MessageMapping (SEND é recusado).
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(new StompAuthChannelInterceptor(
                new JwtTokenAuthenticator(userDetailsService, jwtUtil),
                userRepository,
                linkRepository,
                clock
        ));
    }

    /**
     * Frame ERROR com o código da recusa no header {@code message} (por
     * exemplo TOKEN_EXPIRED), sem detalhes internos.
     */
    static class CodeErrorHandler extends StompSubProtocolErrorHandler {

        @Override
        public Message<byte[]> handleClientMessageProcessingError(Message<byte[]> clientMessage, Throwable ex) {
            Throwable cause = ex;
            while (cause != null && !(cause instanceof RealtimeAccessException)) {
                cause = cause.getCause();
            }

            String code = cause instanceof RealtimeAccessException access ? access.getCode() : "INTERNAL_ERROR";
            String text = cause != null ? cause.getMessage() : "Erro ao processar a mensagem.";

            StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.ERROR);
            accessor.setMessage(code);
            accessor.setLeaveMutable(true);
            return MessageBuilder.createMessage(text.getBytes(StandardCharsets.UTF_8), accessor.getMessageHeaders());
        }
    }
}
