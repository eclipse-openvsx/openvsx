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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManager;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;

import org.eclipse.openvsx.entities.ExtensionVersion;
import org.eclipse.openvsx.entities.NameSimilarityField;
import org.eclipse.openvsx.repositories.NameSimilarityAllowRepository;
import org.eclipse.openvsx.repositories.NameSimilarityJooqRepository;
import org.eclipse.openvsx.repositories.NameSimilarityJooqRepository.Match;
import org.eclipse.openvsx.repositories.NameSimilarityJooqRepository.Probe;

/**
 * Flags a version whose extension name or display name matches or resembles another namespace's active
 * extension, for the name squatting admin dashboard to look up again. It runs as a scanner job after
 * publication, so its lookups never hold up the publish request; by default its threats are not
 * enforced and a failed scan does not hold up activation.
 */
@Service
public class NameSimilarityCheckScanner implements Scanner {

    public static final String TYPE = "NAME_SIMILARITY";

    /** Exact matches first, then the most similar. */
    public static final Comparator<Match> CLOSEST_FIRST = Comparator.comparing(Match::exact)
            .thenComparing(Match::similarity)
            .reversed();

    private static final int MAX_VALUE_LENGTH = 120;

    private final NameSimilarityCheckConfig config;
    private final NameSimilarityJooqRepository similarity;
    private final NameSimilarityAllowRepository allows;
    private final EntityManager entityManager;
    private final ScannerRegistry scannerRegistry;

    public NameSimilarityCheckScanner(
            NameSimilarityCheckConfig config,
            NameSimilarityJooqRepository similarity,
            NameSimilarityAllowRepository allows,
            EntityManager entityManager,
            ScannerRegistry scannerRegistry
    ) {
        this.config = config;
        this.similarity = similarity;
        this.allows = allows;
        this.entityManager = entityManager;
        this.scannerRegistry = scannerRegistry;
    }

    @PostConstruct
    void register() {
        if (config.isEnabled()) {
            scannerRegistry.registerScanner(this);
        }
    }

    @Override
    public @NonNull String getScannerType() {
        return TYPE;
    }

    @Override
    public boolean isRequired() {
        return config.isRequired();
    }

    @Override
    public boolean enforcesThreats() {
        return config.isEnforced();
    }

    @Override
    public boolean isAsync() {
        return false;
    }

    /** How long one lookup may run before the database cancels it. */
    public Duration getStatementTimeout() {
        return config.getStatementTimeout();
    }

    @Override
    public Scanner.@NonNull Invocation startScan(@NonNull Command command) throws ScannerException {
        var extVersion = entityManager.find(ExtensionVersion.class, command.extensionVersionId());
        if (extVersion == null) {
            throw new ScannerException("ExtensionVersion not found: " + command.extensionVersionId());
        }
        var extension = extVersion.getExtension();

        // The version keeps a display name only when its package declares one; the extension name it
        // would otherwise fall back to is already probed as such.
        var displayName = extVersion.getDisplayName();
        var displayNames = displayName == null ? List.<String>of() : List.of(displayName);

        var allowed = allowedPartners(List.of(extension.getId())).getOrDefault(extension.getId(), Set.of());
        var probe = probe(extension.getNamespace().getName(), extension.getName(), displayNames);
        var closest = closestPerExtension(findMatches(probe.excluding(allowed)));
        var result = closest.isEmpty()
                ? Result.clean()
                : Result.withThreats(closest.stream().map(NameSimilarityCheckScanner::toThreat).toList());
        return new Invocation.Completed(result);
    }

    /** Matches of the given names against other namespaces' active extensions, in no particular order. */
    public List<Match> findMatches(String namespaceName, String extensionName, Collection<String> displayNames) {
        return findMatches(probe(namespaceName, extensionName, displayNames));
    }

    /** Matches of a probe, which {@link #probe} configures as the scan does. */
    public List<Match> findMatches(Probe probe) {
        return new ArrayList<>(similarity.findSimilar(probe));
    }

    /** A probe of the given names with the scanner's thresholds, limit and timeout. */
    public Probe probe(String namespaceName, String extensionName, Collection<String> displayNames) {
        return new Probe(
                namespaceName,
                extensionName,
                displayNames,
                config.getNameThreshold(),
                config.getDisplayNameThreshold(),
                config.getMinFuzzyLength(),
                config.getMaxMatches(),
                config.getStatementTimeout());
    }

    /** For each of the given extensions, the extensions it has been allowed alongside. */
    public Map<Long, Set<Long>> allowedPartners(Collection<Long> extensionIds) {
        var partners = new HashMap<Long, Set<Long>>();
        for (var allow : allows.findInvolving(extensionIds)) {
            partners.computeIfAbsent(allow.getExtensionId(), id -> new HashSet<>()).add(allow.getOtherExtensionId());
            partners.computeIfAbsent(allow.getOtherExtensionId(), id -> new HashSet<>()).add(allow.getExtensionId());
        }
        return partners;
    }

    /** The closest match with each extension, closest first. */
    public static List<Match> closestPerExtension(Collection<Match> matches) {
        var closest = new LinkedHashMap<Long, Match>();
        matches.stream()
                .sorted(CLOSEST_FIRST)
                .forEach(match -> closest.putIfAbsent(match.extensionId(), match));
        return List.copyOf(closest.values());
    }

    private static Threat toThreat(Match match) {
        var field = match.field() == NameSimilarityField.NAME ? "Extension name" : "Display name";
        var other = match.namespaceName() + "." + match.extensionName();
        var reason = match.exact()
                ? String.format("%s \"%s\" is also used by %s", field, shorten(match.probeValue()), other)
                : String.format(
                        "%s \"%s\" resembles %s (\"%s\", %d%% similar)",
                        field,
                        shorten(match.probeValue()),
                        other,
                        shorten(match.value()),
                        Math.round(match.similarity() * 100));
        return new Threat(match.field().name(), reason, match.exact() ? "high" : "medium");
    }

    private static String shorten(String value) {
        return value.length() <= MAX_VALUE_LENGTH ? value : value.substring(0, MAX_VALUE_LENGTH) + "...";
    }
}
