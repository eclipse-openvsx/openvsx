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

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import org.jspecify.annotations.Nullable;

/**
 * A trusted publisher registration as the admin dashboard lists it. Unlike {@link TrustedPublisherJson} it
 * never carries the registration code.
 *
 * @param providerName           display name of the provider, absent once it is no longer configured
 * @param providerActive         whether the provider accepts publish requests; registrations of an inactive
 *                               provider are hidden from the namespace owners
 * @param pending                waiting for the first publish that presents its registration code
 * @param registrationCodeExpiry when the code of a pending registration expires
 */
@JsonInclude(Include.NON_NULL)
public record AdminTrustedPublisherJson(
        long id,
        String namespace,
        String extension,
        String provider,
        @Nullable String providerName,
        boolean providerActive,
        Map<String, String> registration,
        UserJson createdBy,
        String createdTimestamp,
        boolean pending,
        @Nullable String registrationCodeExpiry
) {}
