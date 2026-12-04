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
package org.eclipse.openvsx.scanning;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.EntityManager;
import org.jobrunr.scheduling.JobRequestScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import org.eclipse.openvsx.AbstractPostgresContainerTest;
import org.eclipse.openvsx.entities.ExtensionScan;
import org.eclipse.openvsx.entities.ScanStatus;
import org.eclipse.openvsx.entities.ScannerJob;
import org.eclipse.openvsx.repositories.ScannerJobRepository;
import org.eclipse.openvsx.search.SearchUtilService;
import org.eclipse.openvsx.util.TimeUtil;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ScannerJobCompletionDbTest extends AbstractPostgresContainerTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 1, 1, 10, 0);
    private static final String EXTERNAL_ID = "ext-1";
    private static final LocalDateTime LEASE = NOW.plusMinutes(10);

    @Autowired
    ExtensionScanPersistenceService persistence;

    @Autowired
    ScannerJobRepository jobs;

    @Autowired
    EntityManager em;

    @Autowired
    PlatformTransactionManager txManager;

    @Autowired
    JdbcTemplate jdbc;

    // Same mocks as AccessTokenConcurrentWriteTest, so the cached application context is reused.
    @MockitoBean
    SearchUtilService search;

    @MockitoBean
    JobRequestScheduler scheduler;

    private final List<Long> scanIds = new ArrayList<>();

    @AfterEach
    void deleteCreatedRows() {
        for (var scanId : scanIds) {
            jdbc.update("DELETE FROM extension_threat WHERE scan_id = ?", scanId);
            jdbc.update("DELETE FROM scan_check_result WHERE scan_id = ?", scanId);
            jdbc.update("DELETE FROM scan_job WHERE scan_id = ?", Long.toString(scanId));
            jdbc.update("DELETE FROM extension_scan WHERE id = ?", scanId);
        }
    }

    @Test
    void completesTheJob_andStoresItsThreats() {
        var job = persistJob(ScannerJob.JobStatus.PROCESSING);

        var processed = persistence.completeScannerJob(job, EXTERNAL_ID, threatIn("extension/main.js"), true, NOW);

        assertNotNull(processed);
        assertEquals("COMPLETE", statusOf(job));
        assertEquals(1, threatCount(job));
    }

    @Test
    void failureWhileStoringThreats_leavesTheJobNonTerminal() {
        var job = persistJob(ScannerJob.JobStatus.PROCESSING);
        // extension_threat.rule_name is NOT NULL, so this insert fails
        var result = Scanner.Result.withThreats(
                List.of(new Scanner.Threat(null, "flagged", "HIGH", "extension/main.js")));

        assertThrows(RuntimeException.class, () -> persistence.completeScannerJob(job, EXTERNAL_ID, result, true, NOW));

        assertEquals("PROCESSING", statusOf(job));
        assertEquals(0, threatCount(job));
    }

    @Test
    void overlongScannerAndUploadValues_areStoredTruncated() {
        var job = persistJob(ScannerJob.JobStatus.PROCESSING);
        var threat = new Scanner.Threat(
                "r".repeat(300),
                "d".repeat(3000),
                "s".repeat(60),
                "extension/a.b/" + "x".repeat(2000),
                "h".repeat(200));
        var result = Scanner.Result.withThreats(List.of(threat), "m".repeat(600));

        var processed = persistence.completeScannerJob(job, EXTERNAL_ID, result, true, NOW);

        assertNotNull(processed);
        assertEquals("COMPLETE", statusOf(job));
        assertEquals(1, threatCount(job));
    }

    @Test
    void terminalJob_isNotCompleted_andStoresNothing() {
        var job = persistJob(ScannerJob.JobStatus.FAILED);

        var processed = persistence.completeScannerJob(job, EXTERNAL_ID, threatIn("extension/main.js"), true, NOW);

        assertNull(processed);
        assertEquals("FAILED", statusOf(job));
        assertEquals(0, threatCount(job));
    }

    @Test
    void resultOfAnEarlierSubmission_doesNotCompleteTheJob() {
        var job = persistJob(ScannerJob.JobStatus.PROCESSING);

        var processed = persistence.completeScannerJob(job, "ext-0", threatIn("extension/main.js"), true, NOW);

        assertNull(processed);
        assertEquals("PROCESSING", statusOf(job));
        assertEquals(0, threatCount(job));
    }

    private Scanner.Result threatIn(String filePath) {
        return Scanner.Result.withThreats(List.of(new Scanner.Threat("malware", "flagged", "HIGH", filePath)));
    }

    // ---- sync scanners and the timeout watchdog ----

    @Test
    void syncResult_completesAProcessingJob_andStoresItsThreats() {
        var job = persistSyncJob(ScannerJob.JobStatus.PROCESSING);

        var processed = persistence.completeScannerJob(job, null, threatIn("extension/main.js"), true, NOW);

        assertNotNull(processed);
        assertEquals("COMPLETE", statusOf(job));
        assertEquals(1, threatCount(job));
    }

    @Test
    void lateSyncResult_afterTheWatchdogFailedTheJob_isDiscarded() {
        var job = persistSyncJob(ScannerJob.JobStatus.PROCESSING);
        assertEquals(1, failFrom(job, ScannerJob.JobStatus.PROCESSING));

        var processed = persistence.completeScannerJob(job, null, threatIn("extension/main.js"), true, NOW);

        assertNull(processed);
        assertEquals("FAILED", statusOf(job));
        assertEquals(0, threatCount(job));
    }

    @Test
    void lateSubmission_afterTheWatchdogFailedTheJob_isDiscarded() {
        var job = persistSyncJob(ScannerJob.JobStatus.PROCESSING);
        assertEquals(1, failFrom(job, ScannerJob.JobStatus.PROCESSING));

        assertEquals(0, jobs.markSubmitted(job.getId(), NOW, "ext-2", null, NOW, NOW));
        assertEquals("FAILED", statusOf(job));
    }

    @Test
    void lateWritesOfAnEarlierAttempt_doNotTouchTheRetry() {
        var earlier = persistSyncJob(ScannerJob.JobStatus.PROCESSING);
        assertEquals(1, failFrom(earlier, ScannerJob.JobStatus.PROCESSING));
        // Real clock, so the retry's createdAt goes through the database's rounding
        assertEquals(
                1,
                jobs.resetForRetry(earlier.getId(), List.of(ScannerJob.JobStatus.FAILED), TimeUtil.getCurrentUTC()));
        assertEquals(1, jobs.claimForProcessing(earlier.getId(), NOW));
        var retry = jobs.findById(earlier.getId()).orElseThrow();

        assertNull(persistence.completeScannerJob(earlier, null, threatIn("extension/main.js"), true, NOW));
        assertEquals(0, jobs.markSubmitted(earlier.getId(), earlier.getCreatedAt(), "ext-2", null, NOW, NOW));
        assertEquals(0, jobs.markFailedBeforeSubmission(earlier.getId(), earlier.getCreatedAt(), "timeout", NOW));
        assertEquals("PROCESSING", statusOf(earlier));
        assertEquals(0, threatCount(earlier));

        assertNotNull(persistence.completeScannerJob(retry, null, Scanner.Result.clean(), true, NOW));
        assertEquals("COMPLETE", statusOf(earlier));
    }

    @Test
    void watchdogWithAStaleRead_leavesACompletedJob() {
        var job = persistSyncJob(ScannerJob.JobStatus.PROCESSING);
        assertNotNull(persistence.completeScannerJob(job, null, threatIn("extension/main.js"), true, NOW));

        assertEquals(0, failFrom(job, ScannerJob.JobStatus.PROCESSING));
        assertEquals("COMPLETE", statusOf(job));
    }

    @Test
    void staleQueuedRead_doesNotFailAClaimedJob() {
        var job = persistSyncJob(ScannerJob.JobStatus.QUEUED);
        assertEquals(1, jobs.claimForProcessing(job.getId(), NOW));

        assertEquals(0, failFrom(job, ScannerJob.JobStatus.QUEUED));
        assertEquals("PROCESSING", statusOf(job));
    }

    @Test
    void duplicateInvocation_cannotTakeOverOrFailAPolledJob() {
        var job = persistJob(ScannerJob.JobStatus.PROCESSING);

        assertEquals(0, jobs.markSubmitted(job.getId(), NOW, "ext-2", null, NOW, NOW));
        assertEquals(0, jobs.markFailedBeforeSubmission(job.getId(), NOW, "boom", NOW));
        assertEquals("PROCESSING", statusOf(job));
        assertEquals(
                EXTERNAL_ID,
                jdbc.queryForObject(
                        "SELECT external_job_id FROM scan_job WHERE id = ?",
                        String.class,
                        job.getId()));
    }

    @Test
    void readAfterAStatusUpdate_inTheSameTransaction_seesTheNewStatus() {
        var job = persistSyncJob(ScannerJob.JobStatus.PROCESSING);

        var seen = new TransactionTemplate(txManager).execute(tx -> {
            jobs.findById(job.getId()).orElseThrow();
            failFrom(job, ScannerJob.JobStatus.PROCESSING);
            return jobs.findByScanId(job.getScanId()).get(0).getStatus();
        });

        assertEquals(ScannerJob.JobStatus.FAILED, seen);
    }

    @Test
    void watchdog_doesNotFailAJobWhoseTimeoutBaselineMovedMeanwhile() {
        var read = persistSyncJob(ScannerJob.JobStatus.PROCESSING);
        // Submitted and polled again since the read: same status, later submission time
        jdbc.update("UPDATE scan_job SET updated_at = ? WHERE id = ?", NOW.plusMinutes(30), read.getId());

        assertEquals(0, timeOut(read));
        assertEquals("PROCESSING", statusOf(read));
    }

    @Test
    void watchdog_doesNotFailARetriedAndReclaimedJob() {
        var read = persistSyncJob(ScannerJob.JobStatus.PROCESSING);
        // Failed, retried and claimed again since the read: same status and claim time, new attempt
        jdbc.update("UPDATE scan_job SET created_at = ? WHERE id = ?", NOW.plusMinutes(30), read.getId());

        assertEquals(0, timeOut(read));
        assertEquals("PROCESSING", statusOf(read));
    }

    @Test
    void watchdog_failsAJobThatIsStillAsItWasRead() {
        var read = persistSyncJob(ScannerJob.JobStatus.PROCESSING);

        assertEquals(1, timeOut(read));
        assertEquals("FAILED", statusOf(read));
    }

    private int timeOut(ScannerJob job) {
        return jobs.markTimedOut(
                job.getId(),
                List.of(job.getStatus()),
                job.getCreatedAt(),
                job.getUpdatedAt(),
                "Timeout",
                NOW);
    }

    // ---- polling, recovery and admin retry ----

    @Test
    void pollState_isRecordedForTheCurrentSubmission_withoutTouchingTheSubmissionTime() {
        var job = persistJob(ScannerJob.JobStatus.SUBMITTED);

        assertEquals(1, jobs.acquirePollLease(job.getId(), EXTERNAL_ID, null, LEASE, NOW));
        assertEquals(
                1,
                jobs.updatePollState(job.getId(), EXTERNAL_ID, 3, "Poll failed: 502", LEASE, LEASE.plusMinutes(1)));

        assertEquals("PROCESSING", statusOf(job));
        assertEquals(
                3,
                jdbc.queryForObject("SELECT poll_attempts FROM scan_job WHERE id = ?", Integer.class, job.getId()));
        assertEquals(
                NOW,
                jdbc.queryForObject("SELECT updated_at FROM scan_job WHERE id = ?", LocalDateTime.class, job.getId()));
    }

    @Test
    void stalePoll_cannotTouchAFailedOrResubmittedJob() {
        var failed = persistJob(ScannerJob.JobStatus.FAILED);
        var resubmitted = persistJob(ScannerJob.JobStatus.SUBMITTED);

        assertEquals(0, jobs.updatePollState(failed.getId(), EXTERNAL_ID, 3, null, LEASE, LEASE));
        assertEquals(0, jobs.markSubmissionFailed(resubmitted.getId(), "ext-0", LEASE, "External scan failed", NOW));

        assertEquals("FAILED", statusOf(failed));
        assertEquals("SUBMITTED", statusOf(resubmitted));
    }

    @Test
    void pollLease_isHeldByOneChain_andHandedOn() {
        var job = persistJob(ScannerJob.JobStatus.SUBMITTED);
        assertEquals(1, jobs.acquirePollLease(job.getId(), EXTERNAL_ID, null, LEASE, NOW));

        // A second chain without the lease, e.g. one started by startup recovery
        assertEquals(0, jobs.acquirePollLease(job.getId(), EXTERNAL_ID, null, LEASE.plusMinutes(5), NOW));
        assertEquals(0, jobs.clearPollLease(job.getId(), LEASE.plusMinutes(5)));

        // The owning chain polls again and hands the lease on
        var inFlight = LEASE.plusMinutes(1);
        assertEquals(1, jobs.acquirePollLease(job.getId(), EXTERNAL_ID, LEASE, inFlight, NOW));
        assertEquals(1, jobs.updatePollState(job.getId(), EXTERNAL_ID, 1, null, inFlight, inFlight.plusMinutes(1)));
        assertEquals(0, jobs.updatePollState(job.getId(), EXTERNAL_ID, 2, null, inFlight, inFlight.plusMinutes(2)));
    }

    @Test
    void expiredPollLease_isTakenOver_andTheOldChainEnds() {
        var job = persistJob(ScannerJob.JobStatus.SUBMITTED);
        assertEquals(1, jobs.acquirePollLease(job.getId(), EXTERNAL_ID, null, LEASE, NOW));

        var later = LEASE.plusMinutes(1);
        assertEquals(1, jobs.acquirePollLease(job.getId(), EXTERNAL_ID, null, later.plusMinutes(10), later));

        assertEquals(0, jobs.updatePollState(job.getId(), EXTERNAL_ID, 1, null, LEASE, LEASE.plusMinutes(5)));
        assertEquals(0, jobs.clearPollLease(job.getId(), LEASE));
    }

    @Test
    void pollLease_cannotBeTakenForAnotherSubmission() {
        var job = persistJob(ScannerJob.JobStatus.SUBMITTED);

        assertEquals(0, jobs.acquirePollLease(job.getId(), "ext-0", null, LEASE, NOW));
    }

    @Test
    void submission_givesTheFirstPollTheLease() {
        var job = persistSyncJob(ScannerJob.JobStatus.PROCESSING);
        assertEquals(1, jobs.markSubmitted(job.getId(), NOW, "ext-2", null, LEASE, NOW));

        assertEquals(0, jobs.acquirePollLease(job.getId(), "ext-2", null, LEASE.plusMinutes(1), NOW));
        assertEquals(1, jobs.acquirePollLease(job.getId(), "ext-2", LEASE, LEASE.plusMinutes(1), NOW));
    }

    @Test
    void reportedFailure_failsTheJob_andRecordsTheErrorTogether() {
        var job = persistJob(ScannerJob.JobStatus.PROCESSING);

        assertEquals(1, jobs.acquirePollLease(job.getId(), EXTERNAL_ID, null, LEASE, NOW));

        assertTrue(persistence.failSubmittedScannerJob(job, EXTERNAL_ID, LEASE, "External scan failed", NOW));

        assertEquals("FAILED", statusOf(job));
        assertEquals(1, checkResultCount(job));
    }

    @Test
    void reportedFailureOfAnEarlierSubmission_recordsNothing() {
        var job = persistJob(ScannerJob.JobStatus.PROCESSING);

        assertFalse(persistence.failSubmittedScannerJob(job, "ext-0", LEASE, "External scan failed", NOW));

        assertEquals("PROCESSING", statusOf(job));
        assertEquals(0, checkResultCount(job));
    }

    @Test
    void reportedFailureOfASupersededPollChain_recordsNothing() {
        var job = persistJob(ScannerJob.JobStatus.PROCESSING);
        assertEquals(1, jobs.acquirePollLease(job.getId(), EXTERNAL_ID, null, LEASE, NOW));
        // The lease expired during the old chain's HTTP call and a new chain took it over
        var later = LEASE.plusMinutes(1);
        assertEquals(1, jobs.acquirePollLease(job.getId(), EXTERNAL_ID, null, later.plusMinutes(10), later));

        assertFalse(persistence.failSubmittedScannerJob(job, EXTERNAL_ID, LEASE, "External scan failed", NOW));

        assertEquals("PROCESSING", statusOf(job));
        assertEquals(0, checkResultCount(job));
    }

    private int checkResultCount(ScannerJob job) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM scan_check_result WHERE scan_id = ?",
                Integer.class,
                Long.parseLong(job.getScanId()));
    }

    @Test
    void adminRetry_dropsTheThreatsOfTheFailedAttempt() {
        var job = persistJob(ScannerJob.JobStatus.PROCESSING);
        assertNotNull(persistence.completeScannerJob(job, EXTERNAL_ID, threatIn("extension/main.js"), true, NOW));
        // A job whose threats were left behind when it was failed, as the earlier race could do
        jdbc.update("UPDATE scan_job SET status = 'FAILED' WHERE id = ?", job.getId());
        var scan = em.find(ExtensionScan.class, Long.parseLong(job.getScanId()));
        scan.setStatus(ScanStatus.ERRORED);

        assertTrue(persistence.resetJobForRetry(scan, job));

        assertEquals("QUEUED", statusOf(job));
        assertEquals(0, threatCount(job));
    }

    @Test
    void startupRequeue_leavesAJobThatCompletedMeanwhile() {
        var job = persistSyncJob(ScannerJob.JobStatus.PROCESSING);
        assertNotNull(persistence.completeScannerJob(job, null, threatIn("extension/main.js"), true, NOW));

        assertEquals(0, jobs.requeueProcessing(job.getId(), NOW));
        assertEquals(0, jobs.markRemoved(job.getId(), List.of(ScannerJob.JobStatus.PROCESSING), "removed", NOW));
        assertEquals("COMPLETE", statusOf(job));
    }

    @Test
    void lateWritesOfAnInvocation_doNotTouchTheAttemptStartupRecoveryRequeued() {
        var original = persistSyncJob(ScannerJob.JobStatus.PROCESSING);
        // Real clock, so the new attempt's createdAt goes through the database's rounding
        assertEquals(1, jobs.requeueProcessing(original.getId(), TimeUtil.getCurrentUTC()));
        assertEquals(1, jobs.claimForProcessing(original.getId(), NOW));
        var requeued = jobs.findById(original.getId()).orElseThrow();

        assertNull(persistence.completeScannerJob(original, null, threatIn("extension/main.js"), true, NOW));
        assertEquals(0, jobs.markFailedBeforeSubmission(original.getId(), original.getCreatedAt(), "timeout", NOW));
        assertEquals("PROCESSING", statusOf(original));

        assertNotNull(persistence.completeScannerJob(requeued, null, Scanner.Result.clean(), true, NOW));
        assertEquals("COMPLETE", statusOf(original));
    }

    @Test
    void stuckQueuedJob_isFlaggedForRecoveryOnlyOnce() {
        var job = persistSyncJob(ScannerJob.JobStatus.QUEUED);

        assertEquals(1, jobs.markRecoveryInProgress(job.getId(), NOW));
        assertEquals(0, jobs.markRecoveryInProgress(job.getId(), NOW));
    }

    @Test
    void adminRetry_resetsTheJobOnce_andLosesAgainstAConcurrentReset() {
        var job = persistJob(ScannerJob.JobStatus.FAILED);

        assertEquals(1, jobs.resetForRetry(job.getId(), List.of(ScannerJob.JobStatus.FAILED), NOW));
        assertEquals(0, jobs.resetForRetry(job.getId(), List.of(ScannerJob.JobStatus.FAILED), NOW));

        assertEquals("QUEUED", statusOf(job));
        assertNull(jdbc.queryForObject("SELECT external_job_id FROM scan_job WHERE id = ?", String.class, job.getId()));
    }

    private int failFrom(ScannerJob job, ScannerJob.JobStatus observed) {
        return jobs.markFailed(job.getId(), List.of(observed), "Timeout", NOW);
    }

    private ScannerJob persistSyncJob(ScannerJob.JobStatus status) {
        return persistJob(status, null);
    }

    private ScannerJob persistJob(ScannerJob.JobStatus status) {
        return persistJob(status, EXTERNAL_ID);
    }

    private ScannerJob persistJob(ScannerJob.JobStatus status, String externalJobId) {
        return new TransactionTemplate(txManager).execute(tx -> {
            var scan = new ExtensionScan();
            scan.setNamespaceName("completion-ns");
            scan.setExtensionName("completion-ext");
            scan.setExtensionVersion("1.0.0");
            scan.setTargetPlatform("universal");
            scan.setUniversalTargetPlatform(true);
            scan.setPublisher("completion-publisher");
            scan.setStartedAt(NOW);
            scan.setStatus(ScanStatus.SCANNING);
            em.persist(scan);
            scanIds.add(scan.getId());

            var job = new ScannerJob();
            job.setScanId(Long.toString(scan.getId()));
            job.setScannerType("argus");
            job.setExtensionVersionId(1);
            job.setStatus(status);
            job.setExternalJobId(externalJobId);
            job.setCreatedAt(NOW);
            job.setUpdatedAt(NOW);
            em.persist(job);
            return job;
        });
    }

    private String statusOf(ScannerJob job) {
        return jdbc.queryForObject("SELECT status FROM scan_job WHERE id = ?", String.class, job.getId());
    }

    private int threatCount(ScannerJob job) {
        return jdbc
                .queryForObject("SELECT count(*) FROM extension_threat WHERE job_id = ?", Integer.class, job.getId());
    }
}
