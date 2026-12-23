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

import { describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderWithProviders } from '../../../support/test-providers';
import { MainContext } from '../../../../../src/context';
import { testUser } from '../../../support/trusted-publishing';
import { UserSettingsTokens } from '../../../../../src/pages/user/tokens/user-settings-tokens';
import { ExtensionRegistryService } from '../../../../../src/extension-registry-service';
import { PageSettings } from '../../../../../src/page-settings';
import { PersonalAccessToken } from '../../../../../src/extension-registry-types';

const token: PersonalAccessToken = {
    id: 1,
    description: 'publishing token',
    createdTimestamp: '2026-01-01T00:00:00Z',
    deleteTokenUrl: ''
};

function renderTokens(
    mainContext: Partial<MainContext> = {},
    tokens: PersonalAccessToken[] = [token],
    serviceOverrides: Record<string, unknown> = {}
) {
    const deleteAccessToken = vi.fn().mockResolvedValue({ success: 'Deleted access token' });
    const getAccessTokens = vi.fn().mockResolvedValue(tokens);
    const service = {
        getAccessTokens,
        deleteAccessToken,
        ...serviceOverrides
    } as unknown as ExtensionRegistryService;
    renderWithProviders(<UserSettingsTokens />, {
        mainContext: { service, user: testUser, pageSettings: {} as PageSettings, ...mainContext }
    });
    return { deleteAccessToken, getAccessTokens };
}

describe('UserSettingsTokens — unsigned publisher agreement', () => {
    const unsigned = { ...testUser, publisherAgreement: { status: 'none' as const } };

    it('blocks token creation and points at the profile to sign', async () => {
        renderTokens({
            user: unsigned,
            pageSettings: { publisherAgreement: { name: 'Eclipse' } } as PageSettings
        });

        expect(await screen.findByText('Publisher agreement required')).toBeInTheDocument();
        expect(screen.getByText(/signed the Eclipse Publisher Agreement/)).toBeInTheDocument();
        expect(screen.getByRole('link', { name: /Sign it on your profile/ })).toHaveAttribute(
            'href',
            '/user-settings/profile'
        );
        // No list and no "Generate new token": the page is only the explanation.
        expect(screen.queryByText('Generate new token')).not.toBeInTheDocument();
    });

    it('names the agreement without an empty gap when the deployment does not title it', async () => {
        renderTokens({ user: unsigned });

        expect(await screen.findByText(/signed the Publisher Agreement/)).toBeInTheDocument();
    });

    it('offers the contact address only when one is configured', async () => {
        renderTokens({
            user: unsigned,
            pageSettings: { publisherAgreement: { email: 'help@example.test' } } as PageSettings
        });

        expect(await screen.findByText('help@example.test')).toBeInTheDocument();
    });
});

describe('UserSettingsTokens — revoked or outdated publisher agreement', () => {
    it('explains a revocation without offering to sign again', async () => {
        renderTokens({ user: { ...testUser, publisherAgreement: { status: 'revoked' as const } } });

        expect(await screen.findByText(/was revoked, so tokens cannot be created/)).toBeInTheDocument();
        expect(screen.queryByRole('link', { name: /Sign it on your profile/ })).not.toBeInTheDocument();
    });

    it('blocks an outdated agreement like an unsigned one and points at the profile', async () => {
        renderTokens({ user: { ...testUser, publisherAgreement: { status: 'outdated' as const } } });

        expect(await screen.findByRole('link', { name: /Sign it on your profile/ })).toBeInTheDocument();
        expect(screen.queryByText('Generate new token')).not.toBeInTheDocument();
    });
});

describe('UserSettingsTokens', () => {
    it('revokes a token only after the confirmation is accepted', async () => {
        const { deleteAccessToken } = renderTokens();

        await userEvent.click(await screen.findByLabelText('Revoke token publishing token'));

        expect(await screen.findByText('Revoke access token')).toBeInTheDocument();
        expect(deleteAccessToken).not.toHaveBeenCalled();

        await userEvent.click(screen.getByText('Revoke'));
        await waitFor(() => expect(deleteAccessToken).toHaveBeenCalledWith(token));
    });

    it('refreshes the list once a token is revoked', async () => {
        const getAccessTokens = vi.fn().mockResolvedValueOnce([token]).mockResolvedValue([]);
        renderTokens({}, [token], { getAccessTokens });

        await userEvent.click(await screen.findByLabelText('Revoke token publishing token'));
        await userEvent.click(screen.getByText('Revoke'));

        expect(await screen.findByText('You currently have no tokens.')).toBeInTheDocument();
        expect(getAccessTokens).toHaveBeenCalledTimes(2);
    });

    it('lists a token as soon as it is generated', async () => {
        const getAccessTokens = vi.fn().mockResolvedValueOnce([]).mockResolvedValue([token]);
        renderTokens({}, [], {
            getAccessTokens,
            createAccessToken: vi.fn().mockResolvedValue({ ...token, value: 'the-token' }),
            getNamespaces: vi.fn().mockResolvedValue([])
        });

        await screen.findByText('You currently have no tokens.');
        await userEvent.click(screen.getByRole('button', { name: 'Generate new token' }));
        await userEvent.click(screen.getByRole('radio', { name: 'Read and write' }));
        await userEvent.click(screen.getByRole('button', { name: 'Generate Token' }));

        expect(await screen.findByText('publishing token')).toBeInTheDocument();
    });

    it('keeps the token when the confirmation is dismissed', async () => {
        const { deleteAccessToken } = renderTokens();

        await userEvent.click(await screen.findByLabelText('Revoke token publishing token'));
        await userEvent.click(await screen.findByText('Cancel'));

        await waitFor(() => expect(screen.queryByText('Revoke access token')).not.toBeInTheDocument());
        expect(deleteAccessToken).not.toHaveBeenCalled();
    });
});

