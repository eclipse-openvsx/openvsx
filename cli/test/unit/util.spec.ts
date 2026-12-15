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

import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';
import { Command, CommanderError } from 'commander';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { getTempFilePath, handleError, levenshtein, parseNonNegativeInt, readManifest, writeManifest } from '../../src/util';

describe('parseNonNegativeInt', () => {

    function parseSize(value: string): unknown {
        const program = new Command()
            .exitOverride()
            .configureOutput({ writeErr: () => {} })
            .option('-s, --size <size>', 'Number of results.', parseNonNegativeInt);
        try {
            program.parse(['-s', value], { from: 'user' });
            return program.opts().size;
        } catch (err) {
            return err;
        }
    }

    it('parses a non-negative whole number', () => {
        expect(parseSize('0')).toBe(0);
        expect(parseSize('25')).toBe(25);
    });

    it.each(['abc', '-1', '1.5'])("lets commander report '%s' as an invalid option argument", value => {
        const error = parseSize(value);

        expect(error).toBeInstanceOf(CommanderError);
        expect(error).toMatchObject({
            code: 'commander.invalidArgument',
            message: `error: option '-s, --size <size>' argument '${value}' is invalid. Expected a non-negative whole number, got '${value}'.`
        });
    });
});

describe('getTempFilePath', () => {

    const created: string[] = [];

    afterEach(() => {
        created.splice(0).forEach(file => fs.rmSync(file, { force: true }));
    });

    function givenTempFilePath(postfix?: string): string {
        const file = getTempFilePath(postfix);
        created.push(file);
        return file;
    }

    it('returns an unused path with the given postfix directly in the OS temp dir', () => {
        const file = givenTempFilePath('.vsix');

        expect(path.dirname(file)).toBe(os.tmpdir());
        expect(path.basename(file)).toMatch(/^ovsx-[0-9a-f-]{36}\.vsix$/);
        expect(fs.existsSync(file)).toBe(false);
    });

    it('returns a path without an extension when no postfix is given', () => {
        const file = givenTempFilePath();

        expect(path.basename(file)).toMatch(/^ovsx-[0-9a-f-]{36}$/);
    });

    it('returns a different path on each call', () => {
        const first = givenTempFilePath('.pem');
        const second = givenTempFilePath('.pem');

        expect(first).not.toBe(second);
    });
});

describe('levenshtein', () => {

    it('returns 0 for identical strings', () => {
        expect(levenshtein('publish', 'publish')).toBe(0);
    });

    it('counts a single substitution', () => {
        expect(levenshtein('cat', 'cot')).toBe(1);
    });

    it('counts insertions needed to turn the shorter string into the longer one', () => {
        expect(levenshtein('cat', 'cats')).toBe(1);
    });

    it('is symmetric regardless of which string is longer', () => {
        expect(levenshtein('kitten', 'sitting')).toBe(levenshtein('sitting', 'kitten'));
        expect(levenshtein('kitten', 'sitting')).toBe(3);
    });

    // main.ts suggests a command when its distance to the typo is under 40% of the command's length.
    it('stays under the 40%-of-length threshold main.ts suggests a command at', () => {
        expect(levenshtein('publish', 'pubilsh')).toBeLessThan('publish'.length * 0.4);
    });
});

describe('file helpers', () => {

    let dir: string;

    afterEach(() => {
        fs.rmSync(dir, { recursive: true, force: true });
    });

    function givenTempDir(): string {
        dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ovsx-util-'));
        return dir;
    }

    it('writeManifest writes package.json to the package path', async () => {
        givenTempDir();
        const manifest = { publisher: 'p', name: 'n', version: '1.0.0', license: 'MIT' };

        await writeManifest(manifest, dir);

        expect(JSON.parse(fs.readFileSync(path.join(dir, 'package.json'), 'utf-8'))).toEqual(manifest);
    });

    it.each([
        ['two spaces with a trailing newline', '  ', '\n', '\n'],
        ['tabs without a trailing newline', '\t', '\n', ''],
        ['no indentation', '', '\n', ''],
        ['CRLF line endings and a trailing newline', '  ', '\r\n', '\r\n'],
        ['CRLF line endings without a trailing newline', '\t', '\r\n', ''],
    ])('writeManifest keeps an existing package.json formatted with %s', async (_, indent, eol, newline) => {
        givenTempDir();
        const file = path.join(dir, 'package.json');
        const manifest = { publisher: 'p', name: 'n', version: '1.0.0' };
        const format = (m: object) => JSON.stringify(m, null, indent).replace(/\n/g, eol) + newline;
        fs.writeFileSync(file, format(manifest));
        await writeManifest({ ...manifest, license: 'MIT' }, dir);
        expect(fs.readFileSync(file, 'utf-8')).toBe(format({ ...manifest, license: 'MIT' }));
    });

    it('readManifest parses package.json from the package path', async () => {
        givenTempDir();
        fs.writeFileSync(path.join(dir, 'package.json'), '{"publisher":"p","name":"n","version":"1.0.0"}');

        expect(await readManifest(dir)).toEqual({ publisher: 'p', name: 'n', version: '1.0.0' });
    });

    it('readManifest rejects when package.json is missing', async () => {
        await expect(readManifest(givenTempDir())).rejects.toMatchObject({ code: 'ENOENT' });
    });
});

describe('handleError', () => {
    const hint = 'See the documentation for more information.';

    afterEach(() => {
        vi.restoreAllMocks();
    });

    function printed(debug: boolean, reason: unknown): unknown[][] {
        const error = vi.spyOn(console, 'error').mockImplementation(() => {});
        handleError(debug, hint, false)(reason);
        return error.mock.calls;
    }

    it('prints the additional message after an error message', () => {
        expect(printed(false, new Error('failed'))).toEqual([['\u274c  failed'], [hint]]);
    });

    it('prints the additional message after the full error with --debug', () => {
        const reason = new Error('failed');
        expect(printed(true, reason)).toEqual([[reason], [hint]]);
    });

    it('prints the additional message after a string reason', () => {
        expect(printed(false, 'failed')).toEqual([['\u274c  failed'], [hint]]);
    });
});
