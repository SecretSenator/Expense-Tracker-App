package com.aryan.expensetracker.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.auth.dto.AuthResponse;
import com.aryan.expensetracker.auth.dto.LoginRequest;
import com.aryan.expensetracker.auth.dto.RefreshTokenRequest;
import com.aryan.expensetracker.auth.dto.RegisterRequest;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ForbiddenException;
import com.aryan.expensetracker.common.exception.UnauthorizedException;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.security.JwtProperties;
import com.aryan.expensetracker.security.JwtService;
import com.aryan.expensetracker.security.TokenStore;
import com.aryan.expensetracker.security.TokenStore.RefreshRotationResult;
import com.aryan.expensetracker.security.UserPrincipal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

class AuthServiceTest {

    private static final String TEST_SECRET = Base64.getEncoder()
            .encodeToString("test-secret-key-for-expense-tracker-jwt-256-bits".getBytes());

    private UserRepository userRepository;
    private PasswordEncoder passwordEncoder;
    private AuthenticationManager authenticationManager;
    private JwtService jwtService;
    private JwtProperties jwtProperties;
    private TokenStore tokenStore;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        passwordEncoder = new BCryptPasswordEncoder();
        authenticationManager = mock(AuthenticationManager.class);
        jwtProperties = new JwtProperties("expense-tracker-api", TEST_SECRET, 900_000L, 604_800_000L);
        jwtService = new JwtService(jwtProperties, Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC));
        tokenStore = mock(TokenStore.class);
        authService = new AuthService(
                userRepository, passwordEncoder, authenticationManager, jwtService, jwtProperties, tokenStore);
    }

    @Test
    void registerCreatesRoleUserAndStoresRefreshSession() {
        when(userRepository.existsByEmail("aryan@example.com")).thenReturn(false);
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(inv -> {
            User saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 1L);
            return saved;
        });

        AuthResponse response = authService.register(
                new RegisterRequest("Aryan Asgar", "  ARYAN@Example.com ", "StrongPass123!"));

        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.user().id()).isEqualTo(1L);
        assertThat(response.user().email()).isEqualTo("aryan@example.com");
        assertThat(response.user().role()).isEqualTo(Role.ROLE_USER);
        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNotBlank();

        verify(tokenStore).storeRefreshSession(any(), eq(1L), any(), eq(Duration.ofMillis(604_800_000L)));
    }

    @Test
    void registerRejectsDuplicateEmailAndOver72BytePassword() {
        when(userRepository.existsByEmail("dup@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("Dup", "dup@example.com", "StrongPass123!")))
                .isInstanceOf(ConflictException.class);

        String longUtf8Password = "a".repeat(73);
        assertThatThrownBy(() -> authService.register(
                new RegisterRequest("Aryan", "new@example.com", longUtf8Password)))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void loginIssuesTokensThroughAuthenticationManager() {
        User user = new User("aryan@example.com", passwordEncoder.encode("Secret123!"), "Aryan", Role.ROLE_USER);
        ReflectionTestUtils.setField(user, "id", 11L);
        UserPrincipal principal = UserPrincipal.fromUser(user);

        when(authenticationManager.authenticate(any()))
                .thenReturn(UsernamePasswordAuthenticationToken.authenticated(
                        principal, null, principal.getAuthorities()));

        AuthResponse response = authService.login(new LoginRequest("ARYAN@example.com", "Secret123!"));

        assertThat(response.user().id()).isEqualTo(11L);
        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNotBlank();
        verify(tokenStore).storeRefreshSession(any(), eq(11L), any(), eq(Duration.ofMillis(604_800_000L)));
    }

    @Test
    void refreshRotatesTokenAndRejectsReuseOrMissingSession() {
        User user = new User("aryan@example.com", "hash", "Aryan", Role.ROLE_USER);
        ReflectionTestUtils.setField(user, "id", 11L);
        UserPrincipal principal = UserPrincipal.fromUser(user);
        JwtService.GeneratedToken refreshToken = jwtService.generateRefreshToken(principal, "sid-1");

        when(tokenStore.isJtiBlacklisted(refreshToken.jti())).thenReturn(false);
        when(userRepository.findById(11L)).thenReturn(Optional.of(user));
        when(tokenStore.rotateRefreshSession(eq("sid-1"), eq(11L), eq(refreshToken.jti()), any(), any()))
                .thenReturn(RefreshRotationResult.ROTATED,
                        RefreshRotationResult.REUSE_DETECTED,
                        RefreshRotationResult.MISSING_OR_EXPIRED);

        AuthResponse rotated = authService.refresh(new RefreshTokenRequest(refreshToken.token()));
        assertThat(rotated.refreshToken()).isNotEqualTo(refreshToken.token());

        assertThatThrownBy(() -> authService.refresh(new RefreshTokenRequest(refreshToken.token())))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("reuse detected");

        assertThatThrownBy(() -> authService.refresh(new RefreshTokenRequest(refreshToken.token())))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("expired or been logged out");
    }

    @Test
    void logoutBlacklistsAccessTokenRevokesSessionAndGuardsCrossUserRefreshToken() {
        User user1 = new User("u1@example.com", "hash", "U1", Role.ROLE_USER);
        ReflectionTestUtils.setField(user1, "id", 1L);
        User user2 = new User("u2@example.com", "hash", "U2", Role.ROLE_USER);
        ReflectionTestUtils.setField(user2, "id", 2L);

        JwtService.GeneratedToken user1Access = jwtService.generateAccessToken(UserPrincipal.fromUser(user1), "sid-u1");
        JwtService.GeneratedToken user2Refresh = jwtService.generateRefreshToken(UserPrincipal.fromUser(user2), "sid-u2");

        UserPrincipal caller = UserPrincipal.fromTokenClaims(jwtService.parseAccessToken(user1Access.token()));

        authService.logout(caller, null);
        verify(tokenStore).blacklistJti(eq(user1Access.jti()), eq(Duration.ofMinutes(15)));
        verify(tokenStore).revokeSession("sid-u1");

        assertThatThrownBy(() -> authService.logout(caller, user2Refresh.token()))
                .isInstanceOf(ForbiddenException.class);
    }
}
