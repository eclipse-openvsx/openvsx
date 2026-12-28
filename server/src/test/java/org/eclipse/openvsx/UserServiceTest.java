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
package org.eclipse.openvsx;

import java.util.List;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.util.Streamable;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import org.eclipse.openvsx.cache.CacheService;
import org.eclipse.openvsx.entities.Extension;
import org.eclipse.openvsx.entities.Namespace;
import org.eclipse.openvsx.entities.NamespaceMembership;
import org.eclipse.openvsx.entities.TrustedPublisher;
import org.eclipse.openvsx.entities.UserData;
import org.eclipse.openvsx.json.NamespaceDetailsJson;
import org.eclipse.openvsx.repositories.RepositoryService;
import org.eclipse.openvsx.security.OAuth2AttributesConfig;
import org.eclipse.openvsx.security.OAuth2AttributesMapping;
import org.eclipse.openvsx.storage.StorageUtilService;
import org.eclipse.openvsx.util.ErrorResultException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(SpringExtension.class)
@MockitoBean(
    types = {
        EntityManager.class,
        StorageUtilService.class,
        CacheService.class,
        OAuth2AttributesConfig.class
    }
)
class UserServiceTest {

    private static final OAuth2AttributesMapping GITHUB_MAPPING = new OAuth2AttributesMapping(
            "avatar_url",
            "email",
            "name",
            "login",
            "html_url");

    @MockitoBean
    RepositoryService repositories;

    @MockitoBean
    ExtensionValidator validator;

    @Autowired
    UserService users;

    @Autowired
    CacheService cache;

    @Autowired
    EntityManager entityManager;

    @Autowired
    OAuth2AttributesConfig attributesConfig;

    @BeforeEach
    void mapGitHubLikeTheDefault() {
        Mockito.when(attributesConfig.getAttributeMapping("github")).thenReturn(GITHUB_MAPPING);
        Mockito.when(repositories.renameUserIfNamed(any(), any(), any())).thenReturn(true);
    }

    @Test
    void upsertUserReturnsTheUnchangedUserWithTheSameAuthId() {
        var existing = mockUser("auth-1");
        Mockito.when(repositories.findUsersByAuthId("example", "auth-1")).thenReturn(List.of(existing));

        assertSame(existing, users.upsertUser(mockUser("auth-1")));
        verify(entityManager, never()).persist(any());
        verify(cache, never()).evictExtensionJsons(any(UserData.class));
    }

    @Test
    void upsertUserRefusesALoginWithoutAuthId() {
        assertThrows(AuthenticationServiceException.class, () -> users.upsertUser(mockUser(0, "new_user", null)));
        verify(repositories, never()).findUsersByAuthId(any(), any());
        verify(entityManager, never()).persist(any());
    }

    @Test
    void upsertUserCreatesAUserForANewAuthId() {
        var newUser = mockUser(0, "new_user", "auth-1");

        assertSame(newUser, users.upsertUser(newUser));
        verify(entityManager).persist(newUser);
    }

    @Test
    void upsertUserRenamesTheAccountOfARenamedUser() {
        var existing = mockUser(1, "old_name", "auth-1");
        Mockito.when(repositories.findUsersByAuthId("example", "auth-1")).thenReturn(List.of(existing));

        var result = users.upsertUser(mockUser(0, "new_name", "auth-1"));

        assertSame(existing, result);
        assertEquals("new_name", result.getLoginName());
        verify(entityManager, never()).persist(any());
        verify(cache).evictExtensionJsons(existing);
    }

    @Test
    void upsertUserMovesTheNameOffTheAccountOfItsFormerOwnerForANewUser() {
        var formerOwner = githubUser(7, "taken_name", "auth-old");
        Mockito.when(repositories.findUserByLoginName("github", "taken_name")).thenReturn(formerOwner);
        var newUser = githubUser(0, "taken_name", "auth-new");

        assertSame(newUser, users.upsertUser(newUser));

        assertEquals("taken_name~renamed-7", formerOwner.getLoginName());
        verify(cache).evictExtensionJsons(formerOwner);
        var order = Mockito.inOrder(repositories, entityManager);
        order.verify(repositories).renameUserIfNamed(formerOwner, "taken_name", "taken_name~renamed-7");
        order.verify(entityManager).persist(newUser);
    }

