package com.aryan.expensetracker.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.domain.entity.Role;
import com.aryan.expensetracker.domain.entity.User;
import com.aryan.expensetracker.domain.repository.UserRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.util.ReflectionTestUtils;

class CustomUserDetailsServiceTest {

    @Test
    void loadsNormalizedUserAsUserPrincipal() {
        UserRepository repository = mock(UserRepository.class);
        CustomUserDetailsService service = new CustomUserDetailsService(repository);

        User user = new User("aryan@example.com", "hashed-pw", "Aryan Asgar", Role.ROLE_USER);
        ReflectionTestUtils.setField(user, "id", 5L);
        when(repository.findByEmail("aryan@example.com")).thenReturn(Optional.of(user));

        UserPrincipal loaded = (UserPrincipal) service.loadUserByUsername("  ARYAN@Example.com ");

        assertThat(loaded.getId()).isEqualTo(5L);
        assertThat(loaded.getUsername()).isEqualTo("aryan@example.com");
        assertThat(loaded.getPassword()).isEqualTo("hashed-pw");
        assertThat(loaded.isEnabled()).isTrue();
    }

    @Test
    void throwsUsernameNotFoundWhenMissingOrBlank() {
        UserRepository repository = mock(UserRepository.class);
        CustomUserDetailsService service = new CustomUserDetailsService(repository);

        when(repository.findByEmail("missing@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.loadUserByUsername("missing@example.com"))
                .isInstanceOf(UsernameNotFoundException.class);
        assertThatThrownBy(() -> service.loadUserByUsername("   "))
                .isInstanceOf(UsernameNotFoundException.class);
    }
}
