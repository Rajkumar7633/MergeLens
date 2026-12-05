package com.reviewbot.common.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ToolCallRepository extends JpaRepository<ToolCallEntity, UUID> {
    Optional<ToolCallEntity> findByTaskIdAndIdempotencyKey(UUID taskId, String idempotencyKey);

    List<ToolCallEntity> findByRunIdOrderByCreatedAtAsc(UUID runId);
}
