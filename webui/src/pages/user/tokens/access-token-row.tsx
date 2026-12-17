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

import { FunctionComponent } from 'react';
import { Typography } from '@mui/material';
import { Theme, styled } from '@mui/material/styles';
import AccessTimeIcon from '@mui/icons-material/AccessTime';
import KeyOutlinedIcon from '@mui/icons-material/KeyOutlined';
import { DeleteIconButton } from '../../../components/delete-icon-button';
import { Timestamp } from '../../../components/timestamp';
import { PersonalAccessToken } from '../../../extension-registry-types';
import { IconTile } from '../settings/settings-primitives';
import { ACCESS_TOKEN_ACCESS } from './access-token-access';
import { expiresSoon, isExpired } from './access-token-expiry';

const Row = styled('div')({
    display: 'flex',
    alignItems: 'center',
    gap: '1rem',
    padding: '1.125rem 1.25rem'
});

type ExpiryState = 'soon' | 'expired' | undefined;

const expiryColor = (theme: Theme, state: ExpiryState) =>
    state === 'expired' ? theme.palette.error.main : state === 'soon' ? theme.palette.warningAccent : undefined;

const KeyTile = styled(IconTile)({
    width: '2.25rem',
    height: '2.25rem',
    '& svg': { fontSize: '1.0625rem' }
});

const Details = styled('div')({
    flex: 1,
    minWidth: 0,
    display: 'flex',
    flexDirection: 'column',
    gap: '0.125rem'
});

const Description = styled(Typography, { shouldForwardProp: prop => prop !== 'expired' })<{ expired: boolean }>(
    ({ theme, expired }) => ({
        fontSize: '0.90625rem',
        fontWeight: 600,
        minWidth: 0,
        ...(expired && { textDecoration: 'line-through', color: theme.palette.text.disabled })
    })
);

const Meta = styled(Typography)(({ theme }) => ({
    fontSize: '0.78125rem',
    color: theme.palette.text.disabled
}));

const Expiry = styled('span', { shouldForwardProp: prop => prop !== 'expiry' })<{ expiry: ExpiryState }>(
    ({ theme, expiry }) => ({
        color: expiryColor(theme, expiry),
        '& svg': { fontSize: '0.875rem', verticalAlign: '-0.125rem', marginRight: '0.1875rem' }
    })
);

/** One access token in the list: what it is for, what it may do and where, and its dates. */
export const AccessTokenRow: FunctionComponent<AccessTokenRowProps> = ({ token, disabled, onRevoke }) => {
    const expiry: ExpiryState = isExpired(token) ? 'expired' : expiresSoon(token) ? 'soon' : undefined;
    return (
        <Row>
            <KeyTile>
                <KeyOutlinedIcon />
            </KeyTile>
            <Details>
                {token.description && (
                    <Description noWrap expired={expiry === 'expired'}>
                        {token.description}
                    </Description>
                )}
                <Meta>
                    {token.access && `${ACCESS_TOKEN_ACCESS[token.access].label} · `}
                    {token.scopeNamespace &&
                        `${token.scopeNamespace}${token.scopeExtension ? `.${token.scopeExtension}` : ''} · `}
                    Created <Timestamp value={token.createdTimestamp} />
                    {/* Only stamped by the server once the token has been used to publish. */}
                    {token.accessedTimestamp && (
                        <>
                            {' · Last used '}
                            <Timestamp value={token.accessedTimestamp} />
                        </>
                    )}
                    {' · '}
                    {token.expiresTimestamp ? (
                        <Expiry expiry={expiry}>
                            {expiry && <AccessTimeIcon />}
                            {expiry === 'expired' ? (
                                'Expired'
                            ) : (
                                <>
                                    Expires <Timestamp value={token.expiresTimestamp} isFutureTime={true} />
                                </>
                            )}
                        </Expiry>
                    ) : (
                        'Never expires'
                    )}
                </Meta>
            </Details>
            <DeleteIconButton
                title='Revoke token'
                aria-label={token.description ? `Revoke token ${token.description}` : 'Revoke token'}
                sx={{ flexShrink: 0 }}
                onClick={onRevoke}
                disabled={disabled}
            />
        </Row>
    );
};

export interface AccessTokenRowProps {
    token: PersonalAccessToken;
    disabled: boolean;
    onRevoke: () => void;
}
