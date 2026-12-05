package com.reviewbot.common.persistence;

import com.reviewbot.common.model.TaskStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AgentTaskRepository extends JpaRepository<AgentTaskEntity, UUID> {
    List<AgentTaskEntity> findByRunId(UUID runId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from AgentTaskEntity t where t.id = :id")
    Optional<AgentTaskEntity> findForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<AgentTaskEntity> findByRunIdAndAgentAndStatusIn(UUID runId, String agent, Collection<TaskStatus> statuses);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<AgentTaskEntity> findByRunIdAndStatusIn(UUID runId, Collection<TaskStatus> statuses);

    long countByRunIdAndStatusIn(UUID runId, Collection<TaskStatus> statuses);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update AgentTaskEntity t
               set t.status = com.reviewbot.common.model.TaskStatus.RUNNING,
                   t.leaseOwner = :owner,
                   t.leaseUntil = :until,
                   t.updatedAt = :now
             where t.id = :id
               and t.status in (com.reviewbot.common.model.TaskStatus.PENDING, com.reviewbot.common.model.TaskStatus.RUNNING)
               and (t.leaseUntil is null or t.leaseUntil < :now or t.leaseOwner = :owner)
            """)
    int acquireLease(@Param("id") UUID id, @Param("owner") String owner,
                     @Param("until") Instant until, @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update AgentTaskEntity t
               set t.leaseUntil = :until, t.updatedAt = :now
             where t.id = :id and t.leaseOwner = :owner
            """)
    int renewLease(@Param("id") UUID id, @Param("owner") String owner,
                   @Param("until") Instant until, @Param("now") Instant now);
}
