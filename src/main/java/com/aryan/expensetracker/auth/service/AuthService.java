package com.aryan.expensetracker.auth.service;

import com.aryan.expensetracker.auth.dto.AuthResponse;
import com.aryan.expensetracker.auth.dto.LoginRequest;
import com.aryan.expensetracker.auth.dto.RefreshTokenRequest;
import com.aryan.expensetracker.auth.dto.RegisterRequest;
import com.aryan.expensetracker.auth.dto.UserProfileResponse;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.ConflictException;
import com.aryan.expensetracker.common.exception.ErrorCode;
import com.aryan.expensetracker.common.exception.ForbiddenException;
import com.aryan.expensetracker.common.exception.ResourceNotFoundException;
import com.aryan.expensetracker.common.exception.UnauthorizedException;
import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.security.JwtProperties;
import com.aryan.expensetracker.security.JwtService;
import com.aryan.expensetracker.security.TokenStore;
import com.aryan.expensetracker.security.TokenStore.RefreshRotationResult;
import com.aryan.expensetracker.security.UserPrincipal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coordinates user registration, credential authentication, JWT access/refresh
 * token rotation, and Redis-backed session revocation.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int BCRYPT_MAX_BYTES = 72;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final JwtProperties jwtProperties;
    private final TokenStore tokenStore;

    public AuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AuthenticationManager authenticationManager,
            JwtService jwtService,
            JwtProperties jwtProperties,
            TokenStore tokenStore) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
        this.jwtProperties = jwtProperties;
        this.tokenStore = tokenStore;
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = User.normalizeEmail(request.email());
        validatePasswordLength(request.password());

        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new ConflictException(ErrorCode.DATA_CONFLICT, "An account with this email already exists.");
        }

        User user = new User(
                normalizedEmail,
                passwordEncoder.encode(request.password()),
                request.fullName(),
                Role.ROLE_USER);

        User savedUser;
        try {
            savedUser = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            throw new ConflictException(ErrorCode.DATA_CONFLICT, "An account with this email already exists.");
        }

        UserPrincipal principal = UserPrincipal.fromUser(savedUser);
        return issueNewSessionTokens(principal, UserProfileResponse.from(savedUser));
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        String normalizedEmail = User.normalizeEmail(request.email());
        Authentication authentication = authenticationManager.authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated(normalizedEmail, request.password()));

        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        UserProfileResponse profile = new UserProfileResponse(
                principal.getId(),
                principal.getEmail(),
                principal.getFullName(),
                principal.getRole(),
                principal.isEnabled(),
                principal.getCreatedAt());
        return issueNewSessionTokens(principal, profile);
    }

    @Transactional(readOnly = true)
    public AuthResponse refresh(RefreshTokenRequest request) {
        JwtService.JwtClaims claims = jwtService.parseRefreshToken(request.refreshToken());
        if (tokenStore.isJtiBlacklisted(claims.jti())) {
            throw new UnauthorizedException("Refresh token has been revoked.");
        }

        User user = userRepository.findById(claims.userId())
                .orElseThrow(() -> {
                    tokenStore.revokeSession(claims.sessionId());
                    return new UnauthorizedException("User account is no longer available.");
                });

        if (!user.isActive()) {
            tokenStore.revokeSession(claims.sessionId());
            throw new UnauthorizedException("User account is disabled.");
        }

        UserPrincipal principal = UserPrincipal.fromUser(user);
        JwtService.GeneratedToken newAccess = jwtService.generateAccessToken(principal, claims.sessionId());
        JwtService.GeneratedToken newRefresh = jwtService.generateRefreshToken(principal, claims.sessionId());

        RefreshRotationResult rotationResult = tokenStore.rotateRefreshSession(
                claims.sessionId(),
                user.getId(),
                claims.jti(),
                newRefresh.jti(),
                Duration.ofMillis(jwtProperties.refreshTokenExpirationMs()));

        return switch (rotationResult) {
            case ROTATED -> buildAuthResponse(newAccess, newRefresh, UserProfileResponse.from(user));
            case REUSE_DETECTED -> {
                log.warn("Refresh token reuse detected for userId={}, sessionId={}; session revoked.",
                        user.getId(), claims.sessionId());
                throw new UnauthorizedException("Refresh token reuse detected; session revoked.");
            }
            case MISSING_OR_EXPIRED ->
                    throw new UnauthorizedException("Refresh session has expired or been logged out.");
        };
    }

    public void logout(UserPrincipal principal, String rawRefreshToken) {
        if (principal == null) {
            throw new UnauthorizedException("Authentication is required to log out.");
        }

        if (principal.getTokenJti() != null && principal.getTokenExpiresAt() != null) {
            tokenStore.blacklistJti(principal.getTokenJti(), jwtService.remainingTtl(principal.getTokenExpiresAt()));
        }
        if (principal.getSessionId() != null) {
            tokenStore.revokeSession(principal.getSessionId());
        }

        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
            JwtService.JwtClaims refreshClaims = jwtService.parseRefreshToken(rawRefreshToken);
            if (!refreshClaims.userId().equals(principal.getId())) {
                throw new ForbiddenException("Cannot revoke a refresh token belonging to another user.");
            }
            tokenStore.revokeSession(refreshClaims.sessionId());
            tokenStore.blacklistJti(refreshClaims.jti(), jwtService.remainingTtl(refreshClaims.expiresAt()));
        }
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getCurrentUser(UserPrincipal principal) {
        if (principal == null) {
            throw new UnauthorizedException("Authentication is required.");
        }
        User user = userRepository.findById(principal.getId())
                .orElseThrow(() -> new ResourceNotFoundException("User " + principal.getId() + " not found"));
        return UserProfileResponse.from(user);
    }

    private AuthResponse issueNewSessionTokens(UserPrincipal principal, UserProfileResponse profile) {
        String sessionId = UUID.randomUUID().toString();
        JwtService.GeneratedToken accessToken = jwtService.generateAccessToken(principal, sessionId);
        JwtService.GeneratedToken refreshToken = jwtService.generateRefreshToken(principal, sessionId);

        tokenStore.storeRefreshSession(
                sessionId,
                principal.getId(),
                refreshToken.jti(),
                Duration.ofMillis(jwtProperties.refreshTokenExpirationMs()));

        return buildAuthResponse(accessToken, refreshToken, profile);
    }

    private AuthResponse buildAuthResponse(
            JwtService.GeneratedToken accessToken,
            JwtService.GeneratedToken refreshToken,
            UserProfileResponse profile) {
        return AuthResponse.bearer(
                accessToken.token(),
                refreshToken.token(),
                Duration.ofMillis(jwtProperties.accessTokenExpirationMs()).toSeconds(),
                Duration.ofMillis(jwtProperties.refreshTokenExpirationMs()).toSeconds(),
                profile);
    }

    private static void validatePasswordLength(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new BusinessValidationException("Password must not exceed 72 UTF-8 bytes.");
        }
    }
}
