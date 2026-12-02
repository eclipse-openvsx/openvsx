/******************************************************************************
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 *****************************************************************************/

import { RegistryOptions } from './registry-options';

export interface VerifyOptions extends RegistryOptions {
    /**
     * Path to the downloaded .vsix package to verify.
     */
    packagePath: string;
    /**
     * Target platform. Defaults to the package's own target platform.
     */
    target?: string;
}
