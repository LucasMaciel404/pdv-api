package com.lucasmaciel404.pdv_api.security;

import com.lucasmaciel404.pdv_api.exception.ApiErrorWriter;
import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;

import java.io.IOException;

/** Usuário autenticado sem autorização para a rota: 403 {@code PERMISSION_DENIED}. */
public class ApiAccessDeniedHandler implements AccessDeniedHandler {

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException accessDeniedException
    ) throws IOException {
        ApiErrorWriter.write(request, response, HttpServletResponse.SC_FORBIDDEN,
                ErrorCodes.PERMISSION_DENIED, "Você não tem permissão para executar esta operação.");
    }
}
