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
import { screen } from '@testing-library/react';
import { SanitizedMarkdown } from '../../../src/components/sanitized-markdown';
import { renderWithProviders } from '../support/test-providers';

describe('SanitizedMarkdown', () => {
    it('opens Markdown, bare and HTML links in a new tab when asked', () => {
        renderWithProviders(
            <SanitizedMarkdown
                content={'[policy](https://example.com/a) https://example.com/b <a href="https://example.com/c">c</a>'}
                linkify={false}
                linksInNewTab
            />
        );

        const links = screen.getAllByRole('link');
        expect(links.map(link => link.getAttribute('href'))).toEqual([
            'https://example.com/a',
            'https://example.com/b',
            'https://example.com/c'
        ]);
        for (const link of links) {
            expect(link).toHaveAttribute('target', '_blank');
            expect(link).toHaveAttribute('rel', 'noopener noreferrer');
        }
    });

    it('leaves links in the same tab by default', () => {
        renderWithProviders(<SanitizedMarkdown content='[policy](https://example.com/a)' linkify={false} />);

        expect(screen.getByRole('link', { name: 'policy' })).not.toHaveAttribute('target');
    });

    it('still sanitizes when links open in a new tab', () => {
        renderWithProviders(
            <SanitizedMarkdown content={'<a href="javascript:alert(1)">x</a>'} linkify={false} linksInNewTab />
        );

        expect(screen.getByText('x')).not.toHaveAttribute('href');
    });
});
