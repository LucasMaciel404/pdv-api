package com.lucasmaciel404.pdv_api.security;

import com.lucasmaciel404.pdv_api.exception.ApiErrorWriter;
import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.security.jwt.JwtAuthFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;

/**
 * Responde às requisições não autenticadas em rotas protegidas.
 *
 * <ul>
 *   <li>Token ausente: 401 {@code TOKEN_MISSING}.</li>
 *   <li>Token inválido, adulterado ou de usuário inexistente: 401 {@code TOKEN_INVALID}.</li>
 *   <li>Token expirado: 401 {@code TOKEN_EXPIRED}.</li>
 *   <li>Token válido de usuário inativo: 403 {@code USER_INACTIVE}.</li>
 * </ul>
 */
public class ApiAuthenticationEntryPoint implements AuthenticationEntryPoint {

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException
    ) throws IOException {
        Object reason = request.getAttribute(JwtAuthFilter.AUTH_ERROR_ATTRIBUTE);

        if (ErrorCodes.USER_INACTIVE.equals(reason)) {
            ApiErrorWriter.write(request, response, HttpServletResponse.SC_FORBIDDEN,
                    ErrorCodes.USER_INACTIVE, "Usuário inativo.");
            return;
        }

        if (ErrorCodes.TOKEN_EXPIRED.equals(reason)) {
            ApiErrorWriter.write(request, response, HttpServletResponse.SC_UNAUTHORIZED,
                    ErrorCodes.TOKEN_EXPIRED, "Sessão expirada. Faça login novamente.");
            return;
        }

        if (ErrorCodes.TOKEN_INVALID.equals(reason)) {
            ApiErrorWriter.write(request, response, HttpServletResponse.SC_UNAUTHORIZED,
                    ErrorCodes.TOKEN_INVALID, "Token de autenticação inválido.");
            return;
        }

        ApiErrorWriter.write(request, response, HttpServletResponse.SC_UNAUTHORIZED,
                ErrorCodes.TOKEN_MISSING, "Autenticação necessária.");
    }
}
