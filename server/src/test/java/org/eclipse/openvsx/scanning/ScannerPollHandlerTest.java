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
import org.mockito.ArgumentCaptor;

import org.eclipse.openvsx.entities.ScanCheckResult;
import org.eclipse.openvsx.entities.ScannerJob;
import org.eclipse.openvsx.repositories.ScannerJobRepository;
import org.eclipse.openvsx.util.TimeUtil;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

class ScannerPollHandlerTest {

    private final ScannerJobRepository repo = mock(ScannerJobRepository.class);
    private final ScannerRegistry registry = mock(ScannerRegistry.class);
    private final ExtensionScanPersistenceService persistence = mock(ExtensionScanPersistenceService.class);
    private final JobRequestScheduler scheduler = mock(JobRequestScheduler.class);
    private final ExtensionScanCompletionService completion = mock(ExtensionScanCompletionService.class);
    private final Scanner scanner = mock(Scanner.class);
    private final ScannerPollHandler handler = new ScannerPollHandler(
            repo,
            registry,
            persistence,
            scheduler,
            completion);
    private static final LocalDateTime OWN_LEASE = LocalDateTime.of(2026, 1, 1, 10, 0);
    private ScannerJob job;

    @BeforeEach
    void setUp() {
        job = new ScannerJob();
        job.setId(1);
        job.setScanId("scan");
        job.setScannerType("argus");
        job.setExternalJobId("ext");
        job.setStatus(ScannerJob.JobStatus.PROCESSING);
        when(repo.findById(1L)).thenReturn(Optional.of(job));
        when(registry.getScanner("argus")).thenReturn(scanner);
        when(scanner.isAsync()).thenReturn(true);
        when(repo.acquirePollLease(anyLong(), any(), any(), any(), any())).thenReturn(1);
        when(repo.updatePollState(anyLong(), any(), anyInt(), any(), any(), any())).thenReturn(1);
        when(repo.markSubmissionFailed(anyLong(), any(), any(), any(), any())).thenReturn(1);
    }

    private void poll() throws Exception {
        handler.run(new ScannerPollRequest(1L, OWN_LEASE));
    }

    private void completeWith(Scanner.Result result) throws Exception {
        when(scanner.pollStatus(any())).thenReturn(Scanner.PollStatus.COMPLETED);
        when(scanner.fetchResults(any())).thenReturn(result);
    }

    @Test
    void completedResult_isStoredTogetherWithTheStatus() throws Exception {
        var result = Scanner.Result.clean();
        completeWith(result);
        when(persistence.completeScannerJob(any(), any(), any(), anyBoolean(), any())).thenReturn(
                new ExtensionScanPersistenceService.CompletedScanResult(ScanCheckResult.CheckResult.PASSED, 0, "ok"));

        poll();

        verify(persistence).completeScannerJob(eq(job), eq("ext"), eq(result), anyBoolean(), any());
        verify(repo, never()).save(any());
        verify(completion).checkCompletionSafely("scan");
    }

    @Test
    void failureWhileStoringResults_leavesJobNonTerminal_andRetryPollsAgain() throws Exception {
        completeWith(Scanner.Result.clean());
        when(persistence.completeScannerJob(any(), any(), any(), anyBoolean(), any()))
                .thenThrow(new RuntimeException("simulated failure while saving threats"));

        assertThrows(RuntimeException.class, this::poll);
        assertEquals(ScannerJob.JobStatus.PROCESSING, job.getStatus());
        verify(completion, never()).checkCompletionSafely(anyString());

        assertThrows(RuntimeException.class, this::poll);
        verify(scanner, times(2)).pollStatus(any());
    }

    @Test
    void stalePollAfterAReset_writesNothing() throws Exception {
        job.setExternalJobId(null);
        job.setStatus(ScannerJob.JobStatus.QUEUED);

        poll();

        verify(scanner, never()).pollStatus(any());
        verifyNoInteractions(persistence, scheduler, completion);
        verify(repo, never()).markFailed(anyLong(), any(), any(), any());
        verify(repo, never()).markSubmissionFailed(anyLong(), any(), any(), any(), any());
    }

