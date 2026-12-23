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

import { FunctionComponent, useState } from 'react';
import { Typography, styled } from '@mui/material';
import { DateTime } from 'luxon';
import { AccessTokenAccess } from '../../../extension-registry-types';
import { ACCESS_TOKEN_ACCESS } from './access-token-access';

const SummaryList = styled('ul')(({ theme }) => ({
    margin: 0,
    paddingLeft: theme.spacing(3),
    color: theme.palette.text.secondary,
    ...theme.typography.body2,
    '& strong': { color: theme.palette.text.primary }
}));

/** Spells out what the token being configured will be able to do, where, and until when. */
export const AccessTokenSummary: FunctionComponent<AccessTokenSummaryProps> = props => {
    const { access, namespace, extension, expiresInDays } = props;
    // read once so the date does not shift between renders
    const [now] = useState(() => DateTime.now());

    return (
        <div>
            <Typography variant='body2' color='text.secondary' gutterBottom>
                This token will:
            </Typography>
            <SummaryList>
                <li>
                    {access ? (
                        <>
                            Provide <strong>{ACCESS_TOKEN_ACCESS[access].label.toLowerCase()}</strong> access
                        </>
                    ) : (
                        <>
                            Provide <strong>no</strong> access until you choose its permissions
                        </>
                    )}
                </li>
                <li>
                    {extension ? (
                        <>
                            Be restricted to the extension{' '}
                            <strong>
                                {namespace}.{extension}
                            </strong>
                        </>
                    ) : namespace ? (
                        <>
                            Be restricted to the namespace <strong>{namespace}</strong>
                        </>
                    ) : (
                        <>
                            Work in <strong>every</strong> namespace you are a member of
                        </>
                    )}
                </li>
                <li>
                    {expiresInDays ? (
                        <>
                            Expire on{' '}
                            <strong>{now.plus({ days: expiresInDays }).toLocaleString(DateTime.DATE_HUGE)}</strong>
                        </>
                    ) : (
                        <>
                            <strong>Never</strong> expire
                        </>
                    )}
                </li>
            </SummaryList>
        </div>
    );
};

export interface AccessTokenSummaryProps {
    access?: AccessTokenAccess;
    namespace?: string;
    extension?: string;
    /** Absent when tokens do not expire. */
    expiresInDays?: number;
}
