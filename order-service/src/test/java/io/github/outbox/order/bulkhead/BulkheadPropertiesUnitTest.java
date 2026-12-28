package io.github.outbox.order.bulkhead;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class BulkheadPropertiesUnitTest {

    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    @DisplayName("UT validate() when all settings are valid and maxWait is zero should report no violations")
    void validate_whenAllSettingsAreValidAndMaxWaitIsZero_shouldReportNoViolations() {
        // given
        BulkheadProperties properties = new BulkheadProperties(20, Duration.ZERO);

        // when
        Set<ConstraintViolation<BulkheadProperties>> violations = VALIDATOR.validate(properties);

        // then
        assertThat(violations).isEmpty();
    }

    @Test
    @DisplayName("UT validate() when maxConcurrent is zero should report a violation naming maxConcurrent")
    void validate_whenMaxConcurrentIsZero_shouldReportMaxConcurrent() {
        // given
        BulkheadProperties properties = new BulkheadProperties(0, Duration.ofMillis(100));

        // when
        Set<ConstraintViolation<BulkheadProperties>> violations = VALIDATOR.validate(properties);

        // then
        assertThat(propertyPaths(violations)).containsExactly("maxConcurrent");
    }

    @Test
    @DisplayName("UT validate() when maxWait is missing should report a violation naming maxWait")
    void validate_whenMaxWaitIsMissing_shouldReportMaxWait() {
        // given
        BulkheadProperties properties = new BulkheadProperties(20, null);

        // when
        Set<ConstraintViolation<BulkheadProperties>> violations = VALIDATOR.validate(properties);

        // then
        assertThat(propertyPaths(violations)).containsExactly("maxWait");
    }

    private static List<String> propertyPaths(Set<ConstraintViolation<BulkheadProperties>> violations) {
        return violations.stream().map(v -> v.getPropertyPath().toString()).toList();
    }
}
