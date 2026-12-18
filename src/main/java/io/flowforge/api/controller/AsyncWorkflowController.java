package io.flowforge.api.controller;

import io.flowforge.api.dto.ApiError;
import io.flowforge.core.model.ExecutionMode;
import io.flowforge.service.AsyncWorkflowService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/workflows")
public final class AsyncWorkflowController {
    private final AsyncWorkflowService service;

    public AsyncWorkflowController(AsyncWorkflowService service) {
        this.service = service;
    }

    public record Receipt(UUID executionId, String workflowId, ExecutionMode mode, String statusUrl) {}

    @PostMapping("/{id}/execute-async")
    public ResponseEntity<?> submit(@PathVariable("id") String id,
            @RequestParam(name = "mode", defaultValue = "AUTO") ExecutionMode mode,
            HttpServletRequest request) {
        var submitted = service.submit(id, mode);
        return switch (submitted.admission()) {
            case ACCEPTED -> {
                String path = request.getContextPath() + "/api/v1/executions/" + submitted.executionId();
                yield ResponseEntity.accepted().location(URI.create(path))
                        .body(new Receipt(submitted.executionId(), id, submitted.mode(), path));
            }
            case FULL, CLOSED -> {
                var status = HttpStatus.SERVICE_UNAVAILABLE;
                var error = new ApiError(Instant.now(), status.value(), status.getReasonPhrase(),
                        "Workflow queue is unavailable", request.getRequestURI(),
                        Map.of("queue", submitted.admission().name()));
                yield ResponseEntity.status(status).header("Retry-After", "1").body(error);
            }
            case DUPLICATE, NOT_PENDING -> throw new IllegalStateException(
                    "Unexpected admission for a fresh execution: " + submitted.admission());
        };
    }
}
