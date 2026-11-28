package com.lucasmaciel404.pdv_api.service.infinitepay;

import com.lucasmaciel404.pdv_api.dto.request.InfinitePayConfigRequest;
import com.lucasmaciel404.pdv_api.dto.response.InfinitePayConfigResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.EstablishmentInfinitePayConfig;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.repository.EstablishmentInfinitePayConfigRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Configuração InfinitePay por estabelecimento. Somente o OWNER do
 * estabelecimento (vínculo real, não o id enviado) consulta ou altera.
 * Documento guardado só com dígitos e criptografado (DocumentCipher), devolvido
 * mascarado e nunca logado. Sem a chave configurada, as operações respondem 503.
 */
@Service
@RequiredArgsConstructor
public class InfinitePayConfigService {

    public static final String CODE_NOT_CONFIGURED = "INFINITEPAY_NOT_CONFIGURED";
    public static final String CODE_INVALID_DOC_NUMBER = "INFINITEPAY_INVALID_DOC_NUMBER";
    public static final String CODE_CONFIG_CONFLICT = "INFINITEPAY_CONFIG_CONFLICT";

    private final EstablishmentInfinitePayConfigRepository repository;
    private final AccessService accessService;
    private final com.lucasmaciel404.pdv_api.service.crypto.DocumentCipher documentCipher;
    private final Clock clock;

    @Transactional(readOnly = true)
    public InfinitePayConfigResponse get(UUID establishmentId, String email) {
        accessService.requireOwner(email, establishmentId);
        return toResponse(repository.findByEstablishment_IdAndActiveTrue(establishmentId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, CODE_NOT_CONFIGURED,
                        "O estabelecimento não tem uma conta InfinitePay configurada.")));
    }

    /** Cria a configuração ativa ou atualiza a existente. */
    @Transactional
    public InfinitePayConfigResponse upsert(UUID establishmentId, InfinitePayConfigRequest request, String email) {
        UserEstablishment link = accessService.requireOwner(email, establishmentId);

        String doc = DocumentMask.digits(request.docNumber());
        if (doc.length() != 11 && doc.length() != 14) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_INVALID_DOC_NUMBER,
                    "O documento deve ser um CPF (11 dígitos) ou CNPJ (14 dígitos).");
        }

        Instant now = Instant.now(clock);
        EstablishmentInfinitePayConfig config = repository.findByEstablishment_IdAndActiveTrue(establishmentId)
                .orElseGet(() -> {
                    EstablishmentInfinitePayConfig created = new EstablishmentInfinitePayConfig();
                    created.setEstablishment(link.getEstablishment());
                    created.setCreatedAt(now);
                    created.setActive(true);
                    return created;
                });
        config.setHandle(request.handle().trim());
        // Criptografado antes de gravar (AES-256-GCM, amarrado ao estabelecimento).
        config.setDocNumber(documentCipher.encrypt(doc, establishmentId));
        config.setUpdatedBy(link.getUser());
        config.setUpdatedAt(now);

        try {
            return toResponse(repository.saveAndFlush(config));
        } catch (DataIntegrityViolationException e) {
            // Duas criações simultâneas: o índice único parcial mantém uma só ativa.
            throw new ApiException(HttpStatus.CONFLICT, CODE_CONFIG_CONFLICT,
                    "A configuração foi alterada ao mesmo tempo. Tente novamente.");
        }
    }

    /** Desativa a configuração; a linha é mantida para os pagamentos que a referenciam. */
    @Transactional
    public void deactivate(UUID establishmentId, String email) {
        UserEstablishment link = accessService.requireOwner(email, establishmentId);
        EstablishmentInfinitePayConfig config = repository.findByEstablishment_IdAndActiveTrue(establishmentId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, CODE_NOT_CONFIGURED,
                        "O estabelecimento não tem uma conta InfinitePay configurada."));
        config.setActive(false);
        config.setUpdatedBy(link.getUser());
        config.setUpdatedAt(Instant.now(clock));
        repository.save(config);
    }

    /** Configuração ativa do estabelecimento da comanda (início do Tap): 409 se não houver. */
    public EstablishmentInfinitePayConfig requireActiveForTap(UUID establishmentId) {
        return repository.findByEstablishment_IdAndActiveTrue(establishmentId)
                .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT, CODE_NOT_CONFIGURED,
                        "Configure a conta InfinitePay do estabelecimento antes de iniciar um pagamento Tap."));
    }

    private InfinitePayConfigResponse toResponse(EstablishmentInfinitePayConfig c) {
        return new InfinitePayConfigResponse(
                c.getId(),
                c.getEstablishment().getId(),
                c.getHandle(),
                DocumentMask.mask(documentCipher.decrypt(c.getDocNumber(), c.getEstablishment().getId())),
                c.isActive(),
                c.getUpdatedBy() != null ? c.getUpdatedBy().getName() : null,
                c.getCreatedAt(),
                c.getUpdatedAt()
        );
    }
}