describe('UserSettingsTokens — token scope', () => {
    it('shows the namespace scope', async () => {
        renderTokens({}, [{ ...token, scopeNamespace: 'foo' }]);

        expect(await screen.findByText(/Created/)).toHaveTextContent(/^foo · Created/);
    });

    it('shows the extension scope as namespace.extension', async () => {
        renderTokens({}, [{ ...token, scopeNamespace: 'foo', scopeExtension: 'bar' }]);

        expect(await screen.findByText(/Created/)).toHaveTextContent(/^foo\.bar · Created/);
    });

    it('describes the tokens in its own words unless the server sends a message', async () => {
        renderTokens();

        expect(
            await screen.findByText(
                'Personal access tokens let you publish extensions from the command line. Treat them like passwords.'
            )
        ).toBeInTheDocument();
    });

    it('shows the message the server sends in place of its own description', async () => {
        renderTokens({
            user: { ...testUser, tokenPageMessage: 'See the [token policy](https://example.com/policy).' }
        });

        const link = await screen.findByRole('link', { name: 'token policy' });
        expect(link).toHaveAttribute('target', '_blank');
        expect(screen.queryByText(/Treat them like passwords/)).not.toBeInTheDocument();
    });

    it('shows the promotion the server sends', async () => {
        renderTokens({
            user: {
                ...testUser,
                tokenPagePromo: '**Skip the token**\n\n[Set up a trusted publisher](/user-settings/trusted-publishers)'
            }
        });

        const link = await screen.findByRole('link', { name: 'Set up a trusted publisher' });
        expect(link).toHaveAttribute('href', '/user-settings/trusted-publishers');
        expect(screen.getByRole('alert')).toHaveTextContent('Skip the token');
    });

    it('shows no promotion when the server sends none', async () => {
        renderTokens();

        await screen.findByText('publishing token');
        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });

    it("leads each token's details with its access, then its scope if it has one", async () => {
        renderTokens({}, [
            { ...token, access: 'publishOnly', scopeNamespace: 'foo' },
            { ...token, id: 2, access: 'readOnly' },
            { ...token, id: 3, access: 'readWrite' }
        ]);

        const details = await screen.findAllByText(/Created/);
        expect(details[0]).toHaveTextContent(/^Publish only · foo · Created/);
        expect(details[1]).toHaveTextContent(/^Read only · Created/);
        expect(details[2]).toHaveTextContent(/^Read and write · Created/);
    });

    it('shows when the token was created, last used and expires on one line', async () => {
        renderTokens({}, [
            { ...token, accessedTimestamp: '2026-02-01T00:00:00Z', expiresTimestamp: '2999-01-01T00:00:00Z' }
        ]);

        expect(await screen.findByText(/Created/)).toHaveTextContent(/^Created .+ · Last used .+ · Expires .+$/);
    });

    it('highlights the expiry of a token that expires within a week', async () => {
        const inDays = (days: number) => new Date(Date.now() + days * 24 * 60 * 60 * 1000).toISOString();
        renderTokens({}, [
            { ...token, expiresTimestamp: inDays(3) },
            { ...token, id: 2, expiresTimestamp: inDays(30) }
        ]);

        const [soon, later] = await screen.findAllByText(/^Expires/);
        expect(soon).toHaveTextContent('Expires in 3 days');
        expect(getComputedStyle(soon).color).not.toBe(getComputedStyle(later).color);
        expect(getComputedStyle(later).color).toBe(getComputedStyle(screen.getAllByText(/Created/)[1]).color);
        expect(within(soon).getByTestId('AccessTimeIcon')).toBeInTheDocument();
        expect(within(later).queryByTestId('AccessTimeIcon')).not.toBeInTheDocument();
        screen
            .getAllByText('publishing token')
            .forEach(name => expect(name).not.toHaveStyle({ textDecoration: 'line-through' }));
    });

    it('marks a token past its expiry as expired', async () => {
        renderTokens({}, [{ ...token, expiresTimestamp: '2020-01-01T00:00:00Z' }]);

        const expired = await screen.findByRole('region', { name: 'Expired' });
        expect(within(expired).getByText('Expired', { selector: 'span' })).toBeInTheDocument();
        expect(screen.queryByText(/Expires/)).not.toBeInTheDocument();
        expect(screen.getByText('publishing token')).toHaveStyle({ textDecoration: 'line-through' });
    });

    it('lists expired tokens in their own section, apart from the usable ones', async () => {
        renderTokens({}, [
            { ...token, description: 'old token', expiresTimestamp: '2020-01-01T00:00:00Z' },
            { ...token, id: 2, description: 'current token', expiresTimestamp: '2999-01-01T00:00:00Z' }
        ]);

        const expired = await screen.findByRole('region', { name: 'Expired' });
        expect(within(expired).getByText('old token')).toBeInTheDocument();
        expect(within(expired).queryByText('current token')).not.toBeInTheDocument();
        expect(screen.getByText('current token')).toBeInTheDocument();
    });

    it('shows no expired section while no token has expired', async () => {
        renderTokens();

        await screen.findByText('publishing token');
        expect(screen.queryByRole('region', { name: 'Expired' })).not.toBeInTheDocument();
    });

    it('says an unused token without expiration never expires', async () => {
        renderTokens();

        expect(await screen.findByText(/Created/)).toHaveTextContent(/^Created .+ · Never expires$/);
    });
});
