package com.lucasmaciel404.pdv_api.security.jwt;

import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.security.AuthenticatedUserDetails;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;

import java.time.Instant;
import java.util.Date;

/**
 * Validação de um JWT, comum ao HTTP ({@link JwtAuthFilter}) e ao WebSocket
 * (CONNECT do STOMP): assinatura, expiração, usuário existente e ativo e
 * revogação pela troca de senha (V14).
 */
public class JwtTokenAuthenticator {

    /**
     * Resultado: {@code user} preenchido quando válido; senão {@code errorCode}
     * (TOKEN_INVALID, TOKEN_EXPIRED ou USER_INACTIVE).
     */
    public record Result(UserDetails user, Instant expiresAt, String errorCode) {
        public boolean authenticated() {
            return user != null;
        }

        static Result error(String code) {
            return new Result(null, null, code);
        }
    }

    private final UserDetailsService userDetailsService;
    private final JwtUtil jwtUtil;

    public JwtTokenAuthenticator(UserDetailsService userDetailsService, JwtUtil jwtUtil) {
        this.userDetailsService = userDetailsService;
        this.jwtUtil = jwtUtil;
    }

    public Result authenticate(String token) {
        if (token == null || token.isBlank()) {
            return Result.error(ErrorCodes.TOKEN_INVALID);
        }

        String email;
        Date issuedAt;
        Long issuedAtMillis;
        Date expiration;
        try {
            Claims claims = jwtUtil.parseClaims(token);
            email = claims.getSubject();
            issuedAt = claims.getIssuedAt();
            issuedAtMillis = JwtUtil.issuedAtMillis(claims);
            expiration = claims.getExpiration();
        } catch (ExpiredJwtException e) {
            return Result.error(ErrorCodes.TOKEN_EXPIRED);
        } catch (JwtException | IllegalArgumentException e) {
            return Result.error(ErrorCodes.TOKEN_INVALID);
        }

        if (email == null || email.isBlank()) {
            return Result.error(ErrorCodes.TOKEN_INVALID);
        }

        UserDetails userDetails;
        try {
            userDetails = userDetailsService.loadUserByUsername(email);
        } catch (UsernameNotFoundException e) {
            return Result.error(ErrorCodes.TOKEN_INVALID);
        }

        if (!userDetails.isEnabled()) {
            return Result.error(ErrorCodes.USER_INACTIVE);
        }

        // Token emitido antes da última troca de senha (V14): sessão encerrada.
        if (userDetails instanceof AuthenticatedUserDetails details && details.isRevokedBy(issuedAt, issuedAtMillis)) {
            return Result.error(ErrorCodes.TOKEN_INVALID);
        }

        return new Result(userDetails, expiration != null ? expiration.toInstant() : null, null);
    }
}
