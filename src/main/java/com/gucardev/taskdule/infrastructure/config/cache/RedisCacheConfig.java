package com.gucardev.taskdule.infrastructure.config.cache;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.HashSet;


@Configuration
public class RedisCacheConfig {

    // Cache Manager Bean Names
    public static final String REDIS_CACHE_MANAGER_SHORT_LIVED = "redisShortLivedCacheManager";
    public static final String REDIS_CACHE_MANAGER_MEDIUM_LIVED = "redisMediumLivedCacheManager";

    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);

        template.setKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(new GenericJackson2JsonRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());
        template.setHashValueSerializer(new GenericJackson2JsonRedisSerializer());

        template.afterPropertiesSet();
        return template;
    }

    @Primary
    @Bean(REDIS_CACHE_MANAGER_SHORT_LIVED)
    public CacheManager redisShortLivedCacheManager(
            RedisConnectionFactory connectionFactory,
            @Value("${app-specific-configs.cache.short.ttl:60}") int shortTtlSeconds
    ) {
        return buildRedisCacheManager(connectionFactory, shortTtlSeconds);
    }

    @Bean(REDIS_CACHE_MANAGER_MEDIUM_LIVED)
    public CacheManager redisMediumLivedCacheManager(
            RedisConnectionFactory connectionFactory,
            @Value("${app-specific-configs.cache.medium.ttl:120}") int mediumTtlSeconds
    ) {
        return buildRedisCacheManager(connectionFactory, mediumTtlSeconds);
    }

    private CacheManager buildRedisCacheManager(RedisConnectionFactory connectionFactory, int ttlSeconds) {
        RedisCacheConfiguration cacheConfiguration = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofSeconds(ttlSeconds))
                .serializeValuesWith(
                        RedisSerializationContext.SerializationPair.fromSerializer(
                                new GenericJackson2JsonRedisSerializer()
                        )
                );
        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(cacheConfiguration)
                .initialCacheNames(new HashSet<>(CacheNames.getAllCacheNames()))
                .build();
    }
}