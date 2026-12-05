package com.reviewbot.common.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FindingRepository extends JpaRepository<FindingEntity, UUID> {
    List<FindingEntity> findByRunId(UUID runId);

    Optional<FindingEntity> findByRunIdAndFingerprint(UUID runId, String fingerprint);
}
