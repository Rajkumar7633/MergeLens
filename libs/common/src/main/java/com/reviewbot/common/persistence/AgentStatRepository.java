package com.reviewbot.common.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AgentStatRepository extends JpaRepository<AgentStatEntity, UUID> {
    Optional<AgentStatEntity> findByRepoAndAgentAndCategory(String repo, String agent, String category);

    List<AgentStatEntity> findByRepo(String repo);
}
