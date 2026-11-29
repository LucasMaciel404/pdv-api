package com.lucasmaciel404.pdv_api.service;

import com.lucasmaciel404.pdv_api.dto.request.ChangePasswordRequest;
import com.lucasmaciel404.pdv_api.dto.request.UpdateProfileRequest;
import com.lucasmaciel404.pdv_api.dto.response.MeResponse;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.AccessService;
import com.lucasmaciel404.pdv_api.security.loginRateLimit.RateLimitResult;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Perfil e senha do usuário autenticado (PATCH /me e POST /me/password).
 *
 * <ul>
 *   <li>O usuário vem sempre do principal autenticado (e-mail do JWT), nunca
 *       de um id enviado pelo cliente.</li>
 *   <li>Perfil: só o nome é editável. E-mail não muda (sem verificação de
 *       e-mail no projeto, e o JWT e o cliente Stripe usam o e-mail). Papel,
 *       estado e vínculos nunca mudam por aqui.</li>
 *   <li>Senha: exige a senha atual, usa o mesmo PasswordEncoder (BCrypt) do
 *       cadastro e do login e registra o instante da troca (V14). Todos os
 *       tokens emitidos antes dela deixam de valer, inclusive o da própria
 *       requisição: o usuário entra de novo com a senha nova.</li>
 *   <li>Tentativas de troca são limitadas por usuário, com a mesma janela do
 *       login (protege a senha atual de tentativas com um token roubado).</li>
 * </ul>
 *
 * Nenhuma senha, hash ou token é registrado em log ou devolvido.
 */
@Service
@RequiredArgsConstructor
public class AccountService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AccountService.class);

    public static final String CODE_PROFILE_FIELD_NOT_EDITABLE = "PROFILE_FIELD_NOT_EDITABLE";
    public static final String CODE_EMAIL_CHANGE_NOT_SUPPORTED = "EMAIL_CHANGE_NOT_SUPPORTED";
    public static final String CODE_CURRENT_PASSWORD_INCORRECT = "CURRENT_PASSWORD_INCORRECT";
    public static final String CODE_NEW_PASSWORD_SAME_AS_CURRENT = "NEW_PASSWORD_SAME_AS_CURRENT";

    /** Limite do BCrypt: bytes além disso seriam ignorados (ou recusados) pelo algoritmo. */
    public static final int PASSWORD_MAX_BYTES = 72;

    private static final String RATE_LIMIT_PREFIX = "password-change:";

    private final AccessService accessService;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final LoginRateLimitService rateLimitService;
    private final MeService meService;
    private final Clock clock;

    // ---------------------------------------------------------------------
    // Perfil
    // ---------------------------------------------------------------------

    @Transactional
    public MeResponse updateProfile(String email, UpdateProfileRequest request) {
        UserModel user = accessService.requireAuthenticatedUser(email);

        if (!request.getOtherFields().isEmpty()) {
            // Sem ecoar nomes ou valores enviados.
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_PROFILE_FIELD_NOT_EDITABLE,
                    "Somente o nome pode ser alterado por esta rota.");
        }

        if (request.getEmail() != null && !request.getEmail().trim().equalsIgnoreCase(user.getEmail())) {
            // Mesma resposta para e-mail livre ou já cadastrado: não revela outras contas.
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_EMAIL_CHANGE_NOT_SUPPORTED,
                    "A alteração de e-mail ainda não está disponível.");
        }

        user.setName(request.getName().trim());
        userRepository.save(user);

        return meService.getMe(user.getEmail());
    }

    // ---------------------------------------------------------------------
    // Senha
    // ---------------------------------------------------------------------

    @Transactional
    public void changePassword(String email, ChangePasswordRequest request) {
        UserModel user = accessService.requireAuthenticatedUser(email);
        requireAttemptAllowed(user);

        String current = request.currentPassword();
        if (tooLong(current) || !passwordEncoder.matches(current, user.getPassword())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_CURRENT_PASSWORD_INCORRECT,
                    "A senha atual está incorreta.");
        }

        String next = request.newPassword();
        if (tooLong(next)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_ERROR,
                    "A nova senha pode ter no máximo " + PASSWORD_MAX_BYTES + " bytes.");
        }
        if (passwordEncoder.matches(next, user.getPassword())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, CODE_NEW_PASSWORD_SAME_AS_CURRENT,
                    "A nova senha precisa ser diferente da atual.");
        }

        user.setPassword(passwordEncoder.encode(next));
        user.setPasswordChangedAt(Instant.now(clock).truncatedTo(ChronoUnit.MICROS));
        userRepository.save(user);
    }

    private void requireAttemptAllowed(UserModel user) {
        RateLimitResult result;
        try {
            result = rateLimitService.consume(RATE_LIMIT_PREFIX + user.getId());
        } catch (DataAccessException e) {
            // Mesmo comportamento do login: sem Redis, segue sem limite.
            LOGGER.error("Redis indisponível durante o limite de troca de senha");
            return;
        }
        if (!result.allowed()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, ErrorCodes.RATE_LIMITED,
                    "Muitas tentativas de troca de senha. Tente novamente em "
                            + result.retryAfterSeconds() + " segundos.");
        }
    }

    private static boolean tooLong(String password) {
        return password != null && password.getBytes(StandardCharsets.UTF_8).length > PASSWORD_MAX_BYTES;
    }
}
