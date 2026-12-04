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

export type ProviderKind = 'github' | 'gitlab' | 'generic';

// Groups the GitLab family ("gitlab", "eclipse-gitlab", ...) so icons and field help can be shared.
export const providerKind = (providerId: string): ProviderKind =>
    providerId === 'github' ? 'github' : providerId.includes('gitlab') ? 'gitlab' : 'generic';

// The server serves registration inputs unordered; impose a stable order.
const REGISTRATION_KEY_ORDER = ['owner', 'repo', 'namespace', 'project', 'workflow', 'environment'];

export const orderRegistrationKeys = (keys: string[]): string[] => {
    const rank = (key: string): number => {
        const index = REGISTRATION_KEY_ORDER.indexOf(key);
        return index === -1 ? Number.MAX_SAFE_INTEGER : index;
    };
    return [...keys].sort((a, b) => rank(a) - rank(b) || a.localeCompare(b));
};

// Key pairs rendered as a combined "owner / repo" path when both are present.
export type PathPair = readonly [ownerKey: string, repoKey: string];

const REGISTRATION_PATH_PAIRS: readonly PathPair[] = [
    ['owner', 'repo'],
    ['namespace', 'project']
];

export const findRegistrationPathPair = (keys: string[]): PathPair | undefined => {
    const present = new Set(keys);
    return REGISTRATION_PATH_PAIRS.find(pair => pair.every(key => present.has(key)));
};

/**
 * A registration split the way it reads best: the repository path (e.g. "octocat/my-repo") and the
 * remaining fields (e.g. "workflow: release.yml"), in the canonical order, blank values dropped.
 */
export const registrationParts = (registration: { [key: string]: string }): { path?: string; fields: string[] } => {
    const reg = registration ?? {};
    const keys = orderRegistrationKeys(Object.keys(reg)).filter(key => reg[key]?.trim());
    const pair = findRegistrationPathPair(keys);
    return {
        path: pair?.map(key => reg[key]).join('/'),
        fields: keys.filter(key => !pair?.includes(key)).map(key => `${key}: ${reg[key]}`)
    };
};

// e.g. "octocat/my-repo · workflow: release.yml · environment: prod"
export const registrationSummary = (registration: { [key: string]: string }): string => {
    const { path, fields } = registrationParts(registration);
    return [path, ...fields].filter(Boolean).join(' · ');
};

export const isRegistrationCodeExpired = (expiry?: string): boolean =>
    expiry !== undefined && Date.parse(expiry) < Date.now();
