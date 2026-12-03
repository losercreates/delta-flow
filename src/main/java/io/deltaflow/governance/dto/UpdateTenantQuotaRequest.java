package io.deltaflow.governance.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateTenantQuotaRequest(
        @NotBlank(message = "tier is required (STANDARD, GROWTH, ENTERPRISE, CUSTOM)")
        String tier,

        @Min(value = 1, message = "sustainedRate must be at least 1")
        Long sustainedRate,

        @Min(value = 1, message = "burstCapacity must be at least 1")
        Long burstCapacity,

        Boolean enabled,

        @Size(max = 256, message = "description must not exceed 256 characters")
        String description
) {
}
