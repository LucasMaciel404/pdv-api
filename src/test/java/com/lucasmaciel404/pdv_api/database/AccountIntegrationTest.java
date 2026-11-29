package com.lucasmaciel404.pdv_api.database;

import com.lucasmaciel404.pdv_api.dto.enums.model.UserRoleEnum;
import com.lucasmaciel404.pdv_api.dto.request.LoginUserRequest;
import com.lucasmaciel404.pdv_api.exception.ApiException;
import com.lucasmaciel404.pdv_api.model.Establishment;
import com.lucasmaciel404.pdv_api.model.PasswordResetTokenModel;
import com.lucasmaciel404.pdv_api.model.UserEstablishment;
import com.lucasmaciel404.pdv_api.model.UserModel;
import com.lucasmaciel404.pdv_api.repository.EstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.PasswordResetTokenRepository;
import com.lucasmaciel404.pdv_api.repository.UserEstablishmentRepository;
import com.lucasmaciel404.pdv_api.repository.UserRepository;
import com.lucasmaciel404.pdv_api.security.loginRateLimit.RateLimitResult;
import com.lucasmaciel404.pdv_api.service.LoginRateLimitService;
import com.lucasmaciel404.pdv_api.service.UserService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Perfil e senha ponta a ponta em PostgreSQL 16.15 descartável (migrations
 * até a V14, Hibernate em validate), com a cadeia de segurança real (filtro
 * JWT, entry point): rotas exigem token, perfil preserva vínculos, troca de
 * senha muda o login e encerra os tokens anteriores, redefinição também.
 *
 * O rate limit é simulado e o Redis aponta para uma porta sem serviço: o
 * teste nunca usa o Redis local.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.jpa.hibernate.ddl-auto=validate",
        "jwt.secret=" + AccountIntegrationTest.SECRET,
        "jwt.expiration=3600000",
        "stripe.secret-key=sk_test_dummy",
        "stripe.webhook-secret=whsec_dummy",
        "resend.api.key=re_dummy",
        "spring.data.redis.port=1",
        "documents.encryption.keys=v1:MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "documents.encryption.active-key=v1"
})
@Testcontainers(disabledWithoutDocker = true)
class AccountIntegrationTest {

