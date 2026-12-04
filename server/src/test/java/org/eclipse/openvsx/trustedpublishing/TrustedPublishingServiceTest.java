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
package org.eclipse.openvsx.trustedpublishing;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.util.Streamable;
import org.springframework.http.HttpStatus;

import org.eclipse.openvsx.accesstoken.AccessTokenService;
import org.eclipse.openvsx.entities.Extension;
import org.eclipse.openvsx.entities.Namespace;
import org.eclipse.openvsx.entities.TrustedPublisher;
import org.eclipse.openvsx.entities.UserData;
import org.eclipse.openvsx.json.AdminTrustedPublisherJson;
import org.eclipse.openvsx.json.AdminTrustedPublishingJson.Provider;
import org.eclipse.openvsx.json.AdminTrustedPublishingJson.ProviderState;
import org.eclipse.openvsx.repositories.RepositoryService;
import org.eclipse.openvsx.repositories.TrustedPublisherJooqRepository.Filter;
import org.eclipse.openvsx.repositories.TrustedPublisherJooqRepository.Status;
import org.eclipse.openvsx.repositories.TrustedPublisherJooqRepository.StatusCounts;
import org.eclipse.openvsx.trustedpublishing.TrustedPublishingConfig.GitLabInstance;
import org.eclipse.openvsx.util.ErrorResultException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the listings of {@link TrustedPublishingService}: the owners' list per namespace and the
 * registry-wide admin search.
 */
@ExtendWith(MockitoExtension.class)
class TrustedPublishingServiceTest {

    private static final String NAMESPACE = "foo";

    @Mock
    TrustedPublishingConfig config;

    @Mock
    RepositoryService repositories;

    @Mock
    AccessTokenService tokens;

    @Mock
    EntityManager entityManager;

    private final UserData user = new UserData();

    private final Namespace namespace = new Namespace();

    @Test
    void listsEveryRegistrationButOffersOnlyUntakenActiveExtensions() {
        when(config.isEnabled()).thenReturn(true);
        when(config.getActiveProviders()).thenReturn(List.of("github"));
        namespace.setId(1L);
        namespace.setName(NAMESPACE);
        when(repositories.findNamespace(NAMESPACE)).thenReturn(namespace);
        when(repositories.isNamespaceOwner(user, namespace)).thenReturn(true);

        // "gone" is inactive: it keeps its registration listed, but can not take a new one
        var registered = extension(1L, "registered");
        var free = extension(2L, "free");
        var gone = extension(3L, "gone");
        when(repositories.findAllExtensionNames(namespace)).thenReturn(List.of("free", "gone", "registered"));
        when(repositories.findActiveExtensionNames(namespace)).thenReturn(List.of("free", "registered"));
        when(repositories.findExtension("registered", namespace)).thenReturn(registered);
        when(repositories.findExtension("free", namespace)).thenReturn(free);
        when(repositories.findExtension("gone", namespace)).thenReturn(gone);

        var registeredPublisher = publisher(10L, registered);
        var gonePublisher = publisher(11L, gone);
        when(repositories.findTrustedPublishersByExtension(registered))
                .thenReturn(Streamable.of(registeredPublisher));
        when(repositories.findTrustedPublishersByExtension(free)).thenReturn(Streamable.empty());
        when(repositories.findTrustedPublishersByExtension(gone)).thenReturn(Streamable.of(gonePublisher));

        // config is used in ctor, so we must set up fixture and then create the service
        TrustedPublishingService service = new TrustedPublishingService(config, repositories, tokens, entityManager);
        var result = service.getTrustedPublishers(user, NAMESPACE);

        assertThat(result.publishers()).containsExactlyInAnyOrder(registeredPublisher, gonePublisher);
        assertThat(result.registrableExtensions()).containsExactly("free");
    }

    // The status endpoint hands this list straight to the client, so an unordered map would reshuffle
    // the providers offered in the registration dialog on every restart.
    @Test
    void offersProvidersInAStableOrderGitHubFirst() {
        when(config.isEnabled()).thenReturn(true);
        when(config.getActiveProviders()).thenReturn(List.of("github", "gitlab", "eclipse-gitlab"));
        var instances = new LinkedHashMap<String, GitLabInstance>();
        instances.put("gitlab", new GitLabInstance("GitLab", "https://gitlab.com"));
        instances.put("eclipse-gitlab", new GitLabInstance("Eclipse GitLab", "https://gitlab.eclipse.org"));
        when(config.getGitlab()).thenReturn(instances);

        var service = new TrustedPublishingService(config, repositories, tokens, entityManager);

        assertThat(service.getTrustedPublisherProviders().keySet())
                .containsExactly("github", "gitlab", "eclipse-gitlab");
    }

