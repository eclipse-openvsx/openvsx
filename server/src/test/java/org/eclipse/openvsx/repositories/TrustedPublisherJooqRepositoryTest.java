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

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import org.eclipse.openvsx.AbstractPostgresContainerTest;
import org.eclipse.openvsx.entities.Extension;
import org.eclipse.openvsx.entities.Namespace;
import org.eclipse.openvsx.entities.TrustedPublisher;
import org.eclipse.openvsx.entities.UserData;
import org.eclipse.openvsx.repositories.TrustedPublisherJooqRepository.Filter;
import org.eclipse.openvsx.repositories.TrustedPublisherJooqRepository.Status;
import org.eclipse.openvsx.repositories.TrustedPublisherJooqRepository.StatusCounts;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = JooqOnlyTestConfig.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Transactional
class TrustedPublisherJooqRepositoryTest extends AbstractPostgresContainerTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 12, 0);

    @Autowired
    TrustedPublisherJooqRepository repo;

    @Autowired
    EntityManager em;

    // unique per test, so rows other tests left in the shared container never match a search
    private String prefix;

    private UserData alice;
    private UserData bob;

    private final Map<String, Namespace> namespaces = new HashMap<>();

    @BeforeEach
    void setUp() {
        prefix = "tp" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        alice = persistUser(prefix + "-alice");
        bob = persistUser(prefix + "-bob");
    }

    @Test
    void namespaceAndExtensionMatchTheirOwnNameOnly() {
        var tools = persist("acme", "tools", "github", Map.of("owner", "tools"), alice, 1, null);
        var linter = persist("acme", "linter", "github", Map.of("owner", "acme"), alice, 2, null);
        var other = persist("other", "acme-tools", "github", Map.of("owner", "x"), alice, 3, null);
        em.flush();

        assertThat(find(new Filter(prefix + "-ACME", null, null, null, null)))
                .containsExactlyInAnyOrder(tools.getId(), linter.getId());
        assertThat(find(new Filter(prefix, "tools", null, null, null)))
                .containsExactlyInAnyOrder(tools.getId(), other.getId());
        // every field must match
        assertThat(find(new Filter(prefix + "-acme", "tools", null, null, null))).containsExactly(tools.getId());
    }

    @Test
    void repositoryMatchesRegistrationValuesAndTheirPathsButNotKeys() {
        var github = persist("a", "ext", "github", Map.of("owner", "acme", "repo", "vscode-tools"), alice, 1, null);
        var gitlab = persist("b", "ext", "gitlab", Map.of("namespace", "group/sub", "project", "lint"), alice, 2, null);
        em.flush();

        assertThat(find(new Filter(prefix, null, "VSCODE-tools", null, null))).containsExactly(github.getId());
        // the path as the dashboard shows it, which is no single value
        assertThat(find(new Filter(prefix, null, "acme/vscode", null, null))).containsExactly(github.getId());
        assertThat(find(new Filter(prefix, null, "group/sub/lint", null, null))).containsExactly(gitlab.getId());
        // "owner" is a key on every GitHub row, not a value
        assertThat(find(new Filter(prefix, null, "owner", null, null))).isEmpty();
    }

    @Test
    void wildcardsInTheFiltersAreMatchedLiterally() {
        persist("ns", "ext", "github", Map.of("owner", "acme"), alice, 1, null);
        em.flush();

        assertThat(find(new Filter(prefix + "%", null, null, null, null))).isEmpty();
        assertThat(find(new Filter(prefix + "_ns", null, null, null, null))).isEmpty();
        assertThat(find(new Filter(prefix, null, "ac_e", null, null))).isEmpty();
    }

    @Test
    void filtersByProviderAndStatus() {
        var github = persist("a", "ext", "github", Map.of("owner", "acme"), alice, 1, null);
        var gitlab = persist("b", "ext", "gitlab", Map.of("namespace", "acme"), alice, 2, null);
        var pending = persist("c", "ext", "github", Map.of("owner", "acme"), alice, 3, NOW.plusDays(1));
        var expired = persist("d", "ext", "github", Map.of("owner", "acme"), alice, 4, NOW.minusMinutes(1));
        em.flush();

        assertThat(find(new Filter(prefix, null, null, "gitlab", null))).containsExactly(gitlab.getId());
        assertThat(find(new Filter(prefix, null, null, null, Status.PENDING))).containsExactly(pending.getId());
        assertThat(find(new Filter(prefix, null, null, null, Status.EXPIRED))).containsExactly(expired.getId());
        assertThat(find(new Filter(prefix, null, null, "github", Status.ACTIVE))).containsExactly(github.getId());
    }

    @Test
    void countsTheRegistrationsOfEachProviderByStatus() {
        // provider ids of this test only: other tests' registrations share the database
        var github = prefix + "-github";
        var gitlab = prefix + "-gitlab";
        persist("a", "ext", github, Map.of(), alice, 1, null);
        persist("b", "ext", github, Map.of(), alice, 2, null);
        persist("c", "ext", github, Map.of(), alice, 3, NOW.plusDays(1));
        persist("d", "ext", gitlab, Map.of(), alice, 4, NOW.minusMinutes(1));
        em.flush();

        assertThat(repo.countByProvider(NOW))
                .containsEntry(github, new StatusCounts(2, 1, 0))
                .containsEntry(gitlab, new StatusCounts(0, 0, 1));
    }

    @Test
    void sortsNewestFirstByDefaultAndPagesWithATotal() {
        var oldest = persist("a", "ext", "github", Map.of(), bob, 1, null);
        var middle = persist("c", "ext", "github", Map.of(), alice, 2, null);
        var newest = persist("b", "ext", "github", Map.of(), alice, 3, null);
        em.flush();
        var all = new Filter(prefix, null, null, null, null);

        var firstPage = repo.findIds(all, NOW, PageRequest.of(0, 2));
        assertThat(firstPage.getContent()).containsExactly(newest.getId(), middle.getId());
        assertThat(firstPage.getTotalElements()).isEqualTo(3);
        assertThat(repo.findIds(all, NOW, PageRequest.of(1, 2)).getContent()).containsExactly(oldest.getId());

        assertThat(repo.findIds(all, NOW, PageRequest.of(0, 10, Sort.by("extension"))).getContent())
                .containsExactly(oldest.getId(), newest.getId(), middle.getId());
        assertThat(
                repo.findIds(all, NOW, PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "createdBy"))).getContent())
                .first().isEqualTo(oldest.getId());
    }

    private List<Long> find(Filter filter) {
        return repo.findIds(filter, NOW, PageRequest.of(0, 10)).getContent();
    }

    private UserData persistUser(String loginName) {
        var user = new UserData();
        user.setLoginName(loginName);
        user.setProvider("github");
        em.persist(user);
        return user;
    }

    private TrustedPublisher persist(
            String namespaceSuffix,
            String extensionName,
            String provider,
            Map<String, String> registration,
            UserData createdBy,
            int minutesAfterNow,
            @Nullable LocalDateTime codeExpiry
    ) {
        var namespace = namespaces.computeIfAbsent(namespaceSuffix, suffix -> {
            var created = new Namespace();
            created.setName(prefix + "-" + suffix);
            em.persist(created);
            return created;
        });
        var extension = new Extension();
        extension.setName(extensionName);
        extension.setNamespace(namespace);
        em.persist(extension);

        var publisher = new TrustedPublisher();
        publisher.setExtension(extension);
        publisher.setProvider(provider);
        publisher.setRegistration(registration);
        publisher.setClaims(Map.of());
        publisher.setCreatedBy(createdBy);
        publisher.setCreatedTimestamp(NOW.plusMinutes(minutesAfterNow));
        // a code expiry makes it a pending registration
        if (codeExpiry != null) {
            publisher.setRegistrationCodeHash("0".repeat(64));
            publisher.setRegistrationCodeExpiry(codeExpiry);
        }
        em.persist(publisher);
        return publisher;
    }
}