    static final String SECRET = "test-secret-with-at-least-256-bits-0123456789abcdef";
    private static final String OLD = "senha-antiga";
    private static final String NEW = "senha-nova-123";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestPostgres.IMAGE);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @MockitoBean private LoginRateLimitService rateLimit;

    @Autowired private WebApplicationContext context;
    @Autowired private UserService userService;
    @Autowired private UserRepository userRepository;
    @Autowired private EstablishmentRepository establishmentRepository;
    @Autowired private UserEstablishmentRepository linkRepository;
    @Autowired private PasswordResetTokenRepository resetTokenRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private JdbcTemplate jdbc;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        when(rateLimit.consume(anyString())).thenReturn(new RateLimitResult(true, 4, 60));
    }

    // ---------------------------------------------------------------------
    // Autenticação
    // ---------------------------------------------------------------------

    @Test
    void everyAccountRouteRequiresAToken() throws Exception {
        mockMvc.perform(get("/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_MISSING"));
        mockMvc.perform(patch("/me").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"X\"}"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/me/password").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"a\",\"newPassword\":\"bbbbbb\"}"))
                .andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------------
    // Perfil
    // ---------------------------------------------------------------------

    @Test
    void theProfileShowsOnlyTheOwnDataAndKeepsEveryMembership() throws Exception {
        UserModel ana = user("ana");
        UserModel bruno = user("bruno");
        Establishment bar = establishment();
        link(ana, bar, UserRoleEnum.OWNER);
        String token = tokenIssuedAt(ana.getEmail(), Instant.now());

        String body = bearer(patch("/me").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Ana Souza\",\"email\":\"" + ana.getEmail() + "\"}"), token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ana.getId().toString()))
                .andExpect(jsonPath("$.name").value("Ana Souza"))
                .andExpect(jsonPath("$.establishments[0].role").value("OWNER"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("password").doesNotContain("$2a$").doesNotContain(bruno.getEmail());

        // Tentativas de mudar papel, e-mail ou vínculos: recusadas, nada muda.
        bearer(patch("/me").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"X\",\"establishments\":[]}"), token)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PROFILE_FIELD_NOT_EDITABLE"));
        bearer(patch("/me").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"X\",\"email\":\"" + bruno.getEmail() + "\"}"), token)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMAIL_CHANGE_NOT_SUPPORTED"));

        UserModel stored = userRepository.findById(ana.getId()).orElseThrow();
        assertThat(stored.getName()).isEqualTo("Ana Souza");
        assertThat(stored.getEmail()).isEqualTo(ana.getEmail());
        assertThat(stored.getRole()).isEqualTo(UserRoleEnum.USER);
        assertThat(linkRepository.findByUser_IdAndEstablishment_Id(ana.getId(), bar.getId()).orElseThrow().getRole())
                .isEqualTo(UserRoleEnum.OWNER);
        assertThat(userRepository.findById(bruno.getId()).orElseThrow().getName()).isEqualTo("bruno");

        bearer(get("/me"), token).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Ana Souza"));
    }

    // ---------------------------------------------------------------------
    // Senha
    // ---------------------------------------------------------------------

    @Test
    void changingThePasswordSwitchesTheLoginAndEndsEarlierSessions() throws Exception {
        UserModel ana = user("ana");
        // Sessão aberta antes da troca (outro aparelho).
        String earlier = tokenIssuedAt(ana.getEmail(), Instant.now().minusSeconds(30));
        bearer(get("/me"), earlier).andExpect(status().isOk());

        bearer(post("/me/password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"errada\",\"newPassword\":\"" + NEW + "\"}"), earlier)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("CURRENT_PASSWORD_INCORRECT"));

        bearer(post("/me/password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + OLD + "\",\"newPassword\":\"" + NEW + "\"}"), earlier)
                .andExpect(status().isNoContent());

        // Tokens anteriores param de funcionar.
        bearer(get("/me"), earlier).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));

        // Senha antiga não entra; a nova entra e o novo token funciona.
        assertThatThrownBy(() -> userService.login(new LoginUserRequest(ana.getEmail(), OLD)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo("INVALID_CREDENTIALS"));
        String fresh = userService.login(new LoginUserRequest(ana.getEmail(), NEW)).token();
        bearer(get("/me"), fresh).andExpect(status().isOk());

        // Persistido: hash BCrypt da nova senha e o instante da troca.
        var row = jdbc.queryForMap("SELECT password, password_changed_at FROM users WHERE id = ?", ana.getId());
        assertThat((String) row.get("password")).startsWith("$2").doesNotContain(NEW);
        assertThat(passwordEncoder.matches(NEW, (String) row.get("password"))).isTrue();
        assertThat(row.get("password_changed_at")).isNotNull();
    }

    @Test
    void aLoginTokenIssuedMomentsBeforeTheChangeIsAlsoRevoked() throws Exception {
        UserModel ana = user("ana");
        // Token real do login (com iat_ms), muito provavelmente no mesmo segundo da troca.
        String justBefore = userService.login(new LoginUserRequest(ana.getEmail(), OLD)).token();
        bearer(get("/me"), justBefore).andExpect(status().isOk());

        bearer(post("/me/password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + OLD + "\",\"newPassword\":\"" + NEW + "\"}"), justBefore)
                .andExpect(status().isNoContent());

        bearer(get("/me"), justBefore).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
        bearer(get("/me"), userService.login(new LoginUserRequest(ana.getEmail(), NEW)).token())
                .andExpect(status().isOk());
    }

    @Test
    void theEmailResetFlowAlsoEndsEarlierSessions() throws Exception {
        UserModel ana = user("ana");
        String earlier = tokenIssuedAt(ana.getEmail(), Instant.now().minusSeconds(30));

        PasswordResetTokenModel reset = new PasswordResetTokenModel();
        reset.setToken(UUID.randomUUID().toString());
        reset.setUser(ana);
        reset.setExpiresAt(LocalDateTime.now().plusMinutes(30));
        reset.setUsed(false);
        resetTokenRepository.save(reset);

        // Pela rota pública real (o serviço lê o usuário dentro da requisição).
        mockMvc.perform(post("/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + reset.getToken() + "\",\"newPassword\":\"" + NEW + "\"}"))
                .andExpect(status().isOk());

        bearer(get("/me"), earlier).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
        bearer(get("/me"), userService.login(new LoginUserRequest(ana.getEmail(), NEW)).token())
                .andExpect(status().isOk());
    }

    @Test
    void usersWhoNeverChangedThePasswordKeepTheirSessions() throws Exception {
        UserModel ana = user("ana");
        bearer(get("/me"), tokenIssuedAt(ana.getEmail(), Instant.now().minusSeconds(3_000)))
                .andExpect(status().isOk());
        assertThat(userRepository.findById(ana.getId()).orElseThrow().getPasswordChangedAt()).isNull();
    }

    // ---------------------------------------------------------------------
    // Auxiliares
    // ---------------------------------------------------------------------

    private ResultActions bearer(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mockMvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private static String tokenIssuedAt(String email, Instant issuedAt) {
        return Jwts.builder()
                .setSubject(email)
                .setIssuedAt(Date.from(issuedAt))
                .setExpiration(Date.from(Instant.now().plusSeconds(3_600)))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes()), SignatureAlgorithm.HS256)
                .compact();
    }

    private UserModel user(String name) {
        UserModel user = new UserModel();
        user.setName(name);
        user.setEmail(name + "-" + UUID.randomUUID().toString().substring(0, 8) + "@test.com");
        user.setPassword(passwordEncoder.encode(OLD));
        user.setRole(UserRoleEnum.USER);
        return userRepository.save(user);
    }

    private Establishment establishment() {
        Establishment e = new Establishment();
        e.setName("Bar " + UUID.randomUUID().toString().substring(0, 8));
        return establishmentRepository.save(e);
    }

    private void link(UserModel user, Establishment e, UserRoleEnum role) {
        UserEstablishment link = new UserEstablishment();
        link.setUser(user);
        link.setEstablishment(e);
        link.setRole(role);
        linkRepository.save(link);
    }
}
