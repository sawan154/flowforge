
package io.flowforge.api.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record CreateWorkflowRequest(

        @NotBlank(message = "Workflow ID is required")
        String id,

        @NotBlank(message = "Workflow name is required")
        String name,

        @NotEmpty(message = "At least one task is required")
        List<@NotNull @Valid TaskRequest> tasks

) {
}
