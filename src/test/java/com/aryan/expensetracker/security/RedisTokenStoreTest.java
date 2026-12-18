package com.aryan.expensetracker.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aryan.expensetracker.security.TokenStore.RefreshRotationResult;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

class RedisTokenStoreTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private RedisTokenStore tokenStore;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        tokenStore = new RedisTokenStore(redisTemplate);
    }

    @Test
    void storesRefreshSessionWithExpectedKeyAndTtl() {
        Duration ttl = Duration.ofDays(7);
        tokenStore.storeRefreshSession("sid-1", 10L, "jti-1", ttl);

        verify(valueOps).set("auth:refresh:session:sid-1", "10:jti-1", ttl);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rotatesRefreshSessionAtomicallyAcrossAllScriptOutcomes() {
        Duration ttl = Duration.ofDays(7);

        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("auth:refresh:session:sid-1")),
                eq("10:old-jti"), eq("10:new-jti"), eq(String.valueOf(ttl.toMillis()))))
                .thenReturn(1L, -1L, 0L, null);

        assertThat(tokenStore.rotateRefreshSession("sid-1", 10L, "old-jti", "new-jti", ttl))
                .isEqualTo(RefreshRotationResult.ROTATED);
        assertThat(tokenStore.rotateRefreshSession("sid-1", 10L, "old-jti", "new-jti", ttl))
                .isEqualTo(RefreshRotationResult.REUSE_DETECTED);
        assertThat(tokenStore.rotateRefreshSession("sid-1", 10L, "old-jti", "new-jti", ttl))
                .isEqualTo(RefreshRotationResult.MISSING_OR_EXPIRED);
        assertThat(tokenStore.rotateRefreshSession("sid-1", 10L, "old-jti", "new-jti", ttl))
                .isEqualTo(RefreshRotationResult.MISSING_OR_EXPIRED);
    }

    @Test
    void blacklistsJtiOnlyWhenDurationIsPositive() {
        Duration ttl = Duration.ofMinutes(15);
        tokenStore.blacklistJti("jti-abc", ttl);
        tokenStore.blacklistJti("jti-zero", Duration.ZERO);
        tokenStore.blacklistJti("jti-neg", Duration.ofSeconds(-5));

        verify(valueOps).set("auth:blacklist:jti:jti-abc", "REVOKED", ttl);
        verify(valueOps, never()).set(eq("auth:blacklist:jti:jti-zero"), any(), any(Duration.class));
        verify(valueOps, never()).set(eq("auth:blacklist:jti:jti-neg"), any(), any(Duration.class));
    }

    @Test
    void checksJtiBlacklistAndRevokesSession() {
        when(redisTemplate.hasKey("auth:blacklist:jti:jti-1")).thenReturn(Boolean.TRUE);
        when(redisTemplate.hasKey("auth:blacklist:jti:jti-2")).thenReturn(Boolean.FALSE);

        assertThat(tokenStore.isJtiBlacklisted("jti-1")).isTrue();
        assertThat(tokenStore.isJtiBlacklisted("jti-2")).isFalse();
        assertThat(tokenStore.isJtiBlacklisted(" ")).isFalse();

        tokenStore.revokeSession("sid-99");
        verify(redisTemplate).delete("auth:refresh:session:sid-99");
    }
}