    @Test
    void upsertUserMovesTheNameOffTheAccountOfItsFormerOwnerForARenamedUser() {
        var existing = githubUser(1, "old_name", "auth-1");
        Mockito.when(repositories.findUsersByAuthId("github", "auth-1")).thenReturn(List.of(existing));
        var formerOwner = githubUser(7, "new_name", "auth-old");
        Mockito.when(repositories.findUserByLoginName("github", "new_name")).thenReturn(formerOwner);

        var result = users.upsertUser(githubUser(0, "new_name", "auth-1"));

        assertSame(existing, result);
        assertEquals("new_name", result.getLoginName());
        assertEquals("new_name~renamed-7", formerOwner.getLoginName());
        verify(repositories).renameUserIfNamed(formerOwner, "new_name", "new_name~renamed-7");
    }

    @Test
    void upsertUserReusesTheAccountAnOverlappingFirstLoginOfTheSameUserCreated() {
        var created = mockUser(7, "new_user", "auth-1");
        Mockito.when(repositories.findUserByLoginName("example", "new_user")).thenReturn(created);

        var result = users.upsertUser(mockUser(0, "new_user", "auth-1"));

        assertSame(created, result);
        assertEquals("new_user", created.getLoginName());
        verify(entityManager, never()).persist(any());
    }

    @Test
    void upsertUserKeepsTheParkedNameWithinTheColumnLength() {
        var longName = "a".repeat(255);
        var formerOwner = githubUser(7, longName, "auth-old");
        Mockito.when(repositories.findUserByLoginName("github", longName)).thenReturn(formerOwner);

        users.upsertUser(githubUser(0, longName, "auth-new"));

        assertEquals(255, formerOwner.getLoginName().length());
        assertTrue(formerOwner.getLoginName().endsWith("~renamed-7"));
    }

    @Test
    void upsertUserPicksAnotherParkedNameWhenTheProviderAllowsTheFirst() {
        var formerOwner = githubUser(7, "taken_name", "auth-old");
        Mockito.when(repositories.findUserByLoginName("github", "taken_name")).thenReturn(formerOwner);
        Mockito.when(repositories.findUserByLoginName("github", "taken_name~renamed-7"))
                .thenReturn(githubUser(8, "taken_name~renamed-7", "auth-other"));

        users.upsertUser(githubUser(0, "taken_name", "auth-new"));

        assertTrue(formerOwner.getLoginName().startsWith("taken_name~renamed-7-"));
    }

    @Test
    void upsertUserRefusesTheNameOfAnotherAccountForAProviderOtherThanGitHub() {
        var holder = mockUser(7, "taken_name", "auth-old");
        Mockito.when(repositories.findUserByLoginName("example", "taken_name")).thenReturn(holder);

        assertThrows(
                AuthenticationServiceException.class,
                () -> users.upsertUser(mockUser(0, "taken_name", "auth-new")));
        assertEquals("taken_name", holder.getLoginName());
        verify(entityManager, never()).persist(any());
    }

    @Test
    void upsertUserRefusesARenameToTheNameOfAnotherAccountForAProviderOtherThanGitHub() {
        var existing = mockUser(1, "old_name", "auth-1");
        Mockito.when(repositories.findUsersByAuthId("example", "auth-1")).thenReturn(List.of(existing));
        var holder = mockUser(7, "new_name", "auth-old");
        Mockito.when(repositories.findUserByLoginName("example", "new_name")).thenReturn(holder);

        assertThrows(
                AuthenticationServiceException.class,
                () -> users.upsertUser(mockUser(0, "new_name", "auth-1")));
        assertEquals("new_name", holder.getLoginName());
    }

    @Test
    void upsertUserLeavesTheFormerOwnerAloneWhenTheyRenamedThemselvesMeanwhile() {
        var formerOwner = githubUser(7, "taken_name", "auth-old");
        Mockito.when(repositories.findUserByLoginName("github", "taken_name")).thenReturn(formerOwner);
        Mockito.when(repositories.renameUserIfNamed(any(), any(), any())).thenReturn(false);
        var newUser = githubUser(0, "taken_name", "auth-new");

        assertSame(newUser, users.upsertUser(newUser));

        assertEquals("taken_name", formerOwner.getLoginName());
        verify(entityManager, never()).detach(formerOwner);
        verify(cache, never()).evictExtensionJsons(formerOwner);
        verify(entityManager).persist(newUser);
    }

