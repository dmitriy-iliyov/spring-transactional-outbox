package io.github.outbox.order.ratelimit;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitPropertiesUnitTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    @DisplayName("UT validate() when all settings are valid should report no violations")
    void validate_whenAllSettingsAreValid_shouldReportNoViolations() {
        // given
        RateLimitProperties properties = validProperties();

        // when
        Set<ConstraintViolation<RateLimitProperties>> violations = VALIDATOR.validate(properties);

        // then
        assertThat(violations).isEmpty();
    }

    @Test
    @DisplayName("UT validate() when perIp is missing should report a violation naming perIp")
    void validate_whenPerIpIsMissing_shouldReportPerIp() {
        // given
        RateLimitProperties properties = new RateLimitProperties(validLimit(), null, validLimit(), 100_000);

        // when
        Set<ConstraintViolation<RateLimitProperties>> violations = VALIDATOR.validate(properties);

        // then
        assertThat(propertyPaths(violations)).containsExactly("perIp");
    }

    @Test
    @DisplayName("UT validate() when maxTrackedKeys is zero should report a violation naming maxTrackedKeys")
    void validate_whenMaxTrackedKeysIsZero_shouldReportMaxTrackedKeys() {
        // given
        RateLimitProperties properties = new RateLimitProperties(validLimit(), validLimit(), validLimit(), 0);

        // when
        Set<ConstraintViolation<RateLimitProperties>> violations = VALIDATOR.validate(properties);

        // then
        assertThat(propertyPaths(violations)).containsExactly("maxTrackedKeys");
    }

    @Test
    @DisplayName("UT validate() when the global capacity is zero should report its nested path")
    void validate_whenGlobalCapacityIsZero_shouldReportNestedPath() {
        // given
        RateLimitProperties properties = new RateLimitProperties(
                new RateLimitProperties.Limit(0, Duration.ofSeconds(1)), validLimit(), validLimit(), 100_000);

        // when
        Set<ConstraintViolation<RateLimitProperties>> violations = VALIDATOR.validate(properties);

        // then
        assertThat(propertyPaths(violations)).containsExactly("global.capacity");
    }

    @Test
    @DisplayName("UT validate() when the global period is missing should report its nested path")
    void validate_whenGlobalPeriodIsMissing_shouldReportNestedPath() {
        // given
        RateLimitProperties properties = new RateLimitProperties(
                new RateLimitProperties.Limit(100, null), validLimit(), validLimit(), 100_000);

        // when
        Set<ConstraintViolation<RateLimitProperties>> violations = VALIDATOR.validate(properties);

        // then
        assertThat(propertyPaths(violations)).containsExactly("global.period");
    }

    private static RateLimitProperties validProperties() {
        return new RateLimitProperties(
                new RateLimitProperties.Limit(100, Duration.ofSeconds(1)),
                new RateLimitProperties.Limit(20, Duration.ofSeconds(1)),
                new RateLimitProperties.Limit(10, Duration.ofMinutes(1)),
                100_000);
    }

    private static RateLimitProperties.Limit validLimit() {
        return new RateLimitProperties.Limit(100, Duration.ofSeconds(1));
    }

    private static List<String> propertyPaths(Set<ConstraintViolation<RateLimitProperties>> violations) {
        return violations.stream().map(v -> v.getPropertyPath().toString()).toList();
    }
}
