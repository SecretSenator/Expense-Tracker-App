package com.aryan.expensetracker.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aryan.expensetracker.auth.dto.LoginRequest;
import com.aryan.expensetracker.auth.dto.LogoutRequest;
import com.aryan.expensetracker.auth.dto.RefreshTokenRequest;
import com.aryan.expensetracker.auth.dto.RegisterRequest;
import com.aryan.expensetracker.auth.service.AuthService;
import com.aryan.expensetracker.common.exception.GlobalExceptionHandler;
import com.aryan.expensetracker.common.web.CorrelationIdFilter;
import com.aryan.expensetracker.config.SecurityConfig;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.ratelimit.RateLimitDecision;
import com.aryan.expensetracker.ratelimit.RateLimitFilter;
import com.aryan.expensetracker.ratelimit.RateLimitProperties.PolicyConfig;
import com.aryan.expensetracker.ratelimit.RateLimiter;
import com.aryan.expensetracker.security.CustomUserDetailsService;
import com.aryan.expensetracker.security.JwtAccessDeniedHandler;
import com.aryan.expensetracker.security.JwtAuthenticationEntryPoint;
import com.aryan.expensetracker.security.JwtService;
import com.aryan.expensetracker.security.ResourceAccessGuard;
import com.aryan.expensetracker.security.TokenStore;
import com.aryan.expensetracker.user.service.UserService;
import com.aryan.expensetracker.user.web.AdminUserController;
import com.aryan.expensetracker.user.web.UserController;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

