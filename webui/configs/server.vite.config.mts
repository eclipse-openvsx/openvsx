/********************************************************************************
 * Copyright (c) 2026 Eclipse Foundation and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 ********************************************************************************/

import path from 'node:path';
import { defineConfig } from 'vite';

const rootDir = path.join(import.meta.dirname, '..');

// Bundles the server with its dependencies, so the Docker image runs the versions from yarn.lock.
export default defineConfig({
    root: rootDir,
    publicDir: false,
    ssr: { noExternal: true, target: 'node' },
    build: {
        ssr: 'src/default/server.ts',
        target: 'node24',
        minify: false,
        outDir: path.join(rootDir, 'lib', 'default'),
        // lib/default also holds the library build of src/default
        emptyOutDir: false,
        rollupOptions: { output: { format: 'cjs', entryFileNames: 'server.js' } }
    }
});
