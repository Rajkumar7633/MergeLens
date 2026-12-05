package com.reviewbot.common.persistence;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface PullRequestRepository extends JpaRepository<PullRequestEntity, UUID> {
    Optional<PullRequestEntity> findByRepoAndPrNumber(String repo, long prNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PullRequestEntity p where p.repo = :repo and p.prNumber = :number")
    Optional<PullRequestEntity> findForUpdate(@Param("repo") String repo, @Param("number") long number);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PullRequestEntity p where p.id = :id")
    Optional<PullRequestEntity> findForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select p from PullRequestEntity p where p.id = (
                select r.prId from ReviewRunEntity r
                where r.id = (select d.runId from ReviewDraftEntity d where d.id = :draftId))
            """)
    Optional<PullRequestEntity> findForDraftUpdate(@Param("draftId") UUID draftId);
}
