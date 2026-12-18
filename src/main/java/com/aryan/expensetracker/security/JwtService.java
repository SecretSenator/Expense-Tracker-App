package com.aryan.expensetracker.security;

import com.aryan.expensetracker.common.exception.UnauthorizedException;
import com.aryan.expensetracker.domain.entity.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Issues and verifies HS256 JWT access and refresh tokens with unique {@code jti}
 * and session ({@code sid}) claims for revocation and rotation tracking.
 */
@Service
public class JwtService {

    private static final String CLAIM_USER_ID = "uid";
    private static final String CLAIM_ROLE = "role";
    private static final String CLAIM_TOKEN_TYPE = "token_type";
    private static final String CLAIM_SESSION_ID = "sid";

    public enum TokenType {
        ACCESS,
        REFRESH
    }

    public record GeneratedToken(
            String token,
            String jti,
            String sessionId,
            Instant issuedAt,
            Instant expiresAt) {
    }

    public record JwtClaims(
            String jti,
            String sessionId,
            Long userId,
            String email,
            Role role,
            TokenType tokenType,
            Instant issuedAt,
            Instant expiresAt) {
    }

    private final JwtProperties properties;
    private final SecretKey signingKey;
    private final Clock clock;

    @Autowired
    public JwtService(JwtProperties properties) {
        this(properties, Clock.systemUTC());
    }

    public JwtService(JwtProperties properties, Clock clock) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        byte[] keyBytes = Decoders.BASE64.decode(properties.secret());
        this.signingKey = Keys.hmacShaKeyFor(keyBytes);
    }

    public GeneratedToken generateAccessToken(UserPrincipal user, String sessionId) {
        return generateToken(user, sessionId, TokenType.ACCESS, properties.accessTokenExpirationMs());
    }

    public GeneratedToken generateRefreshToken(UserPrincipal user, String sessionId) {
        return generateToken(user, sessionId, TokenType.REFRESH, properties.refreshTokenExpirationMs());
    }

    public JwtClaims parseAccessToken(String token) {
        return parseAndValidate(token, TokenType.ACCESS);
    }

    public JwtClaims parseRefreshToken(String token) {
        return parseAndValidate(token, TokenType.REFRESH);
    }

    public Duration remainingTtl(Instant expiresAt) {
        if (expiresAt == null) {
            return Duration.ZERO;
        }
        Duration remaining = Duration.between(clock.instant(), expiresAt);
        return remaining.isNegative() ? Duration.ZERO : remaining;
    }

    private GeneratedToken generateToken(
            UserPrincipal user,
            String sessionId,
            TokenType tokenType,
            long expirationMs) {
        Objects.requireNonNull(user, "user must not be null");
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be blank");
        }

        Instant issuedAt = clock.instant();
        Instant expiresAt = issuedAt.plusMillis(expirationMs);
        String jti = UUID.randomUUID().toString();

        String compactToken = Jwts.builder()
                .id(jti)
                .issuer(properties.issuer())
                .subject(user.getEmail())
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiresAt))
                .claim(CLAIM_USER_ID, user.getId())
                .claim(CLAIM_ROLE, user.getRole().name())
                .claim(CLAIM_TOKEN_TYPE, tokenType.name())
                .claim(CLAIM_SESSION_ID, sessionId)
                .signWith(signingKey)
                .compact();

        return new GeneratedToken(compactToken, jti, sessionId, issuedAt, expiresAt);
    }

    private JwtClaims parseAndValidate(String token, TokenType expectedType) {
        if (token == null || token.isBlank()) {
            throw new UnauthorizedException("Token must not be blank.");
        }

        Claims claims;
        try {
            claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .requireIssuer(properties.issuer())
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (ExpiredJwtException ex) {
            throw new UnauthorizedException("Token has expired.");
        } catch (JwtException | IllegalArgumentException ex) {
            throw new UnauthorizedException("Invalid or malformed token.");
        }

        String jti = requireStringClaim(claims.getId(), "jti");
        String email = requireStringClaim(claims.getSubject(), "sub");
        String sessionId = requireStringClaim(claims.get(CLAIM_SESSION_ID, String.class), CLAIM_SESSION_ID);
        Long userId = extractUserId(claims.get(CLAIM_USER_ID));
        Role role = parseRole(requireStringClaim(claims.get(CLAIM_ROLE, String.class), CLAIM_ROLE));
        TokenType tokenType = parseTokenType(
                requireStringClaim(claims.get(CLAIM_TOKEN_TYPE, String.class), CLAIM_TOKEN_TYPE));

        if (tokenType != expectedType) {
            throw new UnauthorizedException("Token type mismatch.");
        }

        Date issuedAtDate = claims.getIssuedAt();
        Date expiresAtDate = claims.getExpiration();
        if (issuedAtDate == null || expiresAtDate == null) {
            throw new UnauthorizedException("Token is missing timestamp claims.");
        }

        return new JwtClaims(
                jti,
                sessionId,
                userId,
                email,
                role,
                tokenType,
                issuedAtDate.toInstant(),
                expiresAtDate.toInstant());
    }

    private static String requireStringClaim(String value, String claimName) {
        if (value == null || value.isBlank()) {
            throw new UnauthorizedException("Token is missing required claim: " + claimName);
        }
        return value;
    }

    private static Long extractUserId(Object rawUserId) {
        if (rawUserId instanceof Number number) {
            return number.longValue();
        }
        throw new UnauthorizedException("Token is missing valid user id claim.");
    }

    private static Role parseRole(String rawRole) {
        try {
            return Role.valueOf(rawRole);
        } catch (IllegalArgumentException ex) {
            throw new UnauthorizedException("Token contains unsupported role claim.");
        }
    }

    private static TokenType parseTokenType(String rawType) {
        try {
            return TokenType.valueOf(rawType);
        } catch (IllegalArgumentException ex) {
            throw new UnauthorizedException("Token contains unsupported token type claim.");
        }
    }
}
