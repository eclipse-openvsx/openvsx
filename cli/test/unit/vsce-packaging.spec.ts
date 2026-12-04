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

import * as fs from 'fs';
import * as os from 'os';
import * as path from 'path';
import { createVSIX } from '@vscode/vsce';
import { afterEach, describe, expect, it } from 'vitest';
import { readZip } from '../../src/zip';

// Runs the real vsce packaging, which the publish tests mock, so a vsce or minimatch upgrade that
// changes how .vscodeignore is applied shows up here.
describe('vsce packaging', () => {

    let dir: string | undefined;

    afterEach(() => {
        if (dir) {
            fs.rmSync(dir, { recursive: true, force: true });
            dir = undefined;
        }
    });

    function write(file: string, content = ''): void {
        const target = path.join(dir!, file);
        fs.mkdirSync(path.dirname(target), { recursive: true });
        fs.writeFileSync(target, content);
    }

    it('applies .vscodeignore include, exclude, negation and globstar patterns', async () => {
        dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ovsx-vsce-'));
        write('package.json', JSON.stringify({
            name: 'fixture',
            publisher: 'ovsx',
            version: '1.0.0',
            engines: { vscode: '^1.80.0' },
            repository: 'https://github.com/eclipse-openvsx/openvsx'
        }));
        write('README.md', '# Fixture\n');
        write('LICENSE', 'EPL-2.0\n');
        write('.vscodeignore', [
            'src/**',
            '!src/keep.ts',
            '**/*.map',
            '*.log',
            '.github/**',
            'test/**/fixtures/**'
        ].join('\n'));
        write('out/extension.js');
        write('out/extension.js.map');
        write('out/nested/deep/util.js');
        write('out/nested/deep/util.js.map');
        write('src/extension.ts');
        write('src/keep.ts');
        write('src/nested/other.ts');
        write('debug.log');
        write('out/kept.log');
        write('.github/workflows/ci.yml');
        write('test/unit/fixtures/data.json');
        write('test/unit/spec.js');

        const vsix = path.join(dir, 'fixture.vsix');
        await createVSIX({ cwd: dir, packagePath: vsix, dependencies: false });

        const entries = [...(await readZip(vsix, () => true)).keys()]
            .filter(name => name.startsWith('extension/'))
            .sort();
        expect(entries).toEqual([
            'extension/license.txt',
            'extension/out/extension.js',
            'extension/out/kept.log',
            'extension/out/nested/deep/util.js',
            'extension/package.json',
            'extension/readme.md',
            'extension/src/keep.ts',
            'extension/test/unit/spec.js'
        ]);
    }, 30_000);
});
