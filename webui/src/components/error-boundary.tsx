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

import { Component, ReactNode } from 'react';
import { Box, Typography } from '@mui/material';

/**
 * Shows an error message in place of children that threw while rendering, instead of React
 * unmounting the whole page. A new `resetKey` (e.g. the location) renders the children again.
 */
export class ErrorBoundary extends Component<ErrorBoundaryProps, ErrorBoundaryState> {
    state: ErrorBoundaryState = { failed: false, resetKey: this.props.resetKey };

    static getDerivedStateFromError(error: unknown): ErrorBoundaryState {
        return { failed: true, message: error instanceof Error ? error.message : String(error) };
    }

    // Compared against the key the boundary last rendered with, so a page failing on the render that
    // brought a new key is not retried at once.
    static getDerivedStateFromProps(props: ErrorBoundaryProps, state: ErrorBoundaryState): ErrorBoundaryState | null {
        return props.resetKey === state.resetKey ? null : { failed: false, resetKey: props.resetKey };
    }

    render() {
        if (!this.state.failed) {
            return this.props.children;
        }
        return (
            <Box p={4} role='alert'>
                <Typography variant='h5'>Something went wrong while displaying this page</Typography>
                {this.state.message && (
                    <Typography variant='body2' sx={{ mt: 1, color: 'text.secondary' }}>
                        {this.state.message}
                    </Typography>
                )}
            </Box>
        );
    }
}

export interface ErrorBoundaryProps {
    resetKey?: unknown;
    children?: ReactNode;
}

interface ErrorBoundaryState {
    failed: boolean;
    message?: string;
    resetKey?: unknown;
}