    @Test
    void resubmissionDuringThePoll_isNotOverwrittenWithTheOldSubmission() throws Exception {
        var resubmitted = new ScannerJob();
        resubmitted.setId(1);
        resubmitted.setScanId("scan");
        resubmitted.setScannerType("argus");
        resubmitted.setExternalJobId("ext-2");
        resubmitted.setStatus(ScannerJob.JobStatus.SUBMITTED);
        when(repo.findById(1L)).thenReturn(Optional.of(job), Optional.of(resubmitted));
        when(scanner.pollStatus(any())).thenReturn(Scanner.PollStatus.PROCESSING);

        poll();

        verify(repo).updatePollState(eq(1L), eq("ext"), anyInt(), any(), any(), any());
        verify(repo, never()).updatePollState(anyLong(), eq("ext-2"), anyInt(), any(), any(), any());
    }

    @Test
    void jobTerminalMeanwhile_discardsResults() throws Exception {
        completeWith(Scanner.Result.clean());
        when(persistence.completeScannerJob(any(), any(), any(), anyBoolean(), any())).thenReturn(null);

        poll();

        verify(completion, never()).checkCompletionSafely(anyString());
    }

    @Test
    void firstErrorStatus_isNotFinal_andSchedulesAnotherPoll() throws Exception {
        when(scanner.pollStatus(any())).thenReturn(Scanner.PollStatus.FAILED);

        poll();

        verify(repo).updatePollState(
                eq(1L),
                eq("ext"),
                eq(1),
                eq(ScannerPollHandler.UNCONFIRMED_FAILURE),
                any(),
                any());
        verify(repo, never()).markSubmissionFailed(anyLong(), any(), any(), any(), any());
        verify(scheduler).schedule(any(Instant.class), any(ScannerPollRequest.class));
        verify(completion, never()).checkCompletionSafely(anyString());
    }

