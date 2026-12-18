package com.aryan.expensetracker.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.aryan.expensetracker.common.exception.ForbiddenException;
import com.aryan.expensetracker.common.exception.UnauthorizedException;
import com.aryan.expensetracker.domain.entity.Role;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

class ResourceAccessGuardTest {

    private final ResourceAccessGuard guard = new ResourceAccessGuard();

    private static UserPrincipal principal(Long id, Role role) {
        return new UserPrincipal(id, "user" + id + "@example.com", "", "User " + id, role, true, "sid", "jti", null);
    }

    @Test
    void allowsOwnerOrAdminAndDeniesCrossUserAccess() {
        UserPrincipal user1 = principal(1L, Role.ROLE_USER);
        UserPrincipal admin = principal(99L, Role.ROLE_ADMIN);

        UsernamePasswordAuthenticationToken user1Auth =
                UsernamePasswordAuthenticationToken.authenticated(user1, null, user1.getAuthorities());
        UsernamePasswordAuthenticationToken adminAuth =
                UsernamePasswordAuthenticationToken.authenticated(admin, null, admin.getAuthorities());

        assertThat(guard.canAccessUser(1L, user1Auth)).isTrue();
        assertThat(guard.canAccessUser(2L, user1Auth)).isFalse();
        assertThat(guard.canAccessUser(2L, adminAuth)).isTrue();
        assertThat(guard.canAccessUser(1L, null)).isFalse();

        assertThatCode(() -> guard.assertOwnerOrAdmin(1L, user1, "expense")).doesNotThrowAnyException();
        assertThatCode(() -> guard.assertOwnerOrAdmin(2L, admin, "expense")).doesNotThrowAnyException();

        assertThatThrownBy(() -> guard.assertOwnerOrAdmin(2L, user1, "expense"))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> guard.assertOwnerOrAdmin(1L, null, "expense"))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void strictOwnerCheckBlocksEvenAdminWhenOwnershipRequired() {
        UserPrincipal user1 = principal(1L, Role.ROLE_USER);
        UserPrincipal admin = principal(99L, Role.ROLE_ADMIN);

        assertThatCode(() -> guard.assertOwner(1L, user1, "budget")).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.assertOwner(1L, admin, "budget"))
                .isInstanceOf(ForbiddenException.class);
    }
}