@WebMvcTest(controllers = {AuthController.class, UserController.class, AdminUserController.class})
@Import({
    SecurityConfig.class,
    JwtService.class,
    JwtAuthenticationEntryPoint.class,
    JwtAccessDeniedHandler.class,
    ResourceAccessGuard.class,
    CustomUserDetailsService.class,
    AuthService.class,
    UserService.class,
    CorrelationIdFilter.class,
    GlobalExceptionHandler.class,
    AuthFlowSecurityWebMvcTest.InMemoryTokenStoreConfig.class
})
class AuthFlowSecurityWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private InMemoryTokenStore tokenStore;

    @Autowired
    private InMemoryAuthRateLimiter rateLimiter;

    @MockitoBean
    private UserRepository userRepository;

    private Map<Long, User> usersById;
    private AtomicLong idSequence;

    @BeforeEach
    void setUp() {
        tokenStore.clear();
        rateLimiter.reset();
        usersById = new ConcurrentHashMap<>();
        idSequence = new AtomicLong(1);

        seedUser(1L, "user1@example.com", "User1Pass!", "User One", Role.ROLE_USER);
        seedUser(2L, "user2@example.com", "User2Pass!", "User Two", Role.ROLE_USER);
        seedUser(3L, "admin@example.com", "AdminPass!", "Admin User", Role.ROLE_ADMIN);
        idSequence.set(4L);

        when(userRepository.existsByEmail(any())).thenAnswer(inv -> {
            String email = inv.getArgument(0);
            return usersById.values().stream().anyMatch(u -> u.getEmail().equals(email));
        });
        when(userRepository.findByEmail(any())).thenAnswer(inv -> {
            String email = inv.getArgument(0);
            return usersById.values().stream().filter(u -> u.getEmail().equals(email)).findFirst();
        });
        when(userRepository.findById(any())).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            return Optional.ofNullable(usersById.get(id));
        });
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(inv -> saveUser(inv.getArgument(0)));
        when(userRepository.save(any(User.class))).thenAnswer(inv -> saveUser(inv.getArgument(0)));
        when(userRepository.findAll(any(Pageable.class))).thenAnswer(inv -> {
            Pageable pageable = inv.getArgument(0);
            List<User> all = usersById.values().stream()
                    .sorted(Comparator.comparing(User::getId))
                    .toList();
            return new PageImpl<>(all, pageable, all.size());
        });
    }

    @Test
    void unauthenticatedRequestsAndRefreshTokenAsBearerReturn401() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(post("/api/v1/auth/logout"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/users/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        JsonNode loginJson = loginAndGetJson("user1@example.com", "User1Pass!");
        String refreshToken = loginJson.get("refreshToken").asText();

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + refreshToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void registerLoginAndMeFlowWorksAndRejectsBadCredentialsAndDuplicateEmails() throws Exception {
        RegisterRequest registerRequest = new RegisterRequest("New User", "newuser@example.com", "StrongPass123!");

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registerRequest)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.user.email").value("newuser@example.com"))
                .andExpect(jsonPath("$.user.role").value("ROLE_USER"));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(registerRequest)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DATA_CONFLICT"));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest("newuser@example.com", "WrongPass!"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        JsonNode loginJson = loginAndGetJson("newuser@example.com", "StrongPass123!");
        String accessToken = loginJson.get("accessToken").asText();

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("newuser@example.com"))
                .andExpect(jsonPath("$.role").value("ROLE_USER"));
    }

    @Test
    void refreshRotationIssuesNewPairAndDetectsReplayReuse() throws Exception {
        JsonNode loginJson = loginAndGetJson("user1@example.com", "User1Pass!");
        String refreshToken1 = loginJson.get("refreshToken").asText();

        MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andReturn();

        JsonNode rotatedJson = objectMapper.readTree(refreshResult.getResponse().getContentAsString());
        String refreshToken2 = rotatedJson.get("refreshToken").asText();
        assertThat(refreshToken2).isNotEqualTo(refreshToken1);

        // Replaying already-rotated refreshToken1 triggers theft/reuse detection and revokes the session.
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken1))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // Even refreshToken2 from the compromised session is now invalid.
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken2))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void logoutBlacklistsAccessTokenAndInvalidatesRefreshSession() throws Exception {
        JsonNode loginJson = loginAndGetJson("user1@example.com", "User1Pass!");
        String accessToken = loginJson.get("accessToken").asText();
        String refreshToken = loginJson.get("refreshToken").asText();

        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isNoContent());

        // Access token is immediately rejected by Redis JTI blacklist check.
        mockMvc.perform(get("/api/v1/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.detail").value("Token has been revoked."));

        // Refresh token from the logged-out session is also rejected.
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // Explicit LogoutRequest with caller's refreshToken revokes that session too,
        // while passing another user's refreshToken is denied with 403.
        JsonNode user1SessionB = loginAndGetJson("user1@example.com", "User1Pass!");
        JsonNode user2Session = loginAndGetJson("user2@example.com", "User2Pass!");
        String user1AccessB = user1SessionB.get("accessToken").asText();
        String user1RefreshB = user1SessionB.get("refreshToken").asText();
        String user2Refresh = user2Session.get("refreshToken").asText();

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user1AccessB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LogoutRequest(user2Refresh))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        JsonNode user1SessionC = loginAndGetJson("user1@example.com", "User1Pass!");
        mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user1SessionC.get("accessToken").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LogoutRequest(user1RefreshB))))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RefreshTokenRequest(user1RefreshB))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    void registerRejectsInvalidBeanValidationInputWithFieldErrors() throws Exception {
        RegisterRequest invalidRequest = new RegisterRequest("A", "not-an-email", "short");

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.fullName").exists())
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.password").exists());
    }

    @Test
    void enforcesIdorOwnershipAndAdminRbacRules() throws Exception {
        String user1Token = loginAndGetJson("user1@example.com", "User1Pass!").get("accessToken").asText();
        String adminToken = loginAndGetJson("admin@example.com", "AdminPass!").get("accessToken").asText();

        // Owner can access own profile.
        mockMvc.perform(get("/api/v1/users/1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user1Token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.email").value("user1@example.com"));

        // Cross-user IDOR access is rejected with 403 Forbidden.
        mockMvc.perform(get("/api/v1/users/2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user1Token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // ROLE_USER cannot call admin endpoints.
        mockMvc.perform(get("/api/v1/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + user1Token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // ROLE_ADMIN can access user profiles and admin endpoints.
        mockMvc.perform(get("/api/v1/users/2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(2));

        mockMvc.perform(get("/api/v1/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(3));

        // Admin deactivates user2, blocking future login.
        mockMvc.perform(patch("/api/v1/admin/users/2/deactivate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest("user2@example.com", "User2Pass!"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // Admin cannot deactivate themselves.
        mockMvc.perform(patch("/api/v1/admin/users/3/deactivate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("BUSINESS_RULE_VIOLATION"));
    }

    @Test
    void rejectsAuthBurstExceedingRateLimitWith429AndRetryAfterHeaders() throws Exception {
        rateLimiter.setAuthCapacity(2);
        LoginRequest loginReq = new LoginRequest("user1@example.com", "User1Pass!");

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginReq)))
                .andExpect(status().isOk())
                .andExpect(header().string(RateLimitFilter.HEADER_LIMIT, "2"))
                .andExpect(header().string(RateLimitFilter.HEADER_REMAINING, "1"));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginReq)))
                .andExpect(status().isOk())
                .andExpect(header().string(RateLimitFilter.HEADER_REMAINING, "0"));

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginReq)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(header().string(RateLimitFilter.HEADER_REMAINING, "0"))
                .andExpect(jsonPath("$.errorCode").value("RATE_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.correlationId").exists());
    }

    private JsonNode loginAndGetJson(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private void seedUser(Long id, String email, String rawPassword, String fullName, Role role) {
        User user = new User(email, passwordEncoder.encode(rawPassword), fullName, role);
        ReflectionTestUtils.setField(user, "id", id);
        ReflectionTestUtils.setField(user, "createdAt", Instant.now());
        usersById.put(id, user);
    }

    private User saveUser(User user) {
        Long id = user.getId();
        if (id == null) {
            id = idSequence.getAndIncrement();
            ReflectionTestUtils.setField(user, "id", id);
            ReflectionTestUtils.setField(user, "createdAt", Instant.now());
        }
        usersById.put(id, user);
        return user;
    }

    @TestConfiguration
    static class InMemoryTokenStoreConfig {

        @Bean
        InMemoryTokenStore tokenStore() {
            return new InMemoryTokenStore();
        }

        @Bean
        InMemoryAuthRateLimiter rateLimiter() {
            return new InMemoryAuthRateLimiter();
        }
    }

    static class InMemoryAuthRateLimiter implements RateLimiter {

        private long authCapacity = Long.MAX_VALUE;
        private final Map<String, Long> counters = new ConcurrentHashMap<>();

        void reset() {
            authCapacity = Long.MAX_VALUE;
            counters.clear();
        }

        void setAuthCapacity(long capacity) {
            this.authCapacity = capacity;
            this.counters.clear();
        }

        @Override
        public RateLimitDecision tryConsume(String policyName, String subject, PolicyConfig policy) {
            if ("auth".equals(policyName) && authCapacity != Long.MAX_VALUE) {
                long used = counters.merge(policyName + ":" + subject, 1L, Long::sum);
                if (used <= authCapacity) {
                    return new RateLimitDecision(true, true, authCapacity, authCapacity - used, 0L, 60L);
                }
                return new RateLimitDecision(false, true, authCapacity, 0L, 15L, 60L);
            }
            return RateLimitDecision.bypassed(policy.capacity());
        }
    }

    static class InMemoryTokenStore implements TokenStore {

        private final Map<String, String> sessions = new ConcurrentHashMap<>();
        private final Map<String, Instant> blacklist = new ConcurrentHashMap<>();

        void clear() {
            sessions.clear();
            blacklist.clear();
        }

        @Override
        public void storeRefreshSession(String sessionId, Long userId, String refreshJti, Duration ttl) {
            sessions.put(sessionId, userId + ":" + refreshJti);
        }

        @Override
        public synchronized RefreshRotationResult rotateRefreshSession(
                String sessionId,
                Long userId,
                String expectedCurrentJti,
                String newJti,
                Duration ttl) {
            String current = sessions.get(sessionId);
            if (current == null) {
                return RefreshRotationResult.MISSING_OR_EXPIRED;
            }
            if (!current.equals(userId + ":" + expectedCurrentJti)) {
                sessions.remove(sessionId);
                return RefreshRotationResult.REUSE_DETECTED;
            }
            sessions.put(sessionId, userId + ":" + newJti);
            return RefreshRotationResult.ROTATED;
        }

        @Override
        public void revokeSession(String sessionId) {
            sessions.remove(sessionId);
        }

        @Override
        public void blacklistJti(String jti, Duration ttl) {
            if (ttl != null && !ttl.isNegative() && !ttl.isZero()) {
                blacklist.put(jti, Instant.now().plus(ttl));
            }
        }

        @Override
        public boolean isJtiBlacklisted(String jti) {
            Instant expiresAt = blacklist.get(jti);
            return expiresAt != null && expiresAt.isAfter(Instant.now());
        }
    }
}
