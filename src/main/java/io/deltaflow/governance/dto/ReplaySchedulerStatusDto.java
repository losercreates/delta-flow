package io.deltaflow.governance.dto;

import java.time.Instant;

public record ReplaySchedulerStatusDto(
        String schedulerId,
        boolean enabled,
        boolean paused,
        boolean isClusterLeader,
        String pausedBy,
        String pauseReason,
        Instant pausedAt,
        int maxAttempts,
        long baseBackoffMs,
        long maxBackoffMs,
        long eligibleDeadLetterOutboxCount,
        long eligibleFailedWebhookCount,
        long totalAutoReplayed,
        long totalExhausted,
        Instant lastRunAt
) {
}
