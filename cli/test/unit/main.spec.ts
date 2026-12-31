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
import { readFileSync } from 'fs';
import { join } from 'path';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { PACKAGING_OPTIONS, publish } from '../../src/publish';
import { show } from '../../src/show';
import { search } from '../../src/search';
import { verifySignature } from '../../src/verify-signature';
import { handleError } from '../../src/util';

vi.mock('../../src/publish', async importOriginal => ({
    ...await importOriginal<typeof import('../../src/publish')>(),
    publish: vi.fn(async () => [])
}));
vi.mock('../../src/show', () => ({ show: vi.fn(async () => undefined) }));
vi.mock('../../src/search', async importOriginal => ({
    ...await importOriginal<typeof import('../../src/search')>(),
    search: vi.fn(async () => undefined)
}));
vi.mock('../../src/verify-signature', () => ({ verifySignature: vi.fn(async () => undefined) }));
vi.mock('../../src/util', async importOriginal => ({
    ...await importOriginal<typeof import('../../src/util')>(),
    handleError: vi.fn(() => () => undefined)
}));

class ExitError extends Error {
    constructor(readonly code: number | undefined) {
        super(`process.exit(${code})`);
    }
}

let main: (argv: string[]) => void;

function run(...args: string[]): void {
    main(['node', 'ovsx', ...args]);
}

