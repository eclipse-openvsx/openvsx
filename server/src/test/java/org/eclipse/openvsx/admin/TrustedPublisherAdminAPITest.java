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

import java.util.List;
import java.util.Map;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import org.eclipse.openvsx.entities.Permission;
import org.eclipse.openvsx.entities.UserData;
import org.eclipse.openvsx.json.AdminTrustedPublisherJson;
import org.eclipse.openvsx.json.AdminTrustedPublishingJson;
import org.eclipse.openvsx.json.AdminTrustedPublishingJson.ProviderState;
import org.eclipse.openvsx.json.UserJson;
import org.eclipse.openvsx.trustedpublishing.TrustedPublishingService;
import org.eclipse.openvsx.util.ErrorResultException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
    value = TrustedPublisherAdminAPI.class,
    excludeAutoConfiguration = { OAuth2ClientWebSecurityAutoConfiguration.class }
)
@AutoConfigureMockMvc(addFilters = false)
class TrustedPublisherAdminAPITest {

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    AdminService admins;

    @MockitoBean
    TrustedPublishingService trustedPublishing;

    @MockitoBean
    MeterRegistry meterRegistry;

    @Test
    void searchPassesTheFiltersAndPagingThrough() throws Exception {
        when(admins.checkPermission(Permission.MANAGE_PUBLISHERS)).thenReturn(new UserData());
        var pageable = ArgumentCaptor.forClass(Pageable.class);
        when(
                trustedPublishing.searchTrustedPublishers(
                        eq("acme"),
                        eq("tools"),
                        eq("acme/tools"),
                        eq("github"),
                        eq("pending"),
                        pageable.capture()))
                .thenReturn(new PageImpl<>(List.of(publisher()), Pageable.ofSize(20), 1));

        mockMvc.perform(
                get("/admin/trusted-publishers")
                        .param("namespace", "acme")
                        .param("extension", "tools")
                        .param("repository", "acme/tools")
                        .param("provider", "github")
                        .param("status", "pending")
                        .param("page", "2")
                        .param("size", "20")
                        .param("sort", "extension,asc")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].namespace").value("foo"))
                .andExpect(jsonPath("$.content[0].createdBy.loginName").value("octocat"))
                .andExpect(jsonPath("$.content[0].providerName").value("GitHub"))
                .andExpect(jsonPath("$.page.totalElements").value(1));

        assertThat(pageable.getValue().getPageNumber()).isEqualTo(2);
        assertThat(pageable.getValue().getSort()).isEqualTo(Sort.by("extension"));
    }

    @Test
    void searchRequiresThePublishersPermission() throws Exception {
        when(admins.checkPermission(Permission.MANAGE_PUBLISHERS))
                .thenThrow(new ErrorResultException("Administration role is required.", HttpStatus.FORBIDDEN));

        mockMvc.perform(get("/admin/trusted-publishers").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden());
        verifyNoInteractions(trustedPublishing);
    }

    @Test
    void searchRejectsAnOversizedPage() throws Exception {
        when(admins.checkPermission(Permission.MANAGE_PUBLISHERS)).thenReturn(new UserData());

        mockMvc.perform(
                get("/admin/trusted-publishers")
                        .param("size", String.valueOf(TrustedPublisherAdminAPI.MAX_PAGE_SIZE + 1))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(trustedPublishing);
    }

    @Test
    void searchSurfacesAnInvalidFilterAsBadRequest() throws Exception {
        when(admins.checkPermission(Permission.MANAGE_PUBLISHERS)).thenReturn(new UserData());
        when(trustedPublishing.searchTrustedPublishers(any(), any(), any(), any(), eq("revoked"), any()))
                .thenThrow(new ErrorResultException("Unsupported status: revoked", HttpStatus.BAD_REQUEST));

        mockMvc.perform(
                get("/admin/trusted-publishers").param("status", "revoked").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());
    }

    @Test
    void overviewDescribesTheSetupWithLowerCaseStates() throws Exception {
        when(admins.checkPermission(Permission.MANAGE_PUBLISHERS)).thenReturn(new UserData());
        var retired = new AdminTrustedPublishingJson.Provider(
                "retired",
                null,
                null,
                null,
                ProviderState.REMOVED,
                1,
                0,
                0);
        when(trustedPublishing.getAdminOverview())
                .thenReturn(new AdminTrustedPublishingJson(false, null, 300, List.of(retired)));

        mockMvc.perform(get("/admin/trusted-publishers/overview").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false))
                .andExpect(jsonPath("$.audience").doesNotExist())
                .andExpect(jsonPath("$.tokenLifetimeSeconds").value(300))
                .andExpect(jsonPath("$.providers[0].id").value("retired"))
                .andExpect(jsonPath("$.providers[0].name").doesNotExist())
                .andExpect(jsonPath("$.providers[0].state").value("removed"))
                .andExpect(jsonPath("$.providers[0].active").value(1));
        verify(admins).checkPermission(Permission.MANAGE_PUBLISHERS);
    }

    @Test
    void overviewRequiresThePublishersPermission() throws Exception {
        when(admins.checkPermission(Permission.MANAGE_PUBLISHERS))
                .thenThrow(new ErrorResultException("Administration role is required.", HttpStatus.FORBIDDEN));

        mockMvc.perform(get("/admin/trusted-publishers/overview").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden());
        verifyNoInteractions(trustedPublishing);
    }

    private AdminTrustedPublisherJson publisher() {
        var user = new UserJson();
        user.setLoginName("octocat");
        return new AdminTrustedPublisherJson(
                1L,
                "foo",
                "bar",
                "github",
                "GitHub",
                true,
                Map.of("owner", "acme", "repo", "bar"),
                user,
                "2026-12-01T12:00:00Z",
                false,
                null);
    }
}