    @Test
    void upsertUserRefusesTheNameOfAnotherAccountWhenTheGitHubLoginNameIsMappedFromAnotherAttribute() {
        Mockito.when(attributesConfig.getAttributeMapping("github"))
                .thenReturn(new OAuth2AttributesMapping("avatar_url", "email", "name", "name", "html_url"));
        var holder = githubUser(7, "Taken Name", "auth-old");
        Mockito.when(repositories.findUserByLoginName("github", "Taken Name")).thenReturn(holder);

        assertThrows(
                AuthenticationServiceException.class,
                () -> users.upsertUser(githubUser(0, "Taken Name", "auth-new")));
        assertEquals("Taken Name", holder.getLoginName());
        verify(repositories, never()).renameUserIfNamed(any(), any(), any());
    }

    @Test
    void upsertUserRefusesTheNameOfAnAccountWithoutAuthId() {
        var mirrored = githubUser(7, "taken_name", null);
        Mockito.when(repositories.findUserByLoginName("github", "taken_name")).thenReturn(mirrored);

        assertThrows(
                AuthenticationServiceException.class,
                () -> users.upsertUser(githubUser(0, "taken_name", "auth-new")));
        assertEquals("taken_name", mirrored.getLoginName());
        verify(entityManager, never()).persist(any());
    }

    @Test
    void upsertUserPicksTheAccountWithTheCurrentNameAmongSeveralWithTheSameAuthId() {
        var newer = mockUser(3, "second_name", "auth-1");
        var older = mockUser(2, "first_name", "auth-1");
        Mockito.when(repositories.findUsersByAuthId("example", "auth-1")).thenReturn(List.of(newer, older));

        var result = users.upsertUser(mockUser(0, "first_name", "auth-1"));

        assertSame(older, result);
        assertEquals("second_name", newer.getLoginName());
    }

    @Test
    void upsertUserRenamesTheNewestAccountAmongSeveralWithTheSameAuthId() {
        var newer = mockUser(3, "second_name", "auth-1");
        var older = mockUser(2, "first_name", "auth-1");
        Mockito.when(repositories.findUsersByAuthId("example", "auth-1")).thenReturn(List.of(newer, older));

        var result = users.upsertUser(mockUser(0, "third_name", "auth-1"));

        assertSame(newer, result);
        assertEquals("third_name", newer.getLoginName());
        assertEquals("first_name", older.getLoginName());
        verify(entityManager, never()).persist(any());
    }

    @Test
    void shouldRejectDisplayNameMatchingAnotherNamespaceName() {
        var user = mockUser("auth");
        var namespace = new Namespace();
        namespace.setName("my-ns");
        namespace.setDisplayName("Old Display");

        var existing = new Namespace();
        existing.setName("github");
        existing.setDisplayName("GitHub");

        Mockito.when(repositories.findNamespace("my-ns")).thenReturn(namespace);
        Mockito.when(repositories.findConflictingNamespaces("github", namespace)).thenReturn(List.of(existing));
        Mockito.when(repositories.isNamespaceOwner(user, namespace)).thenReturn(true);
        Mockito.when(validator.validateNamespaceDetails(any())).thenReturn(List.of());

        var details = new NamespaceDetailsJson();
        details.setName("my-ns");
        details.setDisplayName("github");

        assertThatThrownBy(() -> users.updateNamespaceDetails(details, user))
                .isInstanceOf(ErrorResultException.class)
                .hasMessageContaining("collides with the name of existing namespace 'github (GitHub)'");

        assertEquals("Old Display", namespace.getDisplayName(), "Display name should remain unchanged on rejection");
    }

