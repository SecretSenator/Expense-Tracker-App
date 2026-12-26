package com.aryan.expensetracker.config;

import com.aryan.expensetracker.cache.CacheProperties;
import com.aryan.expensetracker.ratelimit.RateLimitProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import com.fasterxml.jackson.databind.jsontype.PolymorphicTypeValidator;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * Configures Jackson JSON Redis serialization ({@link GenericJackson2JsonRedisSerializer} + {@link JavaTimeModule}),
 * {@link RedisTemplate}, and jittered-TTL {@link RedisCacheManager} without mutating the MVC {@link ObjectMapper}.
 */
@Configuration
@EnableCaching
@EnableConfigurationProperties({CacheProperties.class, RateLimitProperties.class})
public class RedisConfig {

    public static final String SUMMARY_CACHE_NAME = "expenseSummaries";

    @Bean
    public GenericJackson2JsonRedisSerializer redisJsonSerializer() {
        return createRedisJsonSerializer();
    }

    /**
     * Builds a dedicated JSON serializer with {@link JavaTimeModule}, {@link BigDecimal}-safe
     * float handling, and a constrained {@link PolymorphicTypeValidator}.
     */
    public static GenericJackson2JsonRedisSerializer createRedisJsonSerializer() {
        PolymorphicTypeValidator typeValidator = BasicPolymorphicTypeValidator.builder()
                .allowIfSubType("com.aryan.expensetracker.")
                .allowIfSubType("java.util.")
                .allowIfSubType("java.math.")
                .allowIfSubType("java.time.")
                .allowIfSubType("org.springframework.cache.support.NullValue")
                .build();

        ObjectMapper redisObjectMapper = JsonMapper.builder()
                .polymorphicTypeValidator(typeValidator)
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .build();

        return GenericJackson2JsonRedisSerializer.builder()
                .objectMapper(redisObjectMapper)
                .defaultTyping(true)
                .build();
    }

    @Bean
    public RedisTemplate<String, Object> redisTemplate(
            RedisConnectionFactory connectionFactory,
            GenericJackson2JsonRedisSerializer redisJsonSerializer) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);
        template.setKeySerializer(StringRedisSerializer.UTF_8);
        template.setHashKeySerializer(StringRedisSerializer.UTF_8);
        template.setValueSerializer(redisJsonSerializer);
        template.setHashValueSerializer(redisJsonSerializer);
        template.afterPropertiesSet();
        return template;
    }

    @Bean
    public RedisCacheManager cacheManager(
            RedisConnectionFactory connectionFactory,
            GenericJackson2JsonRedisSerializer redisJsonSerializer,
            CacheProperties cacheProperties) {
        RedisCacheConfiguration defaultConfig = RedisCacheConfiguration.defaultCacheConfig()
                .serializeKeysWith(SerializationPair.fromSerializer(StringRedisSerializer.UTF_8))
                .serializeValuesWith(SerializationPair.fromSerializer(redisJsonSerializer))
                .disableCachingNullValues()
                .entryTtl((key, value) -> cacheProperties.nextJitteredSummaryTtl());

        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(defaultConfig)
                .withInitialCacheConfigurations(Map.of(SUMMARY_CACHE_NAME, defaultConfig))
                .build();
    }
}
