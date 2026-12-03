package io.deltaflow.security.service;

import io.deltaflow.governance.domain.TenantQuotaPolicy;
import io.deltaflow.governance.repository.TenantQuotaPolicyRepository;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RRateLimiter;
import org.redisson.api.RateIntervalUnit;
import org.redisson.api.RateType;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Distributed Multi-Tenant Token-Bucket Rate Limiter.
 * Uses Redisson RRateLimiter synchronized dynamically with database-backed tenant quota policies.
 */
@Service
public class TenantRateLimiterService {

    private static final Logger log = LoggerFactory.getLogger(TenantRateLimiterService.class);
    private static final String QUOTA_VERSION_KEY = "deltaflow:ratelimit:quota-version";
    private static final String LIMITER_KEY_PREFIX = "deltaflow:ratelimit:tenant:";

    private final RedissonClient redissonClient;
    private final ConcurrentHashMap<String, Long> effectiveBurstCache = new ConcurrentHashMap<>();
    private final AtomicLong localQuotaVersion = new AtomicLong(-1L);

    private TenantQuotaPolicyRepository policyRepository;

    @Value("${deltaflow.security.rate-limit.enabled:true}")
    private boolean enabled;

    @Value("${deltaflow.security.rate-limit.default-rate:100}")
    private long defaultRate;

    @Value("${deltaflow.security.rate-limit.default-burst:200}")
    private long defaultBurst;

    public TenantRateLimiterService(@Autowired(required = false) RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
    }

    @Autowired(required = false)
    public void setPolicyRepository(TenantQuotaPolicyRepository policyRepository) {
        this.policyRepository = policyRepository;
    }

    public record RateLimitResult(
            boolean allowed,
            long limit,
            long remaining,
            long resetMs
    ) {}

    public RateLimitResult tryConsume(String tenantId, int tokens) {
        if (!enabled || redissonClient == null) {
            return new RateLimitResult(true, defaultBurst, defaultBurst, 0);
        }

        String safeTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId.trim() : "default";
        String limiterKey = LIMITER_KEY_PREFIX + safeTenant;

        try {
            synchronizeVersionCacheIfNeeded();

            long effectiveLimit = effectiveBurstCache.computeIfAbsent(
                    safeTenant,
                    this::resolveEffectiveBurstFromRepository
            );

            RRateLimiter rateLimiter = redissonClient.getRateLimiter(limiterKey);
            rateLimiter.trySetRate(RateType.OVERALL, effectiveLimit, 1, RateIntervalUnit.SECONDS);
            rateLimiter.expire(Duration.ofHours(24));

            boolean acquired = tokens <= 0 || rateLimiter.tryAcquire(tokens);
            long available = Math.max(0L, rateLimiter.availablePermits());

            return new RateLimitResult(
                    acquired,
                    effectiveLimit,
                    available,
                    acquired ? 0 : 1000
            );
        } catch (Exception ex) {
            log.warn("Rate limiter evaluation failed for tenant [{}]: {}. Failing-open.", safeTenant, ex.getMessage());
            return new RateLimitResult(true, defaultBurst, defaultBurst, 0);
        }
    }

    /**
     * Immediately updates a tenant's active Redis token bucket capacity and bumps the shared
     * version counter so all cluster nodes invalidate stale local quota caches.
     */
    public void applyTenantLimit(String tenantId, long burstCapacity) {
        String safeTenant = (tenantId != null && !tenantId.isBlank()) ? tenantId.trim() : "default";
        long boundedBurst = Math.max(1L, burstCapacity);
        effectiveBurstCache.put(safeTenant, boundedBurst);

        if (redissonClient == null) {
            return;
        }

        try {
            RRateLimiter rateLimiter = redissonClient.getRateLimiter(LIMITER_KEY_PREFIX + safeTenant);
            rateLimiter.setRate(RateType.OVERALL, boundedBurst, 1, RateIntervalUnit.SECONDS);
            rateLimiter.expire(Duration.ofHours(24));

            RAtomicLong versionCounter = redissonClient.getAtomicLong(QUOTA_VERSION_KEY);
            long updatedVersion = versionCounter.incrementAndGet();
            localQuotaVersion.set(updatedVersion);
        } catch (Exception ex) {
            log.warn("Failed to synchronize updated Redis quota for tenant [{}]: {}", safeTenant, ex.getMessage());
        }
    }

    public long getDefaultBurst() {
        return defaultBurst;
    }

    public long getDefaultRate() {
        return defaultRate;
    }

    private void synchronizeVersionCacheIfNeeded() {
        RAtomicLong versionCounter = redissonClient.getAtomicLong(QUOTA_VERSION_KEY);
        long remoteVersion = versionCounter.get();
        long previous = localQuotaVersion.get();
        if (remoteVersion != previous) {
            effectiveBurstCache.clear();
            localQuotaVersion.set(remoteVersion);
        }
    }

    private long resolveEffectiveBurstFromRepository(String tenantId) {
        if (policyRepository == null) {
            return defaultBurst;
        }
        try {
            Optional<TenantQuotaPolicy> policyOpt = policyRepository.findById(tenantId);
            if (policyOpt.isPresent()) {
                TenantQuotaPolicy policy = policyOpt.get();
                if (policy.isEnabled() && policy.getBurstCapacity() > 0) {
                    return policy.getBurstCapacity();
                }
            }
        } catch (Exception ex) {
            log.debug("Falling back to defaultBurst for tenant [{}] during quota lookup: {}", tenantId, ex.getMessage());
        }
        return defaultBurst;
    }
}
