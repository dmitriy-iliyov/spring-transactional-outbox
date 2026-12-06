package io.github.outbox.notification.config;

import io.github.dmitriyiliyov.oncebox.starter.inbox.InboxProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;

/**
 * The Redis cache the oncebox inbox asks before its table, shared by every instance of the service, so a duplicate
 * delivered to another instance is still answered from the cache.
 * <p>
 * oncebox puts an id into the cache only after the inbox transaction committed, so the cache never knows an id the
 * table does not. The one cache is declared up front, because oncebox refuses to start with a cache manager that
 * does not have it yet; its keys are prefixed with the cache name, scoped to the service.
 * <p>
 * Redis being away fails the handling of every event with a {@code RedisConnectionFailureException}, a transient
 * failure: the listener holds the partition and retries until Redis is back, it does not dead-letter healthy events.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "oncebox.inbox.cache", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(InboxCacheProperties.class)
public class InboxCacheConfiguration {

    @Bean
    public RedisCacheManager inboxCacheManager(RedisConnectionFactory connectionFactory,
                                               InboxProperties inboxProperties,
                                               InboxCacheProperties cacheProperties) {
        String cacheName = inboxProperties.getCache().getCacheName();
        Duration ttl = cacheTtl(cacheProperties, inboxProperties.getCleanUp().getTtl());
        RedisCacheConfiguration configuration = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(ttl)
                .disableCachingNullValues()
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(
                        StringRedisSerializer.UTF_8));
        return RedisCacheManager.builder(connectionFactory)
                .withCacheConfiguration(cacheName, configuration)
                .disableCreateOnMissingCache()
                .build();
    }

    /**
     * @param inboxTtl how long the inbox keeps the id of a handled event
     * @return the TTL of the cache entries
     * @throws IllegalStateException if the cache would keep an id longer than the inbox does
     */
    static Duration cacheTtl(InboxCacheProperties cacheProperties, Duration inboxTtl) {
        Duration ttl = cacheProperties.ttl();
        if (inboxTtl != null && ttl.compareTo(inboxTtl) > 0) {
            throw new IllegalStateException(
                    "app.inbox-cache.ttl (%s) must not be longer than oncebox.inbox.clean-up.ttl (%s)"
                            .formatted(ttl, inboxTtl));
        }
        return ttl;
    }
}
