package com.aryan.expensetracker.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aryan.expensetracker.common.exception.UnauthorizedException;
import com.aryan.expensetracker.domain.entity.Role;
import io.jsonwebtoken.security.WeakKeyException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class JwtServiceTest {

    private static final String TEST_SECRET = Base64.getEncoder()
            .encodeToString("test-secret-key-for-expense-tracker-jwt-256-bits".getBytes());

    private static JwtProperties defaultProperties() {
        return new JwtProperties("expense-tracker-api", TEST_SECRET, 900_000L, 604_800_000L);
    }

    private static UserPrincipal sampleUser() {
        return new UserPrincipal(
                42L,
                "aryan@example.com",
                "encoded-hash",
                "Aryan Asgar",
                Role.ROLE_USER,
                true,
                null,
                null,
                null);
    }

    @Test
    void generatesAndParsesAccessTokenWithAllClaims() {
        Instant fixedNow = Instant.parse("2026-12-18T10:00:00Z");
        JwtService jwtService = new JwtService(defaultProperties(), Clock.fixed(fixedNow, ZoneOffset.UTC));

        JwtService.GeneratedToken generated = jwtService.generateAccessToken(sampleUser(), "session-123");
        JwtService.JwtClaims claims = jwtService.parseAccessToken(generated.token());

        assertThat(claims.jti()).isEqualTo(generated.jti());
        assertThat(claims.sessionId()).isEqualTo("session-123");
        assertThat(claims.userId()).isEqualTo(42L);
        assertThat(claims.email()).isEqualTo("aryan@example.com");
        assertThat(claims.role()).isEqualTo(Role.ROLE_USER);
        assertThat(claims.tokenType()).isEqualTo(JwtService.TokenType.ACCESS);
        assertThat(claims.issuedAt()).isEqualTo(fixedNow);
        assertThat(claims.expiresAt()).isEqualTo(fixedNow.plusMillis(900_000L));
    }

    @Test
    void generatesAndParsesRefreshToken() {
        Instant fixedNow = Instant.parse("2026-12-18T10:00:00Z");
        JwtService jwtService = new JwtService(defaultProperties(), Clock.fixed(fixedNow, ZoneOffset.UTC));

        JwtService.GeneratedToken generated = jwtService.generateRefreshToken(sampleUser(), "session-xyz");
        JwtService.JwtClaims claims = jwtService.parseRefreshToken(generated.token());

        assertThat(claims.tokenType()).isEqualTo(JwtService.TokenType.REFRESH);
        assertThat(claims.sessionId()).isEqualTo("session-xyz");
        assertThat(claims.userId()).isEqualTo(42L);
    }

    @Test
    void rejectsRefreshTokenPassedAsAccessTokenAndViceVersa() {
        Instant fixedNow = Instant.parse("2026-12-18T10:00:00Z");
        JwtService jwtService = new JwtService(defaultProperties(), Clock.fixed(fixedNow, ZoneOffset.UTC));

        JwtService.GeneratedToken access = jwtService.generateAccessToken(sampleUser(), "sid-1");
        JwtService.GeneratedToken refresh = jwtService.generateRefreshToken(sampleUser(), "sid-1");

        assertThatThrownBy(() -> jwtService.parseAccessToken(refresh.token()))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Token type mismatch");

        assertThatThrownBy(() -> jwtService.parseRefreshToken(access.token()))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("Token type mismatch");
    }

    @Test
    void rejectsExpiredTokenBasedOnClock() {
        AtomicReference<Instant> currentTime = new AtomicReference<>(Instant.parse("2026-12-18T10:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentTime.get();
            }
        };

        JwtService jwtService = new JwtService(defaultProperties(), mutableClock);
        JwtService.GeneratedToken token = jwtService.generateAccessToken(sampleUser(), "sid-exp");

        currentTime.set(Instant.parse("2026-12-18T10:16:00Z"));

        assertThatThrownBy(() -> jwtService.parseAccessToken(token.token()))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("expired");
    }

    @Test
    void rejectsTamperedTokenAndDifferentIssuer() {
        Instant fixedNow = Instant.parse("2026-12-18T10:00:00Z");
        JwtService jwtService = new JwtService(defaultProperties(), Clock.fixed(fixedNow, ZoneOffset.UTC));
        JwtService.GeneratedToken generated = jwtService.generateAccessToken(sampleUser(), "sid-1");

        String tampered = generated.token().substring(0, generated.token().length() - 4) + "abcd";
        assertThatThrownBy(() -> jwtService.parseAccessToken(tampered))
                .isInstanceOf(UnauthorizedException.class);

        JwtService otherIssuerService = new JwtService(
                new JwtProperties("other-issuer", TEST_SECRET, 900_000L, 604_800_000L),
                Clock.fixed(fixedNow, ZoneOffset.UTC));
        assertThatThrownBy(() -> otherIssuerService.parseAccessToken(generated.token()))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void computesRemainingTtlSafely() {
        Instant fixedNow = Instant.parse("2026-12-18T10:00:00Z");
        JwtService jwtService = new JwtService(defaultProperties(), Clock.fixed(fixedNow, ZoneOffset.UTC));

        assertThat(jwtService.remainingTtl(fixedNow.plusSeconds(120))).isEqualTo(Duration.ofSeconds(120));
        assertThat(jwtService.remainingTtl(fixedNow.minusSeconds(10))).isEqualTo(Duration.ZERO);
        assertThat(jwtService.remainingTtl(null)).isEqualTo(Duration.ZERO);
    }

    @Test
    void rejectsWeakSecretShorterThan256Bits() {
        String shortSecret = Base64.getEncoder().encodeToString("too-short".getBytes());
        JwtProperties weakProps = new JwtProperties("expense-tracker-api", shortSecret, 900_000L, 604_800_000L);

        assertThatThrownBy(() -> new JwtService(weakProps))
                .isInstanceOf(WeakKeyException.class);
    }
}
