package com.lucasmaciel404.pdv_api.security;

import com.lucasmaciel404.pdv_api.config.SecuritConfig;
import com.lucasmaciel404.pdv_api.exception.GlobalExceptionHandler;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.jwt.JwtAuthFilter;
import com.lucasmaciel404.pdv_api.security.jwt.JwtUtil;
import com.lucasmaciel404.pdv_api.service.UsuarioDetailsService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Cadeia de segurança real (SecuritConfig + JwtAuthFilter + entry point +
 * access denied handler) e o GlobalExceptionHandler, num contexto Spring
 * mínimo, sem Spring Boot e sem banco. Um controller de teste expõe rotas
 * protegidas, públicas e que lançam cada tipo de erro.
 */
@SpringJUnitWebConfig(SecurityErrorContractTest.Config.class)
class SecurityErrorContractTest {

    static final String SECRET = "test-secret-with-at-least-256-bits-0123456789abcdef";
    static final String OTHER_SECRET = "another-secret-with-at-least-256-bits-0123456789";

    @Configuration
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecuritConfig.class, GlobalExceptionHandler.class, TestController.class})
    static class Config {

        @Bean
        UserRepository userRepository() {
            return mock(UserRepository.class);
        }

        @Bean
        JwtUtil jwtUtil() {
            return new JwtUtil(SECRET, 60_000);
        }

        @Bean
        UsuarioDetailsService usuarioDetailsService(UserRepository userRepository) {
            return new UsuarioDetailsService(userRepository);
        }

        @Bean
        JwtAuthFilter jwtAuthFilter(UsuarioDetailsService userDetailsService, JwtUtil jwtUtil) {
            return new JwtAuthFilter(userDetailsService, jwtUtil);
        }
    }

    record Payload(@NotBlank String name, @NotBlank @Email String email) {}

    @RestController
    static class TestController {

        @GetMapping("/test/protected")
        String protectedRoute() {
            return "ok";
        }

        @GetMapping("/test/forbidden")
        String forbidden() {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Somente o proprietário pode executar esta operação");
        }

        @GetMapping("/test/conflict")
        String conflict() {
            throw new IllegalStateException("Order is not open");
        }

        @GetMapping("/test/boom")
        String boom() {
            throw new RuntimeException("SQL error: select password from users where id = 42");
        }

        @PostMapping("/test/validate")
        String validate(@Valid @RequestBody Payload payload) {
            return "ok";
        }

        @GetMapping("/auth/ping")
        String publicRoute() {
            return "pong";
        }
    }

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtUtil jwtUtil;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        reset(userRepository);
        when(userRepository.findByEmail(anyString())).thenReturn(Optional.empty());
        when(userRepository.findByEmail("active@test.com")).thenReturn(Optional.of(user("active@test.com", true)));
        when(userRepository.findByEmail("inactive@test.com")).thenReturn(Optional.of(user("inactive@test.com", false)));
    }

    // ---------- 401 ----------

    @Test
    void missingTokenIs401() throws Exception {
        assertError(mockMvc.perform(get("/test/protected")), 401, "TOKEN_MISSING", "/test/protected");

        // Header sem o esquema Bearer conta como token ausente.
        assertError(mockMvc.perform(get("/test/protected").header("Authorization", "Basic abc")),
                401, "TOKEN_MISSING", "/test/protected");
    }

    @Test
    void expiredTokenIs401() throws Exception {
        String expired = new JwtUtil(SECRET, -60_000).generateToken("active@test.com");

        assertError(bearer(get("/test/protected"), expired), 401, "TOKEN_EXPIRED", "/test/protected");
    }

    @Test
    void invalidOrTamperedTokenIs401() throws Exception {
        String valid = jwtUtil.generateToken("active@test.com");
        String[] parts = valid.split("\\.");
        String tamperedPayload = parts[0] + "." + parts[1].substring(0, parts[1].length() - 2) + "xx." + parts[2];
        String wrongKey = new JwtUtil(OTHER_SECRET, 60_000).generateToken("active@test.com");

        for (String token : new String[]{"abc", "abc.def.ghi", tamperedPayload, wrongKey, ""}) {
            assertError(bearer(get("/test/protected"), token), 401, "TOKEN_INVALID", "/test/protected");
        }
    }

    @Test
    void tokenOfUnknownUserIs401() throws Exception {
        String ghost = jwtUtil.generateToken("ghost@test.com");

        assertError(bearer(get("/test/protected"), ghost), 401, "TOKEN_INVALID", "/test/protected");
    }

    @Test
    void publicRouteIgnoresStaleToken() throws Exception {
        String expired = new JwtUtil(SECRET, -60_000).generateToken("active@test.com");

        bearer(get("/auth/ping"), expired)
                .andExpect(status().isOk())
                .andExpect(content().string("pong"));
        mockMvc.perform(get("/auth/ping"))
                .andExpect(status().isOk());
    }

    // ---------- 403 ----------

    @Test
    void inactiveUserIs403() throws Exception {
        String token = jwtUtil.generateToken("inactive@test.com");

        assertError(bearer(get("/test/protected"), token), 403, "USER_INACTIVE", "/test/protected");
    }

    // ---------- troca de senha (V14) ----------

    @Test
    void tokensIssuedBeforeThePasswordChangeAreRejected() throws Exception {
        java.time.Instant changedAt = java.time.Instant.now().minusSeconds(60);
        UserModel changed = user("changed@test.com", true);
        changed.setPasswordChangedAt(changedAt);
        when(userRepository.findByEmail("changed@test.com")).thenReturn(Optional.of(changed));

        // Emitido 2 minutos antes da troca: sessão encerrada, mesmo dentro da validade.
        String before = tokenIssuedAt("changed@test.com", changedAt.minusSeconds(120));
        assertError(bearer(get("/test/protected"), before), 401, "TOKEN_INVALID", "/test/protected");

        // Emitido no mesmo segundo da troca (o login logo depois dela) e depois: valem.
        bearer(get("/test/protected"), tokenIssuedAt("changed@test.com", changedAt))
                .andExpect(status().isOk());
        bearer(get("/test/protected"), jwtUtil.generateToken("changed@test.com"))
                .andExpect(status().isOk());

        // Rotas públicas continuam ignorando o token antigo.
        bearer(get("/auth/ping"), before).andExpect(status().isOk());
    }

    @Test
    void tokensWithMillisecondIssueTimeAreRevokedEvenInTheSameSecondOfTheChange() throws Exception {
        // Troca de senha no meio de um segundo (x.600); token emitido em x.200 do mesmo segundo.
        java.time.Instant second = java.time.Instant.now().minusSeconds(30).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        java.time.Instant changedAt = second.plusMillis(600);
        UserModel changed = user("same-second@test.com", true);
        changed.setPasswordChangedAt(changedAt);
        when(userRepository.findByEmail("same-second@test.com")).thenReturn(Optional.of(changed));

        String before = tokenWithMillis("same-second@test.com", second.plusMillis(200));
        assertError(bearer(get("/test/protected"), before), 401, "TOKEN_INVALID", "/test/protected");

        String after = tokenWithMillis("same-second@test.com", second.plusMillis(900));
        bearer(get("/test/protected"), after).andExpect(status().isOk());

        // Tokens emitidos agora pelo JwtUtil trazem iat_ms e valem.
        bearer(get("/test/protected"), jwtUtil.generateToken("same-second@test.com")).andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThat(
                jwtUtil.parseClaims(jwtUtil.generateToken("x@test.com")).get("iat_ms")).isNotNull();
    }

    @Test
    void usersThatNeverChangedThePasswordKeepEveryValidToken() throws Exception {
        String old = tokenIssuedAt("active@test.com", java.time.Instant.now().minusSeconds(3_000));
        bearer(get("/test/protected"), old).andExpect(status().isOk());
    }

    @Test
    void authenticatedUserWithoutPermissionIs403() throws Exception {
        assertError(bearer(get("/test/forbidden"), validToken()), 403, "PERMISSION_DENIED", "/test/forbidden")
                .andExpect(jsonPath("$.message").value("Somente o proprietário pode executar esta operação"));
    }

    @Test
    void validTokenReachesProtectedRoute() throws Exception {
        bearer(get("/test/protected"), validToken())
                .andExpect(status().isOk())
                .andExpect(content().string("ok"));
    }

    // ---------- 400 / 404 / 405 / 409 / 500 ----------

    @Test
    void invalidPayloadIs400WithFields() throws Exception {
        assertError(bearer(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"email\":\"not-an-email\"}"), validToken()),
                400, "VALIDATION_ERROR", "/test/validate")
                .andExpect(jsonPath("$.fields[*].field", containsInAnyOrder("name", "email")))
                .andExpect(jsonPath("$.fields[0].message").isNotEmpty());
    }

    @Test
    void malformedBodyIs400() throws Exception {
        assertError(bearer(post("/test/validate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"), validToken()),
                400, "BAD_REQUEST", "/test/validate");
    }

    @Test
    void unknownRouteIs404AndWrongMethodIs405() throws Exception {
        assertError(bearer(get("/test/does-not-exist"), validToken()), 404, "NOT_FOUND", "/test/does-not-exist");
        assertError(bearer(delete("/test/protected"), validToken()), 405, "METHOD_NOT_ALLOWED", "/test/protected");
    }

    @Test
    void stateConflictIs409() throws Exception {
        assertError(bearer(get("/test/conflict"), validToken()), 409, "CONFLICT", "/test/conflict")
                .andExpect(jsonPath("$.message").value("Order is not open"));
    }

    @Test
    void unexpectedErrorIs500WithoutInternalDetails() throws Exception {
        assertError(bearer(get("/test/boom"), validToken()), 500, "INTERNAL_ERROR", "/test/boom")
                .andExpect(jsonPath("$.message").value("Erro interno. Tente novamente mais tarde."))
                .andExpect(content().string(not(containsString("SQL"))))
                .andExpect(content().string(not(containsString("password"))))
                .andExpect(content().string(not(containsString("RuntimeException"))))
                .andExpect(jsonPath("$.trace").doesNotExist());
    }

    // ---------- helpers ----------

    private ResultActions assertError(ResultActions result, int status, String code, String path) throws Exception {
        return result
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.message").isNotEmpty())
                .andExpect(jsonPath("$.path").value(path))
                .andExpect(jsonPath("$.timestamp").isNotEmpty())
                .andExpect(jsonPath("$.fields").isArray());
    }

    private ResultActions bearer(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
            String token
    ) throws Exception {
        return mockMvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private String validToken() {
        return jwtUtil.generateToken("active@test.com");
    }

    /** Como o JwtUtil atual: iat em segundos e iat_ms em milissegundos. */
    private static String tokenWithMillis(String email, java.time.Instant issuedAt) {
        return io.jsonwebtoken.Jwts.builder()
                .setSubject(email)
                .setIssuedAt(java.util.Date.from(issuedAt))
                .claim(JwtUtil.ISSUED_AT_MILLIS_CLAIM, issuedAt.toEpochMilli())
                .setExpiration(java.util.Date.from(java.time.Instant.now().plusSeconds(3_600)))
                .signWith(io.jsonwebtoken.security.Keys.hmacShaKeyFor(SECRET.getBytes()),
                        io.jsonwebtoken.SignatureAlgorithm.HS256)
                .compact();
    }

    /** Token assinado com a chave de teste e um iat escolhido (expira em 1 hora). */
    private static String tokenIssuedAt(String email, java.time.Instant issuedAt) {
        return io.jsonwebtoken.Jwts.builder()
                .setSubject(email)
                .setIssuedAt(java.util.Date.from(issuedAt))
                .setExpiration(java.util.Date.from(java.time.Instant.now().plusSeconds(3_600)))
                .signWith(io.jsonwebtoken.security.Keys.hmacShaKeyFor(SECRET.getBytes()),
                        io.jsonwebtoken.SignatureAlgorithm.HS256)
                .compact();
    }

    private static UserModel user(String email, boolean active) {
        UserModel user = new UserModel();
        user.setId(UUID.randomUUID());
        user.setEmail(email);
        user.setName(email);
        user.setPassword("$2a$10$abcdefghijklmnopqrstuuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0");
        user.setActive(active);
        return user;
    }
}
