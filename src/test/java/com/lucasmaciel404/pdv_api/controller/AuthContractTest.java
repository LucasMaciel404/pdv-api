package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.mapper.UserMapper;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.PasswordResetTokenRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.jwt.JwtUtil;
import com.lucasmaciel404.pdv_api.security.loginRateLimit.LoginRateLimitFilter;
import com.lucasmaciel404.pdv_api.security.loginRateLimit.RateLimitResult;
import com.lucasmaciel404.pdv_api.service.EmailService;
import com.lucasmaciel404.pdv_api.service.LoginRateLimitService;
import com.lucasmaciel404.pdv_api.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItems;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Cadastro, login e rate limit: validação, papel definido pelo Backend,
 * contratos de sucesso preservados e corpo padronizado dos erros.
 */
class AuthContractTest {

    private static final String PASSWORD = "senha-forte";

    private UserRepository userRepository;
    private UserService userService;
    private EmailService emailService;
    private PasswordResetTokenRepository resetTokens;
    private LoginRateLimitService rateLimitService;
    private MockMvc mockMvc;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        rateLimitService = mock(LoginRateLimitService.class);
        when(rateLimitService.consume(anyString())).thenReturn(new RateLimitResult(true, 4, 60));

        JwtUtil jwtUtil = new JwtUtil("test-secret-with-at-least-256-bits-0123456789abcdef", 60_000);

        emailService = mock(EmailService.class);
        resetTokens = mock(PasswordResetTokenRepository.class);
        userService = spy(new UserService(
                userRepository,
                encoder,
                jwtUtil,
                encoder,
                new UserMapper(),
                resetTokens,
                emailService,
                mock(com.lucasmaciel404.pdv_api.service.subscription.OwnerSubscriptionSummary.class)
        ));
        // Sem chamada real à Stripe nos testes.
        doReturn("cus_test").when(userService).createCustomer(anyString(), anyString());

        when(userRepository.save(any(UserModel.class))).thenAnswer(invocation -> {
            UserModel user = invocation.getArgument(0);
            user.setId(UUID.randomUUID());
            user.setActive(true);
            return user;
        });

