package com.lucasmaciel404.pdv_api.security.jwt;

import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.security.AuthenticatedUserDetails;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Autentica a requisição a partir do header {@code Authorization: Bearer}.
 *
 * O filtro nunca responde diretamente. Quando o token é inválido, expirado
 * ou pertence a um usuário inexistente ou inativo, ele registra o motivo em
 * {@link #AUTH_ERROR_ATTRIBUTE} e segue sem autenticar. Rotas protegidas são
 * então recusadas pelo entry point com 401 (ou 403 para usuário inativo);
 * rotas públicas, como o login, continuam funcionando mesmo com um token
 * antigo no header.
 */
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    public static final String AUTH_ERROR_ATTRIBUTE = JwtAuthFilter.class.getName() + ".AUTH_ERROR";

    private static final String BEARER_PREFIX = "Bearer ";

    private final UserDetailsService userDetailsService;
    private final JwtUtil jwtUtil;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        String authHeader = request.getHeader("Authorization");

        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = authHeader.substring(BEARER_PREFIX.length()).trim();

        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            authenticate(token, request);
        }

        filterChain.doFilter(request, response);
    }

    private void authenticate(String token, HttpServletRequest request) {
        if (token.isEmpty()) {
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, ErrorCodes.TOKEN_INVALID);
            return;
        }

        String email;
        java.util.Date issuedAt;
        Long issuedAtMillis;
        try {
            Claims claims = jwtUtil.parseClaims(token);
            email = claims.getSubject();
            issuedAt = claims.getIssuedAt();
            issuedAtMillis = JwtUtil.issuedAtMillis(claims);
        } catch (ExpiredJwtException e) {
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, ErrorCodes.TOKEN_EXPIRED);
            return;
        } catch (JwtException | IllegalArgumentException e) {
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, ErrorCodes.TOKEN_INVALID);
            return;
        }

        if (email == null || email.isBlank()) {
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, ErrorCodes.TOKEN_INVALID);
            return;
        }

        UserDetails userDetails;
        try {
            userDetails = userDetailsService.loadUserByUsername(email);
        } catch (UsernameNotFoundException e) {
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, ErrorCodes.TOKEN_INVALID);
            return;
        }

        if (!userDetails.isEnabled()) {
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, ErrorCodes.USER_INACTIVE);
            return;
        }

        // Token emitido antes da última troca de senha (V14): sessão encerrada.
        // Mesmo código de token inválido, que o Mobile já trata como novo login.
        if (userDetails instanceof AuthenticatedUserDetails details && details.isRevokedBy(issuedAt, issuedAtMillis)) {
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, ErrorCodes.TOKEN_INVALID);
            return;
        }

        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(
                        userDetails,
                        null,
                        userDetails.getAuthorities()
                );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
