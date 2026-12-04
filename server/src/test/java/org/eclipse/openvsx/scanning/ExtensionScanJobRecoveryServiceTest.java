/******************************************************************************
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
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

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import javax.sql.DataSource;

import org.jobrunr.scheduling.JobRequestScheduler;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.util.Streamable;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import org.eclipse.openvsx.AbstractPostgresContainerTest;
import org.eclipse.openvsx.ExtensionService;
import org.eclipse.openvsx.entities.ScannerJob;
import org.eclipse.openvsx.publish.PublishExtensionVersionService;
import org.eclipse.openvsx.repositories.RepositoryService;
import org.eclipse.openvsx.repositories.ScannerJobRepository;
import org.eclipse.openvsx.util.TimeUtil;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@code recoverOnStartup()} fires independently in every instance's own JVM on
 * {@code ApplicationReadyEvent}. With multiple pods (e.g. mid rolling-update) several can start within
 * the same window and each would otherwise run the whole recovery pass redundantly - not just noisy
 * duplicate logging, but genuinely duplicate work for the parts that are not idempotent across
 * instances (re-enqueueing the same stuck job twice submits it for scanning twice). These tests cover
 * both halves of the fix: the advisory lock's actual mutual-exclusion semantics against real Postgres
 * connections, and that {@code recoverOnStartup()} correctly skips/proceeds based on it.
 * <p>
 * The service under test is constructed by hand from plain Mockito mocks ({@link #newService}) rather
 * than autowired, and the tests exercise the advisory lock through {@link #dataSource} directly - the
 * only real Spring bean this needs is a {@code DataSource}. A bare {@code @SpringBootTest} would still
 * boot the entire {@code RegistryApplication} regardless (every Spring Data JPA repository, JobRunr,
 * the web layer, and more), so this uses a minimal context that imports just that.
 */
@ExtendWith(MockitoExtension.class)
@SpringBootTest(
    classes = ExtensionScanJobRecoveryServiceTest.DataSourceOnlyTestConfig.class,
    webEnvironment = SpringBootTest.WebEnvironment.NONE
)
class ExtensionScanJobRecoveryServiceTest extends AbstractPostgresContainerTest {

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(DataSourceAutoConfiguration.class)
    static class DataSourceOnlyTestConfig {
    }

    @Autowired
    DataSource dataSource;

    @Mock
    ScannerJobRepository scanJobRepository;
    @Mock
    ScannerRegistry scannerRegistry;
    @Mock
    RepositoryService repositories;
    @Mock
    ExtensionScanPersistenceService persistenceService;
    @Mock
    ExtensionScanService scanService;
    @Mock
    ExtensionScanCompletionService completionService;
    @Mock
    PublishCheckRunner publishCheckRunner;
    @Mock
    PublishExtensionVersionService publishService;
    @Mock
    ExtensionService extensionService;
    @Mock
    JobRequestScheduler jobScheduler;
    @Mock
    DSLContext dsl;

    private ExtensionScanJobRecoveryService newService(DSLContext dslContext) {
        return new ExtensionScanJobRecoveryService(
                scanJobRepository,
                scannerRegistry,
                repositories,
                persistenceService,
                scanService,
                completionService,
                publishCheckRunner,
                publishService,
                extensionService,
                jobScheduler,
                dslContext);
    }

    // Proves the actual Postgres mechanism recoverOnStartup() relies on: two separate connections
    // (standing in for two pods) contend for the same key, the second fails while the first's
    // transaction is still open, and the lock becomes available again the instant the first commits -
    // with no explicit unlock call anywhere.
    @Test
    void tryAcquireRecoveryLock_isMutuallyExclusiveAcrossConnectionsAndReleasedOnCommit() throws Exception {
        try (var conn1 = dataSource.getConnection(); var conn2 = dataSource.getConnection()) {
            conn1.setAutoCommit(false);
            conn2.setAutoCommit(false);

            var service1 = newService(DSL.using(conn1, SQLDialect.POSTGRES));
            var service2 = newService(DSL.using(conn2, SQLDialect.POSTGRES));

            assertThat(service1.tryAcquireRecoveryLock())
                    .as("first connection acquires the lock")
                    .isTrue();
            assertThat(service2.tryAcquireRecoveryLock())
                    .as("second connection must not acquire it while the first transaction is open")
                    .isFalse();

            conn1.commit();

            assertThat(service2.tryAcquireRecoveryLock())
                    .as("lock is released automatically once the holder's transaction commits")
                    .isTrue();

            conn2.commit();
        }
    }

