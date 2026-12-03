package io.deltaflow.governance.repository;

import io.deltaflow.governance.domain.ReplaySchedulerState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ReplaySchedulerStateRepository extends JpaRepository<ReplaySchedulerState, String> {
}
