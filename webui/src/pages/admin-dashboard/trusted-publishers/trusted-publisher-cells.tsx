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
import { Avatar, Box, Chip, Link, Typography } from '@mui/material';
import { styled } from '@mui/material/styles';
import WarningAmberIcon from '@mui/icons-material/WarningAmber';
import { Link as RouterLink } from 'react-router';
import { Timestamp } from '../../../components/timestamp';
import { AdminTrustedPublisher } from '../../../extension-registry-types';
import { createRoute } from '../../../utils';
import { ExtensionDetailRoutes } from '../../extension-detail/extension-detail-routes';
import { TrustedPublisherProviderIcon } from '../../user/trusted-publishing/trusted-publisher-provider-icon';
import { isRegistrationCodeExpired, registrationParts } from '../../user/trusted-publishing/registration-fields';
import { AdminDashboardRoutes } from '../admin-dashboard-routes';

// Cells grow with their content (the grid uses auto row height), so they pad themselves.
const Cell = styled(Box)(({ theme }) => ({
    display: 'flex',
    flexDirection: 'column',
    justifyContent: 'center',
    gap: theme.spacing(0.25),
    minWidth: 0,
    height: '100%',
    paddingBlock: theme.spacing(1)
}));

const InlineCell = styled(Cell)(({ theme }) => ({
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'flex-start',
    gap: theme.spacing(1)
}));

// a chip with a caption under it, the chip keeping its own width
const ChipCell = styled(Cell)({
    alignItems: 'flex-start'
});

const InactiveProvider = styled(Typography)(({ theme }) => ({
    display: 'flex',
    alignItems: 'center',
    gap: theme.spacing(0.5),
    whiteSpace: 'nowrap'
}));

export const ExtensionCell: FunctionComponent<{ publisher: AdminTrustedPublisher; adminLinks: boolean }> = ({
    publisher,
    adminLinks
}) => {
    const { namespace, extension } = publisher;
    const to = adminLinks
        ? createRoute([AdminDashboardRoutes.EXTENSION_ADMIN, namespace, extension])
        : createRoute([ExtensionDetailRoutes.ROOT, namespace, extension]);
    return (
        <Cell>
            <Link component={RouterLink} to={to} color='secondary' underline='hover' sx={{ fontWeight: 600 }}>
                {extension}
            </Link>
            <Typography variant='caption' color='text.secondary' noWrap>
                {namespace}
            </Typography>
        </Cell>
    );
};

export const ProviderCell: FunctionComponent<{ publisher: AdminTrustedPublisher }> = ({ publisher }) => (
    <InlineCell>
        <TrustedPublisherProviderIcon providerId={publisher.provider} fontSize='small' color='action' />
        <Box sx={{ minWidth: 0 }}>
            <Typography variant='body2' noWrap>
                {publisher.providerName ?? publisher.provider}
            </Typography>
            {!publisher.providerActive ? (
                // orange only on the icon: as small text it would be too faint to read
                <InactiveProvider variant='caption' color='text.secondary'>
                    <WarningAmberIcon color='warning' sx={{ fontSize: '0.875rem' }} />
                    Inactive, cannot publish
                </InactiveProvider>
            ) : null}
        </Box>
    </InlineCell>
);

export const StatusCell: FunctionComponent<{ publisher: AdminTrustedPublisher }> = ({ publisher }) => {
    if (!publisher.pending) {
        // the usual state stays plain, so the chips of the exceptions stand out
        return (
            <InlineCell>
                <Typography variant='body2'>Active</Typography>
            </InlineCell>
        );
    }
    const expiry = publisher.registrationCodeExpiry;
    if (isRegistrationCodeExpired(expiry)) {
        return (
            <ChipCell>
                <Chip label='Expired' size='small' color='error' variant='outlined' />
                <Typography variant='caption' color='text.secondary'>
                    Removed shortly
                </Typography>
            </ChipCell>
        );
    }
    return (
        <ChipCell>
            <Chip label='Pending' size='small' color='warning' variant='outlined' />
            {expiry ? (
                <Typography variant='caption' color='text.secondary'>
                    Code expires <Timestamp value={expiry} isFutureTime />
                </Typography>
            ) : null}
        </ChipCell>
    );
};

export const CreatorCell: FunctionComponent<{ publisher: AdminTrustedPublisher }> = ({ publisher }) => {
    const user = publisher.createdBy;
    return (
        <InlineCell>
            <Avatar src={user.avatarUrl} alt='' variant='rounded' sx={{ width: '1.5rem', height: '1.5rem' }} />
            <Link
                component={RouterLink}
                to={createRoute([AdminDashboardRoutes.PUBLISHER_ADMIN, encodeURIComponent(user.loginName)])}
                color='secondary'
                underline='hover'
                noWrap>
                {user.loginName}
            </Link>
        </InlineCell>
    );
};

// the repository path on top, like the extension name, and the workflow details under it
export const RegistrationCell: FunctionComponent<{ publisher: AdminTrustedPublisher }> = ({ publisher }) => {
    const { path, fields } = registrationParts(publisher.registration);
    // without a path the first field takes the top line
    const main = path ?? fields[0];
    const details = (path ? fields : fields.slice(1)).join(' · ');
    return (
        <Cell>
            <Typography variant='body2' sx={{ wordBreak: 'break-word' }}>
                {main}
            </Typography>
            {details ? (
                <Typography variant='caption' color='text.secondary' sx={{ wordBreak: 'break-word' }}>
                    {details}
                </Typography>
            ) : null}
        </Cell>
    );
};

export const CreatedCell: FunctionComponent<{ publisher: AdminTrustedPublisher }> = ({ publisher }) => (
    <InlineCell>
        <Timestamp value={publisher.createdTimestamp} />
    </InlineCell>
);
