package io.flowforge.api.dto;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.*;

@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = RetryDelayRangeValidator.class)
public @interface ValidRetryDelays {
    String message() default "maxDelayMs must be greater than or equal to initialDelayMs";
    Class<?>[] groups() default {};
    Class<? extends Payload>[] payload() default {};
}