    // The page comes back in the order of the id query; the JPA lookup by id has no order of its own.
    @Test
    void adminSearchKeepsTheQueryOrderAndAddsWhatOnlyAdminsSee() {
        when(config.isEnabled()).thenReturn(true);
        when(config.getActiveProviders()).thenReturn(List.of("github"));
        namespace.setName(NAMESPACE);
        user.setLoginName("octocat");
        var first = publisher(10L, extension(1L, "first"));
        var second = publisher(11L, extension(2L, "second"));
        second.setProvider("gitlab");
        var pageable = PageRequest.of(0, 20, Sort.by("extension"));
        when(
                repositories
                        .searchTrustedPublisherIds(eq(new Filter("acme", null, null, null, null)), any(), eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(11L, 10L), pageable, 42));
        when(repositories.findTrustedPublishers(List.of(11L, 10L))).thenReturn(List.of(first, second));

        var service = new TrustedPublishingService(config, repositories, tokens, entityManager);
        var page = service.searchTrustedPublishers("acme", null, null, null, null, pageable);

        assertThat(page.getTotalElements()).isEqualTo(42);
        assertThat(page.getContent()).extracting(AdminTrustedPublisherJson::extension)
                .containsExactly("second", "first");
        var github = page.getContent().get(1);
        assertThat(github.providerName()).isEqualTo("GitHub");
        assertThat(github.providerActive()).isTrue();
        assertThat(github.createdBy().getLoginName()).isEqualTo("octocat");
        // not configured: no name to offer, and it can not publish
        var gitlab = page.getContent().get(0);
        assertThat(gitlab.providerName()).isNull();
        assertThat(gitlab.providerActive()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({ "active,ACTIVE", "pending,PENDING", "expired,EXPIRED" })
    void adminSearchMapsTheStatusToItsFilter(String param, Status status) {
        var pageable = PageRequest.of(0, 20);
        when(
                repositories.searchTrustedPublisherIds(
                        eq(new Filter(null, null, null, "github", status)),
                        any(),
                        eq(pageable)))
                .thenReturn(new PageImpl<>(List.of(), pageable, 0));

        var service = new TrustedPublishingService(config, repositories, tokens, entityManager);

        assertThat(service.searchTrustedPublishers(null, null, null, "github", param, pageable)).isEmpty();
    }

    @Test
    void adminSearchRejectsAnUnknownStatusOrSortProperty() {
        var service = new TrustedPublishingService(config, repositories, tokens, entityManager);

        assertThatThrownBy(
                () -> service.searchTrustedPublishers(null, null, null, null, "revoked", PageRequest.of(0, 20)))
                .isInstanceOf(ErrorResultException.class)
                .extracting("status").isEqualTo(HttpStatus.BAD_REQUEST);
        assertThatThrownBy(
                () -> service.searchTrustedPublishers(
                        null,
                        null,
                        null,
                        null,
                        null,
                        PageRequest.of(0, 20, Sort.by("claims"))))
                .isInstanceOf(ErrorResultException.class)
                .extracting("status").isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(repositories);
    }

    // Trusted publishing may be switched off with registrations left behind; admins must still see them.
    @Test
    void adminSearchWorksWhileTrustedPublishingIsDisabled() {
        when(config.isEnabled()).thenReturn(false);
        namespace.setName(NAMESPACE);
        var publisher = publisher(10L, extension(1L, "ext"));
        when(repositories.searchTrustedPublisherIds(any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(10L), PageRequest.of(0, 20), 1));
        when(repositories.findTrustedPublishers(List.of(10L))).thenReturn(List.of(publisher));

        var service = new TrustedPublishingService(config, repositories, tokens, entityManager);
        var page = service.searchTrustedPublishers(null, null, null, null, null, PageRequest.of(0, 20));

        // it can not publish, but the configuration still names it
        assertThat(page.getContent()).singleElement()
                .satisfies(json -> {
                    assertThat(json.providerActive()).isFalse();
                    assertThat(json.providerName()).isEqualTo("GitHub");
                });
    }

    @Test
    void overviewTellsTheStateAndRegistrationsOfEveryProvider() {
        when(config.isEnabled()).thenReturn(true);
        when(config.getAudience()).thenReturn("https://open-vsx.org");
        when(config.getTokenExpiration()).thenReturn(Duration.ofMinutes(5));
        when(config.getActiveProviders()).thenReturn(List.of("github", "missing"));
        var instances = new LinkedHashMap<String, GitLabInstance>();
        instances.put("gitlab", new GitLabInstance("GitLab", "https://gitlab.com"));
        when(config.getGitlab()).thenReturn(instances);
        when(repositories.countTrustedPublishersByProvider(any()))
                .thenReturn(Map.of("github", new StatusCounts(2, 1, 0), "retired", new StatusCounts(1, 0, 3)));

        var service = new TrustedPublishingService(config, repositories, tokens, entityManager);
        var overview = service.getAdminOverview();

        assertThat(overview.enabled()).isTrue();
        assertThat(overview.audience()).isEqualTo("https://open-vsx.org");
        assertThat(overview.tokenLifetimeSeconds()).isEqualTo(300);
        assertThat(overview.providers()).containsExactly(
                new Provider(
                        "github",
                        "GitHub",
                        "https://github.com",
                        "https://token.actions.githubusercontent.com",
                        ProviderState.ACTIVE,
                        2,
                        1,
                        0),
                new Provider(
                        "gitlab",
                        "GitLab",
                        "https://gitlab.com",
                        "https://gitlab.com",
                        ProviderState.INACTIVE,
                        0,
                        0,
                        0),
                new Provider("missing", null, null, null, ProviderState.UNCONFIGURED, 0, 0, 0),
                new Provider("retired", null, null, null, ProviderState.REMOVED, 1, 0, 3));
    }

    // Checking the configuration before turning the feature on is the point of showing it while off.
    @Test
    void overviewDescribesTheConfiguredProvidersWhileDisabled() {
        when(config.isEnabled()).thenReturn(false);
        when(config.getAudience()).thenReturn("");
        when(config.getTokenExpiration()).thenReturn(Duration.ofMinutes(5));
        when(config.getActiveProviders()).thenReturn(List.of("github"));
        when(repositories.countTrustedPublishersByProvider(any())).thenReturn(Map.of());

        var service = new TrustedPublishingService(config, repositories, tokens, entityManager);
        var overview = service.getAdminOverview();

        assertThat(overview.enabled()).isFalse();
        assertThat(overview.audience()).isNull();
        assertThat(overview.providers()).singleElement()
                .satisfies(provider -> {
                    assertThat(provider.name()).isEqualTo("GitHub");
                    assertThat(provider.state()).isEqualTo(ProviderState.ACTIVE);
                });
    }

    // While disabled the providers are built for display only, so a broken one must not fail startup.
    @Test
    void skipsAProviderThatCannotBeBuiltWhileDisabled() {
        when(config.isEnabled()).thenReturn(false);
        when(config.getAudience()).thenReturn("");
        when(config.getTokenExpiration()).thenReturn(Duration.ofMinutes(5));
        when(config.getActiveProviders()).thenReturn(List.of("github", "broken"));
        var instances = new LinkedHashMap<String, GitLabInstance>();
        instances.put("broken", new GitLabInstance("Broken", "gitlab.example.com"));
        instances.put("gitlab", new GitLabInstance("GitLab", "https://gitlab.com"));
        when(config.getGitlab()).thenReturn(instances);
        when(repositories.countTrustedPublishersByProvider(any())).thenReturn(Map.of());

        var service = new TrustedPublishingService(config, repositories, tokens, entityManager);

        assertThat(service.getAdminOverview().providers())
                .extracting(Provider::id, Provider::state)
                .containsExactly(
                        tuple("github", ProviderState.ACTIVE),
                        tuple("gitlab", ProviderState.INACTIVE),
                        tuple("broken", ProviderState.UNCONFIGURED));
    }

    private Extension extension(long id, String name) {
        var extension = new Extension();
        extension.setId(id);
        extension.setName(name);
        extension.setNamespace(namespace);
        return extension;
    }

    private TrustedPublisher publisher(long id, Extension extension) {
        var publisher = new TrustedPublisher();
        publisher.setId(id);
        publisher.setExtension(extension);
        publisher.setProvider("github");
        publisher.setCreatedBy(user);
        publisher.setCreatedTimestamp(LocalDateTime.of(2026, 12, 1, 12, 0));
        return publisher;
    }
}
