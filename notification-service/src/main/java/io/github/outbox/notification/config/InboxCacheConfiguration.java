package io.github.outbox.notification.config;

import io.github.dmitriyiliyov.oncebox.starter.inbox.InboxProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;
import org.springframework.data.redis.serializer.RedisSerializer;

import java.time.Duration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "oncebox.inbox.cache.enabled", havingValue = "true")
class InboxCacheConfiguration {

    @Bean
    RedisCacheManager inboxCacheManager(RedisConnectionFactory connections, InboxProperties inbox) {
        Duration ttl = inbox.getCleanUp().getTtl();
        RedisCacheConfiguration config = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(ttl)
                .serializeValuesWith(SerializationPair.fromSerializer(RedisSerializer.string()));
        RedisCacheWriter writer = RedisCacheWriter.nonLockingRedisCacheWriter(connections);
        return new RedisCacheManager(writer, config, false, inbox.getCache().getCacheName()) {
            @Override
            protected RedisCache createRedisCache(String name, RedisCacheConfiguration configuration) {
                return new InboxRedisCache(name, writer, config);
            }
        };
    }

    // Oncebox calls Cache directly, bypassing Spring's annotation-driven CacheErrorHandler.
    // Only Redis operations may fail open. PostgreSQL still decides whether to run the handler.
    @Slf4j
    static final class InboxRedisCache extends RedisCache {

        InboxRedisCache(String name, RedisCacheWriter writer, RedisCacheConfiguration config) {
            super(name, writer, config);
        }

        @Override
        protected Object lookup(Object key) {
            try {
                return super.lookup(key);
            } catch (DataAccessException failure) {
                log.warn("Inbox cache read failed, checking PostgreSQL: {}", failure.getMessage());
                return null;
            }
        }

        @Override
        public void put(Object key, Object value) {
            try {
                super.put(key, value);
            } catch (DataAccessException failure) {
                log.warn("Inbox cache write failed, skipping cache update: {}", failure.getMessage());
            }
        }
    }
}