        mockMvc = MockMvcBuilders.standaloneSetup(new AuthController(userService, encoder, jwtUtil))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new LoginRateLimitFilter(rateLimitService))
                .build();
    }

    // ---------- cadastro ----------

    @Test
    void registrationIgnoresRoleFromPayloadAndAlwaysCreatesUser() throws Exception {
        for (String role : new String[]{"OWNER", "WAITER", "USER"}) {
            register("{\"name\":\"Ana\",\"email\":\"" + role.toLowerCase() + "@test.com\",\"password\":\""
                    + PASSWORD + "\",\"role\":\"" + role + "\"}")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.role").value("USER"));
        }

        ArgumentCaptor<UserModel> saved = ArgumentCaptor.forClass(UserModel.class);
        verify(userRepository, org.mockito.Mockito.times(3)).save(saved.capture());
        assertThat(saved.getAllValues()).allMatch(u -> u.getRole() == UserRoleEnum.USER);
    }

    @Test
    void registrationWithoutLegacyRoleFieldWorks() throws Exception {
        register("{\"name\":\"Ana\",\"email\":\"ana@test.com\",\"password\":\"" + PASSWORD + "\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.name").value("Ana"))
                .andExpect(jsonPath("$.email").value("ana@test.com"))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.password").doesNotExist());
    }

    @Test
    void invalidRegistrationIs400WithFields() throws Exception {
        assertError(register("{\"name\":\"\",\"email\":\"invalido\",\"password\":\"123\"}"),
                400, "VALIDATION_ERROR", "/auth/register")
                .andExpect(jsonPath("$.fields[*].field", hasItems("name", "email", "password")));

        verify(userRepository, never()).save(any());
        verify(userService, never()).createCustomer(anyString(), anyString());
    }

    @Test
    void duplicateEmailIs409() throws Exception {
        when(userRepository.existsByEmail("ana@test.com")).thenReturn(true);

        assertError(register("{\"name\":\"Ana\",\"email\":\"ana@test.com\",\"password\":\"" + PASSWORD + "\"}"),
                409, "EMAIL_ALREADY_REGISTERED", "/auth/register");

        verify(userService, never()).createCustomer(anyString(), anyString());
    }

    // ---------- login ----------

    @Test
    void successfulLoginKeepsContract() throws Exception {
        existingUser("ana@test.com", true);

        login("{\"email\":\"ana@test.com\",\"password\":\"" + PASSWORD + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.id").exists())
                .andExpect(jsonPath("$.user.name").value("ana@test.com"))
                .andExpect(jsonPath("$.user.email").value("ana@test.com"))
                .andExpect(jsonPath("$.user.role").value("USER"))
                .andExpect(jsonPath("$.user.stripeCustomerId").value("cus_test"))
                .andExpect(jsonPath("$.user").value(org.hamcrest.Matchers.hasKey("subscriptionActive")))
                .andExpect(jsonPath("$.user").value(org.hamcrest.Matchers.hasKey("subscriptionId")))
                .andExpect(jsonPath("$.user").value(org.hamcrest.Matchers.hasKey("subscriptionDate")))
                .andExpect(jsonPath("$.user.password").doesNotExist());
    }

    @Test
    void wrongPasswordAndUnknownEmailAreTheSame401() throws Exception {
        existingUser("ana@test.com", true);

        assertError(login("{\"email\":\"ana@test.com\",\"password\":\"errada\"}"),
                401, "INVALID_CREDENTIALS", "/auth/login");
        assertError(login("{\"email\":\"ninguem@test.com\",\"password\":\"errada\"}"),
                401, "INVALID_CREDENTIALS", "/auth/login");
    }

    @Test
    void inactiveUserLoginIs403() throws Exception {
        existingUser("inativo@test.com", false);

        assertError(login("{\"email\":\"inativo@test.com\",\"password\":\"" + PASSWORD + "\"}"),
                403, "USER_INACTIVE", "/auth/login");
    }

    @Test
    void invalidLoginPayloadIs400() throws Exception {
        assertError(login("{\"email\":\"\",\"password\":\"\"}"), 400, "VALIDATION_ERROR", "/auth/login")
                .andExpect(jsonPath("$.fields[*].field", hasItems("email", "password")));
    }

    @Test
    void forgotPasswordDoesNotRevealWhetherTheEmailExists() throws Exception {
        UserModel known = new UserModel();
        known.setId(UUID.randomUUID());
        known.setEmail("known@test.com");
        when(userRepository.findByEmail("known@test.com")).thenReturn(java.util.Optional.of(known));
        when(userRepository.findByEmail("unknown@test.com")).thenReturn(java.util.Optional.empty());

        for (String email : new String[]{"unknown@test.com", "known@test.com"}) {
            mockMvc.perform(post("/auth/forgot-password")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"email\":\"" + email + "\"}"))
                    .andExpect(status().isOk());
        }
        // Só o e-mail cadastrado recebe token.
        verify(emailService, org.mockito.Mockito.times(1)).sendPasswordResetEmail(anyString(), anyString());
        verify(emailService).sendPasswordResetEmail(org.mockito.ArgumentMatchers.eq("known@test.com"), anyString());
        verify(resetTokens, org.mockito.Mockito.times(1)).save(any());
    }

    @Test
    void stripeFailureOnRegistrationIs502AndSavesNothing() throws Exception {
        // Chamada real ao método: sem chave da Stripe, o SDK falha antes de qualquer rede.
        org.mockito.Mockito.doCallRealMethod().when(userService).createCustomer(anyString(), anyString());
        String previousKey = com.stripe.Stripe.apiKey;
        com.stripe.Stripe.apiKey = null;
        try {
            assertError(register("{\"name\":\"Ana\",\"email\":\"stripe-down@test.com\",\"password\":\""
                    + PASSWORD + "\"}"), 502, "STRIPE_UNAVAILABLE", "/auth/register");
        } finally {
            com.stripe.Stripe.apiKey = previousKey;
        }
        verify(userRepository, never()).save(any(UserModel.class));
    }

    @Test
    void forgotAndResetPasswordValidatePayload() throws Exception {
        assertError(mockMvc.perform(post("/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"x\"}")),
                400, "VALIDATION_ERROR", "/auth/forgot-password");

        assertError(mockMvc.perform(post("/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"\",\"newPassword\":\"1\"}")),
                400, "VALIDATION_ERROR", "/auth/reset-password")
                .andExpect(jsonPath("$.fields[*].field", hasItems("token", "newPassword")));
    }

    // ---------- rate limit ----------

    @Test
    void rateLimitIs429WithRetryAfterAndStandardBody() throws Exception {
        when(rateLimitService.consume(anyString())).thenReturn(new RateLimitResult(false, 0, 42));

        assertError(mockMvc.perform(post("/auth/login")
                        .servletPath("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ana@test.com\",\"password\":\"x\"}")),
                429, "RATE_LIMITED", "/auth/login")
                .andExpect(header().string("Retry-After", "42"))
                .andExpect(header().string("X-RateLimit-Remaining", "0"))
                .andExpect(jsonPath("$.message").value("Muitas tentativas de login. Tente novamente em 42 segundos."));

        verify(userRepository, never()).findByEmail(anyString());
    }

    // ---------- helpers ----------

    private ResultActions register(String body) throws Exception {
        return mockMvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions login(String body) throws Exception {
        return mockMvc.perform(post("/auth/login")
                .servletPath("/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void existingUser(String email, boolean active) {
        UserModel user = new UserModel();
        user.setId(UUID.randomUUID());
        user.setName(email);
        user.setEmail(email);
        user.setPassword(encoder.encode(PASSWORD));
        user.setRole(UserRoleEnum.USER);
        user.setActive(active);
        user.setStripeCustomerId("cus_test");
        user.setSubscriptionActive(false);
        when(userRepository.findByEmail(email)).thenReturn(Optional.of(user));
    }

    private ResultActions assertError(ResultActions result, int status, String code, String path) throws Exception {
        return result
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.path").value(path))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.fields").isArray());
    }
}
