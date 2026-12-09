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
package org.eclipse.openvsx.admin;

import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import jakarta.persistence.EntityManager;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpStatus;

import org.eclipse.openvsx.admin.NameSquattingService.NamespaceSort;
import org.eclipse.openvsx.json.NameSquattingJson;
import org.eclipse.openvsx.repositories.NameSimilarityAllowRepository;
import org.eclipse.openvsx.repositories.NameSimilarityJooqRepository;
import org.eclipse.openvsx.repositories.NamespaceSimilarityJooqRepository;
import org.eclipse.openvsx.repositories.NamespaceSimilarityJooqRepository.Pair;
import org.eclipse.openvsx.repositories.NamespaceSimilarityJooqRepository.Side;
import org.eclipse.openvsx.repositories.RepositoryService;
import org.eclipse.openvsx.scanning.NameSimilarityCheckConfig;
import org.eclipse.openvsx.scanning.NameSimilarityCheckScanner;
import org.eclipse.openvsx.util.ErrorResultException;
import org.eclipse.openvsx.util.LogService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The namespaces view when its lookup of every namespace pair times out. */
@ExtendWith(MockitoExtension.class)
class NameSquattingServiceNamespaceTest {

    private static final Duration PAIRS_TIMEOUT = Duration.ofSeconds(60);

    @Mock
    NameSimilarityJooqRepository similarity;

    @Mock
    NamespaceSimilarityJooqRepository namespaceSimilarity;

    @Mock
    NameSimilarityAllowRepository allows;

    @Mock
    NameSimilarityCheckScanner check;

    @Mock
    NameSimilarityCheckConfig config;

    @Mock
    RepositoryService repositories;

    @Mock
    LogService logs;

    @Mock
    EntityManager entityManager;

    private final AtomicLong nanos = new AtomicLong();

    private NameSquattingService service;

    @BeforeEach
    void setUp() {
        service = new NameSquattingService(
                similarity,
                namespaceSimilarity,
                allows,
                check,
                config,
                repositories,
                logs,
                entityManager,
                nanos::get);
    }

    @Test
    void remembersALookupThatRanOutOfItsTimeoutBeforeTryingAgain() throws ErrorResultException {
        when(config.getNamespacePairsStatementTimeout()).thenReturn(PAIRS_TIMEOUT);
        when(namespaceSimilarity.findSimilarPairs(PAIRS_TIMEOUT))
                .thenThrow(
                        new QueryTimeoutException(
                                "cancelled",
                                new SQLException("canceling statement due to statement timeout", "57014")))
                .thenReturn(List.of(pair(1, "alpha", 3_000, null)));

        assertStatus(
                () -> service.findNamespacePairs(false, NamespaceSort.DOWNLOADS, 0, 1),
                HttpStatus.SERVICE_UNAVAILABLE);
        nanos.addAndGet(NameSquattingService.NAMESPACE_PAIRS_RETRY_DELAY.dividedBy(2).toNanos());
        assertStatus(
                () -> service.findNamespacePairs(false, NamespaceSort.DOWNLOADS, 0, 1),
                HttpStatus.SERVICE_UNAVAILABLE);
        verify(namespaceSimilarity, times(1)).findSimilarPairs(PAIRS_TIMEOUT);

        nanos.addAndGet(NameSquattingService.NAMESPACE_PAIRS_RETRY_DELAY.toNanos());
        var pairs = service.findNamespacePairs(false, NamespaceSort.DOWNLOADS, 0, 1);

        assertThat(targets(pairs)).containsExactly("alpha");
        verify(namespaceSimilarity, times(2)).findSimilarPairs(PAIRS_TIMEOUT);
    }

    /** A target with the downloads, and a look-alike of it with none, first published when given. */
    private static Pair pair(long id, String target, long downloads, @Nullable LocalDateTime lookalikePublished) {
        return new Pair(
                new Side(id, target, downloads, 1, LocalDateTime.of(2020, 1, 1, 0, 0)),
                new Side(id + 1, target + "s", 0, 0, lookalikePublished),
                1,
                0.5f,
                false,
                false);
    }

    private static List<String> targets(NameSquattingJson.NamespacePairs pairs) {
        return pairs.pairs().stream().map(pair -> pair.target().name()).toList();
    }

    private static void assertStatus(ThrowingCallable call, HttpStatus status) {
        assertThatThrownBy(call).isInstanceOfSatisfying(
                ErrorResultException.class,
                exc -> assertThat(exc.getStatus()).isEqualTo(status));
    }
}
