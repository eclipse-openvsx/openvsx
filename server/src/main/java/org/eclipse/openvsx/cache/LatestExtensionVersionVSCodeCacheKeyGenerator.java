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
package org.eclipse.openvsx.cache;

import java.lang.reflect.Method;

import org.springframework.cache.interceptor.KeyGenerator;
import org.springframework.stereotype.Component;

/**
 * Extensions are looked up ignoring case, so every spelling of an extension's id shares a key.
 */
@Component
public class LatestExtensionVersionVSCodeCacheKeyGenerator implements KeyGenerator {

    private final ExtensionJsonCacheKeyGenerator extensionJsonCacheKey = new ExtensionJsonCacheKeyGenerator();

    @Override
    public Object generate(Object target, Method method, Object... params) {
        return generate((String) params[0], (String) params[1]);
    }

    public String generate(String namespaceName, String extensionName) {
        return extensionJsonCacheKey.generatePrefix(namespaceName, extensionName);
    }
}
