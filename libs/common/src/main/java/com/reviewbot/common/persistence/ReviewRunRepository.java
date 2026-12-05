package com.reviewbot.common.persistence;

import com.reviewbot.common.model.RunStatus;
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

public interface ReviewRunRepository extends JpaRepository<ReviewRunEntity, UUID> {
    Optional<ReviewRunEntity> findByPrIdAndHeadSha(UUID prId, String headSha);

    @Query(value = "SELECT patch FROM review_run_patches WHERE run_id = :id", nativeQuery = true)
    Optional<String> findReviewPatch(@Param("id") UUID id);

    @Modifying
    @Query(value = "INSERT INTO review_run_patches (run_id, patch) VALUES (:id, :patch) ON CONFLICT (run_id) DO NOTHING",
            nativeQuery = true)
    void saveReviewPatch(@Param("id") UUID id, @Param("patch") String patch);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ReviewRunEntity r where r.id = :id")
    Optional<ReviewRunEntity> findForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<ReviewRunEntity> findByStatusInAndDeadlineFiredFalseAndDeadlineAtBefore(
            Collection<RunStatus> statuses, Instant deadline);

    @Modifying
    @Query(value = "INSERT INTO github_review_checks (run_id) VALUES (:id) ON CONFLICT DO NOTHING", nativeQuery = true)
    void queueGithubCheck(@Param("id") UUID id);

    List<ReviewRunEntity> findTop20ByOrderByStartedAtDesc();
}
