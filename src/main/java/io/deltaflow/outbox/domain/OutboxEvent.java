package io.deltaflow.outbox.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "outbox_events", indexes = {
    @Index(name = "idx_outbox_events_status_created", columnList = "status, created_at"),
    @Index(name = "idx_outbox_events_aggregate", columnList = "aggregate_type, aggregate_id")
})
public class OutboxEvent {

    @Id
    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(name = "aggregate_type", length = 64, nullable = false)
    private String aggregateType;

    @Column(name = "aggregate_id", length = 128, nullable = false)
    private String aggregateId;

    @Column(name = "event_type", length = 64, nullable = false)
    private String eventType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", columnDefinition = "jsonb", nullable = false)
    private String payload;

    @Column(name = "status", length = 32, nullable = false)
    private String status;

    @Column(name = "retry_count", nullable = false)
    private int retryCount = 0;

    @Column(name = "error_details", columnDefinition = "text")
    private String errorDetails;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "partition_key", length = 128)
    private String partitionKey;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "claimed_by_worker", length = 128)
    private String claimedByWorker;

    @Column(name = "auto_retry_count", nullable = false)
    private int autoRetryCount = 0;

    @Column(name = "next_auto_retry_at")
    private Instant nextAutoRetryAt;

    @Column(name = "auto_retry_exhausted", nullable = false)
    private boolean autoRetryExhausted = false;

    public OutboxEvent() {
    }

    public OutboxEvent(UUID eventId, String aggregateType, String aggregateId, String eventType, String payload) {
        this.eventId = eventId != null ? eventId : UUID.randomUUID();
        this.aggregateType = aggregateType;
        this.aggregateId = aggregateId;
        this.eventType = eventType;
        this.payload = payload;
        this.status = OutboxStatus.PENDING.name();
        this.retryCount = 0;
        this.createdAt = Instant.now();
    }

    @PrePersist
    public void onPrePersist() {
        if (eventId == null) {
            eventId = UUID.randomUUID();
        }
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (status == null) {
            status = OutboxStatus.PENDING.name();
        }
    }

    public UUID getEventId() {
        return eventId;
    }

    public void setEventId(UUID eventId) {
        this.eventId = eventId;
    }

    public String getAggregateType() {
        return aggregateType;
    }

    public void setAggregateType(String aggregateType) {
        this.aggregateType = aggregateType;
    }

    public String getAggregateId() {
        return aggregateId;
    }

    public void setAggregateId(String aggregateId) {
        this.aggregateId = aggregateId;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public void setRetryCount(int retryCount) {
        this.retryCount = retryCount;
    }

    public String getErrorDetails() {
        return errorDetails;
    }

    public void setErrorDetails(String errorDetails) {
        this.errorDetails = errorDetails;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getPublishedAt() {
        return publishedAt;
    }

    public void setPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
    }

    public String getPartitionKey() {
        return partitionKey != null ? partitionKey : aggregateId;
    }

    public void setPartitionKey(String partitionKey) {
        this.partitionKey = partitionKey;
    }

    public Instant getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public void setLeaseExpiresAt(Instant leaseExpiresAt) {
        this.leaseExpiresAt = leaseExpiresAt;
    }

    public String getClaimedByWorker() {
        return claimedByWorker;
    }

    public void setClaimedByWorker(String claimedByWorker) {
        this.claimedByWorker = claimedByWorker;
    }

    public boolean isLeaseExpired() {
        return leaseExpiresAt != null && leaseExpiresAt.isBefore(Instant.now());
    }

    public void claim(String workerId, long leaseDurationSeconds) {
        this.status = OutboxStatus.IN_FLIGHT.name();
        this.claimedByWorker = workerId;
        this.leaseExpiresAt = Instant.now().plusSeconds(leaseDurationSeconds);
    }

    public void reclaimToPending() {
        this.status = OutboxStatus.PENDING.name();
        this.retryCount++;
        this.leaseExpiresAt = null;
        this.claimedByWorker = null;
    }

    public void markDeadLetter(String reason) {
        this.status = OutboxStatus.DEAD_LETTER.name();
        this.errorDetails = reason;
        this.leaseExpiresAt = null;
    }

    public int getAutoRetryCount() {
        return autoRetryCount;
    }

    public void setAutoRetryCount(int autoRetryCount) {
        this.autoRetryCount = autoRetryCount;
    }

    public Instant getNextAutoRetryAt() {
        return nextAutoRetryAt;
    }

    public void setNextAutoRetryAt(Instant nextAutoRetryAt) {
        this.nextAutoRetryAt = nextAutoRetryAt;
    }

    public boolean isAutoRetryExhausted() {
        return autoRetryExhausted;
    }

    public void setAutoRetryExhausted(boolean autoRetryExhausted) {
        this.autoRetryExhausted = autoRetryExhausted;
    }
}

