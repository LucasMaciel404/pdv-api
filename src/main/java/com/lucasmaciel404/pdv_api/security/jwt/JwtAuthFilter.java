package com.lucasmaciel404.pdv_api.security.jwt;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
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
 *
 * A validação do token é a mesma do WebSocket ({@link JwtTokenAuthenticator}).
 */
@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    public static final String AUTH_ERROR_ATTRIBUTE = JwtAuthFilter.class.getName() + ".AUTH_ERROR";

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenAuthenticator authenticator;

    public JwtAuthFilter(UserDetailsService userDetailsService, JwtUtil jwtUtil) {
        this.authenticator = new JwtTokenAuthenticator(userDetailsService, jwtUtil);
    }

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
        JwtTokenAuthenticator.Result result = authenticator.authenticate(token);

        if (!result.authenticated()) {
            request.setAttribute(AUTH_ERROR_ATTRIBUTE, result.errorCode());
            return;
        }

        UserDetails userDetails = result.user();
        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(
                        userDetails,
                        null,
                        userDetails.getAuthorities()
                );
        SecurityContextHolder.getContext().setAuthentication(auth);
    }
}
