/********************************************************************************
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 ********************************************************************************/

import * as fs from 'fs';
import * as http from 'http';
import * as os from 'os';
import * as path from 'path';
import { AddressInfo } from 'net';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { getExtension } from '../../src/get';

const VSIX = 'vsix-bytes';

interface RegistryStub {
    url: string;
    close: () => Promise<void>;
}

/**
 * Serves `acme/tool` at 2.0.0 (latest) and `olderVersions` (default 1.0.0), plus the download for each.
 * `unlistedVersions` are left out of `allVersions` and only reachable through the URLs the versions
 * endpoint returns. `versionsFailure` answers the versions page at its offset with its status and an
 * `{ error }` body.
 */
async function startRegistryStub(overrides: Record<string, unknown> = {}): Promise<RegistryStub> {
    const { downloadName, olderVersions = ['1.0.0'], unlistedVersions = [], versionsFailure, ...extra } = overrides as {
        downloadName?: string; olderVersions?: string[]; unlistedVersions?: string[];
        versionsFailure?: { offset: number; status: number }
    };
    const allVersions = ['2.0.0', ...olderVersions, ...unlistedVersions];
    let base = '';
    const metadata = (version: string, targetPlatform = 'universal') => ({
        namespace: 'acme',
        name: 'tool',
        version,
        targetPlatform,
        versionAlias: ['latest'],
        files: { download: `${base}/file/${downloadName ?? `acme.tool-${version}.vsix`}` },
        allVersions: Object.fromEntries(['latest', '2.0.0', ...olderVersions].map(v => [v, `${base}/api/acme/tool/${v}`])),
        ...extra
    });
    const server = http.createServer((req, res) => {
        const url = new URL(req.url ?? '/', 'http://127.0.0.1');
        if (url.pathname.startsWith('/file/')) {
            res.writeHead(200, { 'Content-Type': 'application/octet-stream' });
            res.end(VSIX);
            return;
        }
        const versionsPath = url.pathname.match(/^\/api\/acme\/tool(?:\/([\w-]+))?\/versions$/);
        if (versionsPath) {
            const size = Number(url.searchParams.get('size'));
            const offset = Number(url.searchParams.get('offset'));
            if (versionsFailure?.offset === offset) {
                res.writeHead(versionsFailure.status, { 'Content-Type': 'application/json' });
                res.end(JSON.stringify({ error: `Versions failed at offset ${offset}` }));
                return;
            }
            res.writeHead(200, { 'Content-Type': 'application/json' });
            const target = versionsPath[1] ?? 'universal';
            const versions = Object.fromEntries(allVersions.slice(offset, offset + size).map(v => [v, `${base}/listed/${target}/${v}`]));
            res.end(JSON.stringify({ offset, totalSize: allVersions.length, versions }));
            return;
        }
        res.writeHead(200, { 'Content-Type': 'application/json' });
        const listed = url.pathname.match(/^\/listed\/([\w-]+)\/(.+)$/);
        if (listed) {
            res.end(JSON.stringify(metadata(listed[2], listed[1])));
            return;
        }
        const requested = url.pathname.substring('/api/acme/tool/'.length);
        const version = olderVersions.includes(requested) ? requested : '2.0.0';
        res.end(JSON.stringify(metadata(version)));
    });
    await new Promise<void>(resolve => server.listen(0, '127.0.0.1', resolve));
    base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
    return { url: base, close: () => new Promise<void>(resolve => server.close(() => resolve())) };
}