    @Test
    void shouldAllowDisplayNameWhenNoCollisionExists() {
        var user = mockUser("auth");
        var namespace = new Namespace();
        namespace.setName("my-ns");
        namespace.setDisplayName("Old Display");

        Mockito.when(repositories.findNamespace("my-ns")).thenReturn(namespace);
        Mockito.when(repositories.findConflictingNamespaces("Brand New", namespace)).thenReturn(List.of());
        Mockito.when(repositories.isNamespaceOwner(user, namespace)).thenReturn(true);
        Mockito.when(validator.validateNamespaceDetails(any())).thenReturn(List.of());

        var details = new NamespaceDetailsJson();
        details.setName("my-ns");
        details.setDisplayName("Brand New");

        users.updateNamespaceDetails(details, user);

        verify(repositories).findConflictingNamespaces("Brand New", namespace);
        assertEquals("Brand New", namespace.getDisplayName());
    }

    @Test
    void shouldSkipCollisionCheckWhenDisplayNameUnchanged() {
        var user = mockUser("auth");
        var namespace = new Namespace();
        namespace.setName("my-ns");
        namespace.setDisplayName("Same");

        Mockito.when(repositories.findNamespace("my-ns")).thenReturn(namespace);
        Mockito.when(repositories.isNamespaceOwner(user, namespace)).thenReturn(true);
        Mockito.when(validator.validateNamespaceDetails(any())).thenReturn(List.of());

        var details = new NamespaceDetailsJson();
        details.setName("my-ns");
        details.setDisplayName("Same");

        users.updateNamespaceDetails(details, user);

        verify(repositories, never()).findConflictingNamespaces(anyString(), any(Namespace.class));
    }

    // A trusted publisher may only be registered by a namespace owner, so it must not survive the
    // ownership it was created under - the publishing tokens issued under it would outlive it otherwise.

    @Test
    void shouldDeleteTrustedPublishersWhenAnOwnerLeavesTheNamespace() {
        var user = mockUser("auth");
        var namespace = mockNamespace();
        var membership = mockMembership(user, namespace, NamespaceMembership.ROLE_OWNER);
        var trustedPublisher = mockTrustedPublisher(namespace);
        Mockito.when(repositories.findMembership(user, namespace)).thenReturn(membership);
        Mockito.when(repositories.findTrustedPublishersByNamespaceAndCreatedBy(namespace, user))
                .thenReturn(Streamable.of(trustedPublisher));

        users.removeNamespaceMember(namespace, user);

        verify(repositories).deleteTrustedPublisher(trustedPublisher);
    }

    @Test
    void shouldDeleteTrustedPublishersWhenAnOwnerIsDemotedToContributor() {
        var user = mockUser("auth");
        var namespace = mockNamespace();
        var membership = mockMembership(user, namespace, NamespaceMembership.ROLE_OWNER);
        var trustedPublisher = mockTrustedPublisher(namespace);
        Mockito.when(repositories.findMembership(user, namespace)).thenReturn(membership);
        Mockito.when(repositories.findTrustedPublishersByNamespaceAndCreatedBy(namespace, user))
                .thenReturn(Streamable.of(trustedPublisher));

        users.addNamespaceMember(namespace, user, NamespaceMembership.ROLE_CONTRIBUTOR);

        assertEquals(NamespaceMembership.ROLE_CONTRIBUTOR, membership.getRole());
        verify(repositories).deleteTrustedPublisher(trustedPublisher);
    }

    @Test
    void shouldKeepTrustedPublishersWhenAContributorIsPromotedToOwner() {
        var user = mockUser("auth");
        var namespace = mockNamespace();
        var membership = mockMembership(user, namespace, NamespaceMembership.ROLE_CONTRIBUTOR);
        Mockito.when(repositories.findMembership(user, namespace)).thenReturn(membership);

        users.addNamespaceMember(namespace, user, NamespaceMembership.ROLE_OWNER);

        assertEquals(NamespaceMembership.ROLE_OWNER, membership.getRole());
        verify(repositories, never()).findTrustedPublishersByNamespaceAndCreatedBy(any(), any());
        verify(repositories, never()).deleteTrustedPublisher(any());
    }

    @Test
    void shouldKeepTrustedPublishersOfEveryOtherOwner() {
        var leaving = mockUser(1, "leaving_user", "auth-1");
        var namespace = mockNamespace();
        var membership = mockMembership(leaving, namespace, NamespaceMembership.ROLE_OWNER);
        Mockito.when(repositories.findMembership(leaving, namespace)).thenReturn(membership);
        // only the registrations this user created are looked up, so the other owners' ones stay
        Mockito.when(repositories.findTrustedPublishersByNamespaceAndCreatedBy(namespace, leaving))
                .thenReturn(Streamable.empty());

        users.removeNamespaceMember(namespace, leaving);

        verify(repositories, never()).deleteTrustedPublisher(any());
    }

