package com.lucasmaciel404.pdv_api.service;
import com.lucasmaciel404.pdv_api.dto.ForgotPasswordRequestDTO;
import com.lucasmaciel404.pdv_api.dto.LoginResponseDTO;
import com.lucasmaciel404.pdv_api.dto.ResetPasswordRequestDTO;
import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.mapper.UserMapper;
import com.lucasmaciel404.pdv_api.dto.request.LoginUserRequest;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.exception.ErrorCodes;
import com.lucasmaciel404.pdv_api.dto.response.UserResponse;
import com.lucasmaciel404.pdv_api.model.PasswordResetTokenModel;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.PasswordResetTokenRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.dto.request.RegisterUserRequest;
import com.lucasmaciel404.pdv_api.dto.response.RegisterUserResponse;
import com.lucasmaciel404.pdv_api.security.jwt.JwtUtil;
import com.lucasmaciel404.pdv_api.service.subscription.OwnerSubscriptionSummary;
import com.stripe.model.Customer;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class UserService {
    public static final String CODE_STRIPE_UNAVAILABLE = "STRIPE_UNAVAILABLE";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;
    private final BCryptPasswordEncoder bCryptPasswordEncoder;
    private final UserMapper userMapper;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final EmailService emailService;
    private final OwnerSubscriptionSummary ownerSubscriptionSummary;

    public RegisterUserResponse registerUser(RegisterUserRequest request) {

        if (userRepository.existsByEmail(request.email())) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    ErrorCodes.EMAIL_ALREADY_REGISTERED,
                    "Este e-mail já está cadastrado."
            );
        }

        String customerId = this.createCustomer(request.email(), request.name());

        UserModel user = new UserModel();
        user.setName(request.name());
        user.setEmail(request.email());
        user.setPassword(passwordEncoder.encode(request.password()));
        // O papel nunca vem do cliente: o campo legado "role" do request é
        // ignorado. Papéis por estabelecimento ficam em UserEstablishment.
        user.setRole(UserRoleEnum.USER);
        user.setStripeCustomerId(customerId);

        UserModel savedUser = userRepository.save(user);

        return new RegisterUserResponse(
                savedUser.getId(),
                savedUser.getName(),
                savedUser.getEmail(),
                savedUser.getRole(),
                savedUser.getActive(),
                savedUser.getCreatedAt()
        );
    }

    public LoginResponseDTO login(LoginUserRequest request) {

        UserModel user = userRepository.findByEmail(request.email())
                .orElseThrow(UserService::invalidCredentials);

        if (!bCryptPasswordEncoder.matches(
                request.password(),
                user.getPassword()
        )) {
            throw invalidCredentials();
        }

        if (!Boolean.TRUE.equals(user.getActive())) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    ErrorCodes.USER_INACTIVE,
                    "Usuário inativo."
            );
        }

        String token = jwtUtil.generateToken(user.getEmail());

        UserResponse userResponse = userMapper.toResponse(
                user,
                ownerSubscriptionSummary.hasOperationalSubscription(user)
        );

        return new LoginResponseDTO(
                token,
                userResponse
        );
    }

    /**
     * Sempre termina com 200, exista ou não o e-mail, para não revelar quais
     * e-mails estão cadastrados. Só gera e envia o token se o usuário existir.
     */
    public void forgotPassword(ForgotPasswordRequestDTO request) {

        Optional<UserModel> found = userRepository.findByEmail(request.email());
        if (found.isEmpty()) {
            return;
        }
        UserModel user = found.get();

        String token = UUID.randomUUID().toString();

        PasswordResetTokenModel resetToken = new PasswordResetTokenModel();
        resetToken.setToken(token);
        resetToken.setUser(user);
        resetToken.setExpiresAt(LocalDateTime.now().plusMinutes(30));
        resetToken.setUsed(false);

        passwordResetTokenRepository.save(resetToken);

        emailService.sendPasswordResetEmail(
                user.getEmail(),
                token
        );
    }

    /**
     * Uma transação: a nova senha, o instante da troca e o token marcado como
     * usado são gravados juntos (sem senha trocada com token ainda reutilizável).
     */
    @org.springframework.transaction.annotation.Transactional
    public void resetPassword(ResetPasswordRequestDTO request) {

        PasswordResetTokenModel resetToken =
                passwordResetTokenRepository.findByToken(request.token())
                        .orElseThrow(() ->
                                new ResponseStatusException(HttpStatus.BAD_REQUEST,"Token inválido")
                        );

        if (resetToken.isUsed()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Token já utilizado"
            );
        }

        if (resetToken.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Token expirado"
            );
        }

        UserModel user = resetToken.getUser();

        user.setPassword( passwordEncoder.encode(request.newPassword()) );
        // Encerra as sessões abertas com a senha anterior (V14).
        user.setPasswordChangedAt(java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS));

        userRepository.save(user);

        resetToken.setUsed(true);
        passwordResetTokenRepository.save(resetToken);
    }

    public String createCustomer(String email, String name) {
        try {
            Map<String, Object> params = new HashMap<>();
            params.put("email", email);
            params.put("name", name);

            Customer customer = Customer.create(params);

            return customer.getId();

        } catch (Exception e) {
            // Nada é gravado: o usuário só é salvo depois do cliente Stripe.
            throw new ApiException(
                    HttpStatus.BAD_GATEWAY,
                    CODE_STRIPE_UNAVAILABLE,
                    "Não foi possível concluir o cadastro agora. Tente novamente em instantes."
            );
        }
    }

    public Optional<UserModel> findByEmail(String email) {
        return userRepository.findByEmail(email);
    }

    /** Mesma resposta para e-mail inexistente e senha errada. */
    private static ApiException invalidCredentials() {
        return new ApiException(
                HttpStatus.UNAUTHORIZED,
                ErrorCodes.INVALID_CREDENTIALS,
                "E-mail ou senha inválidos."
        );
    }
}
