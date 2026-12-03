package io.deltaflow.governance.dto;

import io.deltaflow.governance.domain.TenantQuotaPolicy;

import java.time.Instant;

public record TenantQuotaPolicyDto(
        String tenantId,
        String tier,
        long sustainedRate,
        long burstCapacity,
        boolean enabled,
        boolean persisted,
        String description,
        String updatedBy,
        Instant updatedAt
) {
    public static TenantQuotaPolicyDto from(TenantQuotaPolicy entity) {
        return new TenantQuotaPolicyDto(
                entity.getTenantId(),
                entity.getTier().name(),
                entity.getSustainedRate(),
                entity.getBurstCapacity(),
                entity.isEnabled(),
                true,
                entity.getDescription(),
                entity.getUpdatedBy(),
                entity.getUpdatedAt()
        );
    }
}