describe('main', () => {
    let stderr: string;
    let stdout: string;

    beforeEach(async () => {
        main = (await import('../../src/main') as unknown as { default: typeof main }).default;
        stderr = '';
        stdout = '';
        vi.spyOn(process, 'exit').mockImplementation(code => {
            throw new ExitError(code as number | undefined);
        });
        vi.spyOn(process.stdout, 'write').mockImplementation(chunk => {
            stdout += String(chunk);
            return true;
        });
        vi.spyOn(process.stderr, 'write').mockImplementation(chunk => {
            stderr += String(chunk);
            return true;
        });
        vi.spyOn(console, 'error').mockImplementation((...data: unknown[]) => {
            stderr += data.join(' ') + '\n';
        });
    });

    afterEach(() => {
        vi.restoreAllMocks();
        vi.clearAllMocks();
        // process.exitCode is real process state, not a mock, and outlives a real exit() only in tests.
        process.exitCode = 0;
    });

    it('passes global options given before or after the command', () => {
        const expected = {
            extensionId: 'redhat.java',
            target: 'linux-x64',
            allVersions: true,
            json: undefined,
            registryUrl: 'http://registry.test'
        };

        run('-r', 'http://registry.test', 'show', 'redhat.java', '-t', 'linux-x64', '--all-versions');
        expect(show).toHaveBeenCalledWith(expected);

        vi.mocked(show).mockClear();
        run('show', 'redhat.java', '-t', 'linux-x64', '--all-versions', '-r', 'http://registry.test');
        expect(show).toHaveBeenCalledWith(expected);
    });

    it('passes --debug to the error handler', () => {
        run('--debug', 'show', 'redhat.java');
        expect(handleError).toHaveBeenCalledWith(true);
        vi.mocked(handleError).mockClear();
        run('show', 'redhat.java');
        expect(handleError).toHaveBeenCalledWith(undefined);
    });

    it('reports a publish rejection through the error handler', async () => {
        const error = new Error('boom');
        const handler = vi.fn();
        vi.mocked(handleError).mockReturnValue(handler);
        vi.mocked(publish).mockRejectedValueOnce(error);
        run('--debug', 'publish', 'ext.vsix');
        await vi.waitFor(() => expect(handler).toHaveBeenCalledWith(error));
        expect(handleError).toHaveBeenCalledWith(true);
    });

    it('shows the publishing documentation link once after the errors of all failed targets', async () => {
        const handler = vi.fn();
        vi.mocked(handleError).mockReturnValue(handler);
        const linux = new Error('linux-x64 failed');
        const win32 = new Error('win32-x64 failed');
        vi.mocked(publish).mockResolvedValueOnce([
            { status: 'rejected', reason: linux },
            { status: 'rejected', reason: win32 }
        ]);
        run('--debug', 'publish', 'ext.vsix', '-t', 'linux-x64', 'win32-x64');
        await vi.waitFor(() => expect(process.exit).toHaveBeenCalledWith(1));
        expect(handler).toHaveBeenCalledWith(linux);
        expect(handler).toHaveBeenCalledWith(win32);
        expect(stderr.match(/Publishing-Extensions/g)).toHaveLength(1);
    });

    it('passes variadic, negatable and camel-cased publish options', () => {
        run('publish', '-t', 'linux-x64', 'win32-x64', '--pre-release', '--allow-star-activation', '--no-dependencies', '--skip-duplicate', '-p', 'secret');
        expect(publish).toHaveBeenCalledWith(expect.objectContaining({
            extensionFile: undefined,
            pat: 'secret',
            targets: ['linux-x64', 'win32-x64'],
            preRelease: true,
            allowStarActivation: true,
            dependencies: false,
            skipDuplicate: true
        }));
    });

    // publish decides what a prepackaged extension ignores, so the options reach it as given.
    it('passes packaging options for a prepackaged extension through to publish', () => {
        const warn = vi.spyOn(console, 'warn').mockImplementation(() => undefined);
        run('publish', 'ext.vsix', '-t', 'linux-x64', '--yarn');
        expect(warn).not.toHaveBeenCalled();
        expect(publish).toHaveBeenCalledWith(expect.objectContaining({
            extensionFile: 'ext.vsix',
            targets: ['linux-x64'],
            yarn: true
        }));
    });

    // The flag names in publish's warnings are written out there, so they must match a declared option.
    it.each(PACKAGING_OPTIONS)('declares %s, named in the prepackaged warnings', flag => {
        expect(() => run('publish', '--help')).toThrow(ExitError);
        expect(stdout).toMatch(new RegExp(`(^|[ ,])${flag}( |$)`, 'm'));
    });

    it('passes options parsed by a custom parser', () => {
        run('search', 'java', '-s', '5', '--sort-by', 'downloadCount');
        expect(search).toHaveBeenCalledWith(expect.objectContaining({ text: 'java', size: 5, sortBy: 'downloadCount' }));
    });

    it('passes options to a command without arguments', () => {
        run('verify-signature', '-i', 'a.vsix', '-m', 'm.json', '-s', 's.p7s', '-k', 'key.pem');
        expect(verifySignature).toHaveBeenCalledWith({
            packagePath: 'a.vsix',
            manifestPath: 'm.json',
            signaturePath: 's.p7s',
            publicKeyPath: 'key.pem'
        });
    });

    it('suggests the closest command for a misspelled one', () => {
        expect(() => run('publsh')).toThrow(new ExitError(1));
        expect(stderr).toContain("Unknown command 'publsh', did you mean 'publish'?");
        expect(stderr).toContain('Usage: ovsx <command> [options]');
        expect(publish).not.toHaveBeenCalled();
    });

    it('reports an unknown command without a close match', () => {
        expect(() => run('frobnicate')).toThrow(new ExitError(1));
        expect(stderr).toContain("Unknown command 'frobnicate'.");
        expect(stderr).toContain('Usage: ovsx <command> [options]');
    });

    it('fails with a nonzero exit when publish is given both a package file and a package path', () => {
        expect(() => run('publish', 'ext.vsix', '-i', 'other.vsix')).toThrow(new ExitError(1));
        expect(stderr).toContain('Please specify either a package file or a package path, but not both.');
        expect(stderr).toContain('Usage: ovsx publish [options] [extension.vsix]');
        expect(publish).not.toHaveBeenCalled();
    });

    it('fails with a nonzero exit when given more arguments than a command accepts', () => {
        expect(() => run('show', 'redhat.java', 'extra')).toThrow(new ExitError(1));
        expect(stderr).toContain("too many arguments for 'show'");
        expect(show).not.toHaveBeenCalled();
    });

    it('lists the commands in help without a catch-all entry', () => {
        expect(() => run('--help')).toThrow(ExitError);
        expect(stdout).toContain('publish [options] [extension.vsix]');
        expect(stdout).not.toMatch(/^\s+\*/m);
    });

    it('prints the version from package.json for --version', () => {
        const { version } = JSON.parse(readFileSync(join(__dirname, '..', '..', 'package.json'), 'utf8'));
        expect(() => run('--version')).toThrow(ExitError);
        expect(stdout).toBe(`${version}\n`);
    });

    it('shows help on stdout and exits 0 when run with no arguments', () => {
        expect(() => run()).toThrow(new ExitError(0));
        expect(stdout).toContain('Usage: ovsx <command> [options]');
        expect(stderr).toBe('');
    });

    // process.argv is set to disagree with the argument, so only the argument can decide.
    it('decides whether a command was given from its argument, not process.argv', () => {
        vi.spyOn(process, 'argv', 'get').mockReturnValue(['node', 'ovsx', 'show', 'redhat.java']);
        expect(() => run()).toThrow(new ExitError(0));
        expect(stdout).toContain('Usage: ovsx <command> [options]');

        vi.spyOn(process, 'argv', 'get').mockReturnValue(['node', 'ovsx']);
        run('show', 'redhat.java');
        expect(show).toHaveBeenCalled();
    });
});
