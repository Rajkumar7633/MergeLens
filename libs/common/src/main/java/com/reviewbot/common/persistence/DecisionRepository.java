package com.reviewbot.common.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DecisionRepository extends JpaRepository<DecisionEntity, UUID> {
    List<DecisionEntity> findByRunIdOrderByCreatedAtAsc(UUID runId);

    Optional<DecisionEntity> findByDraftIdAndFencingToken(UUID draftId, long fencingToken);
}
