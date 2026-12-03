package io.deltaflow.governance.repository;

import io.deltaflow.governance.domain.TenantQuotaPolicy;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TenantQuotaPolicyRepository extends JpaRepository<TenantQuotaPolicy, String> {

    List<TenantQuotaPolicy> findAllByOrderByUpdatedAtDesc();
}
