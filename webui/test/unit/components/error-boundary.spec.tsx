/********************************************************************************
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information regarding copyright ownership.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * https://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 ********************************************************************************/

import { describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import { ErrorBoundary } from '../../../src/components/error-boundary';

const Broken = () => {
    throw new Error('boom');
};

describe('ErrorBoundary', () => {
    it('renders its children again once the reset key changes', () => {
        vi.spyOn(console, 'error').mockImplementation(() => {});
        const { rerender } = render(
            <ErrorBoundary resetKey='/a'>
                <Broken />
            </ErrorBoundary>
        );
        expect(screen.getByRole('alert')).toHaveTextContent('boom');

        rerender(
            <ErrorBoundary resetKey='/b'>
                <p>page b</p>
            </ErrorBoundary>
        );
        expect(screen.getByText('page b')).toBeInTheDocument();
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });

    it('does not retry a page that fails on the render that brought a new reset key', () => {
        const consoleError = vi.spyOn(console, 'error').mockImplementation(() => {});
        const Broken = () => {
            throw new Error('boom');
        };
        // React reports each error a boundary catches once, so a retry shows up as a second report.
        const failOnUpdate = (fromKey: string, toKey: string) => {
            const { rerender, unmount } = render(
                <ErrorBoundary resetKey={fromKey}>
                    <p>page</p>
                </ErrorBoundary>
            );
            consoleError.mockClear();
            rerender(
                <ErrorBoundary resetKey={toKey}>
                    <Broken />
                </ErrorBoundary>
            );
            unmount();
            return consoleError.mock.calls.filter(args => String(args[0]).includes('The above error occurred')).length;
        };

        expect(failOnUpdate('/a', '/b')).toBe(1);
        expect(failOnUpdate('/a', '/a')).toBe(1);
    });
});
