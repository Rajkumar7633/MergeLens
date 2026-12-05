package com.reviewbot.common.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface RepoRuleRepository extends JpaRepository<RepoRuleEntity, UUID> {
    Optional<RepoRuleEntity> findByRepo(String repo);
}
