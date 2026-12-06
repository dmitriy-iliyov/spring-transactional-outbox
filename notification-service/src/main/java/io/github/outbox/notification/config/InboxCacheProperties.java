package io.github.outbox.notification.config;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * The cache in front of the inbox, read only when {@code oncebox.inbox.cache.enabled} is on.
 *
 * @param ttl how long the id of a handled event is answered from the cache. Positive and no longer than
 *            {@code oncebox.inbox.clean-up.ttl}: the cache must never remember an id the inbox has forgotten, or it
 *            would hide that the inbox no longer protects against that duplicate
 */
@Validated
@ConfigurationProperties(prefix = "app.inbox-cache")
public record InboxCacheProperties(@NotNull Duration ttl) {

    public InboxCacheProperties {
        if (ttl != null && (ttl.isZero() || ttl.isNegative())) {
            throw new IllegalArgumentException("ttl must be positive, was %s".formatted(ttl));
        }
    }
}
