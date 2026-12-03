package io.deltaflow.governance.dto;

import jakarta.validation.constraints.Size;

public record ApprovalDecisionRequest(
        @Size(max = 512, message = "reason must not exceed 512 characters")
        String reason
) {
}
