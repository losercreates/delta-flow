package io.deltaflow.governance.dto;

import java.time.Instant;

public record ReplayCycleResultDto(
        int outboxReplayed,
        int webhookReplayed,
        int exhaustedCount,
        String deferredReason,
        Instant executedAt
) {
}
