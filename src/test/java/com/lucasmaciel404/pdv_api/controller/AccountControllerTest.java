package com.lucasmaciel404.pdv_api.controller;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.response.MeResponse;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.loginRateLimit.RateLimitResult;
import com.lucasmaciel404.pdv_api.service.AccountService;
import com.lucasmaciel404.pdv_api.service.LoginRateLimitService;
import com.lucasmaciel404.pdv_api.service.MeService;
import com.lucasmaciel404.pdv_api.support.TestAccess;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * PATCH /me e POST /me/password com o AccountService real (mesmo
 * BCryptPasswordEncoder do cadastro e do login) e repositórios simulados:
 * campos editáveis, e-mail, dados administrativos, política e troca de
 * senha, limite de tentativas e respostas sem dados sensíveis. Revogação dos
 * tokens: SecurityErrorContractTest; fluxo completo no PostgreSQL:
 * AccountIntegrationTest.
 */
class AccountControllerTest {

    private static final String CURRENT = "senha-atual";

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    private UserRepository userRepository;
    private LoginRateLimitService rateLimit;
    private MockMvc mockMvc;
    private UserModel ana;
    private String originalHash;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        rateLimit = mock(LoginRateLimitService.class);
        MeService meService = mock(MeService.class);
        UserEstablishmentRepository links = mock(UserEstablishmentRepository.class);

        AccountService service = new AccountService(TestAccess.accessService(userRepository, links), userRepository,
                encoder, rateLimit, meService, Clock.systemUTC());
        mockMvc = MockMvcBuilders.standaloneSetup(new AccountController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        ana = new UserModel();
        ana.setId(UUID.randomUUID());
        ana.setName("Ana");
        ana.setEmail("ana@test.com");
        ana.setRole(UserRoleEnum.USER);
        ana.setActive(true);
        ana.setPassword(encoder.encode(CURRENT));
        ana.setStripeCustomerId("cus_nunca_exposto");
        originalHash = ana.getPassword();

        UserModel bruno = new UserModel();
        bruno.setId(UUID.randomUUID());
        bruno.setEmail("bruno@test.com");
        bruno.setActive(true);

        when(userRepository.findByEmail("ana@test.com")).thenReturn(Optional.of(ana));
        when(userRepository.findByEmail("bruno@test.com")).thenReturn(Optional.of(bruno));
        when(userRepository.existsByEmail("bruno@test.com")).thenReturn(true);
        when(userRepository.save(any(UserModel.class))).thenAnswer(inv -> inv.getArgument(0));
        when(meService.getMe(anyString())).thenAnswer(inv ->
                new MeResponse(ana.getId(), ana.getName(), ana.getEmail(), List.of(), null));
        when(rateLimit.consume(anyString())).thenReturn(new RateLimitResult(true, 4, 60));
    }

    // ---------------------------------------------------------------------
    // Perfil
    // ---------------------------------------------------------------------

