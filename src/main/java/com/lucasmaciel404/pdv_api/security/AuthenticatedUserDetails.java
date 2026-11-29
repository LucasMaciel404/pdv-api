package com.lucasmaciel404.pdv_api.security;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.Date;

/**
 * Usuário carregado para autenticar uma requisição, com o instante da última
 * troca de senha (V14). Permite recusar JWTs emitidos antes dela sem mudar o
 * formato do token nem manter lista de revogação.
 */
public class AuthenticatedUserDetails extends User {

    private final Instant passwordChangedAt;

    public AuthenticatedUserDetails(
            String username,
            String password,
            boolean enabled,
            Collection<? extends GrantedAuthority> authorities,
            Instant passwordChangedAt
    ) {
        super(username, password, enabled, true, true, true, authorities);
        this.passwordChangedAt = passwordChangedAt;
    }

    public Instant getPasswordChangedAt() {
        return passwordChangedAt;
    }

    /**
     * true quando o token foi emitido antes da última troca de senha.
     *
     * <ul>
     *   <li>Token com {@code iat_ms} (emitido por esta versão): comparação em
     *       milissegundos. Um token emitido antes da troca, mesmo no mesmo
     *       segundo, é recusado; o obtido no login logo depois vale.</li>
     *   <li>Token antigo, só com {@code iat} (segundos): comparação em
     *       segundos; um token desse tipo emitido no mesmo segundo da troca
     *       continua válido até expirar (janela de no máximo 1 segundo).</li>
     *   <li>Token sem nenhum dos dois: recusado se a senha já foi trocada.</li>
     * </ul>
     */
    public boolean isRevokedBy(Date issuedAt, Long issuedAtMillis) {
        if (passwordChangedAt == null) {
            return false;
        }
        Instant changed = passwordChangedAt.truncatedTo(ChronoUnit.MILLIS);
        if (issuedAtMillis != null) {
            return Instant.ofEpochMilli(issuedAtMillis).isBefore(changed);
        }
        if (issuedAt == null) {
            return true;
        }
        return issuedAt.toInstant().truncatedTo(ChronoUnit.SECONDS)
                .isBefore(changed.truncatedTo(ChronoUnit.SECONDS));
    }

    /** Compatibilidade: token sem {@code iat_ms}. */
    public boolean isRevokedBy(Date issuedAt) {
        return isRevokedBy(issuedAt, null);
    }
}
