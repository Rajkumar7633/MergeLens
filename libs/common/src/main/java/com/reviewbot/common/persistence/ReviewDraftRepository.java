package com.reviewbot.common.persistence;

import com.reviewbot.common.model.DraftStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReviewDraftRepository extends JpaRepository<ReviewDraftEntity, UUID> {
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from ReviewDraftEntity d where d.id = :id")
    Optional<ReviewDraftEntity> findForDecision(@Param("id") UUID id);

    Optional<ReviewDraftEntity> findByRunId(UUID runId);

    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    Optional<ReviewDraftEntity> findByRunIdAndStatus(UUID runId, DraftStatus status);

    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select d from ReviewDraftEntity d where d.status = com.reviewbot.common.model.DraftStatus.PENDING_APPROVAL
              and d.runId in (select r.id from ReviewRunEntity r where r.prId = :prId and r.headSha <> :head)
            """)
    List<ReviewDraftEntity> findOlderPendingDrafts(@Param("prId") UUID prId, @Param("head") String head);

    List<ReviewDraftEntity> findByStatusOrderByCreatedAtDesc(DraftStatus status);

    List<ReviewDraftEntity> findAllByOrderByCreatedAtDesc();

    @Query("""
            select d from ReviewDraftEntity d, ReviewRunEntity r
            where d.runId = r.id and r.prId = :prId and r.startedAt < :started
                and d.findingSnapshot is not null
            order by r.startedAt desc, r.id desc
            """)
    List<ReviewDraftEntity> findEarlierSnapshots(@Param("prId") UUID prId, @Param("started") Instant started, Pageable page);

    @Query("""
            select d.id from ReviewDraftEntity d
            where d.status = com.reviewbot.common.model.DraftStatus.APPROVED
              and (d.postingNextAttemptAt is null or d.postingNextAttemptAt <= :now)
              and (d.postingLeaseUntil is null or d.postingLeaseUntil <= :now)
            order by d.createdAt, d.id
            """)
    List<UUID> findDuePosts(@Param("now") Instant now, Pageable page);
}
