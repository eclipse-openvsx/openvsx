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
});
