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

import { FunctionComponent, ReactNode } from 'react';
import { Alert, Box, Chip, ChipProps, Link, Paper, Skeleton, Typography } from '@mui/material';
import { styled } from '@mui/material/styles';
import {
    AdminTrustedPublishing,
    AdminTrustedPublishingProvider,
    TrustedPublishingProviderState
} from '../../../extension-registry-types';
import { TrustedPublisherProviderIcon } from '../../user/trusted-publishing/trusted-publisher-provider-icon';
import { TrustedPublisherFilterValues } from './use-trusted-publisher-filters';

type CountStatus = Exclude<TrustedPublisherFilterValues['status'], ''>;

const Section = styled('section')(({ theme }) => ({
    marginBottom: theme.spacing(3)
}));

const Cards = styled(Box)(({ theme }) => ({
    display: 'flex',
    flexWrap: 'wrap',
    gap: theme.spacing(1.5),
    marginTop: theme.spacing(1)
}));

const Card = styled(Paper)(({ theme }) => ({
    width: '17rem',
    padding: theme.spacing(1.5),
    display: 'flex',
    flexDirection: 'column',
    gap: theme.spacing(0.5)
}));

const CardHeader = styled(Box)(({ theme }) => ({
    display: 'flex',
    alignItems: 'center',
    gap: theme.spacing(1)
}));

const Counts = styled(Box)(({ theme }) => ({
    display: 'flex',
    flexWrap: 'wrap',
    columnGap: theme.spacing(1.5),
    marginTop: theme.spacing(0.5)
}));

const STATES: Record<TrustedPublishingProviderState, { label: string; color: ChipProps['color']; note?: string }> = {
    active: { label: 'Active', color: 'success' },
    inactive: { label: 'Off', color: 'default', note: 'Configured, but not in active-providers' },
    unconfigured: {
        label: 'Not configured',
        color: 'error',
        note: 'Listed in active-providers, but not configured, so it cannot publish'
    },
    removed: { label: 'Removed', color: 'default', note: 'No longer configured; only its registrations remain' }
};

const COUNTS: { status: CountStatus; label: string }[] = [
    { status: 'active', label: 'active' },
    { status: 'pending', label: 'pending' },
    { status: 'expired', label: 'expired' }
];

const plural = (count: number, unit: string) => `${count} ${unit}${count === 1 ? '' : 's'}`;

const formatLifetime = (seconds: number): string => {
    if (seconds % 3600 === 0) {
        return plural(seconds / 3600, 'hour');
    }
    return seconds % 60 === 0 ? plural(seconds / 60, 'minute') : plural(seconds, 'second');
};

const hostOf = (url: string): string => {
    try {
        return new URL(url).host;
    } catch {
        return url;
    }
};

const ProviderCard: FunctionComponent<{
    provider: AdminTrustedPublishingProvider;
    onShow: (provider: string, status: CountStatus) => void;
}> = ({ provider, onShow }) => {
    const state = STATES[provider.state];
    const counts = COUNTS.filter(({ status }) => provider[status] > 0);
    return (
        <Card variant='outlined'>
            <CardHeader>
                <TrustedPublisherProviderIcon providerId={provider.id} fontSize='small' color='action' />
                <Typography variant='subtitle2' noWrap sx={{ flex: 1 }}>
                    {provider.name ?? provider.id}
                </Typography>
                <Chip label={state.label} size='small' color={state.color} variant='outlined' />
            </CardHeader>
            {provider.url ? (
                <Typography variant='caption' color='text.secondary' noWrap title={provider.url}>
                    {hostOf(provider.url)}
                </Typography>
            ) : null}
            {/* the issuer only says something when it is not the instance itself */}
            {provider.url && provider.issuer && hostOf(provider.issuer) !== hostOf(provider.url) ? (
                <Typography variant='caption' color='text.secondary' noWrap title={provider.issuer}>
                    Tokens from {hostOf(provider.issuer)}
                </Typography>
            ) : null}
            {state.note ? (
                <Typography variant='caption' color='text.secondary'>
                    {state.note}
                </Typography>
            ) : null}
            <Counts>
                {counts.length === 0 ? (
                    <Typography variant='body2' color='text.secondary'>
                        No registrations
                    </Typography>
                ) : (
                    counts.map(({ status, label }) => (
                        <Link
                            key={status}
                            component='button'
                            variant='body2'
                            color='secondary'
                            underline='hover'
                            aria-label={`Show the ${plural(provider[status], `${label} registration`)} of ${provider.name ?? provider.id}`}
                            onClick={() => onShow(provider.id, status)}>
                            {provider[status]} {label}
                        </Link>
                    ))
                )}
            </Counts>
        </Card>
    );
};

export interface TrustedPublishingOverviewProps {
    overview?: AdminTrustedPublishing;
    error?: ReactNode;
    /** filter the table to one provider's registrations in one status */
    onShow: (provider: string, status: CountStatus) => void;
}

/** Whether trusted publishing is on, how it is set up, and what each provider has registered. */
export const TrustedPublishingOverview: FunctionComponent<TrustedPublishingOverviewProps> = ({
    overview,
    error,
    onShow
}) => {
    let content: ReactNode;
    if (error) {
        content = <Alert severity='error'>{error}</Alert>;
    } else if (!overview) {
        // holds the panel's place, so the filters and the table do not jump down once it loads
        content = <Skeleton variant='rounded' height='6.5rem' />;
    } else {
        content = (
            <>
                {overview.enabled ? (
                    <Typography variant='body2' color='text.secondary'>
                        Trusted publishing is on
                        {overview.audience ? <> · tokens must be issued for {overview.audience}</> : null} · publish
                        tokens last {formatLifetime(overview.tokenLifetimeSeconds)}
                    </Typography>
                ) : (
                    <Alert severity='warning'>
                        Trusted publishing is turned off on this instance (ovsx.trusted-publishing.enabled), so none of
                        these providers accepts publish requests.
                    </Alert>
                )}
                <Cards>
                    {overview.providers.map(provider => (
                        <ProviderCard key={provider.id} provider={provider} onShow={onShow} />
                    ))}
                </Cards>
            </>
        );
    }
    return (
        <Section aria-labelledby='trusted-publishing-providers'>
            <Typography id='trusted-publishing-providers' variant='h6' component='h2'>
                Providers
            </Typography>
            {content}
        </Section>
    );
};
