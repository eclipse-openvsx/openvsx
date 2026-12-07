/******************************************************************************
 * Copyright (c) 2024 Precies. Software OU and others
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
package org.eclipse.openvsx.extension_control;

import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.jobrunr.scheduling.JobRequestScheduler;
import org.jobrunr.scheduling.cron.Cron;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.eclipse.openvsx.cache.CacheService;
import org.eclipse.openvsx.entities.UserData;
import org.eclipse.openvsx.migration.HandlerJobRequest;
import org.eclipse.openvsx.repositories.RepositoryService;
import org.eclipse.openvsx.search.SearchUtilService;
import org.eclipse.openvsx.util.ExtensionId;
import org.eclipse.openvsx.util.NamingUtil;
import org.eclipse.openvsx.util.TimeUtil;

@Component
public class ExtensionControlService {

    protected final Logger logger = LoggerFactory.getLogger(ExtensionControlService.class);

    private final JobRequestScheduler scheduler;
    private final RepositoryService repositories;
    private final EntityManager entityManager;
    private final SearchUtilService search;
    private final CacheService cache;

    @Value("${ovsx.data.mirror.enabled:false}")
    boolean mirrorEnabled;

    @Value("${ovsx.extension-control.enabled:true}")
    boolean enabled;

    @Value("${ovsx.extension-control.delete-transitively:false}")
    boolean deleteTransitively;

    @Value("${ovsx.extension-control.update-on-start:false}")
    boolean updateOnStart;

    @Value("${ovsx.migrations.delay.seconds:0}")
    long delay;

    // Sits on the publish request path (isMalicious -> getMaliciousExtensionIds); without an explicit
    // timeout, a stalled connection to GitHub parks the servlet thread forever.
    private static final int FETCH_CONNECT_TIMEOUT_MS = 10_000;
    private static final int FETCH_READ_TIMEOUT_MS = 10_000;

    // One retry for transient network failures only: a malformed response would fail identically on
    // an immediate retry against the same URL, so JacksonException is not retried.
    private static final int FETCH_MAX_ATTEMPTS = 2;

    // Last successfully parsed malicious-extension list, reused when a refresh fails after eviction
    // instead of leaving the publish-time check with nothing to compare against.
    private volatile List<String> lastKnownMaliciousExtensionIds = Collections.emptyList();

    public ExtensionControlService(
            JobRequestScheduler scheduler,
            RepositoryService repositories,
            EntityManager entityManager,
            SearchUtilService search,
            CacheService cache
    ) {
        this.scheduler = scheduler;
        this.repositories = repositories;
        this.entityManager = entityManager;
        this.search = search;
        this.cache = cache;
    }

    @EventListener
    public void applicationStarted(ApplicationStartedEvent event) {
        if (!enabled || mirrorEnabled) {
            scheduler.deleteRecurringJob("UpdateExtensionControl");
        } else {
            if (updateOnStart) {
                scheduler.schedule(
                        TimeUtil.getCurrentUTC().plusSeconds(delay),
                        new HandlerJobRequest<>(ExtensionControlJobRequestHandler.class));
            }

            var schedule = Cron.daily(1, 8);
            logger.info("Scheduling update extension control job with schedule '{}'", schedule);
            scheduler.scheduleRecurrently(
                    "UpdateExtensionControl",
                    schedule,
                    ZoneId.of("UTC"),
                    new HandlerJobRequest<>(ExtensionControlJobRequestHandler.class));
        }
    }

    @Transactional
    public UserData createExtensionControlUser() {
        var userName = "ExtensionControlUser";
        var user = repositories.findUserByLoginName("system", userName);
        if (user == null) {
            user = new UserData();
            user.setProvider("system");
            user.setLoginName(userName);
            entityManager.persist(user);
        }
        return user;
    }

    @Transactional
    public void updateExtension(
            ExtensionId extensionId,
            boolean deprecated,
            ExtensionId replacementId,
            boolean downloadable
    ) {
        var extension = repositories.findExtension(extensionId.extension(), extensionId.namespace());
        if (extension == null) {
            return;
        }

        var wasDeprecated = extension.isDeprecated();
        var oldReplacement = extension.getReplacement();
        extension.setDeprecated(deprecated);
        extension.setDownloadable(downloadable);
        if (!deprecated || replacementId == null) {
            // The control file is the source of truth: no replacement listed means none stored.
            // LocalRegistryService#toReplacementJson surfaces it regardless of the deprecated flag.
            extension.setReplacement(null);
        } else {
            var replacement = repositories.findExtension(replacementId.extension(), replacementId.namespace());
            if (replacement != null && replacement.getId() == extension.getId()) {
                // A self-reference is meaningless and makes Extension#hashCode recurse forever.
                logger.warn(
                        "Ignoring self-referencing replacement configured for {}",
                        NamingUtil.toExtensionId(extension));
                extension.setReplacement(null);
            } else if (replacement == null || !replacement.isActive()) {
                // Never point at a replacement that does not exist or has no active version; such a
                // pointer would surface a dead replacement link on the extension.
                if (replacement != null) {
                    logger.info(
                            "Ignoring inactive replacement {} configured for {}",
                            NamingUtil.toExtensionId(replacement),
                            NamingUtil.toExtensionId(extension));
                }
                extension.setReplacement(null);
            } else {
                extension.setReplacement(replacement);
            }
        }

        // The replacement is part of the (cached) extension JSON, so evict when it changes too, not
        // only when the deprecated flag flips. Compare by id, as the entity equals() is identity-based.
        var replacementChanged = !Objects.equals(
                oldReplacement != null ? oldReplacement.getId() : null,
                extension.getReplacement() != null ? extension.getReplacement().getId() : null);
        if (deprecated != wasDeprecated || replacementChanged) {
            cache.evictNamespaceDetails(extension);
            cache.evictLatestExtensionVersion(extension);
            cache.evictExtensionJsons(extension);
            search.updateSearchEntry(extension);
        }
    }

    public JsonNode getExtensionControlJson() throws IOException {
        var url = URI
                .create("https://github.com/open-vsx/publish-extensions/raw/master/extension-control/extensions.json")
                .toURL();
        for (var attempt = 1;; attempt++) {
            try {
                return fetchExtensionControlJson(url);
            } catch (IOException e) {
                if (attempt >= FETCH_MAX_ATTEMPTS) {
                    throw e;
                }
                logger.warn(
                        "Attempt {} of {} to fetch extension control JSON failed, retrying",
                        attempt,
                        FETCH_MAX_ATTEMPTS,
                        e);
            }
        }
    }

    JsonNode fetchExtensionControlJson(URL url) throws IOException {
        var connection = url.openConnection();
        connection.setConnectTimeout(FETCH_CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(FETCH_READ_TIMEOUT_MS);
        try (var inputStream = connection.getInputStream()) {
            return JsonMapper.shared().readValue(inputStream, JsonNode.class);
        }
    }

    // The shared cache is managed manually here rather than via @Cacheable, specifically so a cache hit
    // - which @Cacheable would otherwise serve without ever running this method's body, on every
    // replica that never itself sees a miss - still updates the per-instance fallback below. This
    // method returns only a genuine cache hit or a freshly validated fetch; on any failure it throws
    // rather than inventing a return value, leaving the choice of what to serve instead entirely to
    // callers via getLastKnownMaliciousExtensionIds().
    public List<String> getMaliciousExtensionIds() throws IOException {
        if (!enabled) {
            return Collections.emptyList();
        }

        List<String> cached = null;
        try {
            cached = cache.getMaliciousExtensions();
        } catch (RuntimeException e) {
            // A flaky cache read must not block a live fetch attempt when one might still succeed.
            logger.warn("Failed to read the shared malicious-extensions cache, fetching a fresh copy", e);
        }
        if (cached != null) {
            lastKnownMaliciousExtensionIds = cached;
            return cached;
        }

        var json = getExtensionControlJson();
        var malicious = json.get("malicious");
        if (malicious == null || !malicious.isArray()) {
            throw new IOException("field 'malicious' is not an array");
        }

        var list = new ArrayList<String>();
        malicious.forEach(node -> list.add(node.asString()));
        refreshMaliciousExtensionIds(list);
        return lastKnownMaliciousExtensionIds;
    }

    /**
     * The last successfully fetched malicious-extension list, kept per-instance (not cached/shared) so a
     * failed refresh can fall back to it without ever writing it into the shared cache.
     */
    public List<String> getLastKnownMaliciousExtensionIds() {
        return lastKnownMaliciousExtensionIds;
    }

    /**
     * Called by the daily extension-control job once it has fetched a fresh malicious-extension list, so
     * getMaliciousExtensionIds()'s shared cache and per-instance fallback both reflect it immediately
     * instead of drifting for up to their own, independent TTL.
     */
    public void refreshMaliciousExtensionIds(List<String> maliciousExtensionIds) {
        var result = List.copyOf(maliciousExtensionIds);
        // Update the per-instance fallback first: it never touches Redis, so it must not depend on the
        // shared-cache write below succeeding.
        lastKnownMaliciousExtensionIds = result;
        try {
            cache.refreshMaliciousExtensions(result);
        } catch (RuntimeException e) {
            // Best-effort: the daily job (retries = 0) calls this before purging and before processing
            // deprecated extensions, so a Redis outage here must not abort the rest of that work. The
            // per-instance fallback above is already up to date regardless.
            logger.error("Failed to refresh the shared malicious-extensions cache", e);
        }
    }
}
