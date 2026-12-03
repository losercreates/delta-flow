package io.deltaflow.governance.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateApprovalRequestDto(
        @NotBlank(message = "actionType is mandatory")
        String actionType,

        @NotBlank(message = "targetId is mandatory")
        @Size(max = 128)
        String targetId,

        String payloadJson,

        @NotBlank(message = "justification is mandatory")
        @Size(min = 5, max = 512, message = "justification must be between 5 and 512 characters")
        String justification
) {
}
