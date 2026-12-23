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

import { PersonalAccessToken } from '../../../extension-registry-types';

const EXPIRING_SOON_MS = 7 * 24 * 60 * 60 * 1000;

const remainingMs = (token: PersonalAccessToken) =>
    token.expiresTimestamp ? new Date(token.expiresTimestamp).getTime() - Date.now() : Infinity;

/** The server lists a token until its next expiry sweep, though it already refuses it. */
export const isExpired = (token: PersonalAccessToken) => remainingMs(token) <= 0;

/** Whether the token still works but expires within a week. */
export const expiresSoon = (token: PersonalAccessToken) => !isExpired(token) && remainingMs(token) < EXPIRING_SOON_MS;
