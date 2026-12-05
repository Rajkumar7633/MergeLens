package com.reviewbot.common.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface DiffCacheRepository extends JpaRepository<DiffCacheEntity, String> {
    Optional<DiffCacheEntity> findByRepoAndHeadSha(String repo, String headSha);
}