    @Test
    void recoverOnStartup_skipsRecoveryWhenAnotherInstanceHoldsTheLock() {
        var service = Mockito.spy(newService(dsl));
        when(scanService.isEnabled()).thenReturn(true);
        doReturn(false).when(service).tryAcquireRecoveryLock();

        service.recoverOnStartup();

        verifyNoInteractions(scanJobRepository, repositories, persistenceService, completionService);
    }

    @Test
    void recoverOnStartup_runsRecoveryWhenLockIsAcquired() {
        var service = Mockito.spy(newService(dsl));
        when(scanService.isEnabled()).thenReturn(true);
        doReturn(true).when(service).tryAcquireRecoveryLock();
        // Nothing to recover in any state - just proving the recovery pass actually ran.
        when(repositories.findExtensionScansByStatus(ArgumentMatchers.any())).thenReturn(Streamable.empty());

        service.recoverOnStartup();

        // recoverPendingJobs() is the first thing a successful acquisition leads to.
        verify(scanJobRepository).findByStatusIn(ArgumentMatchers.anyList());
    }

    @Test
    void recoverOnStartup_doesNotEvenCheckTheLockWhenScanningIsDisabled() {
        var service = Mockito.spy(newService(dsl));
        when(scanService.isEnabled()).thenReturn(false);

        service.recoverOnStartup();

        verify(service, never()).tryAcquireRecoveryLock();
    }

    private ExtensionScanJobRecoveryService startupWithAsyncJob() {
        var service = Mockito.spy(newService(dsl));
        when(scanService.isEnabled()).thenReturn(true);
        doReturn(true).when(service).tryAcquireRecoveryLock();
        when(repositories.findExtensionScansByStatus(ArgumentMatchers.any())).thenReturn(Streamable.empty());
        var job = new ScannerJob();
        job.setId(3);
        job.setScanId("scan");
        job.setScannerType("argus");
        job.setExternalJobId("ext");
        job.setStatus(ScannerJob.JobStatus.SUBMITTED);
        when(scanJobRepository.findByStatusIn(any())).thenReturn(List.of(job));
        var scanner = Mockito.mock(Scanner.class);
        when(scanner.isAsync()).thenReturn(true);
        when(scannerRegistry.getScanner("argus")).thenReturn(scanner);
        return service;
    }

    @Test
    void recoverOnStartup_leavesAnAsyncJobWithALivePollChain() {
        var service = startupWithAsyncJob();
        when(scanJobRepository.acquirePollLease(eq(3L), eq("ext"), isNull(), any(), any())).thenReturn(0);

        service.recoverOnStartup();

        verify(jobScheduler, never()).schedule(any(Instant.class), any(ScannerPollRequest.class));
    }

    @Test
    void recoverOnStartup_startsANewPollChain_withTheLeaseItTook() {
        var service = startupWithAsyncJob();
        when(scanJobRepository.acquirePollLease(eq(3L), eq("ext"), isNull(), any(), any())).thenReturn(1);

        service.recoverOnStartup();

        var lease = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(scanJobRepository).acquirePollLease(eq(3L), eq("ext"), isNull(), lease.capture(), any());
        var request = ArgumentCaptor.forClass(ScannerPollRequest.class);
        verify(jobScheduler).schedule(any(Instant.class), request.capture());
        assertThat(ScannerPollRequest.leaseOf(request.getValue())).isEqualTo(lease.getValue());
    }

