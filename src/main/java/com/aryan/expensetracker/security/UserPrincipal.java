package com.aryan.expensetracker.security;

import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Immutable authenticated principal carrying user identity, RBAC role, and optional JWT metadata.
 */
public final class UserPrincipal implements UserDetails {

    private final Long id;
    private final String email;
    private final String password;
    private final String fullName;
    private final Role role;
    private final boolean active;
    private final String sessionId;
    private final String tokenJti;
    private final Instant tokenExpiresAt;
    private final Instant createdAt;

    public UserPrincipal(
            Long id,
            String email,
            String password,
            String fullName,
            Role role,
            boolean active,
            String sessionId,
            String tokenJti,
            Instant tokenExpiresAt) {
        this(id, email, password, fullName, role, active, sessionId, tokenJti, tokenExpiresAt, null);
    }

    public UserPrincipal(
            Long id,
            String email,
            String password,
            String fullName,
            Role role,
            boolean active,
            String sessionId,
            String tokenJti,
            Instant tokenExpiresAt,
            Instant createdAt) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.email = Objects.requireNonNull(email, "email must not be null");
        this.password = password;
        this.fullName = fullName;
        this.role = Objects.requireNonNull(role, "role must not be null");
        this.active = active;
        this.sessionId = sessionId;
        this.tokenJti = tokenJti;
        this.tokenExpiresAt = tokenExpiresAt;
        this.createdAt = createdAt;
    }

    public static UserPrincipal fromUser(User user) {
        return new UserPrincipal(
                user.getId(),
                user.getEmail(),
                user.getPasswordHash(),
                user.getFullName(),
                user.getRole(),
                user.isActive(),
                null,
                null,
                null,
                user.getCreatedAt());
    }

    public static UserPrincipal fromTokenClaims(JwtService.JwtClaims claims) {
        return new UserPrincipal(
                claims.userId(),
                claims.email(),
                "",
                null,
                claims.role(),
                true,
                claims.sessionId(),
                claims.jti(),
                claims.expiresAt());
    }

    public Long getId() {
        return id;
    }

    public String getEmail() {
        return email;
    }

    public String getFullName() {
        return fullName;
    }

    public Role getRole() {
        return role;
    }

    public boolean isAdmin() {
        return role == Role.ROLE_ADMIN;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getTokenJti() {
        return tokenJti;
    }

    public Instant getTokenExpiresAt() {
        return tokenExpiresAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority(role.name()));
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return active;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof UserPrincipal other)) {
            return false;
        }
        return Objects.equals(id, other.id) && Objects.equals(email, other.email);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, email);
    }

    @Override
    public String toString() {
        return "UserPrincipal[id=" + id + ", email=" + email + ", role=" + role + ", active=" + active + "]";
    }
}
