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

import java.util.List;

import jakarta.persistence.EntityManager;
import org.jobrunr.scheduling.JobRequestScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.UnexpectedRollbackException;

import org.eclipse.openvsx.ExtensionService;
import org.eclipse.openvsx.entities.Extension;
import org.eclipse.openvsx.entities.ExtensionScan;
import org.eclipse.openvsx.entities.ExtensionThreat;
import org.eclipse.openvsx.entities.ExtensionVersion;
import org.eclipse.openvsx.entities.Namespace;
import org.eclipse.openvsx.entities.ScanStatus;
import org.eclipse.openvsx.entities.ScannerJob;
import org.eclipse.openvsx.publish.PublishExtensionVersionService;
import org.eclipse.openvsx.repositories.ExtensionScanRepository;
import org.eclipse.openvsx.repositories.ExtensionThreatRepository;
import org.eclipse.openvsx.repositories.RepositoryService;
import org.eclipse.openvsx.repositories.ScannerJobRepository;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

class ExtensionScanCompletionServiceTest {

    private final ExtensionScanRepository scanRepository = mock(ExtensionScanRepository.class);
    private final ScannerJobRepository jobRepository = mock(ScannerJobRepository.class);
    private final ExtensionThreatRepository threatRepository = mock(ExtensionThreatRepository.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final PublishExtensionVersionService publishService = mock(PublishExtensionVersionService.class);
    private final ExtensionService extensionService = mock(ExtensionService.class);
    private final ScannerRegistry registry = mock(ScannerRegistry.class);
    private final ExtensionScanService scanService = mock(ExtensionScanService.class);
    private final RepositoryService repositories = mock(RepositoryService.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final ExtensionScanCompletionService service = new ExtensionScanCompletionService(
            scanRepository,
            jobRepository,
            threatRepository,
            entityManager,
            publishService,
            extensionService,
            registry,
            mock(JobRequestScheduler.class),
            scanService,
            repositories,
            mock(ExtensionScanPersistenceService.class),
            txManager);

    @Test
    void threatsOfAJobThatDidNotComplete_doNotQuarantine() {
        var scan = new ExtensionScan();
        scan.setId(1L);
        scan.setStatus(ScanStatus.SCANNING);
        when(scanRepository.findById(1L)).thenReturn(scan);

        var completed = job(10, "clean", ScannerJob.JobStatus.COMPLETE);
        var failed = job(11, "optional", ScannerJob.JobStatus.FAILED);
        when(jobRepository.findByScanId("1")).thenReturn(List.of(completed, failed));
        var optionalScanner = mock(Scanner.class);
        when(optionalScanner.isRequired()).thenReturn(false);
        when(registry.getScanner("optional")).thenReturn(optionalScanner);
        when(repositories.hasScanCheckResult(1L, "optional")).thenReturn(true);

        var namespace = new Namespace();
        namespace.setName("ns");
        var extension = new Extension();
        extension.setName("ext");
        extension.setNamespace(namespace);
        var extVersion = new ExtensionVersion();
        extVersion.setExtension(extension);
        extVersion.setVersion("1.0.0");
        extVersion.setTargetPlatform("universal");
        when(entityManager.find(ExtensionVersion.class, 7L)).thenReturn(extVersion);

        // A leftover threat row attached to the failed job
        var leftover = new ExtensionThreat();
        leftover.setEnforced(true);
        when(threatRepository.findByJobId(11L)).thenReturn(List.of(leftover));

        service.checkSingleScanCompletion("1");

        verify(publishService).activateExtension(extVersion, extensionService);
        verify(scanService, never()).quarantineScan(any());
    }

    @Test
    void safeCheck_runsInItsOwnTransaction() {
        service.checkCompletionSafely("1");

        verify(txManager).getTransaction(
                argThat(def -> def.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW));
        verify(txManager).commit(any());
    }

    @Test
    void safeCheck_swallowsAFailedCommit() {
        doThrow(new UnexpectedRollbackException("rollback-only")).when(txManager).commit(any());

        assertDoesNotThrow(() -> service.checkCompletionSafely("1"));
    }

    private ScannerJob job(long id, String scannerType, ScannerJob.JobStatus status) {
        var job = new ScannerJob();
        job.setId(id);
        job.setScanId("1");
        job.setScannerType(scannerType);
        job.setExtensionVersionId(7);
        job.setStatus(status);
        return job;
    }
}