    @Test
    void recoverOnStartup_schedulesARestartedPollOnlyAfterTheLeaseCommits() {
        var service = startupWithAsyncJob();
        when(scanJobRepository.acquirePollLease(eq(3L), eq("ext"), isNull(), any(), any())).thenReturn(1);

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.recoverOnStartup();
            verifyNoInteractions(jobScheduler);

            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(jobScheduler).schedule(any(Instant.class), any(ScannerPollRequest.class));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private void asyncJobWithinItsTimeout() {
        var job = new ScannerJob();
        job.setId(4);
        job.setScanId("scan");
        job.setScannerType("argus");
        job.setExternalJobId("ext");
        job.setStatus(ScannerJob.JobStatus.PROCESSING);
        job.setCreatedAt(TimeUtil.getCurrentUTC().minusMinutes(5));
        job.setUpdatedAt(TimeUtil.getCurrentUTC().minusMinutes(5));
        var scanner = Mockito.mock(Scanner.class);
        when(scanner.isAsync()).thenReturn(true);
        when(scanner.getTimeoutMinutes()).thenReturn(60);
        when(scannerRegistry.getScanner("argus")).thenReturn(scanner);
        when(scanJobRepository.findByStatusIn(any())).thenReturn(List.of(job));
    }

    @Test
    void watchdog_leavesAPollingChainThatHoldsItsLease() throws Exception {
        asyncJobWithinItsTimeout();
        when(scanJobRepository.acquirePollLease(eq(4L), eq("ext"), isNull(), any(), any())).thenReturn(0);

        newService(dsl).run(null);

        verify(jobScheduler, never()).schedule(any(Instant.class), any(ScannerPollRequest.class));
    }

    @Test
    void watchdog_restartsPolling_whenTheLeaseExpiredWithoutAChain() throws Exception {
        asyncJobWithinItsTimeout();
        when(scanJobRepository.acquirePollLease(eq(4L), eq("ext"), isNull(), any(), any())).thenReturn(1);

        newService(dsl).run(null);

        var lease = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(scanJobRepository).acquirePollLease(eq(4L), eq("ext"), isNull(), lease.capture(), any());
        var request = ArgumentCaptor.forClass(ScannerPollRequest.class);
        verify(jobScheduler).schedule(any(Instant.class), request.capture());
        assertThat(ScannerPollRequest.leaseOf(request.getValue())).isEqualTo(lease.getValue());
    }

    @Test
    void recoverOnStartup_enqueuesARequeuedJobOnlyAfterItsTransactionCommits() {
        var service = Mockito.spy(newService(dsl));
        when(scanService.isEnabled()).thenReturn(true);
        doReturn(true).when(service).tryAcquireRecoveryLock();
        when(repositories.findExtensionScansByStatus(ArgumentMatchers.any())).thenReturn(Streamable.empty());
        var job = new ScannerJob();
        job.setId(5);
        job.setScanId("scan");
        job.setScannerType("clamav");
        job.setStatus(ScannerJob.JobStatus.PROCESSING);
        when(scanJobRepository.findByStatusIn(any())).thenReturn(List.of(job));
        when(scannerRegistry.getScanner("clamav")).thenReturn(Mockito.mock(Scanner.class));
        when(scanJobRepository.requeueProcessing(eq(5L), any())).thenReturn(1);

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.recoverOnStartup();
            verifyNoInteractions(jobScheduler);

            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(jobScheduler).enqueue(any(ScannerInvocationRequest.class));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private ScannerJob timedOutJob() {
        var job = new ScannerJob();
        job.setId(1);
        job.setScanId("scan");
        job.setScannerType("clamav");
        job.setStatus(ScannerJob.JobStatus.PROCESSING);
        job.setCreatedAt(TimeUtil.getCurrentUTC().minusHours(3));
        job.setUpdatedAt(TimeUtil.getCurrentUTC().minusHours(2));
        var scanner = Mockito.mock(Scanner.class);
        when(scanner.getTimeoutMinutes()).thenReturn(30);
        when(scannerRegistry.getScanner("clamav")).thenReturn(scanner);
        when(scanJobRepository.findByStatusIn(any())).thenReturn(List.of(job));
        return job;
    }

    @Test
    void timeoutWatchdog_failsAJobOnlyFromTheStatusAndTimestampsItRead() throws Exception {
        var job = timedOutJob();
        when(
                scanJobRepository.markTimedOut(
                        eq(1L),
                        eq(List.of(ScannerJob.JobStatus.PROCESSING)),
                        eq(job.getCreatedAt()),
                        eq(job.getUpdatedAt()),
                        anyString(),
                        any()))
                .thenReturn(1);

        newService(dsl).run(null);

        verify(completionService).checkCompletionSafely("scan");
        verify(scanJobRepository, never()).save(any());
    }

    @Test
    void timeoutWatchdog_leavesAJobThatMovedOnMeanwhile() throws Exception {
        timedOutJob();
        when(scanJobRepository.markTimedOut(eq(1L), any(), any(), any(), anyString(), any())).thenReturn(0);

        newService(dsl).run(null);

        verify(completionService, never()).checkCompletionSafely(anyString());
        verify(scanJobRepository, never()).save(any());
    }

    @Test
    void stuckQueuedJob_isNotReenqueued_whenAnotherRecoveryFlaggedItMeanwhile() throws Exception {
        var job = new ScannerJob();
        job.setId(2);
        job.setScanId("scan");
        job.setScannerType("clamav");
        job.setStatus(ScannerJob.JobStatus.QUEUED);
        job.setCreatedAt(TimeUtil.getCurrentUTC().minusMinutes(10));
        when(scanJobRepository.findByStatusAndCreatedAtBefore(any(), any())).thenReturn(List.of(job));
        when(scannerRegistry.getScanner("clamav")).thenReturn(Mockito.mock(Scanner.class));
        when(scanJobRepository.markRecoveryInProgress(eq(2L), any())).thenReturn(0);

        newService(dsl).run(null);

        verifyNoInteractions(jobScheduler);
        verify(scanJobRepository, never()).save(any());
    }

    @Test
    void reenqueuedQueuedJob_isLeftAloneUntilTheHourLimit() throws Exception {
        var job = flaggedQueuedJob(10);

        newService(dsl).run(null);

        verifyNoInteractions(jobScheduler);
        verify(scanJobRepository, never()).markRecoveryInProgress(anyLong(), any());
        verify(scanJobRepository, never()).markTimedOut(eq(job.getId()), any(), any(), any(), anyString(), any());
    }

    @Test
    void reenqueuedQueuedJob_thatNeverStarted_failsAfterTheHourLimit() throws Exception {
        var job = flaggedQueuedJob(61);
        when(scanJobRepository.markTimedOut(eq(2L), any(), any(), any(), anyString(), any())).thenReturn(1);

        newService(dsl).run(null);

        verify(scanJobRepository)
                .markTimedOut(
                        eq(2L),
                        eq(List.of(ScannerJob.JobStatus.QUEUED)),
                        eq(job.getCreatedAt()),
                        any(),
                        eq("Stuck in QUEUED for over 1 hour"),
                        any());
        verify(completionService).checkCompletionSafely(job.getScanId());
    }

    private ScannerJob flaggedQueuedJob(int ageMinutes) {
        var job = new ScannerJob();
        job.setId(2);
        job.setScanId("scan");
        job.setScannerType("clamav");
        job.setStatus(ScannerJob.JobStatus.QUEUED);
        job.setRecoveryInProgress(true);
        job.setCreatedAt(TimeUtil.getCurrentUTC().minusMinutes(ageMinutes));
        when(scanJobRepository.findByStatusAndCreatedAtBefore(any(), any())).thenReturn(List.of(job));
        when(scannerRegistry.getScanner("clamav")).thenReturn(Mockito.mock(Scanner.class));
        return job;
    }
}
