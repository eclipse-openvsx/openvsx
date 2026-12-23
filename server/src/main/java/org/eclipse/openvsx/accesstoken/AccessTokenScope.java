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
package org.eclipse.openvsx.accesstoken;

import java.util.Arrays;

import org.eclipse.openvsx.entities.Extension;
import org.eclipse.openvsx.entities.Namespace;

import static java.util.Objects.requireNonNull;

/**
 * Access token scope.
 */
public sealed interface AccessTokenScope {
    /**
     * Checks for scope applicability, and returns {@code true} if action is applicable to this scope.
     */
    boolean allowsAction(AccessTokenAction accessTokenAction);

    /**
     * Concatenates scopes into new scope, that is enforcing both this and provided scope applies.
     */
    default AccessTokenScope and(AccessTokenScope scope) {
        requireNonNull(scope);
        return new AndScoped(this, scope);
    }

    /**
     * Unrestricted token scope; every action is applicable.
     */
    record Unrestricted() implements AccessTokenScope {
        @Override
        public boolean allowsAction(AccessTokenAction accessTokenAction) {
            requireNonNull(accessTokenAction);
            return true;
        }
    }

    /**
     * Namespace scoped token scope; only actions providing {@link AccessTokenAction#namespace()} that matches
     * the namespace of this scope are applicable.
     */
    record NamespaceScoped(Namespace namespace) implements AccessTokenScope {
        @Override
        public boolean allowsAction(AccessTokenAction accessTokenAction) {
            requireNonNull(accessTokenAction);
            return accessTokenAction.namespace().isPresent()
                    && namespace.getName().equalsIgnoreCase(accessTokenAction.namespace().get());
        }
    }

    /**
     * Extension scoped token scope; only actions providing {@link AccessTokenAction#namespace()} and
     * {@link AccessTokenAction#extension()} that match the namespace and extension of this scope are applicable.
     */
    record ExtensionScoped(Extension extension) implements AccessTokenScope {
        @Override
        public boolean allowsAction(AccessTokenAction accessTokenAction) {
            requireNonNull(accessTokenAction);
            if (accessTokenAction instanceof AccessTokenAction.VerifyNamespace) {
                return extension.getNamespace().getName().equalsIgnoreCase(accessTokenAction.namespace().get());
            }
            return accessTokenAction.namespace().isPresent() && accessTokenAction.extension().isPresent() &&
                    extension.getNamespace().getName().equalsIgnoreCase(accessTokenAction.namespace().get()) &&
                    extension.getName().equalsIgnoreCase(accessTokenAction.extension().get());
        }
    }

    /**
     * Action type scope; allows only listed action types.
     */
    record ActionScoped(Class<?>... allowedActions) implements AccessTokenScope {
        @Override
        public boolean allowsAction(AccessTokenAction accessTokenAction) {
            requireNonNull(accessTokenAction);
            return Arrays.stream(allowedActions).anyMatch(c -> c.isAssignableFrom(accessTokenAction.getClass()));
        }
    }

    /**
     * Read-only scope; allows only actions that do not need write access.
     */
    record ReadOnly() implements AccessTokenScope {
        @Override
        public boolean allowsAction(AccessTokenAction accessTokenAction) {
            requireNonNull(accessTokenAction);
            return !accessTokenAction.needsWriteAccess();
        }
    }

    /**
     * Concatenates scopes with logical {@code AND}. Enforces both scopes are allowing action.
     */
    record AndScoped(AccessTokenScope one, AccessTokenScope second) implements AccessTokenScope {
        @Override
        public boolean allowsAction(AccessTokenAction accessTokenAction) {
            requireNonNull(accessTokenAction);
            return one.allowsAction(accessTokenAction) && second.allowsAction(accessTokenAction);
        }
    }
}