describe('get', () => {

    const stubs: RegistryStub[] = [];
    let cwd: string;
    let log: ReturnType<typeof vi.spyOn>;

    beforeEach(() => {
        cwd = fs.mkdtempSync(path.join(os.tmpdir(), 'ovsx-get-'));
        vi.spyOn(process, 'cwd').mockReturnValue(cwd);
        log = vi.spyOn(console, 'log').mockImplementation(() => undefined);
    });

    afterEach(async () => {
        vi.restoreAllMocks();
        for (const stub of stubs.splice(0)) {
            await stub.close();
        }
        fs.rmSync(cwd, { recursive: true, force: true });
    });

    async function get(options: { extensionId?: string; version?: string; target?: string; output?: string; metadata?: boolean },
                       overrides: Record<string, unknown> = {}): Promise<void> {
        const stub = await startRegistryStub(overrides);
        stubs.push(stub);
        // Absolute, because fs.stat resolves against the real cwd, which process.cwd() mocking does not move.
        const output = options.output === undefined ? undefined : path.join(cwd, options.output) + (options.output.endsWith(path.sep) ? path.sep : '');
        await getExtension({ extensionId: 'acme.tool', registryUrl: stub.url, ...options, output });
    }

    function read(...segments: string[]): string {
        return fs.readFileSync(path.join(cwd, ...segments), 'utf-8');
    }

    describe('download', () => {

        it('saves into the current directory under the file name from the download URL', async () => {
            await get({});

            expect(read('acme.tool-2.0.0.vsix')).toBe(VSIX);
        });

        it('decodes percent-encoded characters in the file name', async () => {
            await get({}, { downloadName: 'my%20ext.vsix' });

            expect(read('my ext.vsix')).toBe(VSIX);
        });

        it.each([
            ['a query string', 'acme.tool-2.0.0.vsix?sig=abc'],
            ['a query string containing a slash', 'acme.tool-2.0.0.vsix?redirect=/evil.vsix'],
            ['a fragment containing a slash', 'acme.tool-2.0.0.vsix#/evil.vsix']
        ])('takes the file name from the URL path, ignoring %s', async (_, downloadName) => {
            await get({}, { downloadName });

            expect(fs.readdirSync(cwd)).toEqual(['acme.tool-2.0.0.vsix']);
        });

        it('saves into an existing directory under the file name from the download URL', async () => {
            fs.mkdirSync(path.join(cwd, 'out'));

            await get({ output: 'out' });

            expect(read('out', 'acme.tool-2.0.0.vsix')).toBe(VSIX);
        });

        it('treats a missing path ending in a separator as a directory and creates it', async () => {
            await get({ output: path.join('new', 'dir') + path.sep });

            expect(read('new', 'dir', 'acme.tool-2.0.0.vsix')).toBe(VSIX);
        });

        it('treats a missing path without a trailing separator as the file name and creates its parents', async () => {
            await get({ output: path.join('new', 'custom.vsix') });

            expect(read('new', 'custom.vsix')).toBe(VSIX);
            expect(fs.readdirSync(path.join(cwd, 'new'))).toEqual(['custom.vsix']);
        });

        it('overwrites an existing file at the output path', async () => {
            fs.writeFileSync(path.join(cwd, 'custom.vsix'), 'old');

            await get({ output: 'custom.vsix' });

            expect(read('custom.vsix')).toBe(VSIX);
        });

        it('rejects when a parent of the output path is a regular file', async () => {
            fs.writeFileSync(path.join(cwd, 'blocker'), 'x');

            await expect(get({ output: path.join('blocker', 'sub', 'a.vsix') })).rejects.toMatchObject({ code: expect.stringMatching(/^(ENOTDIR|EEXIST)$/) });
        });

        it.each([
            ['an encoded relative path', '..%2F..%2Fescaped.vsix'],
            ['an encoded absolute path', '%2Ftmp%2Fescaped.vsix'],
            ['a backslash path', '..\\..\\escaped.vsix'],
            ['an encoded backslash path', '..%5C..%5Cescaped.vsix'],
            ['a drive-relative path', 'C%3Aescaped.vsix'],
            ['a parent directory', '..'],
            ['an empty name', ''],
            ['a malformed escape', 'bad%E0%A4%A.vsix'],
            ['a name with a trailing dot', 'tool.vsix.'],
            ['a name with a trailing space', 'tool.vsix%20'],
            ['a Windows device name', 'NUL'],
            ['a Windows device name with an extension', 'com1.vsix'],
            ['a control character', '%1B%5B2J.vsix']
        ])('rejects a download file name that is %s', async (_, downloadName) => {
            fs.mkdirSync(path.join(cwd, 'out'));

            await expect(get({ output: 'out' }, { downloadName })).rejects.toThrow('The registry returned an invalid file name');
            expect(fs.readdirSync(cwd)).toEqual(['out']);
            expect(fs.readdirSync(path.join(cwd, 'out'))).toEqual([]);
        });

        it('rejects a download file name that leaves the current directory when no output is given', async () => {
            await expect(get({}, { downloadName: '..%2Fescaped.vsix' })).rejects.toThrow('The registry returned an invalid file name');
            expect(fs.readdirSync(cwd)).toEqual([]);
        });

        it('quotes the rejected file name so control characters are not printed raw', async () => {
            await expect(get({}, { downloadName: '..%2F%1B%5B2J.vsix' })).rejects.toThrow('"../\\u001b[2J.vsix"');
        });

        it('ignores the file name from the registry when the output path names a file', async () => {
            await get({ output: 'custom.vsix' }, { downloadName: '..%2Fescaped.vsix' });

            expect(read('custom.vsix')).toBe(VSIX);
        });

        it('rejects when the extension has no download URL', async () => {
            await expect(get({}, { files: {} })).rejects.toThrow('does not provide a download URL');
        });
    });

    describe('--metadata', () => {

        it('prints the metadata when no output is given', async () => {
            await get({ metadata: true });

            expect(JSON.parse(log.mock.calls[0][0] as string)).toMatchObject({ namespace: 'acme', name: 'tool', version: '2.0.0' });
            expect(fs.readdirSync(cwd)).toEqual([]);
        });

        it('writes into an existing directory as <namespace>.<name>-<version>.json', async () => {
            fs.mkdirSync(path.join(cwd, 'out'));

            await get({ metadata: true, output: 'out' });

            expect(JSON.parse(read('out', 'acme.tool-2.0.0.json'))).toMatchObject({ version: '2.0.0' });
        });

        it('treats a missing path ending in a separator as a directory and creates it', async () => {
            await get({ metadata: true, output: 'meta' + path.sep });

            expect(JSON.parse(read('meta', 'acme.tool-2.0.0.json'))).toMatchObject({ version: '2.0.0' });
        });

        it('rejects a file name from the registry that leaves the directory', async () => {
            fs.mkdirSync(path.join(cwd, 'out'));

            await expect(get({ metadata: true, output: 'out' }, { name: '../../escaped' })).rejects.toThrow('The registry returned an invalid file name');
            expect(fs.readdirSync(cwd)).toEqual(['out']);
            expect(fs.readdirSync(path.join(cwd, 'out'))).toEqual([]);
        });

        it('writes to the given file path and creates its parents', async () => {
            await get({ metadata: true, output: path.join('a', 'b', 'tool.json') });

            expect(JSON.parse(read('a', 'b', 'tool.json'))).toMatchObject({ version: '2.0.0' });
        });
    });

    describe('with the Windows path separator', () => {
        let getOnWindows: typeof getExtension;
        beforeEach(async () => {
            vi.resetModules();
            vi.doMock('path', async () => {
                const actual = await vi.importActual<typeof import('path')>('path');
                return { ...actual, sep: '\\', default: { ...actual, sep: '\\' } };
            });
            ({ getExtension: getOnWindows } = await import('../../src/get'));
        });
        afterEach(() => {
            vi.doUnmock('path');
        });
        it.each([
            ['download', false, 'acme.tool-2.0.0.vsix'],
            ['metadata', true, 'acme.tool-2.0.0.json']
        ])('treats a missing %s output path ending in `/` as a directory', async (_, metadata, fileName) => {
            const stub = await startRegistryStub();
            stubs.push(stub);
            await getOnWindows({ extensionId: 'acme.tool', registryUrl: stub.url, metadata, output: path.join(cwd, 'out') + '/' });
            expect(fs.readdirSync(path.join(cwd, 'out'))).toEqual([fileName]);
        });
    });
    describe('version selection', () => {

        it('downloads the latest version when no constraint is given', async () => {
            await get({});

            expect(fs.existsSync(path.join(cwd, 'acme.tool-2.0.0.vsix'))).toBe(true);
        });

        it('keeps the latest version when it satisfies the constraint', async () => {
            await get({ version: '^2.0.0' });

            expect(fs.existsSync(path.join(cwd, 'acme.tool-2.0.0.vsix'))).toBe(true);
        });

        it('fetches an older version when the latest does not satisfy the constraint', async () => {
            await get({ version: '1.0.0' });

            expect(read('acme.tool-1.0.0.vsix')).toBe(VSIX);
        });

        it('fetches the highest matching version when the registry lists versions out of order', async () => {
            await get({ version: '^1.0.0' }, { olderVersions: ['1.0.0', '1.2.0', '1.1.0'] });
            expect(fs.readdirSync(cwd)).toEqual(['acme.tool-1.2.0.vsix']);
        });

        it('fetches the highest matching pre-release when the registry sorts pre-releases as strings', async () => {
            await get({ version: '>=1.0.0-beta.1 <1.0.0' }, { olderVersions: ['1.0.0-beta.1', '1.0.0-beta.2'] });
            expect(fs.readdirSync(cwd)).toEqual(['acme.tool-1.0.0-beta.2.vsix']);
        });

        it('fetches a version missing from allVersions from the URL the versions endpoint returns', async () => {
            const unlistedVersions = Array.from({ length: 150 }, (_, i) => `0.${149 - i}.0`);
            await get({ version: '0.0.0' }, { unlistedVersions });
            expect(fs.readdirSync(cwd)).toEqual(['acme.tool-0.0.0.vsix']);
        });

        it('fetches the highest version matching a range from the versions endpoint', async () => {
            await get({ version: '^0.1.0' }, { unlistedVersions: ['0.1.0', '0.1.2', '0.1.1'] });
            expect(fs.readdirSync(cwd)).toEqual(['acme.tool-0.1.2.vsix']);
        });

        it('looks up the versions of the requested target platform', async () => {
            await get({ version: '0.0.0', target: 'linux-x64', metadata: true }, { unlistedVersions: ['0.0.0'] });

            expect(JSON.parse(log.mock.calls[0][0] as string)).toMatchObject({ version: '0.0.0', targetPlatform: 'linux-x64' });
        });

        it('rejects as unmatched when the registry has no versions endpoint', async () => {
            await expect(get({ version: '0.0.0' }, { unlistedVersions: ['0.0.0'], versionsFailure: { offset: 0, status: 404 } }))
                .rejects.toThrow("has no published version matching '0.0.0'");
        });

        it.each([
            ['a server error on the first page', { offset: 0, status: 500 }],
            ['a 404 on a later page', { offset: 100, status: 404 }],
            ['a server error on a later page', { offset: 100, status: 500 }],
            ['an error in a successful response', { offset: 100, status: 200 }]
        ])('surfaces %s instead of reporting no matching version', async (_, versionsFailure) => {
            const unlistedVersions = Array.from({ length: 150 }, (_, i) => `0.${149 - i}.0`);
            await expect(get({ version: '0.0.0' }, { unlistedVersions, versionsFailure }))
                .rejects.toThrow(`Versions failed at offset ${versionsFailure.offset}`);
        });

        it('rejects when no published version satisfies the constraint', async () => {
            await expect(get({ version: '^9.0.0' })).rejects.toThrow("has no published version matching '^9.0.0'");
        });
    });

    describe('errors', () => {

        it('rejects a malformed extension identifier', async () => {
            await expect(get({ extensionId: 'not-an-id' })).rejects.toThrow('must have the form');
        });

        it('surfaces an error reported by the registry', async () => {
            await expect(get({}, { error: 'Extension not found: acme.tool' })).rejects.toThrow('Extension not found: acme.tool');
        });
    });
});
