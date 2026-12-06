package io.github.outbox.notification.config;

import io.github.dmitriyiliyov.oncebox.starter.OnceboxProperties;
import io.github.dmitriyiliyov.oncebox.starter.inbox.InboxProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class InboxCacheConfigurationIntegrationTest {

    private static final String CACHE_NAME = "notification-service-inbox";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(InboxCacheConfiguration.class)
            .withBean(RedisConnectionFactory.class, () -> mock(RedisConnectionFactory.class))
            .withBean(InboxProperties.class, () -> inboxProperties(Duration.ofDays(7)));

    @Test
    @DisplayName("IT context when the inbox cache is off should define no cache manager")
    void context_whenInboxCacheIsOff_shouldDefineNoCacheManager() {
        // when / then
        runner.withPropertyValues("oncebox.inbox.cache.enabled=false", "app.inbox-cache.ttl=1d")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(CacheManager.class);
                });
    }

    @Test
    @DisplayName("IT context when the inbox cache is not configured should define no cache manager")
    void context_whenInboxCacheIsNotConfigured_shouldDefineNoCacheManager() {
        // when / then
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(CacheManager.class);
        });
    }

    @Test
    @DisplayName("IT context when the inbox cache is on should declare the service-scoped cache with the configured TTL")
    void context_whenInboxCacheIsOn_shouldDeclareTheServiceScopedCacheWithTheConfiguredTtl() {
        // when / then
        runner.withPropertyValues("oncebox.inbox.cache.enabled=true", "app.inbox-cache.ttl=1d")
                .run(context -> {
                    RedisCacheManager cacheManager = context.getBean(RedisCacheManager.class);
                    assertThat(cacheManager.getCacheNames()).containsExactly(CACHE_NAME);
                    RedisCache cache = (RedisCache) cacheManager.getCache(CACHE_NAME);
                    assertThat(cache).isNotNull();
                    assertThat(cache.getCacheConfiguration().getTtlFunction()
                            .getTimeToLive(CACHE_NAME, "")).isEqualTo(Duration.ofDays(1));
                    assertThat(cache.getCacheConfiguration().getKeyPrefixFor(CACHE_NAME))
                            .isEqualTo(CACHE_NAME + "::");
                    assertThat(cacheManager.getCache("another-cache")).isNull();
                });
    }

    @Test
    @DisplayName("IT context when the cache TTL is longer than the inbox TTL should fail naming the property")
    void context_whenCacheTtlIsLongerThanInboxTtl_shouldFailNamingTheProperty() {
        // when / then
        runner.withPropertyValues("oncebox.inbox.cache.enabled=true", "app.inbox-cache.ttl=8d")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("app.inbox-cache.ttl"));
    }

    @Test
    @DisplayName("IT context when the inbox cache is on without a TTL should fail naming the property")
    void context_whenInboxCacheIsOnWithoutTtl_shouldFailNamingTheProperty() {
        // when / then
        runner.withPropertyValues("oncebox.inbox.cache.enabled=true")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().hasMessageContaining("ttl"));
    }

    private static InboxProperties inboxProperties(Duration inboxTtl) {
        InboxProperties.CacheProperties cache = new InboxProperties.CacheProperties();
        cache.setEnabled(true);
        cache.setCacheName(CACHE_NAME);
        OnceboxProperties.CleanUpProperties cleanUp = new OnceboxProperties.CleanUpProperties();
        cleanUp.setTtl(inboxTtl);
        InboxProperties properties = new InboxProperties();
        properties.setCache(cache);
        properties.setCleanUp(cleanUp);
        return properties;
    }
}
