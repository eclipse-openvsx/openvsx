/******************************************************************************
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 *****************************************************************************/
package org.eclipse.openvsx.repositories;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import org.eclipse.openvsx.entities.ScannerJob;

/**
 * Repository for ScanJob entities.
 *
 * Provides database access for scan job operations.
 * Used by the scanning service and polling service.
 */
public interface ScannerJobRepository extends Repository<ScannerJob, Long> {

    /**
     * Save a scan job.
     */
    ScannerJob save(ScannerJob scanJob);

    /**
     * Find a scan job by ID.
     */
    Optional<ScannerJob> findById(Long id);

    /**
     * Find all scan jobs for a specific scan ID.
     *
     * Used to check if all jobs for an extension scan are complete.
     *
     * @param scanId The scan ID that groups related jobs
     * @return List of all jobs with the given scan ID
     */
    List<ScannerJob> findByScanId(String scanId);

    /**
     * Find scan jobs by status.
     *
     * Used by recovery monitor to find async jobs.
     */
    List<ScannerJob> findByStatusIn(List<ScannerJob.JobStatus> statuses);

    /**
     * Find all scan jobs for a specific extension version.
     *
     * @param extensionVersionId The extension version ID
     * @return List of all jobs for the extension version
     */
    List<ScannerJob> findByExtensionVersionId(Long extensionVersionId);

    /**
     * Find a specific scan job by scan ID and scanner type.
     *
     * This is used to avoid creating duplicate jobs during JobRunr retries.
     * When a JobRunr job retries, we want to update the same ScanJob record
     * rather than creating a new one.
     */
    Optional<ScannerJob> findByScanIdAndScannerType(String scanId, String scannerType);

    /**
     * Count jobs matching any of the given statuses for a scanner type.
     */
    long countByStatusInAndScannerType(java.util.List<ScannerJob.JobStatus> statuses, String scannerType);

