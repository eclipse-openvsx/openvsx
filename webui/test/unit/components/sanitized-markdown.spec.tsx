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

import { describe, expect, it } from 'vitest';
import { screen } from '@testing-library/react';
import { SanitizedMarkdown } from '../../../src/components/sanitized-markdown';
import { renderWithProviders } from '../support/test-providers';

const mount = (content: string) => {
    renderWithProviders(<SanitizedMarkdown content={content} linkify={false} />);
};

describe('SanitizedMarkdown', () => {
    it('drops form controls but keeps their text', () => {
        mount(
            '<form aria-label="Survey" action="https://example.com"><p>Your name</p><input name="a">' +
                '<textarea></textarea><select><option>b</option></select><button>Send</button></form>'
        );

        expect(screen.getByText('Your name')).toBeInTheDocument();
        for (const role of ['form', 'textbox', 'combobox', 'option', 'button']) {
            expect(screen.queryByRole(role)).not.toBeInTheDocument();
        }
    });

    it('drops style elements and attributes', () => {
        mount('<p style="position: fixed">Text</p>\n<style>p { display: none }</style>');

        expect(screen.getByText('Text')).not.toHaveAttribute('style');
        expect(screen.getByText('Text')).toBeVisible();
    });

    it('keeps its content inside its own box and scrolls what is too wide', () => {
        // the text of an HTML block has no paragraph of its own, so this finds the container
        mount('<br>\nText');

        expect(screen.getByText('Text')).toHaveStyle({ contain: 'paint', overflowX: 'auto' });
    });

    it('keeps the HTML commonly used in a README', () => {
        mount(
            '<p align="center">Centered <img src="a.png" alt="Logo" width="100"></p>\n\n' +
                '<details open><summary>More</summary>Details</details>\n\n<kbd>Ctrl</kbd>\n\n> [!NOTE]\n> Hint'
        );

        expect(screen.getByText('Centered')).toHaveAttribute('align', 'center');
        expect(screen.getByAltText('Logo')).toHaveAttribute('width', '100');
        expect(screen.getByRole('group')).toHaveAttribute('open');
        expect(screen.getByText('Ctrl').tagName).toBe('KBD');
        expect(screen.getByText('Note')).toHaveClass('markdown-alert-title');
    });
});
