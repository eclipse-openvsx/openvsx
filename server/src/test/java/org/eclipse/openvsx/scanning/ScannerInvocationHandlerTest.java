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

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;

import org.jobrunr.scheduling.JobRequestScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.eclipse.openvsx.entities.ScanCheckResult;
import org.eclipse.openvsx.entities.ScannerJob;
import org.eclipse.openvsx.repositories.ScannerJobRepository;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

class ScannerInvocationHandlerTest {

    private final ScannerJobRepository repo = mock(ScannerJobRepository.class);
    private final ScannerRegistry registry = mock(ScannerRegistry.class);
    private final ExtensionScanPersistenceService persistence = mock(ExtensionScanPersistenceService.class);
    private final JobRequestScheduler scheduler = mock(JobRequestScheduler.class);
    private final ExtensionScanCompletionService completion = mock(ExtensionScanCompletionService.class);
    private final Scanner scanner = mock(Scanner.class);
    private final ScannerInvocationHandler handler = new ScannerInvocationHandler(
            repo,
            registry,
            persistence,
            scheduler,
            completion);
    private ScannerJob job;

    @BeforeEach
    void setUp() {
        job = new ScannerJob();
        job.setId(1);
        job.setScanId("scan");
        job.setScannerType("clamav");
        job.setExtensionVersionId(7);
        job.setStatus(ScannerJob.JobStatus.PROCESSING);
        job.setCreatedAt(LocalDateTime.of(2026, 1, 1, 10, 0));
        job.setUpdatedAt(LocalDateTime.now());
        when(repo.findByScanIdAndScannerType("scan", "clamav")).thenReturn(Optional.of(job));
        when(repo.findById(1L)).thenReturn(Optional.of(job));
        when(registry.getScanner("clamav")).thenReturn(scanner);
    }

    private void invoke(Scanner.Invocation invocation) throws Exception {
        when(scanner.startScan(any())).thenReturn(invocation);
        handler.run(new ScannerInvocationRequest("clamav", 7, "scan"));
    }

    @Test
    void syncResult_isStoredTogetherWithTheStatus() throws Exception {
        var result = Scanner.Result.clean();
        when(persistence.completeScannerJob(any(), isNull(), any(), anyBoolean(), any())).thenReturn(
                new ExtensionScanPersistenceService.CompletedScanResult(ScanCheckResult.CheckResult.PASSED, 0, "ok"));

        invoke(new Scanner.Invocation.Completed(result));

        verify(persistence).completeScannerJob(eq(job), isNull(), eq(result), anyBoolean(), any());
        verify(repo, never()).save(any());
        verify(completion).checkCompletionSafely("scan");
    }

    @Test
    void syncResultAfterTheJobLeftProcessing_isDiscarded() throws Exception {
        when(persistence.completeScannerJob(any(), isNull(), any(), anyBoolean(), any())).thenReturn(null);

        invoke(new Scanner.Invocation.Completed(Scanner.Result.clean()));

        verify(repo, never()).save(any());
        verify(completion, never()).checkCompletionSafely(anyString());
    }

    @Test
    void submission_marksTheJobSubmitted_andSchedulesTheFirstPoll() throws Exception {
        when(repo.markSubmitted(eq(1L), eq(job.getCreatedAt()), eq("ext"), isNull(), any(), any())).thenReturn(1);

        invoke(new Scanner.Invocation.Submitted(new Scanner.Submission("ext")));

        verify(repo, never()).save(any());
        verify(scheduler).schedule(any(Instant.class), any(ScannerPollRequest.class));
    }

    @Test
    void firstPoll_carriesTheLeaseSetWithTheSubmission() throws Exception {
        when(repo.markSubmitted(anyLong(), any(), any(), any(), any(), any())).thenReturn(1);

        invoke(new Scanner.Invocation.Submitted(new Scanner.Submission("ext")));

        var lease = org.mockito.ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repo).markSubmitted(eq(1L), any(), eq("ext"), any(), lease.capture(), any());
        var request = org.mockito.ArgumentCaptor.forClass(ScannerPollRequest.class);
        verify(scheduler).schedule(any(Instant.class), request.capture());
        org.junit.jupiter.api.Assertions.assertEquals(lease.getValue(), ScannerPollRequest.leaseOf(request.getValue()));
    }

    @Test
    void submissionAfterTheJobLeftProcessing_isDiscarded() throws Exception {
        when(repo.markSubmitted(anyLong(), any(), any(), any(), any(), any())).thenReturn(0);

        invoke(new Scanner.Invocation.Submitted(new Scanner.Submission("ext")));

        verify(repo, never()).save(any());
        verify(scheduler, never()).schedule(any(Instant.class), any(ScannerPollRequest.class));
    }

    @Test
    void failedInvocation_failsTheJobOnlyWhileProcessing() throws Exception {
        when(scanner.startScan(any())).thenThrow(new RuntimeException("boom"));

        handler.run(new ScannerInvocationRequest("clamav", 7, "scan"));

        verify(repo).markFailedBeforeSubmission(
                eq(1L),
                eq(job.getCreatedAt()),
                eq("Scanner invocation failed: boom"),
                any());
        verify(repo, never()).save(any());
    }

    @Test
    void failedInvocationAfterTheJobMovedOn_skipsTheCompletionCheck() throws Exception {
        when(scanner.startScan(any())).thenThrow(new RuntimeException("boom"));
        when(repo.markFailedBeforeSubmission(anyLong(), any(), anyString(), any())).thenReturn(0);

        handler.run(new ScannerInvocationRequest("clamav", 7, "scan"));

        verify(completion, never()).checkCompletionSafely(anyString());
    }

    @Test
    void duplicateInvocationOfASubmittedJob_doesNotScanAgain() throws Exception {
        job.setExternalJobId("ext");

        handler.run(new ScannerInvocationRequest("clamav", 7, "scan"));

        verify(scanner, never()).startScan(any());
        verify(repo, never()).markFailedBeforeSubmission(anyLong(), any(), anyString(), any());
    }

    @Test
    void resultIsSavedForTheAttemptThatStartedTheScan() throws Exception {
        var retried = new ScannerJob();
        retried.setId(1);
        retried.setScanId("scan");
        retried.setStatus(ScannerJob.JobStatus.PROCESSING);
        retried.setCreatedAt(job.getCreatedAt().plusMinutes(10));
        when(repo.findById(1L)).thenReturn(Optional.of(retried));

        invoke(new Scanner.Invocation.Submitted(new Scanner.Submission("ext")));

        verify(repo).markSubmitted(eq(1L), eq(job.getCreatedAt()), eq("ext"), any(), any(), any());
    }
}