    @Test
    void shouldEvictNamespaceDetailsWhenAnOwnerSetsAMember() {
        var owner = mockUser(1, "owner", "auth-1");
        var target = mockUser(2, "target", "auth-2");
        var namespace = mockNamespace();
        // the lookup ignores case, so the request spelling need not match the cached key
        Mockito.when(repositories.findNamespace("MY-NS")).thenReturn(namespace);
        Mockito.when(repositories.isNamespaceOwner(owner, namespace)).thenReturn(true);
        Mockito.when(repositories.findUserByLoginName("example", "target")).thenReturn(target);

        users.setNamespaceMember(owner, "MY-NS", "example", "target", NamespaceMembership.ROLE_OWNER);

        verify(cache).evictNamespaceDetails(namespace);
    }

    @Test
    void shouldEvictNamespaceDetailsByTheStoredNameWhenTheDetailsAreUpdated() {
        var user = mockUser("auth");
        var namespace = mockNamespace();
        Mockito.when(repositories.findNamespace("MY-NS")).thenReturn(namespace);
        Mockito.when(repositories.isNamespaceOwner(user, namespace)).thenReturn(true);
        Mockito.when(validator.validateNamespaceDetails(any())).thenReturn(List.of());

        var details = new NamespaceDetailsJson();
        details.setName("MY-NS");
        users.updateNamespaceDetails(details, user);

        verify(cache).evictNamespaceDetails(namespace);
    }

    @Test
    void shouldEvictNamespaceDetailsWhenAMemberIsRemoved() {
        var user = mockUser("auth");
        var namespace = mockNamespace();
        var membership = mockMembership(user, namespace, NamespaceMembership.ROLE_CONTRIBUTOR);
        Mockito.when(repositories.findMembership(user, namespace)).thenReturn(membership);
        Mockito.when(repositories.findTrustedPublishersByNamespaceAndCreatedBy(namespace, user))
                .thenReturn(Streamable.empty());

        users.removeNamespaceMember(namespace, user);

        verify(cache).evictNamespaceDetails(namespace);
    }

    private Namespace mockNamespace() {
        var namespace = new Namespace();
        namespace.setId(1);
        namespace.setName("my-ns");
        return namespace;
    }

    private NamespaceMembership mockMembership(UserData user, Namespace namespace, String role) {
        var membership = new NamespaceMembership();
        membership.setUser(user);
        membership.setNamespace(namespace);
        membership.setRole(role);
        return membership;
    }

    private TrustedPublisher mockTrustedPublisher(Namespace namespace) {
        var extension = new Extension();
        extension.setId(2);
        extension.setName("my-ext");
        extension.setNamespace(namespace);

        var trustedPublisher = new TrustedPublisher();
        trustedPublisher.setId(3);
        trustedPublisher.setExtension(extension);
        trustedPublisher.setProvider("github");
        return trustedPublisher;
    }

    private UserData mockUser(String authId) {
        return mockUser(1, "test_user", authId);
    }

    private UserData githubUser(long id, String loginName, String authId) {
        var userData = mockUser(id, loginName, authId);
        userData.setProvider("github");
        return userData;
    }

    private UserData mockUser(long id, String loginName, String authId) {
        var userData = new UserData();
        userData.setId(id);
        userData.setLoginName(loginName);
        userData.setFullName("Test User");
        userData.setAuthId(authId);
        userData.setProvider("example");
        userData.setProviderUrl("http://example.com/test_user");
        return userData;
    }

    @TestConfiguration
    static class TestConfig {

        @Bean
        UserService userService(
                EntityManager entityManager,
                RepositoryService repositories,
                StorageUtilService storageUtil,
                CacheService cache,
                ExtensionValidator validator,
                @Autowired(required = false) ClientRegistrationRepository clientRegistrationRepository,
                OAuth2AttributesConfig attributesConfig
        ) {
            return new UserService(
                    entityManager,
                    repositories,
                    storageUtil,
                    cache,
                    validator,
                    clientRegistrationRepository,
                    attributesConfig);
        }
    }
}