    @Test
    void secondConsecutiveErrorStatus_failsTheJob() throws Exception {
        job.setErrorMessage(ScannerPollHandler.UNCONFIRMED_FAILURE);
        when(scanner.pollStatus(any())).thenReturn(Scanner.PollStatus.FAILED);
        when(persistence.failSubmittedScannerJob(any(), any(), any(), any(), any())).thenReturn(true);

        poll();

        var inFlight = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repo).acquirePollLease(anyLong(), any(), any(), inFlight.capture(), any());
        verify(persistence).failSubmittedScannerJob(
                eq(job),
                eq("ext"),
                eq(inFlight.getValue()),
                startsWith("External scan failed"),
                any());
        verify(completion).checkCompletionSafely("scan");
    }

    @Test
    void failureOfAJobThatMovedOnMeanwhile_recordsNothing() throws Exception {
        job.setErrorMessage(ScannerPollHandler.UNCONFIRMED_FAILURE);
        when(scanner.pollStatus(any())).thenReturn(Scanner.PollStatus.FAILED);
        when(persistence.failSubmittedScannerJob(any(), any(), any(), any(), any())).thenReturn(false);

        poll();

        verify(completion, never()).checkCompletionSafely(anyString());
    }

    @Test
    void pollOfAJobThatMovedOnMeanwhile_doesNotScheduleAnother() throws Exception {
        when(scanner.pollStatus(any())).thenReturn(Scanner.PollStatus.PROCESSING);
        when(repo.updatePollState(anyLong(), any(), anyInt(), any(), any(), any())).thenReturn(0);

        poll();

        verify(scheduler, never()).schedule(any(Instant.class), any(ScannerPollRequest.class));
    }

    @Test
    void recoveryAfterErrorStatus_clearsTheMarker() throws Exception {
        job.setErrorMessage(ScannerPollHandler.UNCONFIRMED_FAILURE);
        when(scanner.pollStatus(any())).thenReturn(Scanner.PollStatus.PROCESSING);

        poll();

        verify(repo).updatePollState(eq(1L), eq("ext"), eq(1), isNull(), any(), any());
    }

    @Test
    void pollException_keepsPollingInsteadOfEndingTheChain() throws Exception {
        when(scanner.pollStatus(any())).thenThrow(new ScannerException("502 Bad Gateway"));

        assertDoesNotThrow(this::poll);

        verify(repo).updatePollState(eq(1L), eq("ext"), eq(1), startsWith("Poll failed"), any(), any());
        verify(scheduler).schedule(any(Instant.class), any(ScannerPollRequest.class));
    }

    // ---- poll lease ----

    @Test
    void chainThatCannotTakeTheLease_endsWithoutPolling() throws Exception {
        when(repo.acquirePollLease(anyLong(), any(), any(), any(), any())).thenReturn(0);

        poll();

        verify(repo).acquirePollLease(eq(1L), eq("ext"), eq(OWN_LEASE), any(), any());
        verify(scanner, never()).pollStatus(any());
        verifyNoInteractions(scheduler, persistence, completion);
    }

    @Test
    void nextPoll_carriesTheLeaseHandedOverToIt() throws Exception {
        when(scanner.pollStatus(any())).thenReturn(Scanner.PollStatus.PROCESSING);

        poll();

        var inFlight = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repo).acquirePollLease(eq(1L), eq("ext"), eq(OWN_LEASE), inFlight.capture(), any());
        var next = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repo).updatePollState(eq(1L), eq("ext"), eq(1), isNull(), eq(inFlight.getValue()), next.capture());
        var request = ArgumentCaptor.forClass(ScannerPollRequest.class);
        verify(scheduler).schedule(any(Instant.class), request.capture());
        assertEquals(next.getValue(), ScannerPollRequest.leaseOf(request.getValue()));
    }

    @Test
    void validOwnLease_isKeptForThePoll_soARerunOfTheSameRequestStillMatches() throws Exception {
        var own = TimeUtil.getCurrentUTC().plusMinutes(5).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        when(scanner.pollStatus(any())).thenReturn(Scanner.PollStatus.PROCESSING);

        handler.run(new ScannerPollRequest(1L, own));

        verify(repo).acquirePollLease(eq(1L), eq("ext"), eq(own), eq(own), any());
        verify(repo).updatePollState(eq(1L), eq("ext"), eq(1), isNull(), eq(own), any());
    }

    @Test
    void unexpectedError_releasesOnlyItsOwnLease_forJobRunrsRetry() throws Exception {
        when(scanner.pollStatus(any())).thenThrow(new IllegalStateException("boom"));

        assertThrows(IllegalStateException.class, this::poll);

        var inFlight = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repo).acquirePollLease(anyLong(), any(), any(), inFlight.capture(), any());
        verify(repo).clearPollLease(1L, inFlight.getValue());
    }

    @Test
    void failureWhileRecordingATransientError_releasesTheLease() throws Exception {
        when(scanner.pollStatus(any())).thenThrow(new ScannerException("502 Bad Gateway"));
        when(repo.updatePollState(anyLong(), any(), anyInt(), any(), any(), any()))
                .thenThrow(new IllegalStateException("database unavailable"));

        assertThrows(IllegalStateException.class, this::poll);

        var inFlight = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repo).acquirePollLease(anyLong(), any(), any(), inFlight.capture(), any());
        verify(repo).clearPollLease(1L, inFlight.getValue());
    }

    @Test
    void exceededMaxAttempts_failsTheJobOnlyWithTheHeldLease() throws Exception {
        job.setPollAttempts(1_000);
        when(scanner.pollStatus(any())).thenReturn(Scanner.PollStatus.PROCESSING);

        poll();

        var inFlight = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repo).acquirePollLease(anyLong(), any(), any(), inFlight.capture(), any());
        verify(repo).markSubmissionFailed(eq(1L), eq("ext"), eq(inFlight.getValue()), startsWith("Exceeded"), any());
    }

    @Test
    void failedScheduling_releasesTheHandedOverLease() throws Exception {
        when(scanner.pollStatus(any())).thenReturn(Scanner.PollStatus.PROCESSING);
        doThrow(new RuntimeException("JobRunr unavailable")).when(scheduler)
                .schedule(any(Instant.class), any(ScannerPollRequest.class));

        poll();

        var next = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repo).updatePollState(anyLong(), any(), anyInt(), any(), any(), next.capture());
        verify(repo).clearPollLease(1L, next.getValue());
    }
}
