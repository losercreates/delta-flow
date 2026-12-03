package io.deltaflow.governance.dto;

import jakarta.validation.constraints.Size;

public record ReplaySchedulerPauseRequest(
        @Size(max = 512)
        String reason
) {
}
