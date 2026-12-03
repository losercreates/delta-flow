package io.deltaflow.governance.service;

import io.deltaflow.common.audit.AuditLogger;
import io.deltaflow.dashboard.service.DashboardEventBroadcaster;
import io.deltaflow.governance.domain.QuotaTier;
import io.deltaflow.governance.domain.TenantQuotaPolicy;
import io.deltaflow.governance.dto.TenantQuotaPolicyDto;
import io.deltaflow.governance.dto.UpdateTenantQuotaRequest;
import io.deltaflow.governance.repository.TenantQuotaPolicyRepository;
import io.deltaflow.security.service.TenantRateLimiterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Manages persistent multi-tier tenant rate quotas and synchronizes changes in real time
 * with the distributed Redis token-bucket rate limiter across all cluster nodes.
 */
@Service
public class TenantQuotaService {

    private static final Logger log = LoggerFactory.getLogger(TenantQuotaService.class);

    private final TenantQuotaPolicyRepository policyRepository;
    private final TenantRateLimiterService rateLimiterService;
    private final AuditLogger auditLogger;
    private final DashboardEventBroadcaster eventBroadcaster;

    @Autowired
    public TenantQuotaService(
            TenantQuotaPolicyRepository policyRepository,
            TenantRateLimiterService rateLimiterService,
            AuditLogger auditLogger,
            @Autowired(required = false) DashboardEventBroadcaster eventBroadcaster
    ) {
        this.policyRepository = policyRepository;
        this.rateLimiterService = rateLimiterService;
        this.auditLogger = auditLogger;
        this.eventBroadcaster = eventBroadcaster;
    }

    @Transactional(readOnly = true)
    public List<TenantQuotaPolicyDto> listQuotas() {
        return policyRepository.findAllByOrderByUpdatedAtDesc()
                .stream()
                .map(TenantQuotaPolicyDto::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public TenantQuotaPolicyDto getEffectiveQuota(String tenantId) {
        String safeTenant = normalizeTenantId(tenantId);
        return policyRepository.findById(safeTenant)
                .map(TenantQuotaPolicyDto::from)
                .orElseGet(() -> new TenantQuotaPolicyDto(
                        safeTenant,
                        QuotaTier.STANDARD.name(),
                        rateLimiterService.getDefaultRate(),
                        rateLimiterService.getDefaultBurst(),
                        true,
                        false,
                        "Default platform STANDARD baseline tier",
                        "system",
                        null
                ));
    }

    @Transactional
    public TenantQuotaPolicyDto upsertQuota(String tenantId, UpdateTenantQuotaRequest request, String updatedBy) {
        String safeTenant = normalizeTenantId(tenantId);
        QuotaTier tier = QuotaTier.fromString(request.tier());

        long resolvedSustainedRate = resolveSustainedRate(tier, request.sustainedRate());
        long resolvedBurst = resolveBurstCapacity(tier, request.burstCapacity());
        final long finalBurstCapacity = Math.max(resolvedBurst, resolvedSustainedRate);
        boolean enabled = request.enabled() != null ? request.enabled() : true;
        String operator = (updatedBy != null && !updatedBy.isBlank()) ? updatedBy : "system";

        TenantQuotaPolicy entity = policyRepository.findById(safeTenant)
                .orElseGet(() -> new TenantQuotaPolicy(
                        safeTenant,
                        tier,
                        resolvedSustainedRate,
                        finalBurstCapacity,
                        enabled,
                        request.description(),
                        operator
                ));

        entity.setTier(tier);
        entity.setSustainedRate(resolvedSustainedRate);
        entity.setBurstCapacity(finalBurstCapacity);
        entity.setEnabled(enabled);
        if (request.description() != null) {
            entity.setDescription(request.description());
        }
        entity.setUpdatedBy(operator);
        entity.setUpdatedAt(Instant.now());

        TenantQuotaPolicy saved = policyRepository.save(entity);

        // Immediately push updated capacity to distributed Redis RRateLimiter & bump sync version
        long activeBurst = saved.isEnabled() ? saved.getBurstCapacity() : rateLimiterService.getDefaultBurst();
        rateLimiterService.applyTenantLimit(safeTenant, activeBurst);

        Map<String, Object> auditDetails = new HashMap<>();
        auditDetails.put("tenantId", safeTenant);
        auditDetails.put("tier", saved.getTier().name());
        auditDetails.put("sustainedRate", saved.getSustainedRate());
        auditDetails.put("burstCapacity", saved.getBurstCapacity());
        auditDetails.put("enabled", saved.isEnabled());
        auditDetails.put("updatedBy", operator);
        auditLogger.logEvent("TENANT_QUOTA_UPDATED", safeTenant, "quota-governance", auditDetails);

        if (eventBroadcaster != null) {
            eventBroadcaster.broadcast("TENANT_QUOTA_UPDATED", null, safeTenant, auditDetails);
        }

        log.info("Updated tenant quota [tenantId={}, tier={}, sustained={}, burst={}, enabled={}] by [{}]",
                safeTenant, saved.getTier(), saved.getSustainedRate(), saved.getBurstCapacity(), saved.isEnabled(), operator);

        return TenantQuotaPolicyDto.from(saved);
    }

    private long resolveSustainedRate(QuotaTier tier, Long requested) {
        if (tier == QuotaTier.CUSTOM) {
            if (requested == null || requested < 1) {
                throw new IllegalArgumentException("CUSTOM quota tier requires explicit sustainedRate >= 1");
            }
            return requested;
        }
        if (requested != null && requested > 0) {
            return requested;
        }
        return tier == QuotaTier.STANDARD
                ? rateLimiterService.getDefaultRate()
                : tier.getDefaultSustainedRate();
    }

    private long resolveBurstCapacity(QuotaTier tier, Long requested) {
        if (tier == QuotaTier.CUSTOM) {
            if (requested == null || requested < 1) {
                throw new IllegalArgumentException("CUSTOM quota tier requires explicit burstCapacity >= 1");
            }
            return requested;
        }
        if (requested != null && requested > 0) {
            return requested;
        }
        return tier == QuotaTier.STANDARD
                ? rateLimiterService.getDefaultBurst()
                : tier.getDefaultBurstCapacity();
    }

    private String normalizeTenantId(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return "default";
        }
        return tenantId.trim();
    }
}
