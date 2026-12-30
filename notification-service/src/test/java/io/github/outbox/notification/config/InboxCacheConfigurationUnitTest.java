package io.github.outbox.notification.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InboxCacheConfigurationUnitTest {

    private final RedisCacheWriter writer = mock(RedisCacheWriter.class);
    private final InboxCacheConfiguration.InboxRedisCache tested = new InboxCacheConfiguration.InboxRedisCache(
            "inbox", writer, RedisCacheConfiguration.defaultCacheConfig());

    @Test
    @DisplayName("UT get() when Redis fails should return a miss so the inbox checks PostgreSQL")
    void get_whenRedisFails_shouldReturnMiss() {
        // given
        when(writer.get(eq("inbox"), any())).thenThrow(new RedisSystemException("read failed", null));

        // when
        String marker = tested.get("event", String.class);

        // then
        verify(writer).get(eq("inbox"), any());
        assertThat(marker).isNull();
    }

    @Test
    @DisplayName("UT put() when Redis fails should ignore the failed cache write")
    void put_whenRedisFails_shouldIgnoreFailedWrite() {
        // given
        doThrow(new RedisSystemException("write failed", null))
                .when(writer).put(eq("inbox"), any(), any(), any());

        // when / then
        assertThatCode(() -> tested.put("event", "")).doesNotThrowAnyException();
        verify(writer).put(eq("inbox"), any(), any(), any());
    }
}
