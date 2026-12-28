package io.github.outbox.order.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Duration;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboxHealthPropertiesUnitTest {

    @Test
    @DisplayName("UT constructor when both durations are positive should accept them")
    void constructor_whenBothDurationsArePositive_shouldAcceptThem() {
        // given
        Duration maxPendingAge = Duration.ofMinutes(5);
        Duration maxInProcessAge = Duration.ofSeconds(135);

        // when
        OutboxHealthProperties properties = new OutboxHealthProperties(maxPendingAge, maxInProcessAge);

        // then
        assertThat(properties.maxPendingAge()).isEqualTo(maxPendingAge);
        assertThat(properties.maxInProcessAge()).isEqualTo(maxInProcessAge);
    }

    @ParameterizedTest
    @MethodSource("invalidDurations")
    @DisplayName("UT constructor when maxPendingAge is missing, zero or negative should refuse it naming the property")
    void constructor_whenMaxPendingAgeIsInvalid_shouldRefuseItNamingTheProperty(Duration maxPendingAge) {
        // given
        Duration maxInProcessAge = Duration.ofSeconds(135);

        // when / then
        assertThatThrownBy(() -> new OutboxHealthProperties(maxPendingAge, maxInProcessAge))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.outbox.health.max-pending-age");
    }

    @ParameterizedTest
    @MethodSource("invalidDurations")
    @DisplayName("UT constructor when maxInProcessAge is missing, zero or negative should refuse it naming the property")
    void constructor_whenMaxInProcessAgeIsInvalid_shouldRefuseItNamingTheProperty(Duration maxInProcessAge) {
        // given
        Duration maxPendingAge = Duration.ofMinutes(5);

        // when / then
        assertThatThrownBy(() -> new OutboxHealthProperties(maxPendingAge, maxInProcessAge))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("app.outbox.health.max-in-process-age");
    }

    private static Stream<Duration> invalidDurations() {
        return Stream.of(null, Duration.ZERO, Duration.ofSeconds(-1));
    }
}
