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

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * Configuration of the NAME_SIMILARITY scanner, which flags a version whose extension name or display
 * name matches or resembles another namespace's active extension, and of the name squatting admin
 * dashboard that looks those flags up again.
 * <p>
 * By default the scanner only flags the version for an admin to review: its threats are not enforced, and
 * a failed scan does not hold up activation. Like every scanner it runs only while
 * {@code ovsx.scanning.enabled} is set.
 * <p>
 * Configuration example:
 * <pre>
 * ovsx:
 *   scanning:
 *     name-similarity:
 *       enabled: true               # default: true
 *       enforced: false             # quarantine a version with a match, default: false
 *       required: false             # a failed scan holds up activation, default: false
 *       name-threshold: 0.7         # trigram similarity of extension names, default: 0.7
 *       display-name-threshold: 0.7 # trigram similarity of display names, default: 0.7
 *       min-fuzzy-length: 4         # shorter names only match exactly, default: 4
 *       max-matches: 10             # matches looked up per field and name, default: 10
 *       statement-timeout: 10s      # cancels a lookup that runs longer, default: 10s
 *       namespace-pairs-statement-timeout: 60s # the same for the namespaces view, default: 60s
 *       popular-namespace-downloads: 10000 # see below, default: 10000
 *       popular-namespace-ratio: 10        # see below, default: 10
 * </pre>
 * The dashboard's namespaces view shows popular targets by default: pairs where the namespace with more
 * downloads has at least {@code popular-namespace-downloads} of them, and {@code popular-namespace-ratio}
 * times as many as the other.
 */
@Configuration
public class NameSimilarityCheckConfig {

    /**
     * Property: {@code ovsx.scanning.name-similarity.enabled}
     * Default: {@code true}
     */
    @Value("${ovsx.scanning.name-similarity.enabled:true}")
    private boolean enabled;

    /**
     * Whether a match quarantines the version instead of only flagging it.
     * <p>
     * Property: {@code ovsx.scanning.name-similarity.enforced}
     * Default: {@code false}
     */
    @Value("${ovsx.scanning.name-similarity.enforced:false}")
    private boolean enforced;

    /**
     * Whether a scan that fails, such as one whose lookup ran out of its statement timeout, holds up
     * activation of the version.
     * <p>
     * Property: {@code ovsx.scanning.name-similarity.required}
     * Default: {@code false}
     */
    @Value("${ovsx.scanning.name-similarity.required:false}")
    private boolean required;

    /**
     * Lowest trigram similarity, above 0 and at most 1, at which two extension names count as a match.
     * <p>
     * Property: {@code ovsx.scanning.name-similarity.name-threshold}
     * Default: {@code 0.7}
     */
    @Value("${ovsx.scanning.name-similarity.name-threshold:0.7}")
    private float nameThreshold;

    /**
     * Lowest trigram similarity, above 0 and at most 1, at which two display names count as a match.
     * <p>
     * Property: {@code ovsx.scanning.name-similarity.display-name-threshold}
     * Default: {@code 0.7}
     */
    @Value("${ovsx.scanning.name-similarity.display-name-threshold:0.7}")
    private float displayNameThreshold;

    /**
     * Names shorter than this, once normalized, only match exactly: trigram scores of very short strings
     * say little.
     * <p>
     * Property: {@code ovsx.scanning.name-similarity.min-fuzzy-length}
     * Default: {@code 4}
     */
    @Value("${ovsx.scanning.name-similarity.min-fuzzy-length:4}")
    private int minFuzzyLength;

    /**
     * Most matches looked up per field and name, which bounds the work a very generic name causes.
     * <p>
     * Property: {@code ovsx.scanning.name-similarity.max-matches}
     * Default: {@code 10}
     */
    @Value("${ovsx.scanning.name-similarity.max-matches:10}")
    private int maxMatches;

    /**
     * How long one lookup may run before the database cancels it. A cancelled lookup fails the scan, or
     * the dashboard page that asked for it.
     * <p>
     * Property: {@code ovsx.scanning.name-similarity.statement-timeout}
     * Default: {@code 10s}
     */
    @Value("${ovsx.scanning.name-similarity.statement-timeout:10s}")
    private Duration statementTimeout;

