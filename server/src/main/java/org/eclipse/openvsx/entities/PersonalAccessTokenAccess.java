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
package org.eclipse.openvsx.entities;

import java.util.Arrays;

import org.jspecify.annotations.Nullable;

/**
 * What a personal access token may do, as a user picks it when creating one.
 */
public enum PersonalAccessTokenAccess {
    /**
     * No action that writes, nor one that asks whether the token could write.
     */
    READ_ONLY("readOnly"),
    /**
     * Publishing extensions only.
     */
    PUBLISH_ONLY("publishOnly"),
    /**
     * Every action the token owner may perform.
     */
    READ_WRITE("readWrite");

    private final String value;

    PersonalAccessTokenAccess(String value) {
        this.value = value;
    }

    /**
     * The name the API uses for this access.
     */
    public String getValue() {
        return value;
    }

    public static @Nullable PersonalAccessTokenAccess fromValue(@Nullable String value) {
        return Arrays.stream(values()).filter(a -> a.value.equals(value)).findFirst().orElse(null);
    }
}
