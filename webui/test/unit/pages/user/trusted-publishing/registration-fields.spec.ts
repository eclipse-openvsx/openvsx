/********************************************************************************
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
 ********************************************************************************/

import { describe, expect, it } from 'vitest';
import {
    findRegistrationPathPair,
    isRegistrationCodeExpired,
    orderRegistrationKeys,
    providerKind,
    registrationParts,
    registrationSummary
} from '../../../../../src/pages/user/trusted-publishing/registration-fields';

describe('providerKind', () => {
    it('maps provider ids to their family', () => {
        expect(providerKind('github')).toBe('github');
        expect(providerKind('gitlab')).toBe('gitlab');
        expect(providerKind('eclipse-gitlab')).toBe('gitlab');
        expect(providerKind('bitbucket')).toBe('generic');
    });
});

describe('orderRegistrationKeys', () => {
    it('imposes the canonical order regardless of server order', () => {
        expect(orderRegistrationKeys(['environment', 'workflow', 'repo', 'owner'])).toEqual([
            'owner',
            'repo',
            'workflow',
            'environment'
        ]);
    });

    it('appends unknown keys alphabetically after the known ones', () => {
        expect(orderRegistrationKeys(['zeta', 'workflow', 'alpha', 'owner'])).toEqual([
            'owner',
            'workflow',
            'alpha',
            'zeta'
        ]);
    });

    it('does not mutate its input', () => {
        const keys = ['workflow', 'owner'];
        orderRegistrationKeys(keys);
        expect(keys).toEqual(['workflow', 'owner']);
    });
});

describe('findRegistrationPathPair', () => {
    it('finds the owner/repo pair when both keys are present', () => {
        expect(findRegistrationPathPair(['owner', 'repo', 'workflow'])).toEqual(['owner', 'repo']);
    });

    it('finds the namespace/project pair for GitLab-style inputs', () => {
        expect(findRegistrationPathPair(['namespace', 'project'])).toEqual(['namespace', 'project']);
    });

    it('returns undefined when a pair is incomplete', () => {
        expect(findRegistrationPathPair(['owner', 'workflow'])).toBeUndefined();
    });
});

describe('registrationParts', () => {
    it('splits off the repository path from the other fields', () => {
        expect(registrationParts({ workflow: 'release.yml', repo: 'vsx', owner: 'octo' })).toEqual({
            path: 'octo/vsx',
            fields: ['workflow: release.yml']
        });
    });

    it('has no path when the pair is incomplete', () => {
        expect(registrationParts({ owner: 'octo', workflow: 'release.yml' })).toEqual({
            path: undefined,
            fields: ['owner: octo', 'workflow: release.yml']
        });
    });
});

describe('registrationSummary', () => {
    it('joins the path pair and lists the other fields in the canonical order', () => {
        expect(registrationSummary({ environment: 'prod', workflow: 'release.yml', repo: 'vsx', owner: 'octo' })).toBe(
            'octo/vsx · workflow: release.yml · environment: prod'
        );
    });

    it('skips blank fields', () => {
        expect(registrationSummary({ namespace: 'group', project: 'ext', environment: ' ' })).toBe('group/ext');
    });
});

describe('isRegistrationCodeExpired', () => {
    it('is expired only once the expiry has passed', () => {
        expect(isRegistrationCodeExpired(new Date(Date.now() - 1000).toISOString())).toBe(true);
        expect(isRegistrationCodeExpired(new Date(Date.now() + 60_000).toISOString())).toBe(false);
        expect(isRegistrationCodeExpired(undefined)).toBe(false);
    });
});
