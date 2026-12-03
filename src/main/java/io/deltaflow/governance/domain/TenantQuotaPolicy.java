package io.deltaflow.governance.domain;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Persistent throughput quota policy for a tenant partition.
 */
@Entity
@Table(name = "tenant_quota_policies", indexes = {
        @Index(name = "idx_tenant_quota_policies_tier", columnList = "tier, enabled")
})
public class TenantQuotaPolicy {

    @Id
    @Column(name = "tenant_id", length = 64, nullable = false)
    private String tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "tier", length = 32, nullable = false)
    private QuotaTier tier = QuotaTier.STANDARD;

    @Column(name = "sustained_rate", nullable = false)
    private long sustainedRate;

    @Column(name = "burst_capacity", nullable = false)
    private long burstCapacity;

    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @Column(name = "description", length = 256)
    private String description;

    @Column(name = "updated_by", length = 128)
    private String updatedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public TenantQuotaPolicy() {
    }

    public TenantQuotaPolicy(
            String tenantId,
            QuotaTier tier,
            long sustainedRate,
            long burstCapacity,
            boolean enabled,
            String description,
            String updatedBy
    ) {
        this.tenantId = tenantId;
        this.tier = tier != null ? tier : QuotaTier.STANDARD;
        this.sustainedRate = sustainedRate;
        this.burstCapacity = burstCapacity;
        this.enabled = enabled;
        this.description = description;
        this.updatedBy = updatedBy;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PrePersist
    public void onPrePersist() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    public void onPreUpdate() {
        updatedAt = Instant.now();
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public QuotaTier getTier() {
        return tier;
    }

    public void setTier(QuotaTier tier) {
        this.tier = tier;
    }

    public long getSustainedRate() {
        return sustainedRate;
    }

    public void setSustainedRate(long sustainedRate) {
        this.sustainedRate = sustainedRate;
    }

    public long getBurstCapacity() {
        return burstCapacity;
    }

    public void setBurstCapacity(long burstCapacity) {
        this.burstCapacity = burstCapacity;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = updatedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
