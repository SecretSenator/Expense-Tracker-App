package com.aryan.expensetracker.user.web;

import com.aryan.expensetracker.auth.dto.UserProfileResponse;
import com.aryan.expensetracker.security.UserPrincipal;
import com.aryan.expensetracker.user.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * User resource endpoints protected by object-level ownership checks (IDOR prevention).
 */
@RestController
@RequestMapping("/api/v1/users")
@Tag(name = "Users", description = "User profile access guarded by ownership and RBAC checks")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {
        this.userService = userService;
    }

    @GetMapping("/{userId}")
    @PreAuthorize("@resourceAccessGuard.canAccessUser(#userId, authentication)")
    @Operation(summary = "Get user profile by ID", description = "Accessible only by the resource owner or ROLE_ADMIN")
    public ResponseEntity<UserProfileResponse> getUserById(
            @PathVariable Long userId,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(userService.getUserProfile(userId, principal));
    }
}
