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
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

import org.eclipse.openvsx.entities.Extension;
import org.eclipse.openvsx.entities.ExtensionScan;
import org.eclipse.openvsx.entities.ExtensionThreat;
import org.eclipse.openvsx.entities.FileDecision;
import org.eclipse.openvsx.entities.Namespace;
import org.eclipse.openvsx.entities.ScanCheckResult;
import org.eclipse.openvsx.entities.ScanStatus;
import org.eclipse.openvsx.entities.ScannerJob;
import org.eclipse.openvsx.entities.UserData;
import org.eclipse.openvsx.repositories.FileDecisionRepository;
import org.eclipse.openvsx.repositories.RepositoryService;
import org.eclipse.openvsx.repositories.ScanCheckResultRepository;
import org.eclipse.openvsx.repositories.ScannerJobRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ExtensionScanPersistenceServiceTest {

    @Mock
    RepositoryService repositories;
    @Mock
    JsonMapper jsonMapper;
    @Mock
    FileDecisionRepository fileDecisionRepository;
    @Mock
    ScannerJobRepository scannerJobRepository;
    @Mock
    ScanCheckResultRepository scanCheckResultRepository;
    @Mock
    ScannerRegistry scannerRegistry;

    private ExtensionScanPersistenceService svc;

    @BeforeEach
    void setUp() {
        svc = new ExtensionScanPersistenceService(
                repositories,
                jsonMapper,
                fileDecisionRepository,
                scannerJobRepository,
                scanCheckResultRepository,
                scannerRegistry);
    }

    @Test
    void resetJobForRetry_resetsAFailedJob_andFlipsScanToScanning() {
        var scan = new ExtensionScan();
        scan.setId(10L);
        scan.setStatus(ScanStatus.ERRORED);
        scan.setCompletedAt(LocalDateTime.of(2026, 1, 1, 12, 0));
        scan.setErrorMessage("scanner timed out");
        var job = new ScannerJob();
        job.setId(5L);
        job.setScanId("10");
        job.setStatus(ScannerJob.JobStatus.FAILED);
        when(scannerJobRepository.resetForRetry(eq(5L), eq(List.of(ScannerJob.JobStatus.FAILED)), any()))
                .thenReturn(1);

        assertThat(svc.resetJobForRetry(scan, job)).isTrue();

        assertThat(scan.getStatus()).isEqualTo(ScanStatus.SCANNING);
        assertThat(scan.getCompletedAt()).isNull();
        assertThat(scan.getErrorMessage()).isNull();
        verify(scanCheckResultRepository).deleteByScannerJobId(5L);
        var order = inOrder(repositories);
        order.verify(repositories).saveExtensionScan(scan);
        order.verify(repositories).deleteExtensionThreatsOfJob(5L);
    }

    @Test
    void resetJobForRetry_changesNothing_whenTheJobChangedMeanwhile() {
        var scan = new ExtensionScan();
        scan.setId(10L);
        var job = new ScannerJob();
        job.setId(5L);
        job.setStatus(ScannerJob.JobStatus.FAILED);
        when(scannerJobRepository.resetForRetry(eq(5L), any(), any())).thenReturn(0);

        assertThat(svc.resetJobForRetry(scan, job)).isFalse();

        verify(scanCheckResultRepository, never()).deleteByScannerJobId(anyLong());
        verify(repositories, never()).saveExtensionScan(any());
    }

    // ========== processCompletedScan: isMalicious verdict vs scanner "enforced" setting ==========

    private ScannerJob jobFor(ExtensionScan scan) {
        var job = new ScannerJob();
        job.setId(1L);
        job.setScanId(String.valueOf(scan.getId()));
        job.setScannerType("ARGUS");
        return job;
    }

    @Test
    void processCompletedScan_quarantines_whenEnforcedAndFindingsPresent_noVerdict() {
        var scan = new ExtensionScan();
        scan.setId(1L);
        when(repositories.findExtensionScan(1L)).thenReturn(scan);
        var job = jobFor(scan);
        var result = Scanner.Result.withThreats(List.of(new Scanner.Threat("rule", "desc", "HIGH")));

        var outcome = svc.processCompletedScan(job, result, true, LocalDateTime.now());

        assertThat(outcome.checkResult()).isEqualTo(ScanCheckResult.CheckResult.QUARANTINE);
    }

    @Test
    void processCompletedScan_dropsOverlongHash_insteadOfTruncatingIt() {
        var scan = new ExtensionScan();
        scan.setId(5L);
        when(repositories.findExtensionScan(5L)).thenReturn(scan);
        var job = jobFor(scan);
        var threat = new Scanner.Threat("rule", "desc", "HIGH", "extension/main.js", "h".repeat(200));

        svc.processCompletedScan(job, Scanner.Result.withThreats(List.of(threat)), true, LocalDateTime.now());

        verify(repositories).saveExtensionThreat(argThat(t -> t.getFileHash() == null));
        verifyNoInteractions(fileDecisionRepository);
    }

    @Test
    void processCompletedScan_passes_whenBenignVerdict_evenWithFindings_andScannerEnforced() {
        var scan = new ExtensionScan();
        scan.setId(2L);
        when(repositories.findExtensionScan(2L)).thenReturn(scan);
        var job = jobFor(scan);
        var result = Scanner.Result.of(
                List.of(new Scanner.Threat("rule", "desc", "HIGH")),
                null,
                false);

        var outcome = svc.processCompletedScan(job, result, true, LocalDateTime.now());

        assertThat(outcome.checkResult()).isEqualTo(ScanCheckResult.CheckResult.PASSED);
    }

    @Test
    void processCompletedScan_quarantines_whenMaliciousVerdict_withZeroFindings_andScannerEnforced() {
        var scan = new ExtensionScan();
        scan.setId(3L);
        when(repositories.findExtensionScan(3L)).thenReturn(scan);
        var job = jobFor(scan);
        var result = Scanner.Result.of(List.of(), null, true);

        var outcome = svc.processCompletedScan(job, result, true, LocalDateTime.now());

        assertThat(outcome.checkResult()).isEqualTo(ScanCheckResult.CheckResult.QUARANTINE);
    }

    @Test
    void processCompletedScan_storesEnforcedThreat_whenMaliciousVerdict_withZeroFindings_andScannerEnforced() {
        // The completion service quarantines on stored enforced threats only
        var scan = new ExtensionScan();
        scan.setId(3L);
        when(repositories.findExtensionScan(3L)).thenReturn(scan);
        var job = jobFor(scan);
        var result = Scanner.Result.of(List.of(), null, true);

        svc.processCompletedScan(job, result, true, LocalDateTime.now());

        verify(repositories).saveExtensionThreat(argThat(ExtensionThreat::isEnforced));
    }

    @Test
    void processCompletedScan_storesNoThreat_whenMaliciousVerdict_withZeroFindings_andScannerNotEnforced() {
        var scan = new ExtensionScan();
        scan.setId(4L);
        lenient().when(repositories.findExtensionScan(4L)).thenReturn(scan);
        var job = jobFor(scan);
        var result = Scanner.Result.of(List.of(), null, true);

        svc.processCompletedScan(job, result, false, LocalDateTime.now());

        verify(repositories, never()).saveExtensionThreat(any());
    }

    @Test
    void processCompletedScan_doesNotQuarantine_whenMaliciousVerdict_butScannerNotEnforced() {
        // A malicious verdict must never override a scanner explicitly configured as enforced=false:
        // that setting is documented to always leave the extension activated.
        var scan = new ExtensionScan();
        scan.setId(4L);
        when(repositories.findExtensionScan(4L)).thenReturn(scan);
        var job = jobFor(scan);
        var result = Scanner.Result.of(
                List.of(new Scanner.Threat("rule", "desc", "HIGH")),
                null,
                true);

        var outcome = svc.processCompletedScan(job, result, false, LocalDateTime.now());

        assertThat(outcome.checkResult()).isEqualTo(ScanCheckResult.CheckResult.PASSED);
    }

    @Test
    void processCompletedScan_doesNotQuarantine_whenMaliciousVerdict_zeroFindings_andScannerNotEnforced() {
        var scan = new ExtensionScan();
        scan.setId(5L);
        when(repositories.findExtensionScan(5L)).thenReturn(scan);
        var job = jobFor(scan);
        var result = Scanner.Result.of(List.of(), null, true);

        var outcome = svc.processCompletedScan(job, result, false, LocalDateTime.now());

        assertThat(outcome.checkResult()).isEqualTo(ScanCheckResult.CheckResult.PASSED);
    }

    @Test
    void processCompletedScan_doesNotQuarantine_whenMaliciousVerdict_butAllFindingsAllowlisted() {
        // The admin-managed allowlist takes precedence over a repeat verdict on already-vetted files.
        var scan = new ExtensionScan();
        scan.setId(6L);
        when(repositories.findExtensionScan(6L)).thenReturn(scan);
        var job = jobFor(scan);
        when(fileDecisionRepository.findByFileHash("hash1"))
                .thenReturn(FileDecision.allowed("hash1", new UserData()));
        var result = Scanner.Result.of(
                List.of(new Scanner.Threat("rule", "desc", "HIGH", "file1", "hash1")),
                null,
                true);

        var outcome = svc.processCompletedScan(job, result, true, LocalDateTime.now());

        assertThat(outcome.checkResult()).isEqualTo(ScanCheckResult.CheckResult.PASSED);
    }

    @Test
    void processCompletedScan_quarantines_whenMaliciousVerdict_andOnlySomeFindingsAllowlisted() {
        var scan = new ExtensionScan();
        scan.setId(7L);
        when(repositories.findExtensionScan(7L)).thenReturn(scan);
        var job = jobFor(scan);
        when(fileDecisionRepository.findByFileHash("hash1"))
                .thenReturn(FileDecision.allowed("hash1", new UserData()));
        var result = Scanner.Result.of(
                List.of(
                        new Scanner.Threat("rule", "desc", "HIGH", "file1", "hash1"),
                        new Scanner.Threat("rule", "desc", "HIGH", "file2", "hash2")),
                null,
                true);

        var outcome = svc.processCompletedScan(job, result, true, LocalDateTime.now());

        assertThat(outcome.checkResult()).isEqualTo(ScanCheckResult.CheckResult.QUARANTINE);
    }

    // ========== initializeScan: names as the registry spells them ==========

    @Test
    void initializeScan_storesTheNamesOfTheStoredNamespaceAndExtension() {
        var namespace = new Namespace();
        namespace.setName("own");
        var extension = new Extension();
        extension.setName("tool");
        when(repositories.findNamespace("OWN")).thenReturn(namespace);
        when(repositories.findExtension("Tool", namespace)).thenReturn(extension);
        when(repositories.saveExtensionScan(any())).thenAnswer(call -> call.getArgument(0));

        var scan = svc.initializeScan("OWN", "Tool", "1.0.0", "universal", null, new UserData());

        assertThat(scan.getNamespaceName()).isEqualTo("own");
        assertThat(scan.getExtensionName()).isEqualTo("tool");
    }

    @Test
    void initializeScan_keepsTheUploadedExtensionName_onAFirstPublication() {
        var namespace = new Namespace();
        namespace.setName("own");
        when(repositories.findNamespace("OWN")).thenReturn(namespace);
        when(repositories.saveExtensionScan(any())).thenAnswer(call -> call.getArgument(0));

        var scan = svc.initializeScan("OWN", "Tool", "1.0.0", "universal", null, new UserData());

        assertThat(scan.getNamespaceName()).isEqualTo("own");
        assertThat(scan.getExtensionName()).isEqualTo("Tool");
    }
}
