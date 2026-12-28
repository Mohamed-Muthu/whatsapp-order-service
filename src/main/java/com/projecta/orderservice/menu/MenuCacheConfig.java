package com.projecta.orderservice.menu;

import java.time.Duration;

import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.LoggingCacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

/**
 * Turns on caching (@EnableCaching) and sets up the "menus" cache in Redis.
 */
@Configuration
@EnableCaching
public class MenuCacheConfig implements CachingConfigurer {

    /** A safety net: even if a clear-the-cache step is ever missed, a menu is never older than this. */
    static final Duration MENU_TTL = Duration.ofHours(1);

    @Bean
    RedisCacheManagerBuilderCustomizer menuCache(RedisConnectionFactory redis) {
        return builder -> builder
                // Wait until Redis has really stored or removed an entry before
                // going on. By default Redis writes happen in the background,
                // and an old menu could then be stored AFTER we cleared it.
                .cacheWriter(RedisCacheWriter.create(redis, writer -> writer.immediateWrites()))
                .withCacheConfiguration(ShopMenuService.MENUS_CACHE,
                RedisCacheConfiguration.defaultCacheConfig()
                        .entryTtl(MENU_TTL)
                        // Store the menu as readable JSON, not Java's binary format.
                        .serializeValuesWith(SerializationPair.fromSerializer(
                                new JacksonJsonRedisSerializer<>(Menu.class))));
    }

    /**
     * If Redis is down, don't fail: log it and read from the database instead.
     * The cache only makes things faster; it is never the only copy of the data.
     */
    @Override
    public CacheErrorHandler errorHandler() {
        return new LoggingCacheErrorHandler(false);
    }
}
