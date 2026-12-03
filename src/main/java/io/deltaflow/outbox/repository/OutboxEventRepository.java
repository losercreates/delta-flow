package io.deltaflow.outbox.repository;

import io.deltaflow.outbox.domain.OutboxEvent;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2")})
    @Query("""
        SELECT o FROM OutboxEvent o 
        WHERE o.status = 'PENDING' 
        ORDER BY o.createdAt ASC
    """)
    List<OutboxEvent> findPendingForUpdate(Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2")})
    @Query("""
        SELECT o FROM OutboxEvent o 
        WHERE o.status = 'IN_FLIGHT' AND o.leaseExpiresAt < :now 
        ORDER BY o.leaseExpiresAt ASC
    """)
    List<OutboxEvent> findExpiredInFlightForUpdate(@Param("now") java.time.Instant now, Pageable pageable);

    List<OutboxEvent> findByStatusOrderByCreatedAtAsc(String status, Pageable pageable);

    List<OutboxEvent> findByAggregateTypeAndAggregateIdOrderByCreatedAtAsc(String aggregateType, String aggregateId);

    long countByStatus(String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints({@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2")})
    @Query("""
        SELECT o FROM OutboxEvent o
        WHERE o.status = 'DEAD_LETTER'
          AND o.autoRetryExhausted = FALSE
          AND (o.nextAutoRetryAt IS NULL OR o.nextAutoRetryAt <= :now)
        ORDER BY o.createdAt ASC
    """)
    List<OutboxEvent> findDueDeadLettersForUpdate(@Param("now") java.time.Instant now, Pageable pageable);

    long countByStatusAndAutoRetryExhaustedFalse(String status);
}

