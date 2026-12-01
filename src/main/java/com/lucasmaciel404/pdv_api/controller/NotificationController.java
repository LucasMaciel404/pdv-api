package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.response.NotificationPageResponse;
import com.lucasmaciel404.pdv_api.dto.response.NotificationResponse;
import com.lucasmaciel404.pdv_api.dto.response.UnreadNotificationsResponse;
import com.lucasmaciel404.pdv_api.security.EstablishmentContextResolver;
import com.lucasmaciel404.pdv_api.service.notification.NotificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Notificações do usuário autenticado no estabelecimento do contexto
 * ({@code X-Establishment-Id}, obrigatório com mais de um vínculo).
 */
@Tag(name = "Notificações", description = "Notificações do próprio usuário (ex.: pedido pronto na cozinha).")
@RestController
@RequestMapping("/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;

    @Operation(summary = "Lista as notificações",
            description = "Do usuário autenticado no estabelecimento do contexto, mais recentes primeiro. "
                    + "unreadOnly=true filtra as não lidas. Página 0.., size 1–100 (padrão 20). "
                    + "A resposta traz unreadCount (total de não lidas).")
    @GetMapping
    public ResponseEntity<NotificationPageResponse> list(
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(notificationService.list(
                authentication.getName(), establishmentId, unreadOnly, page, size));
    }

    @Operation(summary = "Quantidade de não lidas")
    @GetMapping("/unread-count")
    public ResponseEntity<UnreadNotificationsResponse> unreadCount(
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(notificationService.unreadCount(authentication.getName(), establishmentId));
    }

    @Operation(summary = "Marca uma notificação como lida",
            description = "Idempotente. 404 NOTIFICATION_NOT_FOUND para notificação de outro usuário ou estabelecimento.")
    @PostMapping("/{notificationId}/read")
    public ResponseEntity<NotificationResponse> markRead(
            @PathVariable UUID notificationId,
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(notificationService.markRead(
                notificationId, authentication.getName(), establishmentId));
    }

    @Operation(summary = "Marca todas como lidas")
    @PostMapping("/read-all")
    public ResponseEntity<UnreadNotificationsResponse> markAllRead(
            Authentication authentication,
            @RequestHeader(value = EstablishmentContextResolver.HEADER, required = false) String establishmentId
    ) {
        return ResponseEntity.ok(notificationService.markAllRead(authentication.getName(), establishmentId));
    }
}