    @Test
    void updatingTheNameReturnsTheProfileWithoutSensitiveData() throws Exception {
        String body = perform(profile("{\"name\":\"  Ana Souza  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ana.getId().toString()))
                .andExpect(jsonPath("$.name").value("Ana Souza"))
                .andExpect(jsonPath("$.email").value("ana@test.com"))
                .andReturn().getResponse().getContentAsString();

        assertThat(ana.getName()).isEqualTo("Ana Souza");
        verify(userRepository).save(ana);
        assertNoSensitiveData(body);
    }

    @Test
    void theCurrentEmailMayBeResentButAnotherOneIsRejectedTheSameWayWhetherOrNotItExists() throws Exception {
        perform(profile("{\"name\":\"Ana\",\"email\":\" ANA@test.com \"}")).andExpect(status().isOk());

        String free = perform(profile("{\"name\":\"Ana\",\"email\":\"livre@test.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(AccountService.CODE_EMAIL_CHANGE_NOT_SUPPORTED))
                .andReturn().getResponse().getContentAsString();
        String taken = perform(profile("{\"name\":\"Ana\",\"email\":\"bruno@test.com\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(AccountService.CODE_EMAIL_CHANGE_NOT_SUPPORTED))
                .andReturn().getResponse().getContentAsString();

        // Mesma mensagem: não revela que o e-mail pertence a outra conta.
        assertThat(message(free)).isEqualTo(message(taken));
        assertThat(taken).doesNotContain("bruno");
        assertThat(ana.getEmail()).isEqualTo("ana@test.com");
    }

    @Test
    void invalidProfileFieldsAreRejected() throws Exception {
        for (String body : List.of("{}", "{\"name\":\"\"}", "{\"name\":\"   \"}",
                "{\"name\":\"" + "x".repeat(101) + "\"}", "{\"name\":null}")) {
            perform(profile(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.fields[0].field").value("name"));
        }
        perform(profile("{\"name\":")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        assertThat(ana.getName()).isEqualTo("Ana");
        verify(userRepository, never()).save(any());
    }

    @Test
    void administrativeFieldsCannotBeChangedThroughTheProfile() throws Exception {
        for (String extra : List.of("\"role\":\"OWNER\"", "\"active\":false", "\"id\":\"" + UUID.randomUUID() + "\"",
                "\"establishments\":[{\"establishmentId\":\"x\",\"role\":\"OWNER\"}]", "\"password\":\"nova123\"",
                "\"subscriptionActive\":true", "\"stripeCustomerId\":\"cus_x\"")) {
            String body = perform(profile("{\"name\":\"Hacker\"," + extra + "}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(AccountService.CODE_PROFILE_FIELD_NOT_EDITABLE))
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain("OWNER").doesNotContain("nova123");
        }
        assertThat(ana.getName()).isEqualTo("Ana");
        assertThat(ana.getRole()).isEqualTo(UserRoleEnum.USER);
        assertThat(ana.getActive()).isTrue();
        assertThat(ana.getPassword()).isEqualTo(originalHash);
        verify(userRepository, never()).save(any());
    }

    // ---------------------------------------------------------------------
    // Senha
    // ---------------------------------------------------------------------

    @Test
    void changingThePasswordStoresANewHashAndMarksWhenItChanged() throws Exception {
        Instant before = Instant.now().minusSeconds(1);

        perform(password(CURRENT, "nova-senha-1"))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(ana.getPassword()).isNotEqualTo(originalHash).doesNotContain("nova-senha-1");
        assertThat(encoder.matches("nova-senha-1", ana.getPassword())).isTrue();
        assertThat(encoder.matches(CURRENT, ana.getPassword())).isFalse();
        assertThat(ana.getPasswordChangedAt()).isAfter(before);
        verify(rateLimit).consume("password-change:" + ana.getId());
    }

    @Test
    void aWrongCurrentPasswordIsRejectedWithoutChangingAnything() throws Exception {
        String body = perform(password("errada", "nova-senha-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(AccountService.CODE_CURRENT_PASSWORD_INCORRECT))
                .andReturn().getResponse().getContentAsString();

        assertUnchanged();
        assertThat(body).doesNotContain("errada").doesNotContain("nova-senha-1");
    }

    @Test
    void invalidNewPasswordsAreRejected() throws Exception {
        for (String next : List.of("12345", "", "      ", "x".repeat(73))) {
            perform(password(CURRENT, next))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        // 40 caracteres, 80 bytes: passa no tamanho, mas não cabe no BCrypt.
        perform(password(CURRENT, "ç".repeat(40)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        perform(post("/me/password").contentType(MediaType.APPLICATION_JSON).content("{\"newPassword\":\"nova-senha-1\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertUnchanged();
    }

    @Test
    void theNewPasswordMustDifferFromTheCurrentOne() throws Exception {
        perform(password(CURRENT, CURRENT))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(AccountService.CODE_NEW_PASSWORD_SAME_AS_CURRENT));
        assertUnchanged();
    }

    @Test
    void attemptsAreLimitedPerUserAndRedisFailuresDoNotBlock() throws Exception {
        when(rateLimit.consume(anyString())).thenReturn(new RateLimitResult(false, 0, 42));
        perform(password(CURRENT, "nova-senha-1"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
        assertUnchanged();

        // Sem Redis: mesmo comportamento do login (segue sem limite).
        when(rateLimit.consume(anyString())).thenThrow(new QueryTimeoutException("redis fora"));
        perform(password(CURRENT, "nova-senha-1")).andExpect(status().isNoContent());
        assertThat(encoder.matches("nova-senha-1", ana.getPassword())).isTrue();
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    private void assertUnchanged() {
        assertThat(ana.getPassword()).isEqualTo(originalHash);
        assertThat(ana.getPasswordChangedAt()).isNull();
        verify(userRepository, never()).save(any());
    }

    private static void assertNoSensitiveData(String body) {
        for (String forbidden : List.of("password", "$2a$", "token", "stripeCustomerId", "cus_", "role\":\"USER")) {
            assertThat(body).doesNotContain(forbidden);
        }
    }

    private static String message(String json) {
        return com.jayway.jsonpath.JsonPath.read(json, "$.message");
    }

    private static MockHttpServletRequestBuilder profile(String body) {
        return patch("/me").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder password(String current, String next) {
        return post("/me/password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\"}");
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.principal(
                new UsernamePasswordAuthenticationToken("ana@test.com", null, List.of())));
    }
}
