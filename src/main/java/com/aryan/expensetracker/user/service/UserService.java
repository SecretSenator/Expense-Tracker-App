package com.aryan.expensetracker.user.service;

import com.aryan.expensetracker.auth.dto.UserProfileResponse;
import com.aryan.expensetracker.common.exception.BusinessValidationException;
import com.aryan.expensetracker.common.exception.ResourceNotFoundException;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.UserRepository;
import com.aryan.expensetracker.security.ResourceAccessGuard;
import com.aryan.expensetracker.security.UserPrincipal;
import java.util.Objects;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * User profile and administrative account lifecycle service with explicit ownership checks.
 */
@Service
public class UserService {

    private final UserRepository userRepository;
    private final ResourceAccessGuard resourceAccessGuard;

    public UserService(UserRepository userRepository, ResourceAccessGuard resourceAccessGuard) {
        this.userRepository = userRepository;
        this.resourceAccessGuard = resourceAccessGuard;
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getUserProfile(Long targetUserId, UserPrincipal currentUser) {
        resourceAccessGuard.assertOwnerOrAdmin(targetUserId, currentUser, "user profile");
        User user = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User " + targetUserId + " not found"));
        return UserProfileResponse.from(user);
    }

    @Transactional(readOnly = true)
    public Page<UserProfileResponse> listUsers(Pageable pageable) {
        return userRepository.findAll(pageable).map(UserProfileResponse::from);
    }

    @Transactional
    public UserProfileResponse deactivateUser(Long targetUserId, UserPrincipal currentUser) {
        if (currentUser != null && Objects.equals(targetUserId, currentUser.getId())) {
            throw new BusinessValidationException("Administrators cannot deactivate their own account.");
        }
        User user = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User " + targetUserId + " not found"));
        user.deactivate();
        return UserProfileResponse.from(userRepository.save(user));
    }
}
