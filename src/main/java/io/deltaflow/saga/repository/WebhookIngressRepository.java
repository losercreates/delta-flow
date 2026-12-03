package io.deltaflow.saga.repository;

import io.deltaflow.saga.domain.WebhookIngressRecord;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface WebhookIngressRepository extends JpaRepository<WebhookIngressRecord, UUID> {

    Optional<WebhookIngressRecord> findByTenantIdAndIdempotencyKey(String tenantId, String idempotencyKey);

    List<WebhookIngressRecord> findBySagaIdOrderByCreatedAtAsc(UUID sagaId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2")})
    @Query("""
        SELECT w FROM WebhookIngressRecord w
        WHERE w.status = 'FAILED'
          AND w.payloadJson IS NOT NULL
          AND w.autoRetryExhausted = FALSE
          AND (w.nextAutoRetryAt IS NULL OR w.nextAutoRetryAt <= :now)
        ORDER BY w.createdAt ASC
    """)
    List<WebhookIngressRecord> findDueFailedWebhooksForUpdate(@Param("now") Instant now, Pageable pageable);

    long countByStatusAndPayloadJsonIsNotNullAndAutoRetryExhaustedFalse(String status);
}
