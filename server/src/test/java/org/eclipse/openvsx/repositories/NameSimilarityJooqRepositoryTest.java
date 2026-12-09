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
package org.eclipse.openvsx.repositories;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;

import org.eclipse.openvsx.AbstractPostgresContainerTest;
import org.eclipse.openvsx.entities.Extension;
import org.eclipse.openvsx.entities.ExtensionScan;
import org.eclipse.openvsx.entities.ExtensionThreat;
import org.eclipse.openvsx.entities.ExtensionVersion;
import org.eclipse.openvsx.entities.NameSimilarityAllow;
import org.eclipse.openvsx.entities.NameSimilarityField;
import org.eclipse.openvsx.entities.Namespace;
import org.eclipse.openvsx.entities.ScanStatus;
import org.eclipse.openvsx.entities.UserData;
import org.eclipse.openvsx.repositories.NameSimilarityJooqRepository.Candidate;
import org.eclipse.openvsx.repositories.NameSimilarityJooqRepository.Match;
import org.eclipse.openvsx.repositories.NameSimilarityJooqRepository.Probe;
import org.eclipse.openvsx.util.TargetPlatform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.eclipse.openvsx.jooq.Tables.NAME_SIMILARITY_ALLOW;

/**
 * Every test class shares one database, and these lookups scan all of it, so fixtures carry random
 * words that nothing else contains and assertions only look at the extensions a test created.
 */