    /**
     * How long the dashboard's lookup of every namespace pair may run before the database cancels it. It
     * reads every namespace, so it needs longer than a lookup of one name.
     * <p>
     * Property: {@code ovsx.scanning.name-similarity.namespace-pairs-statement-timeout}
     * Default: {@code 60s}
     */
    @Value("${ovsx.scanning.name-similarity.namespace-pairs-statement-timeout:60s}")
    private Duration namespacePairsStatementTimeout;

    /**
     * Downloads of its active extensions from which the namespace of a pair counts as a popular target, so
     * the dashboard's default namespaces view shows the pair. Must not be negative.
     * <p>
     * Property: {@code ovsx.scanning.name-similarity.popular-namespace-downloads}
     * Default: {@code 10000}
     */
    @Value("${ovsx.scanning.name-similarity.popular-namespace-downloads:10000}")
    private long popularNamespaceDownloads;

    /**
     * How many times the other namespace's downloads a popular target needs, at least 1. It keeps out pairs
     * of two established namespaces, which are rarely one squatting on the other.
     * <p>
     * Property: {@code ovsx.scanning.name-similarity.popular-namespace-ratio}
     * Default: {@code 10}
     */
    @Value("${ovsx.scanning.name-similarity.popular-namespace-ratio:10}")
    private double popularNamespaceRatio;

    @PostConstruct
    void validate() {
        requireThreshold("name-threshold", nameThreshold);
        requireThreshold("display-name-threshold", displayNameThreshold);
        if (minFuzzyLength < 1) {
            throw new IllegalStateException(
                    "ovsx.scanning.name-similarity.min-fuzzy-length must be at least 1: " + minFuzzyLength);
        }
        if (maxMatches < 1) {
            throw new IllegalStateException(
                    "ovsx.scanning.name-similarity.max-matches must be at least 1: " + maxMatches);
        }
        if (statementTimeout == null || statementTimeout.isNegative() || statementTimeout.isZero()) {
            throw new IllegalStateException(
                    "ovsx.scanning.name-similarity.statement-timeout must be positive: " + statementTimeout);
        }
        if (namespacePairsStatementTimeout == null || namespacePairsStatementTimeout.isNegative()
                || namespacePairsStatementTimeout.isZero()) {
            throw new IllegalStateException(
                    "ovsx.scanning.name-similarity.namespace-pairs-statement-timeout must be positive: "
                            + namespacePairsStatementTimeout);
        }
        if (popularNamespaceDownloads < 0) {
            throw new IllegalStateException(
                    "ovsx.scanning.name-similarity.popular-namespace-downloads must not be negative: "
                            + popularNamespaceDownloads);
        }
        if (!(popularNamespaceRatio >= 1)) {
            throw new IllegalStateException(
                    "ovsx.scanning.name-similarity.popular-namespace-ratio must be at least 1: "
                            + popularNamespaceRatio);
        }
    }

    private static void requireThreshold(String property, float value) {
        if (!(value > 0 && value <= 1)) {
            throw new IllegalStateException(
                    "ovsx.scanning.name-similarity." + property + " must be above 0 and at most 1: " + value);
        }
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isEnforced() {
        return enforced;
    }

    public boolean isRequired() {
        return required;
    }

    public float getNameThreshold() {
        return nameThreshold;
    }

    public float getDisplayNameThreshold() {
        return displayNameThreshold;
    }

    public int getMinFuzzyLength() {
        return minFuzzyLength;
    }

    public int getMaxMatches() {
        return maxMatches;
    }

    public Duration getStatementTimeout() {
        return statementTimeout;
    }

    public Duration getNamespacePairsStatementTimeout() {
        return namespacePairsStatementTimeout;
    }

    public long getPopularNamespaceDownloads() {
        return popularNamespaceDownloads;
    }

    public double getPopularNamespaceRatio() {
        return popularNamespaceRatio;
    }
}
