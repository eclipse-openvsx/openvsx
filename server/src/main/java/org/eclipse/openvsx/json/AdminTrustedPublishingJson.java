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
package org.eclipse.openvsx.json;

import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import com.fasterxml.jackson.annotation.JsonValue;
import org.jspecify.annotations.Nullable;

/**
 * How trusted publishing is set up on this instance, as the admin dashboard shows it.
 *
 * @param enabled              {@code ovsx.trusted-publishing.enabled}; while off no provider accepts publish
 *                             requests, whatever its state
 * @param audience             the {@code aud} claim the OIDC ID tokens must carry
 * @param tokenLifetimeSeconds how long an issued publish token stays valid
 * @param providers            the configured providers, then those only listed as active, then those only
 *                             found on registrations
 */
@JsonInclude(Include.NON_NULL)
public record AdminTrustedPublishingJson(
        boolean enabled,
        @Nullable String audience,
        long tokenLifetimeSeconds,
        List<Provider> providers
) {

    /**
     * @param name    display name, URL and issuer are absent for a provider that is not configured
     * @param active  registrations bound by a first publish
     * @param pending registrations waiting for a first publish with a valid code
     * @param expired pending registrations whose code has expired, about to be removed
     */
    @JsonInclude(Include.NON_NULL)
    public record Provider(
            String id,
            @Nullable String name,
            @Nullable String url,
            @Nullable String issuer,
            ProviderState state,
            int active,
            int pending,
            int expired
    ) {}

    public enum ProviderState {
        /** Configured and listed in {@code ovsx.trusted-publishing.active-providers}. */
        ACTIVE,
        /** Configured, but not listed as active. */
        INACTIVE,
        /** Listed as active, but no provider of that id is configured, so it stays unusable. */
        UNCONFIGURED,
        /** Neither configured nor listed; only the registrations made while it was configured refer to it. */
        REMOVED;

        @JsonValue
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }
}
