package io.flowforge.api.dto;

import io.flowforge.core.retry.RetryPolicy;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public final class RetryDelayRangeValidator
        implements ConstraintValidator<ValidRetryDelays, ResilienceDto> {
    @Override
    public boolean isValid(ResilienceDto policy, ConstraintValidatorContext context) {
        if (policy == null) return true;
        long initial = policy.initialDelayMs();
        long maximum = policy.maxDelayMs();
        // Let the individual field constraints report out-of-range values.
        if (initial < 0 || maximum < 0 || initial > RetryPolicy.MAX_DELAY_MS
                || maximum > RetryPolicy.MAX_DELAY_MS || initial <= maximum) {
            return true;
        }
        context.disableDefaultConstraintViolation();
        context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
                .addPropertyNode("maxDelayMs")
                .addConstraintViolation();
        return false;
    }
}
