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

import java.util.Optional;

/**
 * Provides information about the intended use of the token.
 */
public sealed interface AccessTokenAction {
    /**
     * Returns {@code true} if action makes "use" of token.
     * Using token implies "accessed TS" update and in case of one-time tokens, their immediate deactivation.
     */
    default boolean isUsing() {
        return true;
    }

    /**
     * Returns {@code true} if the action writes, or asks whether the token could write, so a read-only token
     * must not be allowed it. Defaults to {@code true} so that a new action is refused until it says otherwise.
     */
    default boolean needsWriteAccess() {
        return true;
    }

    /**
     * Returns namespace as optional. Value is present for actions that are namespace specific (e.g. publish version).
     */
    default Optional<String> namespace() {
        return Optional.empty();
    }

    /**
     * Returns extension name as optional. Value is present for actions that are namespace + extension specific.
     * If this value is present, it is implied that {@link #namespace()} is also present.
     */
    default Optional<String> extension() {
        return Optional.empty();
    }

    /**
     * Action that verifies token only (does not "use" it). Applies to every token regardless of its scope.
     */
    record Verify() implements AccessTokenAction {
        @Override
        public boolean isUsing() {
            return false;
        }

        @Override
        public boolean needsWriteAccess() {
            return false;
        }
    }

    /**
     * Action that checks whether a token is valid for a namespace, without using it. A token scoped to an
     * extension is valid for the namespace of that extension.
     */
    record VerifyNamespace(String namespaceName) implements AccessTokenAction {
        public VerifyNamespace {
            if (namespaceName == null || namespaceName.isBlank()) {
                throw new IllegalArgumentException("Namespace cannot be null or blank");
            }
        }

        @Override
        public boolean isUsing() {
            return false;
        }

        @Override
        public Optional<String> namespace() {
            return Optional.of(namespaceName);
        }
    }

    /**
     * Action that uses token for administration; {@code write} unless the request only reads.
     */
    record Administration(boolean write) implements AccessTokenAction {
        @Override
        public boolean needsWriteAccess() {
            return write;
        }
    }

    /**
     * Action that uses token for namespace creation.
     */
    record CreateNamespace(String namespaceName) implements AccessTokenAction {
        public CreateNamespace {
            if (namespaceName == null || namespaceName.isBlank()) {
                throw new IllegalArgumentException("Namespace cannot be null or blank");
            }
        }

        @Override
        public Optional<String> namespace() {
            return Optional.of(namespaceName);
        }
    }

    /**
     * Action that uses token for extension publishing.
     */
    record PublishVersion(String namespaceName, String extensionName) implements AccessTokenAction {
        public PublishVersion {
            if (namespaceName == null || namespaceName.isBlank()) {
                throw new IllegalArgumentException("Namespace cannot be null or blank");
            }
            if (extensionName == null || extensionName.isBlank()) {
                throw new IllegalArgumentException("Extension name cannot be null or blank");
            }
        }

        @Override
        public Optional<String> namespace() {
            return Optional.of(namespaceName);
        }

        @Override
        public Optional<String> extension() {
            return Optional.of(extensionName);
        }
    }

    /**
     * Action that checks whether a token could publish an extension, without using it.
     * <p>
     * Unlike {@link Verify}, the namespace and extension are reported, so a scoped token is matched
     * against the scope it actually has - every trusted publishing token is extension scoped. Unlike
     * {@link PublishVersion}, this does not "use" the token, so its accessed timestamp is untouched and
     * a one-time token survives to be used by the publish it was checked for.
     */
    record VerifyPublishVersion(String namespaceName, String extensionName) implements AccessTokenAction {
        public VerifyPublishVersion {
            if (namespaceName == null || namespaceName.isBlank()) {
                throw new IllegalArgumentException("Namespace cannot be null or blank");
            }
            if (extensionName == null || extensionName.isBlank()) {
                throw new IllegalArgumentException("Extension name cannot be null or blank");
            }
        }

        @Override
        public boolean isUsing() {
            return false;
        }

        @Override
        public Optional<String> namespace() {
            return Optional.of(namespaceName);
        }

        @Override
        public Optional<String> extension() {
            return Optional.of(extensionName);
        }
    }

    /**
     * Action that uses token for extension deletion.
     */
    record DeleteVersion(String namespaceName, String extensionName) implements AccessTokenAction {
        public DeleteVersion {
            if (namespaceName == null || namespaceName.isBlank()) {
                throw new IllegalArgumentException("Namespace cannot be null or blank");
            }
            if (extensionName == null || extensionName.isBlank()) {
                throw new IllegalArgumentException("Extension name cannot be null or blank");
            }
        }

        @Override
        public Optional<String> namespace() {
            return Optional.of(namespaceName);
        }

        @Override
        public Optional<String> extension() {
            return Optional.of(extensionName);
        }
    }
}
