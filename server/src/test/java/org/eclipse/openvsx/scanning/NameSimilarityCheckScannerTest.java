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

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import jakarta.persistence.EntityManager;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.eclipse.openvsx.entities.Extension;
import org.eclipse.openvsx.entities.ExtensionVersion;
import org.eclipse.openvsx.entities.NameSimilarityAllow;
import org.eclipse.openvsx.entities.NameSimilarityField;
import org.eclipse.openvsx.entities.Namespace;
import org.eclipse.openvsx.repositories.NameSimilarityAllowRepository;
import org.eclipse.openvsx.repositories.NameSimilarityJooqRepository;
import org.eclipse.openvsx.repositories.NameSimilarityJooqRepository.Match;
import org.eclipse.openvsx.repositories.NameSimilarityJooqRepository.Probe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NameSimilarityCheckScannerTest {

    private static final long VERSION_ID = 7;
    private static final long EXTENSION_ID = 99;

    private final NameSimilarityCheckConfig config = mock(NameSimilarityCheckConfig.class);
    private final NameSimilarityJooqRepository similarity = mock(NameSimilarityJooqRepository.class);
    private final NameSimilarityAllowRepository allows = mock(NameSimilarityAllowRepository.class);
    private final EntityManager entityManager = mock(EntityManager.class);
    private final ScannerRegistry registry = mock(ScannerRegistry.class);
    private final NameSimilarityCheckScanner scanner = new NameSimilarityCheckScanner(
            config,
            similarity,
            allows,
            entityManager,
            registry);

    @BeforeEach
    void configure() {
        when(config.isEnabled()).thenReturn(true);
        when(config.getNameThreshold()).thenReturn(0.7f);
        when(config.getDisplayNameThreshold()).thenReturn(0.6f);
        when(config.getMinFuzzyLength()).thenReturn(4);
        when(config.getMaxMatches()).thenReturn(10);
        when(config.getStatementTimeout()).thenReturn(Duration.ofSeconds(10));
    }

    @Test
    void registersOnlyWhenEnabled() {
        scanner.register();
        verify(registry).registerScanner(scanner);

        var disabledRegistry = mock(ScannerRegistry.class);
        when(config.isEnabled()).thenReturn(false);
        new NameSimilarityCheckScanner(config, similarity, allows, entityManager, disabledRegistry).register();
        verify(disabledRegistry, never()).registerScanner(any());
    }

    @Test
    void neitherEnforcesNorRequiresByDefault() {
        assertThat(scanner.getScannerType()).isEqualTo("NAME_SIMILARITY");
        assertThat(scanner.enforcesThreats()).isFalse();
        assertThat(scanner.isRequired()).isFalse();
        assertThat(scanner.isAsync()).isFalse();
    }

    @Test
    void enforcesAndRequiresWhenConfigured() {
        when(config.isEnforced()).thenReturn(true);
        when(config.isRequired()).thenReturn(true);

        assertThat(scanner.enforcesThreats()).isTrue();
        assertThat(scanner.isRequired()).isTrue();
    }

    @Test
    void isCleanWithoutMatches() throws ScannerException {
        version("pythonn-tools", "python", "Python");
        when(similarity.findSimilar(any())).thenReturn(List.of());

        assertThat(scan().isClean()).isTrue();
    }

    @Test
    void probesTheVersionsNamesWithTheConfiguredThresholds() throws ScannerException {
        version("pythonn-tools", "python", "Python Tools");
        when(similarity.findSimilar(any())).thenReturn(List.of());

        scan();

        assertThat(probe()).isEqualTo(
                new Probe(
                        "pythonn-tools",
                        "python",
                        List.of("Python Tools"),
                        0.7f,
                        0.6f,
                        4,
                        10,
                        Duration.ofSeconds(10)));
    }

    @Test
    void leavesOutTheDisplayNameWhenThePackageDeclaresNone() throws ScannerException {
        version("pythonn-tools", "python", null);
        when(similarity.findSimilar(any())).thenReturn(List.of());

        scan();

        assertThat(probe().displayNames()).isEmpty();
    }

    @Test
    void probesADeclaredDisplayNameEqualToTheExtensionName() throws ScannerException {
        version("pythonn-tools", "python-tools", "python-tools");
        when(similarity.findSimilar(any())).thenReturn(List.of());

        scan();

        assertThat(probe().displayNames()).containsExactly("python-tools");
    }

    @Test
    void reportsEachMatchedExtensionOnceWithItsClosestMatch() throws ScannerException {
        version("pyext-labs", "python", "Pythom");
        when(similarity.findSimilar(any())).thenReturn(
                List.of(
                        match(1, NameSimilarityField.NAME, "python", "python", 1f, true),
                        match(1, NameSimilarityField.DISPLAY_NAME, "Python", "Pythom", 0.56f, false),
                        match(2, NameSimilarityField.DISPLAY_NAME, "Pythonic", "Pythom", 0.72f, false)));

        var result = scan();

        assertThat(result.isClean()).isFalse();
        assertThat(result.getThreats())
                .extracting(Scanner.Threat::getName, Scanner.Threat::getDescription, Scanner.Threat::getSeverity)
                .containsExactly(
                        tuple(
                                "NAME",
                                "Extension name \"python\" is also used by ns1.ext1",
                                "high"),
                        tuple(
                                "DISPLAY_NAME",
                                "Display name \"Pythom\" resembles ns2.ext2 (\"Pythonic\", 72% similar)",
                                "medium"));
    }

    @Test
    void excludesExtensionsAllowedAlongsideTheScannedOne() throws ScannerException {
        version("pyext-labs", "python", "Pythom");
        var allow = new NameSimilarityAllow();
        allow.setExtensionId(1L);
        allow.setOtherExtensionId(EXTENSION_ID);
        when(allows.findInvolving(List.of(EXTENSION_ID))).thenReturn(List.of(allow));
        when(similarity.findSimilar(any())).thenReturn(List.of());

        scan();

        assertThat(probe().excludedExtensionIds()).containsExactly(1L);
    }

    @Test
    void failsForAVersionThatNoLongerExists() {
        assertThatThrownBy(() -> scanner.startScan(new Scanner.Command(VERSION_ID, "scan")))
                .isInstanceOf(ScannerException.class);
    }

    /** The version being scanned, which declares {@code displayName} unless it is null. */
    private void version(String namespaceName, String name, @Nullable String displayName) {
        var namespace = new Namespace();
        namespace.setName(namespaceName);
        var extension = new Extension();
        extension.setId(EXTENSION_ID);
        extension.setName(name);
        extension.setNamespace(namespace);
        var version = new ExtensionVersion();
        version.setExtension(extension);
        version.setDisplayName(displayName);
        when(entityManager.find(ExtensionVersion.class, VERSION_ID)).thenReturn(version);
    }

    private Scanner.Result scan() throws ScannerException {
        var invocation = scanner.startScan(new Scanner.Command(VERSION_ID, "scan"));
        assertThat(invocation).isInstanceOf(Scanner.Invocation.Completed.class);
        return ((Scanner.Invocation.Completed) invocation).result();
    }

    private Probe probe() {
        var probe = ArgumentCaptor.forClass(Probe.class);
        verify(similarity).findSimilar(probe.capture());
        return probe.getValue();
    }

    private static Match match(
            long id,
            NameSimilarityField field,
            String value,
            String probeValue,
            float similarity,
            boolean exact
    ) {
        return new Match(
                id,
                "ns" + id,
                "ext" + id,
                field,
                value,
                probeValue,
                similarity,
                exact,
                0.2f,
                LocalDateTime.of(2020, 1, 1, 0, 0),
                100);
    }
}
