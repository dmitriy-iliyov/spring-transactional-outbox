package io.github.outbox.notification.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InboxCacheConfigurationUnitTest {

    @Test
    @DisplayName("UT cacheTtl() when the cache TTL is shorter than the inbox TTL should use the cache TTL")
    void cacheTtl_whenCacheTtlIsShorterThanInboxTtl_shouldUseCacheTtl() {
        // when
        Duration ttl = InboxCacheConfiguration.cacheTtl(new InboxCacheProperties(Duration.ofDays(1)),
                Duration.ofDays(7));

        // then
        assertThat(ttl).isEqualTo(Duration.ofDays(1));
    }

    @Test
    @DisplayName("UT cacheTtl() when the cache TTL equals the inbox TTL should use the cache TTL")
    void cacheTtl_whenCacheTtlEqualsInboxTtl_shouldUseCacheTtl() {
        // when
        Duration ttl = InboxCacheConfiguration.cacheTtl(new InboxCacheProperties(Duration.ofDays(7)),
                Duration.ofDays(7));

        // then
        assertThat(ttl).isEqualTo(Duration.ofDays(7));
    }

    @Test
    @DisplayName("UT cacheTtl() when the cache TTL is longer than the inbox TTL should fail naming both properties")
    void cacheTtl_whenCacheTtlIsLongerThanInboxTtl_shouldFailNamingBothProperties() {
        // given
        InboxCacheProperties properties = new InboxCacheProperties(Duration.ofDays(8));

        // when / then
        assertThatThrownBy(() -> InboxCacheConfiguration.cacheTtl(properties, Duration.ofDays(7)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.inbox-cache.ttl")
                .hasMessageContaining("oncebox.inbox.clean-up.ttl");
    }

    @Test
    @DisplayName("UT cacheTtl() when the inbox TTL is not known should use the cache TTL")
    void cacheTtl_whenInboxTtlIsNotKnown_shouldUseCacheTtl() {
        // when
        Duration ttl = InboxCacheConfiguration.cacheTtl(new InboxCacheProperties(Duration.ofHours(1)), null);

        // then
        assertThat(ttl).isEqualTo(Duration.ofHours(1));
    }

    @Test
    @DisplayName("UT InboxCacheProperties when the TTL is zero should fail naming it")
    void inboxCacheProperties_whenTtlIsZero_shouldFailNamingIt() {
        // when / then
        assertThatThrownBy(() -> new InboxCacheProperties(Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ttl");
    }

    @Test
    @DisplayName("UT InboxCacheProperties when the TTL is negative should fail naming it")
    void inboxCacheProperties_whenTtlIsNegative_shouldFailNamingIt() {
        // when / then
        assertThatThrownBy(() -> new InboxCacheProperties(Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("ttl");
    }
}
