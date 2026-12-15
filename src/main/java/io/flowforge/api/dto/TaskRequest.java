
package io.flowforge.api.dto;

import jakarta.validation.constraints.NotBlank;

public record TaskRequest(

        @NotBlank(message = "Task ID is required")
        String id,

        @NotBlank(message = "Task name is required")
        String name,

        @NotBlank(message = "Task type is required")
        String type

) {
}
