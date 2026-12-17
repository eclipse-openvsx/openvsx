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

import { AccessTokenAccess } from '../../../extension-registry-types';

/** How each access is named and explained wherever a token is created or listed. */
export const ACCESS_TOKEN_ACCESS: Record<AccessTokenAccess, { label: string; description: string }> = {
    readOnly: {
        label: 'Read only',
        description: 'The token can only read. It cannot publish, delete or change anything.'
    },
    publishOnly: {
        label: 'Publish only',
        description:
            'The token can only publish extensions. It cannot create namespaces, delete extensions or use administration endpoints.'
    },
    readWrite: {
        label: 'Read and write',
        description: 'The token can do everything you can do in the registry.'
    }
};
