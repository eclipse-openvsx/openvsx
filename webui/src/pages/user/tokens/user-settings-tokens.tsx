/********************************************************************************
 * Copyright (c) 2019 TypeFox and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 ********************************************************************************/

import { FunctionComponent, ReactNode, useContext, useId, useState } from 'react';
import {
    Alert,
    AlertTitle,
    Typography,
    Box,
    Button,
    Link,
    Dialog,
    DialogTitle,
    DialogContent,
    DialogContentText,
    DialogActions
} from '@mui/material';
import { styled } from '@mui/material/styles';
import ArrowForwardIcon from '@mui/icons-material/ArrowForward';
import { Link as RouteLink } from 'react-router';
import { DelayedLoadIndicator } from '../../../components/delayed-load-indicator';
import { SanitizedMarkdown } from '../../../components/sanitized-markdown';
import { PersonalAccessToken } from '../../../extension-registry-types';
import { MainContext } from '../../../context';
import { DetailsCard } from '../../../components/details-card';
import { GenerateAccessTokenDialog } from './generate-access-token-dialog';
import { useAccessTokens, useDeleteAccessToken, useDeleteAllAccessTokens } from './use-access-tokens';
import { AccessTokenRow } from './access-token-row';
import { isExpired } from './access-token-expiry';
import { EmptyPlaceholder, SettingsSectionTitle } from '../settings/settings-primitives';
import { SettingsHeader } from '../settings/settings-header';
import { UserSettingsRoutes } from '../user-settings-routes';

// What a pending confirmation refers to: one token, or every token at once.
type DeleteTarget = PersonalAccessToken | 'all';

/** Confirmation copy for the pending deletion. */
const deletePrompt = (target: DeleteTarget) =>
    target === 'all'
        ? {
              title: 'Delete all access tokens',
              message: 'Are you sure you want to delete all access tokens?',
              confirmLabel: 'Delete'
          }
        : {
              title: 'Revoke access token',
              message: `Revoking ${target.description ? `“${target.description}”` : 'this token'} cannot be undone. Any command line or CI workflow still using it will fail to publish until you replace it.`,
              confirmLabel: 'Revoke'
          };

const ExpiredTitle = styled(SettingsSectionTitle)({
    marginTop: '1.75rem'
}) as typeof SettingsSectionTitle;

export const UserSettingsTokens: FunctionComponent = () => {
    const { user, pageSettings } = useContext(MainContext);

    const { data: tokens = [], isFetching: tokensFetching } = useAccessTokens();
    const { mutate: deleteAccessToken, isPending: deletingToken } = useDeleteAccessToken();
    const { mutate: deleteAllAccessTokens, isPending: deletingAllTokens } = useDeleteAllAccessTokens();
    const loading = tokensFetching || deletingToken || deletingAllTokens;
    const [deleteTarget, setDeleteTarget] = useState<DeleteTarget>();

    const confirmDelete = (target: DeleteTarget) => {
        setDeleteTarget(undefined);
        if (target === 'all') {
            deleteAllAccessTokens(tokens);
        } else {
            deleteAccessToken(target);
        }
    };

    const activeTokens = tokens.filter(token => !isExpired(token));
    const expiredTokens = tokens.filter(isExpired);
    const expiredTitleId = useId();
    const renderRow = (token: PersonalAccessToken): ReactNode => (
        <AccessTokenRow
            key={'token:' + token.id}
            token={token}
            disabled={loading}
            onRevoke={() => setDeleteTarget(token)}
        />
    );

    const description = user?.tokenPageMessage ? (
        <Box sx={{ '& p': { my: 0 } }}>
            <SanitizedMarkdown content={user.tokenPageMessage} linkify={false} linksInNewTab />
        </Box>
    ) : (
        'Personal access tokens let you publish extensions from the command line. Treat them like passwords.'
    );

    const agreement = user?.publisherAgreement;
    if (agreement && agreement.status !== 'signed') {
        const publisherAgreementContact = pageSettings?.publisherAgreement?.email;
        // The deployment may not name its agreement, so drop the empty slot rather than double-spacing.
        const agreementName = [pageSettings?.publisherAgreement?.name, 'Publisher Agreement'].filter(Boolean).join(' ');

        return (
            <Box>
                <SettingsHeader title='Access Tokens' description={description} />
                <Alert severity='warning'>
                    <AlertTitle sx={{ fontWeight: 700 }}>Publisher agreement required</AlertTitle>
                    {agreement.status === 'revoked'
                        ? `Your ${agreementName} was revoked, so tokens cannot be created.`
                        : `Tokens can only be created once you have signed the ${agreementName}.`}
                    {agreement.status !== 'revoked' && (
                        <Box sx={{ mt: '0.75rem' }}>
                            <Link component={RouteLink} to={UserSettingsRoutes.PROFILE}>
                                Sign it on your profile
                                <ArrowForwardIcon sx={{ fontSize: '1.125rem' }} />
                            </Link>
                        </Box>
                    )}
                    {publisherAgreementContact !== undefined && (
                        <Box sx={{ mt: '0.75rem', fontSize: '0.8125rem' }}>
                            If you believe this is in error, contact{' '}
                            <Link href={`mailto:${publisherAgreementContact}`}>{publisherAgreementContact}</Link>.
                        </Box>
                    )}
                </Alert>
            </Box>
        );
    }

    return (
        <Box>
            <SettingsHeader
                title='Access Tokens'
                description={description}
                actions={
                    <>
                        <Button
                            variant='outlined'
                            color='error'
                            onClick={() => setDeleteTarget('all')}
                            disabled={loading || tokens.length === 0}>
                            Delete all
                        </Button>
                        <GenerateAccessTokenDialog />
                    </>
                }
            />
            {user?.tokenPagePromo && (
                <Alert severity='info' sx={{ mt: 2, mb: '1.375rem', '& p:last-child': { mb: 0 } }}>
                    <SanitizedMarkdown content={user.tokenPagePromo} linkify={false} />
                </Alert>
            )}
            <DelayedLoadIndicator loading={loading} />
            {activeTokens.length > 0 && <DetailsCard>{activeTokens.map(renderRow)}</DetailsCard>}
            {expiredTokens.length > 0 && (
                <section aria-labelledby={expiredTitleId}>
                    <ExpiredTitle id={expiredTitleId} component='h3'>
                        Expired
                    </ExpiredTitle>
                    <DetailsCard>{expiredTokens.map(renderRow)}</DetailsCard>
                </section>
            )}
            {tokens.length === 0 && !loading && <EmptyPlaceholder>You currently have no tokens.</EmptyPlaceholder>}
            {deleteTarget ? (
                <DeleteTokenDialog
                    target={deleteTarget}
                    onClose={() => setDeleteTarget(undefined)}
                    onConfirm={() => confirmDelete(deleteTarget)}
                />
            ) : null}
        </Box>
    );
};

const DeleteTokenDialog: FunctionComponent<DeleteTokenDialogProps> = ({ target, onClose, onConfirm }) => {
    const { title, message, confirmLabel } = deletePrompt(target);
    return (
        <Dialog open={true} onClose={onClose}>
            <DialogTitle>{title}</DialogTitle>
            <DialogContent>
                <DialogContentText component='div'>{message}</DialogContentText>
            </DialogContent>
            <DialogActions>
                <Button onClick={onClose}>Cancel</Button>
                <Button variant='contained' color='error' autoFocus onClick={onConfirm}>
                    {confirmLabel}
                </Button>
            </DialogActions>
        </Dialog>
    );
};

interface DeleteTokenDialogProps {
    target: DeleteTarget;
    onClose: () => void;
    onConfirm: () => void;
}
