package io.deltaflow.governance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * Cluster-shared operational state controlling automated Dead-Letter and Webhook replay scheduling.
 */
@Entity
@Table(name = "replay_scheduler_state")
public class ReplaySchedulerState {

    public static final String DEFAULT_SCHEDULER_ID = "dlq-auto-replay";

    @Id
    @Column(name = "scheduler_id", length = 64, nullable = false)
    private String schedulerId = DEFAULT_SCHEDULER_ID;

    @Column(name = "paused", nullable = false)
    private boolean paused = false;

    @Column(name = "paused_by", length = 128)
    private String pausedBy;

    @Column(name = "pause_reason", length = 512)
    private String pauseReason;

    @Column(name = "paused_at")
    private Instant pausedAt;

    @Column(name = "total_auto_replayed", nullable = false)
    private long totalAutoReplayed = 0L;

    @Column(name = "total_exhausted", nullable = false)
    private long totalExhausted = 0L;

    @Column(name = "last_run_at")
    private Instant lastRunAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public ReplaySchedulerState() {
    }

    public ReplaySchedulerState(String schedulerId) {
        this.schedulerId = schedulerId;
        this.updatedAt = Instant.now();
    }

    public String getSchedulerId() {
        return schedulerId;
    }

    public void setSchedulerId(String schedulerId) {
        this.schedulerId = schedulerId;
    }

    public boolean isPaused() {
        return paused;
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    public String getPausedBy() {
        return pausedBy;
    }

    public void setPausedBy(String pausedBy) {
        this.pausedBy = pausedBy;
    }

    public String getPauseReason() {
        return pauseReason;
    }

    public void setPauseReason(String pauseReason) {
        this.pauseReason = pauseReason;
    }

    public Instant getPausedAt() {
        return pausedAt;
    }

    public void setPausedAt(Instant pausedAt) {
        this.pausedAt = pausedAt;
    }

    public long getTotalAutoReplayed() {
        return totalAutoReplayed;
    }

    public void setTotalAutoReplayed(long totalAutoReplayed) {
        this.totalAutoReplayed = totalAutoReplayed;
    }

    public long getTotalExhausted() {
        return totalExhausted;
    }

    public void setTotalExhausted(long totalExhausted) {
        this.totalExhausted = totalExhausted;
    }

    public Instant getLastRunAt() {
        return lastRunAt;
    }

    public void setLastRunAt(Instant lastRunAt) {
        this.lastRunAt = lastRunAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
