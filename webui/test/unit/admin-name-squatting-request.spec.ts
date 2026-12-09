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

import { afterEach, describe, expect, it, vi } from 'vitest';
import { jsonResponse, stubFetch } from './support/fetch';
import { ExtensionRegistryService } from '../../src/extension-registry-service';

// Every mutator fetches a CSRF token first, so assertions look at the last call.
const csrfToken = () => jsonResponse({ header: 'X-XSRF-TOKEN', value: 'token' });

describe('admin name squatting requests', () => {
    afterEach(() => vi.unstubAllGlobals());

    it('asks for the first collisions batch without a cursor', async () => {
        const fetchMock = stubFetch(jsonResponse({ groups: [], next: {}, hasMore: false }));
        const service = new ExtensionRegistryService('https://registry.test');

        await service.admin.getNameSquattingCollisions(new AbortController().signal, {}, 25);

        expect(String(fetchMock.mock.calls[0][0])).toBe(
            'https://registry.test/admin/name-squatting/collisions?size=25'
        );
    });

    it('passes the id to resume after once the cursor has one', async () => {
        const fetchMock = stubFetch(jsonResponse({ groups: [], next: {}, hasMore: false }));
        const service = new ExtensionRegistryService('https://registry.test');

        await service.admin.getNameSquattingCollisions(
            new AbortController().signal,
            { flaggedBefore: '2026-11-27T14:10:36.123456', flaggedBeforeScanId: 42, afterId: 7 },
            25
        );

        expect(String(fetchMock.mock.calls[0][0])).toBe(
            'https://registry.test/admin/name-squatting/collisions?flaggedBefore=2026-11-27T14%3A10%3A36.123456&flaggedBeforeScanId=42&afterId=7&size=25'
        );
    });

    it('asks for the allowlist page it was given', async () => {
        const fetchMock = stubFetch(jsonResponse({ groups: [], page: 2, hasMore: false }));
        const service = new ExtensionRegistryService('https://registry.test');

        await service.admin.getNameSquattingAllowlist(new AbortController().signal, 2, 25);

        expect(String(fetchMock.mock.calls[0][0])).toBe(
            'https://registry.test/admin/name-squatting/allowlist?page=2&size=25'
        );
    });

    it('posts an allowed pair to the allowlist', async () => {
        const fetchMock = stubFetch(csrfToken(), jsonResponse({ success: 'ok' }));
        const service = new ExtensionRegistryService('https://registry.test');
        const request = { namespace: 'b', extension: 'x', otherNamespace: 'a', otherExtension: 'x' };

        await service.admin.allowNameSquattingPair(request);

        const [url, init] = fetchMock.mock.calls.at(-1)!;
        expect(String(url)).toBe('https://registry.test/admin/name-squatting/allowlist');
        expect(init.method).toBe('POST');
        expect(JSON.parse(init.body)).toEqual(request);
    });

    // Removing the wrong id silently reports somebody else's pair again.
    it('deletes the allow its id names', async () => {
        const fetchMock = stubFetch(csrfToken(), jsonResponse({ success: 'ok' }));
        const service = new ExtensionRegistryService('https://registry.test');

        await service.admin.removeNameSquattingAllow(42);

        const [url, init] = fetchMock.mock.calls.at(-1)!;
        expect(String(url)).toBe('https://registry.test/admin/name-squatting/allowlist/42');
        expect(init.method).toBe('DELETE');
    });

    it('asks for the first namespace pairs of the view without a cursor', async () => {
        const fetchMock = stubFetch(jsonResponse({ pairs: [], total: 0, popularTotal: 0, next: {}, hasMore: false }));
        const service = new ExtensionRegistryService('https://registry.test');

        await service.admin.getNameSquattingNamespacePairs(new AbortController().signal, false, 'newest', {}, 25);

        expect(String(fetchMock.mock.calls[0][0])).toBe(
            'https://registry.test/admin/name-squatting/namespaces?popularOnly=false&sort=newest&size=25'
        );
    });

    it('resumes the namespace pairs after the pair the cursor names', async () => {
        const fetchMock = stubFetch(jsonResponse({ pairs: [], total: 0, popularTotal: 0, next: {}, hasMore: false }));
        const service = new ExtensionRegistryService('https://registry.test');

        await service.admin.getNameSquattingNamespacePairs(
            new AbortController().signal,
            true,
            'newest',
            {
                afterTargetDownloads: 50000,
                afterTarget: 'redhat',
                afterLookalike: 'redhaat',
                afterLookalikeFirstPublished: '2026-01-01T00:00:00.000123'
            },
            25
        );

        expect(String(fetchMock.mock.calls[0][0])).toBe(
            'https://registry.test/admin/name-squatting/namespaces?popularOnly=true&sort=newest&afterTargetDownloads=50000&afterTarget=redhat&afterLookalike=redhaat&afterLookalikeFirstPublished=2026-01-01T00%3A00%3A00.000123&size=25'
        );
    });

    it('asks for the namespace allowlist page it was given, searching only when asked', async () => {
        const fetchMock = stubFetch(
            jsonResponse({ allows: [], page: 1, hasMore: false }),
            jsonResponse({ allows: [], page: 0, hasMore: false })
        );
        const service = new ExtensionRegistryService('https://registry.test');

        await service.admin.getNameSquattingNamespaceAllowlist(new AbortController().signal, '', 1, 25);
        await service.admin.getNameSquattingNamespaceAllowlist(new AbortController().signal, 'Red', 0, 25);

        expect(String(fetchMock.mock.calls[0][0])).toBe(
            'https://registry.test/admin/name-squatting/namespaces/allowlist?page=1&size=25'
        );
        expect(String(fetchMock.mock.calls[1][0])).toBe(
            'https://registry.test/admin/name-squatting/namespaces/allowlist?search=Red&page=0&size=25'
        );
    });

    it('posts an allowed namespace pair to the namespace allowlist', async () => {
        const fetchMock = stubFetch(csrfToken(), jsonResponse({ success: 'ok' }));
        const service = new ExtensionRegistryService('https://registry.test');
        const request = { namespace: 'redhaat', otherNamespace: 'redhat', reason: 'Same organization' };

        await service.admin.allowNameSquattingNamespaces(request);

        const [url, init] = fetchMock.mock.calls.at(-1)!;
        expect(String(url)).toBe('https://registry.test/admin/name-squatting/namespaces/allowlist');
        expect(init.method).toBe('POST');
        expect(JSON.parse(init.body)).toEqual(request);
    });
});