    /**
     * Atomically transition a job from QUEUED to PROCESSING.
     * Returns 1 if claimed, 0 if the job was already claimed by another worker.
     * The WHERE status='QUEUED' guard prevents double-processing across pods.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'PROCESSING', j.recoveryInProgress = false, "
                + "j.updatedAt = :now WHERE j.id = :id AND j.status = 'QUEUED'"
    )
    int claimForProcessing(@Param("id") long id, @Param("now") LocalDateTime now);

    /**
     * Atomically mark a job COMPLETE while it is not terminal and still belongs to the given submission.
     * Returns 1 if marked, 0 if the job is gone, already terminal (e.g. failed by the timeout watchdog),
     * or was reset or resubmitted since that submission.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'COMPLETE', j.errorMessage = null, j.pollLeaseUntil = null, "
                + "j.updatedAt = :now WHERE j.id = :id AND j.externalJobId = :externalJobId "
                + "AND j.status IN ('QUEUED', 'PROCESSING', 'SUBMITTED')"
    )
    int markComplete(
            @Param("id") long id,
            @Param("externalJobId") String externalJobId,
            @Param("now") LocalDateTime now
    );

    /**
     * Atomically mark a sync job COMPLETE while it is still PROCESSING in the attempt identified by createdAt,
     * which an admin retry resets.
     * Returns 0 if the job is gone or moved on meanwhile (e.g. failed by the timeout watchdog, or retried).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'COMPLETE', j.errorMessage = null, j.pollLeaseUntil = null, "
                + "j.updatedAt = :now WHERE j.id = :id AND j.createdAt = :createdAt "
                + "AND j.status = 'PROCESSING' AND j.externalJobId IS NULL"
    )
    int markSyncComplete(
            @Param("id") long id,
            @Param("createdAt") LocalDateTime createdAt,
            @Param("now") LocalDateTime now
    );

    /**
     * Atomically mark a job SUBMITTED to an external scanner while it is still PROCESSING and unsubmitted
     * in the attempt identified by createdAt.
     * Returns 0 if the job is gone, moved on, retried, or was already submitted by another invocation.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'SUBMITTED', j.externalJobId = :externalJobId, "
                + "j.fileHashesJson = :fileHashesJson, j.pollLeaseUntil = :pollLease, j.updatedAt = :now "
                + "WHERE j.id = :id AND j.createdAt = :createdAt AND j.status = 'PROCESSING' AND j.externalJobId IS NULL"
    )
    int markSubmitted(
            @Param("id") long id,
            @Param("createdAt") LocalDateTime createdAt,
            @Param("externalJobId") String externalJobId,
            @Param("fileHashesJson") String fileHashesJson,
            @Param("pollLease") LocalDateTime pollLease,
            @Param("now") LocalDateTime now
    );

    /**
     * Atomically mark a job FAILED while it is still in one of the statuses the caller observed.
     * Returns 0 if the job is gone or moved on meanwhile.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'FAILED', j.errorMessage = :errorMessage, j.pollLeaseUntil = null, "
                + "j.updatedAt = :now WHERE j.id = :id AND j.status IN :from"
    )
    int markFailed(
            @Param("id") long id,
            @Param("from") Collection<ScannerJob.JobStatus> from,
            @Param("errorMessage") String errorMessage,
            @Param("now") LocalDateTime now
    );

    /**
     * Atomically fail a job the watchdog found timed out, while it is still in the status and timestamps it read.
     * createdAt and updatedAt are the timeout baselines; a claim, submission or retry changes one of them.
     * Returns 0 if the job is gone or moved on meanwhile.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'FAILED', j.errorMessage = :errorMessage, j.pollLeaseUntil = null, "
                + "j.updatedAt = :now WHERE j.id = :id AND j.status IN :from "
                + "AND j.createdAt = :createdAt AND j.updatedAt = :updatedAt"
    )
    int markTimedOut(
            @Param("id") long id,
            @Param("from") Collection<ScannerJob.JobStatus> from,
            @Param("createdAt") LocalDateTime createdAt,
            @Param("updatedAt") LocalDateTime updatedAt,
            @Param("errorMessage") String errorMessage,
            @Param("now") LocalDateTime now
    );

    /**
     * Atomically fail a polled job while it still belongs to the given submission and the polling chain still
     * holds its lease.
     * Returns 0 if the job is gone, terminal, reset or resubmitted, or another chain took over polling.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'FAILED', j.errorMessage = :errorMessage, j.pollLeaseUntil = null, "
                + "j.updatedAt = :now WHERE j.id = :id AND j.externalJobId = :externalJobId "
                + "AND j.status IN ('SUBMITTED', 'PROCESSING') AND j.pollLeaseUntil = :lease"
    )
    int markSubmissionFailed(
            @Param("id") long id,
            @Param("externalJobId") String externalJobId,
            @Param("lease") LocalDateTime lease,
            @Param("errorMessage") String errorMessage,
            @Param("now") LocalDateTime now
    );

    /**
     * Atomically mark a job FAILED while it is still PROCESSING and not yet submitted to an external scanner,
     * in the attempt identified by createdAt.
     * Returns 0 if the job is gone, moved on, retried, or is being polled for a submission.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'FAILED', j.errorMessage = :errorMessage, j.pollLeaseUntil = null, "
                + "j.updatedAt = :now WHERE j.id = :id AND j.createdAt = :createdAt "
                + "AND j.status = 'PROCESSING' AND j.externalJobId IS NULL"
    )
    int markFailedBeforeSubmission(
            @Param("id") long id,
            @Param("createdAt") LocalDateTime createdAt,
            @Param("errorMessage") String errorMessage,
            @Param("now") LocalDateTime now
    );

    /**
     * Atomically record another poll of a job while it still belongs to the given submission and the polling chain
     * still holds its lease, and hand the lease on to the next poll.
     * Leaves updatedAt alone, since it holds the submission time used for timeouts.
     * Returns 0 if the job is gone, terminal, reset or resubmitted, or another chain took over polling.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'PROCESSING', j.pollAttempts = :pollAttempts, "
                + "j.errorMessage = :errorMessage, j.pollLeaseUntil = :nextLease "
                + "WHERE j.id = :id AND j.externalJobId = :externalJobId AND j.status IN ('SUBMITTED', 'PROCESSING') "
                + "AND j.pollLeaseUntil = :lease"
    )
    int updatePollState(
            @Param("id") long id,
            @Param("externalJobId") String externalJobId,
            @Param("pollAttempts") int pollAttempts,
            @Param("errorMessage") String errorMessage,
            @Param("lease") LocalDateTime lease,
            @Param("nextLease") LocalDateTime nextLease
    );

    /**
     * Atomically take a job's poll lease for a polling chain: while the job is polled for the given submission and
     * the lease is free, expired, or already the chain's own (pass null for a chain that owns none).
     * Returns 0 if another chain holds the lease, or the job is gone, terminal, reset or resubmitted.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.pollLeaseUntil = :newLease "
                + "WHERE j.id = :id AND j.externalJobId = :externalJobId AND j.status IN ('SUBMITTED', 'PROCESSING') "
                + "AND (j.pollLeaseUntil IS NULL OR j.pollLeaseUntil < :now OR j.pollLeaseUntil = :ownLease)"
    )
    int acquirePollLease(
            @Param("id") long id,
            @Param("externalJobId") String externalJobId,
            @Param("ownLease")
            @Nullable LocalDateTime ownLease,
            @Param("newLease") LocalDateTime newLease,
            @Param("now") LocalDateTime now
    );

    /**
     * Release a poll lease the caller holds. Touches no other column, so it cannot undo a concurrent status change,
     * and leaves a lease another chain took over alone.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("UPDATE ScannerJob j SET j.pollLeaseUntil = null WHERE j.id = :id AND j.pollLeaseUntil = :lease")
    int clearPollLease(@Param("id") long id, @Param("lease") LocalDateTime lease);

    /**
     * Atomically mark a job REMOVED while it is still in one of the statuses the caller observed.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'REMOVED', j.errorMessage = :errorMessage, j.updatedAt = :now "
                + "WHERE j.id = :id AND j.status IN :from"
    )
    int markRemoved(
            @Param("id") long id,
            @Param("from") Collection<ScannerJob.JobStatus> from,
            @Param("errorMessage") String errorMessage,
            @Param("now") LocalDateTime now
    );

    /**
     * Atomically move a sync job left PROCESSING (e.g. by a restart) back to QUEUED as a new attempt.
     * Resetting createdAt keeps a late write of the original invocation, possibly still running on another
     * instance, from completing or failing the new attempt.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'QUEUED', j.recoveryInProgress = false, "
                + "j.createdAt = :now, j.updatedAt = :now WHERE j.id = :id AND j.status = 'PROCESSING'"
    )
    int requeueProcessing(@Param("id") long id, @Param("now") LocalDateTime now);

    /**
     * Atomically flag a QUEUED job as being recovered, unless another recovery already flagged it.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.recoveryInProgress = true, j.updatedAt = :now "
                + "WHERE j.id = :id AND j.status = 'QUEUED' AND j.recoveryInProgress = false"
    )
    int markRecoveryInProgress(@Param("id") long id, @Param("now") LocalDateTime now);

    /**
     * Atomically reset a job for an admin retry while it is still in one of the statuses the caller observed.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query(
        "UPDATE ScannerJob j SET j.status = 'QUEUED', j.errorMessage = null, j.externalJobId = null, "
                + "j.pollAttempts = 0, j.pollLeaseUntil = null, j.recoveryInProgress = false, "
                + "j.createdAt = :now, j.updatedAt = :now WHERE j.id = :id AND j.status IN :from"
    )
    int resetForRetry(
            @Param("id") long id,
            @Param("from") Collection<ScannerJob.JobStatus> from,
            @Param("now") LocalDateTime now
    );

    /**
     * Find QUEUED jobs for a scanner type, ordered oldest first.
     * Used by the concurrency dispatcher to pick jobs in FIFO order.
     * Pass Pageable to limit results to the number of available slots.
     */
    List<ScannerJob> findByScannerTypeAndStatusOrderByCreatedAtAsc(
            String scannerType,
            ScannerJob.JobStatus status,
            Pageable pageable
    );

    /**
     * Find scan jobs by status that were created before a certain time.
     *
     * Used by the recovery service to find jobs stuck in QUEUED status.
     */
    List<ScannerJob> findByStatusAndCreatedAtBefore(ScannerJob.JobStatus status, LocalDateTime threshold);

    /**
     * Delete all scan jobs for a specific extension version.
     *
     * Used when deleting an extension to clean up orphaned scan jobs.
     */
    void deleteByExtensionVersionId(Long extensionVersionId);

}