@SpringBootTest(classes = JooqOnlyTestConfig.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class NameSimilarityJooqRepositoryTest extends AbstractPostgresContainerTest {

    private static final LocalDateTime PUBLISHED = LocalDateTime.of(2024, 1, 1, 0, 0);

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private static final LocalDateTime FLAGGED = LocalDateTime.of(2026, 10, 1, 12, 0);

    @Autowired
    NameSimilarityJooqRepository repo;

    @Autowired
    DSLContext dsl;

    @Autowired
    EntityManager em;

    private @Nullable UserData publisher;

    @Test
    void reportsNearDisplayNameWithItsScore() {
        var word = word();
        var existing = persistExtension(namespace(), word + "-formatter", word + " Formatter Pro");

        var matches = find(probe("other", "x" + word(), word + " Formatter", 0.5f), existing);

        assertThat(matches).singleElement().satisfies(match -> {
            assertThat(match.field()).isEqualTo(NameSimilarityField.DISPLAY_NAME);
            assertThat(match.value()).isEqualTo(word + " Formatter Pro");
            assertThat(match.probeValue()).isEqualTo(word + " Formatter");
            assertThat(match.exact()).isFalse();
            assertThat(match.similarity()).isEqualTo(sqlSimilarity(word + " formatter pro", word + " formatter"));
            assertThat(match.similarity()).isBetween(0.5f, 0.99f);
        });
    }

    @Test
    void exactDisplayNameIgnoresCaseAndSurroundingUnicodeWhitespace() {
        var word = word();
        var existing = persistExtension(namespace(), word, "\u00A0" + word.toUpperCase() + " Tools\u3000");

        var matches = find(probe("other", "x" + word(), " " + word + " tools", 0.7f), existing);

        assertThat(matches).singleElement().satisfies(match -> {
            assertThat(match.exact()).isTrue();
            assertThat(match.similarity()).isEqualTo(1.0f);
        });
    }

    @Test
    void repeatedWordScoresOneWithoutBeingExact() {
        var word = word();
        var existing = persistExtension(namespace(), "x" + word(), word + " " + word);

        var matches = find(probe("other", "x" + word(), word, 0.7f), existing);

        assertThat(matches).singleElement().satisfies(match -> {
            assertThat(match.similarity()).isEqualTo(1.0f);
            assertThat(match.exact()).isFalse();
        });
    }

    @Test
    void neverMatchesWithinTheProbedNamespaceWhateverItsCase() {
        var word = word();
        var namespace = namespace();
        var existing = persistExtension(namespace, word, word + " Tools");

        var matches = find(probe(namespace.getName().toUpperCase(), word, word + " Tools", 0.5f), existing);

        assertThat(matches).isEmpty();
    }

    @Test
    void ignoresInactiveExtensionsAndInactiveVersions() {
        var word = word();
        var inactiveExtension = persistExtension(namespace(), word + "-one", word + " Tools");
        inactiveExtension.setActive(false);
        var inactiveVersion = persistExtension(namespace(), "x" + word(), word + " Tools");
        inactiveVersion.getVersions().getFirst().setActive(false);

        var matches = find(probe("other", "y" + word(), word + " Tools", 0.5f), inactiveExtension, inactiveVersion);

        assertThat(matches).isEmpty();
    }

    @Test
    void versionsSharingADisplayNameMatchOnce() {
        var word = word();
        var existing = persistExtension(namespace(), "x" + word(), word + " Tools");
        persistVersion(existing, "2.0.0", word + " Tools");
        persistVersion(existing, "3.0.0", word + " TOOLS");

        var matches = find(probe("other", "y" + word(), word + " Tools", 0.5f), existing);

        assertThat(matches).singleElement().extracting(Match::exact).isEqualTo(true);
    }

    @Test
    void leavesOutMatchesBelowTheThreshold() {
        var word = word();
        var existing = persistExtension(namespace(), "x" + word(), word + " Formatter Pro");

        var matches = find(probe("other", "y" + word(), word + " Formatter", 0.95f), existing);

        assertThat(matches).isEmpty();
    }

    @Test
    void shortNamesOnlyMatchExactly() {
        var word = word().substring(0, 3);
        var exact = persistExtension(namespace(), word, word.toUpperCase());
        var near = persistExtension(namespace(), word.substring(0, 2), word.substring(0, 2));

        var matches = find(new Probe("other", word, List.of(word), 0.1f, 0.1f, 4, 50, TIMEOUT), exact, near);

        assertThat(matches).isNotEmpty().allSatisfy(match -> {
            assertThat(match.extensionId()).isEqualTo(exact.getId());
            assertThat(match.exact()).isTrue();
        });
        assertThat(matches).extracting(Match::field)
                .containsExactlyInAnyOrder(NameSimilarityField.NAME, NameSimilarityField.DISPLAY_NAME);
    }

    @Test
    void longNamesDoNotMatchShortNamesFuzzily() {
        var word = word().substring(0, 3);
        var short_ = persistExtension(namespace(), word, word);

        // From its own side, the short one only matches exactly, so it must not match fuzzily from this one.
        var matches = find(probe("other", word + "-" + word, word + " " + word, 0.1f), short_);

        assertThat(matches).isEmpty();
    }

    @Test
    void reportsNearExtensionNameWithNamespaceSimilarity() {
        var word = word();
        var namespace = persistNamespace("acme" + word);
        var existing = persistExtension(namespace, word + "-vscode", "Unrelated " + word());

        var matches = find(probe("acme" + word + "x", word + "-vscodee", null, 0.5f), existing);

        assertThat(matches).singleElement().satisfies(match -> {
            assertThat(match.field()).isEqualTo(NameSimilarityField.NAME);
            assertThat(match.value()).isEqualTo(word + "-vscode");
            assertThat(match.exact()).isFalse();
            assertThat(match.similarity()).isEqualTo(sqlSimilarity(word + "-vscode", word + "-vscodee"));
            assertThat(match.namespaceSimilarity()).isEqualTo(sqlSimilarity("acme" + word, "acme" + word + "x"));
        });
    }

    @Test
    void earliestFirstKeepsTheExtensionsPublishedFirstWithinTheLimit() {
        var word = word();
        var extensions = sameDisplayName(word + " Tools", 4);
        // Created last, published first, so the order they were stored in does not decide.
        for (var i = 0; i < extensions.size(); i++) {
            extensions.get(i).setPublishedDate(PUBLISHED.minusDays(i));
        }

        var matches = find(limited(word + " Tools", 2).keepingEarliestFirst(), extensions.toArray(Extension[]::new));

        assertThat(matches).extracting(Match::extensionId)
                .containsExactly(extensions.get(3).getId(), extensions.get(2).getId());
    }

    @Test
    void onlyExtensionsFiltersBeforeTheLimit() {
        var word = word();
        var extensions = sameDisplayName(word + " Tools", 4);
        var wanted = extensions.getLast();

        var matches = find(limited(word + " Tools", 1).onlyExtensions(List.of(wanted.getId())), wanted);

        assertThat(matches).extracting(Match::extensionId).containsExactly(wanted.getId());
    }

    @Test
    void excludedExtensionsNeverMatch() {
        var word = word();
        var extensions = sameDisplayName(word + " Tools", 2);

        var matches = find(
                limited(word + " Tools", 50).excluding(List.of(extensions.getFirst().getId())),
                extensions.toArray(Extension[]::new));

        assertThat(matches).extracting(Match::extensionId).containsExactly(extensions.getLast().getId());
    }

    @Test
    void displayNameLookupUsesTheTrigramIndex() {
        var probe = probe("other", "x" + word(), word() + " Tools", 0.7f);
        NameSimilarityJooqRepository.applySettings(dsl, probe);
        disablePlansThatBypassTrigramIndexes();

        var plan = dsl.explain(NameSimilarityJooqRepository.displayNamesQuery(dsl, probe, word() + " Tools")).plan();

        assertSearchesTrigramIndex(plan, "extension_version_display_name_trgm_idx");
    }

    @Test
    void extensionNameLookupUsesTheTrigramIndex() {
        var probe = probe("other", "x" + word(), null, 0.7f);
        NameSimilarityJooqRepository.applySettings(dsl, probe);
        disablePlansThatBypassTrigramIndexes();

        var plan = dsl.explain(NameSimilarityJooqRepository.namesQuery(dsl, probe)).plan();

        assertSearchesTrigramIndex(plan, "extension_name_trgm_idx");
    }

    @Test
    void earliestFirstLookupsStillUseTheTrigramIndexes() {
        var probe = probe("other", "x" + word(), null, 0.7f).keepingEarliestFirst();
        NameSimilarityJooqRepository.applySettings(dsl, probe);
        disablePlansThatBypassTrigramIndexes();

        assertSearchesTrigramIndex(
                dsl.explain(NameSimilarityJooqRepository.namesQuery(dsl, probe)).plan(),
                "extension_name_trgm_idx");
        assertSearchesTrigramIndex(
                dsl.explain(NameSimilarityJooqRepository.displayNamesQuery(dsl, probe, word() + " Tools")).plan(),
                "extension_version_display_name_trgm_idx");
    }

    @Test
    void javaNormalizationAgreesWithTheSqlExpression() {
        var samples = new ArrayList<String>();
        for (var c : NameSimilarityJooqRepository.DISPLAY_NAME_TRIM_CHARS.toCharArray()) {
            samples.add(c + "Ab\u00A0C" + c + c);
        }
        samples.add("\tKept Tab\t");

        for (var sample : samples) {
            var sql = dsl.select(NameSimilarityJooqRepository.normalizedDisplayName(DSL.val(sample)))
                    .fetchOne(0, String.class);
            assertThat(NameSimilarityJooqRepository.normalizeDisplayName(sample))
                    .as("normalizing %s", sample)
                    .isEqualTo(sql);
        }
    }

    @Test
    void trimLiteralIsTheOneTheIndexMigrationUses() throws IOException {
        var migration = new ClassPathResource("db/migration/V1_87__Name_Similarity_Indexes.sql")
                .getContentAsString(StandardCharsets.UTF_8);

        assertThat(migration)
                .contains("btrim(display_name, " + NameSimilarityJooqRepository.DISPLAY_NAME_TRIM_LITERAL + ")");
    }

    @Test
    void probeRejectsThresholdsOutsideTheUnitInterval() {
        assertThatThrownBy(() -> new Probe("ns", "ext", List.of(), 0f, 0.7f, 4, 10, TIMEOUT))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Probe("ns", "ext", List.of(), 0.7f, 1.5f, 4, 10, TIMEOUT))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void probeRejectsATimeoutThatIsNotPositive() {
        assertThatThrownBy(() -> new Probe("ns", "ext", List.of(), 0.7f, 0.7f, 4, 10, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void appliesTheStatementTimeoutAndThresholdOfTheProbe() {
        NameSimilarityJooqRepository.applySettings(dsl, probe("other", "x" + word(), null, 0.55f));

        assertThat(currentSetting("statement_timeout")).isEqualTo("10s");
        assertThat(currentSetting("pg_trgm.similarity_threshold")).isEqualTo("0.55");
    }

    @Test
    void insertsAnAllowOnlyOnceWhicheverWayRoundTheRaceGoes() {
        var lookalike = persistExtension(namespace(), "x" + word(), word());
        var original = persistExtension(namespace(), "x" + word(), word());
        em.flush();

        assertThat(repo.insertAllow(allow(lookalike, original))).isTrue();
        assertThat(repo.insertAllow(allow(original, lookalike))).isFalse();
        assertThat(
                dsl.fetchCount(
                        NAME_SIMILARITY_ALLOW,
                        NAME_SIMILARITY_ALLOW.EXTENSION_ID.in(lookalike.getId(), original.getId())))
                .isEqualTo(1);
    }

    @Test
    void insertsANamespaceAllowOnlyOnceWhicheverWayRoundTheRaceGoes() {
        var lookalike = namespace();
        var original = namespace();
        em.flush();

        assertThat(repo.insertAllow(namespaceAllow(lookalike, original))).isTrue();
        assertThat(repo.insertAllow(namespaceAllow(original, lookalike))).isFalse();
        assertThat(
                dsl.fetchCount(
                        NAME_SIMILARITY_ALLOW,
                        NAME_SIMILARITY_ALLOW.NAMESPACE_ID.in(lookalike.getId(), original.getId())))
                .isEqualTo(1);
    }

    private static NameSimilarityAllow namespaceAllow(Namespace namespace, Namespace other) {
        var allow = new NameSimilarityAllow();
        allow.setNamespaceId(namespace.getId());
        allow.setOtherNamespaceId(other.getId());
        allow.setField(NameSimilarityField.NAMESPACE);
        allow.setSimilarity(0.5f);
        allow.setLookalikeValue(namespace.getName());
        allow.setOtherValue(other.getName());
        allow.setDecidedAt(PUBLISHED);
        return allow;
    }

    private String currentSetting(String setting) {
        return dsl.select(DSL.function("current_setting", String.class, DSL.inline(setting)))
                .fetchOne(0, String.class);
    }

    private static NameSimilarityAllow allow(Extension extension, Extension other) {
        var allow = new NameSimilarityAllow();
        allow.setExtensionId(extension.getId());
        allow.setOtherExtensionId(other.getId());
        allow.setField(NameSimilarityField.DISPLAY_NAME);
        allow.setSimilarity(1f);
        allow.setLookalikeValue("value");
        allow.setOtherValue("value");
        allow.setDecidedAt(PUBLISHED);
        return allow;
    }

    @Test
    void listsFlaggedExtensionsByTheirLatestFlagNewestFirst() {
        var fixture = flaggedFixture();

        // One threat per step, so the walk resumes inside a scan and between scans flagged at one instant.
        var walked = repo.findCandidates(fixture.scannerType(), null, null, 100_000, TIMEOUT, 1, 1_000);

        assertThat(ofInterest(walked, fixture)).extracting(Candidate::extensionId, Candidate::flaggedAt)
                .containsExactly(
                        tuple(fixture.reflagged().getId(), FLAGGED),
                        tuple(fixture.tiedLater().getId(), FLAGGED.minusDays(1)),
                        tuple(fixture.tiedEarlier().getId(), FLAGGED.minusDays(1)),
                        tuple(fixture.manyMatches().getId(), FLAGGED.minusDays(2)),
                        tuple(fixture.otherCase().getId(), FLAGGED.minusDays(4)),
                        tuple(fixture.sharesDisplayName().getId(), null));
    }

    @Test
    void walkAndOneGoLookupAgree() {
        var fixture = flaggedFixture();

        var walked = repo.findCandidates(fixture.scannerType(), null, null, 100_000, TIMEOUT, 1, 1_000);
        var inOneGo = repo.findCandidates(fixture.scannerType(), null, null, 100_000, TIMEOUT, 1, 1);

        assertThat(ofInterest(inOneGo, fixture)).isEqualTo(ofInterest(walked, fixture)).hasSize(6);
    }

    @Test
    void pagesThroughTheFlaggedExtensions() {
        var fixture = flaggedFixture();

        var first = repo.findCandidates(fixture.scannerType(), null, null, 1, TIMEOUT, 1, 3);
        var page = repo.findCandidates(fixture.scannerType(), first.getLast().position(), null, 2, TIMEOUT, 1, 3);

        assertThat(first).extracting(Candidate::extensionId).containsExactly(fixture.reflagged().getId());
        assertThat(page).extracting(Candidate::extensionId)
                .containsExactly(fixture.tiedLater().getId(), fixture.tiedEarlier().getId());
    }

    @Test
    void pagesNeitherRepeatNorSkipWhenExtensionsAreFlaggedInBetween() {
        var fixture = flaggedFixture();
        var first = repo.findCandidates(fixture.scannerType(), null, null, 2, TIMEOUT, 1, 3);

        // Newly flagged, and listed already but flagged again: neither belongs after the first page.
        var newlyFlagged = persistExtension(namespace(), "ext" + word(), word() + " Tools");
        flag(fixture.scannerType(), newlyFlagged, FLAGGED.plusDays(2), 1, false);
        flag(fixture.scannerType(), fixture.tiedLater(), FLAGGED.plusDays(2), 1, false);
        em.flush();
        var page = repo.findCandidates(fixture.scannerType(), first.getLast().position(), null, 2, TIMEOUT, 1, 3);

        assertThat(first).extracting(Candidate::extensionId)
                .containsExactly(fixture.reflagged().getId(), fixture.tiedLater().getId());
        assertThat(page).extracting(Candidate::extensionId)
                .containsExactly(fixture.tiedEarlier().getId(), fixture.manyMatches().getId());
    }

    @Test
    void walkReadsThreatsOffTheirIndex() {
        dsl.execute("SET LOCAL enable_seqscan = off");
        dsl.execute("SET LOCAL enable_bitmapscan = off");

        var plan = dsl.explain(
                NameSimilarityJooqRepository.flaggedStepQuery(dsl, "TEST_" + word(), FLAGGED, 42L, 1024)).plan();

        assertThat(plan).containsPattern("Index (Only )?Scan using extension_threat_type_detected_idx")
                .contains("ROW(detected_at, scan_id) <")
                .doesNotContain("Sort Key: extension_threat");
    }

    /**
     * Extensions flagged by a scanner type of their own, as the scanner would flag them, plus one
     * never flagged whose display name another namespace's extension (the reflagged one) shares.
     */
    private FlaggedFixture flaggedFixture() {
        var scannerType = "TEST_" + word();
        var sharedName = word() + " Tools";
        var reflagged = persistExtension(namespace(), "ext" + word(), sharedName);
        var tiedEarlier = persistExtension(namespace(), "ext" + word(), word() + " Tools");
        var tiedLater = persistExtension(namespace(), "ext" + word(), word() + " Tools");
        var manyMatches = persistExtension(namespace(), "ext" + word(), word() + " Tools");
        var otherCase = persistExtension(namespace(), "ext" + word(), word() + " Tools");
        var inactive = persistExtension(namespace(), "ext" + word(), word() + " Tools");
        inactive.setActive(false);
        var sharesDisplayName = persistExtension(namespace(), "ext" + word(), sharedName);

        flag(scannerType, reflagged, FLAGGED.minusDays(3), 1, false);
        flag(scannerType, otherCase, FLAGGED.minusDays(4), 1, true);
        flag(scannerType, manyMatches, FLAGGED.minusDays(2), 3, false);
        flag(scannerType, tiedEarlier, FLAGGED.minusDays(1), 2, false);
        flag(scannerType, tiedLater, FLAGGED.minusDays(1), 2, false);
        flag(scannerType, reflagged, FLAGGED, 1, false);
        flag(scannerType, inactive, FLAGGED.plusDays(1), 1, false);
        em.flush();
        return new FlaggedFixture(
                scannerType,
                reflagged,
                tiedEarlier,
                tiedLater,
                manyMatches,
                otherCase,
                inactive,
                sharesDisplayName);
    }

    private static List<Candidate> ofInterest(List<Candidate> candidates, FlaggedFixture fixture) {
        return candidates.stream().filter(candidate -> fixture.ids().contains(candidate.extensionId())).toList();
    }

    /** A scan of the extension recording {@code threats} threats of the scanner type, all at one instant. */
    private void flag(String scannerType, Extension extension, LocalDateTime at, int threats, boolean upperCase) {
        var scan = new ExtensionScan();
        var namespaceName = extension.getNamespace().getName();
        scan.setNamespaceName(upperCase ? namespaceName.toUpperCase(Locale.ROOT) : namespaceName);
        scan.setExtensionName(upperCase ? extension.getName().toUpperCase(Locale.ROOT) : extension.getName());
        scan.setExtensionVersion("1.0.0");
        scan.setTargetPlatform(TargetPlatform.NAME_UNIVERSAL);
        scan.setUniversalTargetPlatform(true);
        scan.setPublisher("name-similarity-publisher");
        scan.setStartedAt(at);
        scan.setStatus(ScanStatus.PASSED);
        em.persist(scan);

        for (var i = 0; i < threats; i++) {
            var threat = new ExtensionThreat();
            threat.setScan(scan);
            threat.setType(scannerType);
            threat.setRuleName("DISPLAY_NAME");
            threat.setReason("flagged by the test");
            threat.setEnforced(false);
            threat.setDetectedAt(at);
            em.persist(threat);
        }
    }

    private List<Match> find(Probe probe, Extension... ofInterest) {
        em.flush();
        Set<Long> ids = Arrays.stream(ofInterest).map(Extension::getId).collect(Collectors.toSet());
        return repo.findSimilar(probe).stream().filter(match -> ids.contains(match.extensionId())).toList();
    }

    private static Probe probe(
            String namespaceName,
            String extensionName,
            @Nullable String displayName,
            float threshold
    ) {
        Collection<String> displayNames = displayName == null ? List.of() : List.of(displayName);
        return new Probe(namespaceName, extensionName, displayNames, threshold, threshold, 4, 50, TIMEOUT);
    }

    /**
     * The fixture tables are nearly empty, so the planner would rather read them whole. The trigram filter
     * runs in a step of its own, so with sequential scans off the index is the cheapest way left to read
     * it, provided the query's expression matches the index's.
     */
    private void disablePlansThatBypassTrigramIndexes() {
        dsl.execute("SET LOCAL enable_seqscan = off");
    }

    /**
     * The index has to be searched with the % comparison. Merely reading it does not show the expressions
     * match: being partial on active, it also stands in for a scan of the active rows, with % left as a
     * filter on every one of them.
     */
    private static void assertSearchesTrigramIndex(String plan, String index) {
        var lines = plan.lines().toList();
        var scan = -1;
        for (var i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains("Bitmap Index Scan on " + index)) {
                scan = i;
            }
        }
        assertThat(scan).as("plan reads %s:%n%s", index, plan).isNotNegative();
        assertThat(lines.get(scan + 1)).as("plan searches %s with %%:%n%s", index, plan)
                .contains("Index Cond:")
                .contains(" % ");
    }

    private float sqlSimilarity(String first, String second) {
        return dsl.select(DSL.function("similarity", Float.class, DSL.val(first), DSL.val(second)))
                .fetchOne(0, Float.class);
    }

    /** Eight random letters: their trigrams are as good as unique within the shared database. */
    private static String word() {
        var random = ThreadLocalRandom.current();
        var word = new StringBuilder();
        for (var i = 0; i < 8; i++) {
            word.append((char) ('a' + random.nextInt(26)));
        }
        return word.toString();
    }

    /** Extensions in namespaces of their own sharing one display name, in the order they were stored. */
    private List<Extension> sameDisplayName(String displayName, int count) {
        var extensions = new ArrayList<Extension>();
        for (var i = 0; i < count; i++) {
            extensions.add(persistExtension(namespace(), "x" + word(), displayName));
        }
        return extensions;
    }

    /** A probe of the display name alone, from a namespace of no fixture, keeping at most {@code limit}. */
    private static Probe limited(String displayName, int limit) {
        return new Probe("other", "x" + word(), List.of(displayName), 0.7f, 0.7f, 4, limit, TIMEOUT);
    }

    private Namespace namespace() {
        return persistNamespace("ns" + word());
    }

    private Namespace persistNamespace(String name) {
        var namespace = new Namespace();
        namespace.setName(name);
        namespace.setPublicId(UUID.randomUUID().toString());
        em.persist(namespace);
        return namespace;
    }

    private Extension persistExtension(Namespace namespace, String name, String displayName) {
        var extension = new Extension();
        extension.setName(name);
        extension.setNamespace(namespace);
        extension.setPublicId(UUID.randomUUID().toString());
        extension.setActive(true);
        extension.setPublishedDate(PUBLISHED);
        em.persist(extension);
        persistVersion(extension, "1.0.0", displayName);
        return extension;
    }

    private void persistVersion(Extension extension, String version, String displayName) {
        var extVersion = new ExtensionVersion();
        extVersion.setVersion(version);
        extVersion.setTargetPlatform(TargetPlatform.NAME_UNIVERSAL);
        extVersion.setExtension(extension);
        extVersion.setPublishedBy(publisher());
        extVersion.setActive(true);
        extVersion.setDisplayName(displayName);
        extVersion.setTimestamp(PUBLISHED);
        em.persist(extVersion);
        extension.getVersions().add(extVersion);
    }

    private UserData publisher() {
        if (publisher == null) {
            publisher = new UserData();
            publisher.setLoginName("name-similarity-" + word());
            publisher.setProvider("github");
            em.persist(publisher);
        }
        return publisher;
    }

    private record FlaggedFixture(
            String scannerType,
            Extension reflagged,
            Extension tiedEarlier,
            Extension tiedLater,
            Extension manyMatches,
            Extension otherCase,
            Extension inactive,
            Extension sharesDisplayName
    ) {
        Set<Long> ids() {
            return Set.of(
                    reflagged.getId(),
                    tiedEarlier.getId(),
                    tiedLater.getId(),
                    manyMatches.getId(),
                    otherCase.getId(),
                    inactive.getId(),
                    sharesDisplayName.getId());
        }
    }
}
