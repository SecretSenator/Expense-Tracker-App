package com.aryan.expensetracker.security;

import com.aryan.expensetracker.common.exception.ForbiddenException;
import com.aryan.expensetracker.common.exception.UnauthorizedException;
import java.util.Objects;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Enforces object-level ownership and RBAC checks (IDOR prevention) both in
 * {@code @PreAuthorize} SpEL expressions and inside service methods.
 */
@Component("resourceAccessGuard")
public class ResourceAccessGuard {

    public boolean canAccessUser(Long targetUserId, Authentication authentication) {
        if (targetUserId == null || authentication == null || !authentication.isAuthenticated()) {
            return false;
        }
        if (!(authentication.getPrincipal() instanceof UserPrincipal principal)) {
            return false;
        }
        return principal.isAdmin() || Objects.equals(principal.getId(), targetUserId);
    }

    public void assertOwnerOrAdmin(Long resourceOwnerId, UserPrincipal currentUser, String resourceName) {
        if (currentUser == null) {
            throw new UnauthorizedException("Authentication is required to access this " + resourceName + ".");
        }
        if (currentUser.isAdmin()) {
            return;
        }
        if (!Objects.equals(resourceOwnerId, currentUser.getId())) {
            throw new ForbiddenException("You do not have permission to access this " + resourceName + ".");
        }
    }

    public void assertOwner(Long resourceOwnerId, UserPrincipal currentUser, String resourceName) {
        if (currentUser == null) {
            throw new UnauthorizedException("Authentication is required to access this " + resourceName + ".");
        }
        if (!Objects.equals(resourceOwnerId, currentUser.getId())) {
            throw new ForbiddenException("You do not have permission to access this " + resourceName + ".");
        }
    }
}
