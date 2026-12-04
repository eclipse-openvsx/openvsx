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

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import org.eclipse.openvsx.entities.Permission;
import org.eclipse.openvsx.json.AdminTrustedPublisherJson;
import org.eclipse.openvsx.json.AdminTrustedPublishingJson;
import org.eclipse.openvsx.trustedpublishing.TrustedPublishingService;
import org.eclipse.openvsx.util.ErrorResultException;

/**
 * Read-only view of the trusted publisher registrations of the whole registry. Owners manage their own
 * registrations through {@code TrustedPublishingAPI}.
 */
@RestController
@RequestMapping("/admin/trusted-publishers")
public class TrustedPublisherAdminAPI {

    static final int MAX_PAGE_SIZE = 100;

    private final AdminService admins;
    private final TrustedPublishingService trustedPublishing;

    public TrustedPublisherAdminAPI(AdminService admins, TrustedPublishingService trustedPublishing) {
        this.admins = admins;
        this.trustedPublishing = trustedPublishing;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(hidden = true, summary = "Search the trusted publishers of the whole registry")
    public ResponseEntity<Page<AdminTrustedPublisherJson>> searchTrustedPublishers(
            @RequestParam(name = "namespace", required = false)
            @Parameter(description = "Part of the namespace name") String namespace,
            @RequestParam(name = "extension", required = false)
            @Parameter(description = "Part of the extension name") String extension,
            @RequestParam(name = "repository", required = false)
            @Parameter(
                description = "Part of a registration value or of its owner/repo or namespace/project path"
            ) String repository,
            @RequestParam(name = "provider", required = false)
            @Parameter(description = "Provider id") String provider,
            @RequestParam(name = "status", required = false)
            @Parameter(
                description = "Registration status",
                schema = @Schema(allowableValues = { "active", "pending", "expired" })
            ) String status,
            @Parameter(
                description = "Sortable by createdTimestamp (default, descending), extension and createdBy"
            ) Pageable pageable
    ) {
        try {
            admins.checkPermission(Permission.MANAGE_PUBLISHERS);
            if (pageable.getPageSize() > MAX_PAGE_SIZE) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Page size must not exceed " + MAX_PAGE_SIZE);
            }
            return ResponseEntity.ok(
                    trustedPublishing.searchTrustedPublishers(
                            namespace,
                            extension,
                            repository,
                            provider,
                            status,
                            pageable));
        } catch (ErrorResultException exc) {
            var httpStatus = exc.getStatus() != null ? exc.getStatus() : HttpStatus.BAD_REQUEST;
            throw new ResponseStatusException(httpStatus, exc.getMessage());
        }
    }

    @GetMapping(path = "/overview", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(hidden = true, summary = "Describe the trusted publishing setup and the registrations per provider")
    public ResponseEntity<AdminTrustedPublishingJson> getOverview() {
        try {
            admins.checkPermission(Permission.MANAGE_PUBLISHERS);
            return ResponseEntity.ok(trustedPublishing.getAdminOverview());
        } catch (ErrorResultException exc) {
            var httpStatus = exc.getStatus() != null ? exc.getStatus() : HttpStatus.BAD_REQUEST;
            throw new ResponseStatusException(httpStatus, exc.getMessage());
        }
    }
}
