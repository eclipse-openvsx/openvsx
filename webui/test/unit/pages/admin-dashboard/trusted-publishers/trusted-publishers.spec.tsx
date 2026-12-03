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

import { describe, expect, it, vi } from 'vitest';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { TrustedPublishersAdmin } from '../../../../../src/pages/admin-dashboard/trusted-publishers/trusted-publishers';
import { ExtensionRegistryService } from '../../../../../src/extension-registry-service';
import { AdminTrustedPublisher, AdminTrustedPublishing, UserData } from '../../../../../src/extension-registry-types';
import { renderWithProviders } from '../../../support/test-providers';

const octocat = { loginName: 'octocat', provider: 'github' } as UserData;

const adminPublisher = (overrides: Partial<AdminTrustedPublisher> = {}): AdminTrustedPublisher => ({
    id: 1,
    namespace: 'foo',
    extension: 'bar',
    provider: 'github',
    providerActive: true,
    registration: {},
    createdBy: octocat,
    createdTimestamp: '2026-12-01T12:00:00Z',
    pending: false,
    ...overrides
});

const searchResult = (content: AdminTrustedPublisher[], totalElements = content.length) => ({
    content,
    page: { size: 20, number: 0, totalElements, totalPages: Math.ceil(totalElements / 20) }
});

const overview = (overrides: Partial<AdminTrustedPublishing> = {}): AdminTrustedPublishing => ({
    enabled: true,
    audience: 'https://open-vsx.org',
    tokenLifetimeSeconds: 300,
    providers: [
        {
            id: 'github',
            name: 'GitHub',
            url: 'https://github.com',
            issuer: 'https://token.actions.githubusercontent.com',
            state: 'active',
            active: 2,
            pending: 1,
            expired: 0
        },
        { id: 'retired-gitlab', state: 'removed', active: 1, pending: 0, expired: 0 }
    ],
    ...overrides
});

// not named render*, so the testing-library naming rule does not treat the stub it returns as a render result
const mountPage = (
    content: AdminTrustedPublisher[] = [],
    options: {
        user?: UserData;
        getTrustedPublishers?: ReturnType<typeof vi.fn>;
        overview?: AdminTrustedPublishing;
    } = {}
) => {
    const admin = {
        getTrustedPublishers: options.getTrustedPublishers ?? vi.fn().mockResolvedValue(searchResult(content)),
        getTrustedPublishingOverview: vi.fn().mockResolvedValue(options.overview ?? overview())
    };
    renderWithProviders(<TrustedPublishersAdmin />, {
        mainContext: {
            service: { admin } as unknown as ExtensionRegistryService,
            user: options.user ?? ({ ...octocat, role: 'admin' } as UserData)
        }
    });
    return admin;
};

const lastSearch = (admin: { getTrustedPublishers: ReturnType<typeof vi.fn> }) =>
    admin.getTrustedPublishers.mock.lastCall?.[1];

describe('TrustedPublishersAdmin', () => {
    it('shows each registration with its source, provider, status and who registered it', async () => {
        const future = new Date(Date.now() + 3 * 86_400_000).toISOString();
        mountPage([
            adminPublisher({
                id: 1,
                namespace: 'acme',
                extension: 'tools',
                providerName: 'GitHub',
                providerActive: true,
                registration: { owner: 'acme', repo: 'tools', workflow: 'release.yml' },
                createdBy: octocat
            }),
            adminPublisher({
                id: 2,
                provider: 'retired-gitlab',
                providerActive: false,
                createdBy: { loginName: 'hubot', provider: 'github' } as UserData,
                pending: true,
                registrationCodeExpiry: future
            })
        ]);

        expect(await screen.findByText('tools')).toBeInTheDocument();
        // the providers panel names the providers too
        const grid = within(screen.getByRole('grid'));
        expect(grid.getByText('acme/tools')).toBeInTheDocument();
        expect(grid.getByText('workflow: release.yml')).toBeInTheDocument();
        expect(grid.getByText('GitHub')).toBeInTheDocument();
        expect(grid.getByText('Active')).toBeInTheDocument();
        expect(grid.getByRole('link', { name: 'octocat' })).toHaveAttribute(
            'href',
            '/admin-dashboard/publisher/octocat'
        );
        // a provider no longer configured has no display name, so its id stands in
        expect(grid.getByText('retired-gitlab')).toBeInTheDocument();
        expect(grid.getByText('Inactive, cannot publish')).toBeInTheDocument();
        expect(grid.getByText('Pending')).toBeInTheDocument();
        expect(grid.getByText('in 3 days')).toBeInTheDocument();
    });

    it('says when a pending registration code has expired', async () => {
        const past = new Date(Date.now() - 86_400_000).toISOString();
        mountPage([adminPublisher({ pending: true, registrationCodeExpiry: past })]);

        expect(await screen.findByText('Expired')).toBeInTheDocument();
        expect(screen.getByText('Removed shortly')).toBeInTheDocument();
    });

    it('links an extension to its admin page only for users who may open it', async () => {
        mountPage([adminPublisher({ namespace: 'acme', extension: 'tools' })]);
        expect(await screen.findByRole('link', { name: 'tools' })).toHaveAttribute(
            'href',
            '/admin-dashboard/extensions/acme/tools'
        );
    });

    it('links an extension to its public page for users without manage_extensions', async () => {
        mountPage([adminPublisher({ namespace: 'acme', extension: 'tools' })], {
            user: { ...octocat, permissions: ['manage_publishers'] } as UserData
        });
        expect(await screen.findByRole('link', { name: 'tools' })).toHaveAttribute('href', '/extension/acme/tools');
    });

    it('asks for the newest registrations first', async () => {
        const admin = mountPage();

        await waitFor(() => expect(lastSearch(admin)).toEqual({ sort: 'createdTimestamp,desc', page: 0, size: 20 }));
    });

    it('sends each text filter once typing pauses, and the selects at once', async () => {
        const user = userEvent.setup();
        const admin = mountPage();
        await waitFor(() => expect(admin.getTrustedPublishers).toHaveBeenCalled());

        await user.type(screen.getByRole('textbox', { name: 'Namespace' }), 'acme');
        await waitFor(() => expect(lastSearch(admin)).toMatchObject({ namespace: 'acme' }));
        // one request for the finished text, not one per keystroke
        expect(admin.getTrustedPublishers.mock.calls.filter(call => call[1].namespace)).toHaveLength(1);

        await user.type(screen.getByRole('textbox', { name: 'Repository' }), 'acme/tools');
        await waitFor(() => expect(lastSearch(admin)).toMatchObject({ namespace: 'acme', repository: 'acme/tools' }));

        await user.click(screen.getByRole('combobox', { name: 'Provider' }));
        await user.click(await screen.findByRole('option', { name: 'retired-gitlab' }));
        await user.click(screen.getByRole('combobox', { name: 'Status' }));
        await user.click(await screen.findByRole('option', { name: 'Expired' }));
        await waitFor(() =>
            expect(lastSearch(admin)).toEqual({
                namespace: 'acme',
                repository: 'acme/tools',
                provider: 'retired-gitlab',
                status: 'expired',
                sort: 'createdTimestamp,desc',
                page: 0,
                size: 20
            })
        );
    });

    it('clears a single text filter from its own button', async () => {
        const user = userEvent.setup();
        const admin = mountPage();
        const namespace = screen.getByRole('textbox', { name: 'Namespace' });
        // hidden rather than removed (display: none), which would reflow the field on the first keystroke
        expect(screen.getByLabelText('Clear namespace')).toHaveStyle({ visibility: 'hidden' });

        await user.type(namespace, 'acme');
        await user.type(screen.getByRole('textbox', { name: 'Extension' }), 'tools');
        await waitFor(() => expect(lastSearch(admin)).toMatchObject({ namespace: 'acme', extension: 'tools' }));

        await user.click(screen.getByRole('button', { name: 'Clear namespace' }));

        expect(namespace).toHaveValue('');
        await waitFor(() =>
            expect(lastSearch(admin)).toEqual({ extension: 'tools', sort: 'createdTimestamp,desc', page: 0, size: 20 })
        );
    });

    it('offers to clear every filter at once while any is set', async () => {
        const user = userEvent.setup();
        const admin = mountPage([adminPublisher()]);
        await screen.findByText('bar');
        expect(screen.queryByRole('button', { name: 'Clear filters' })).not.toBeInTheDocument();

        await user.type(screen.getByRole('textbox', { name: 'Namespace' }), 'foo');
        await user.click(screen.getByRole('combobox', { name: 'Status' }));
        await user.click(await screen.findByRole('option', { name: 'Active' }));
        await waitFor(() => expect(lastSearch(admin)).toMatchObject({ namespace: 'foo', status: 'active' }));

        await user.click(screen.getByRole('button', { name: 'Clear filters' }));

        await waitFor(() => expect(lastSearch(admin)).toEqual({ sort: 'createdTimestamp,desc', page: 0, size: 20 }));
        expect(screen.getByRole('textbox', { name: 'Namespace' })).toHaveValue('');
        expect(screen.queryByRole('button', { name: 'Clear filters' })).not.toBeInTheDocument();
    });

    it('describes the setup and what each provider has registered', async () => {
        mountPage();
        const panel = within(await screen.findByRole('region', { name: 'Providers' }));

        expect(
            await panel.findByText(
                'Trusted publishing is on · tokens must be issued for https://open-vsx.org · publish tokens last 5 minutes'
            )
        ).toBeInTheDocument();
        expect(panel.getByText('github.com')).toBeInTheDocument();
        expect(panel.getByText('Tokens from token.actions.githubusercontent.com')).toBeInTheDocument();
        expect(panel.getByText('Removed')).toBeInTheDocument();
        expect(panel.getByText('No longer configured; only its registrations remain')).toBeInTheDocument();
        expect(panel.queryByRole('button', { name: /expired registration/ })).not.toBeInTheDocument();
    });

    it('shows the registrations behind a count, whatever was filtered before', async () => {
        const user = userEvent.setup();
        const admin = mountPage();
        await user.type(screen.getByRole('textbox', { name: 'Namespace' }), 'acme');
        await waitFor(() => expect(lastSearch(admin)).toMatchObject({ namespace: 'acme' }));

        await user.click(await screen.findByRole('button', { name: 'Show the 1 pending registration of GitHub' }));

        await waitFor(() =>
            expect(lastSearch(admin)).toEqual({
                provider: 'github',
                status: 'pending',
                sort: 'createdTimestamp,desc',
                page: 0,
                size: 20
            })
        );
        expect(screen.getByRole('textbox', { name: 'Namespace' })).toHaveValue('');
    });

    it('warns when trusted publishing is off and flags a provider that cannot work', async () => {
        mountPage([], {
            overview: overview({
                enabled: false,
                providers: [{ id: 'eclipse-gitlab', state: 'unconfigured', active: 0, pending: 0, expired: 0 }]
            })
        });
        const panel = within(await screen.findByRole('region', { name: 'Providers' }));

        expect(await panel.findByRole('alert')).toHaveTextContent('Trusted publishing is turned off');
        expect(panel.getByText('Not configured')).toBeInTheDocument();
        expect(panel.getByText('No registrations')).toBeInTheDocument();
    });

    it('sorts on the server when a column header is used', async () => {
        const user = userEvent.setup();
        const admin = mountPage([adminPublisher()]);
        await screen.findByText('bar');

        const header = screen.getByRole('columnheader', { name: /extension/i });
        await user.click(within(header).getByText('Extension'));

        await waitFor(() => expect(lastSearch(admin)).toMatchObject({ sort: 'extension,desc', page: 0 }));
    });

    it('tells an empty registry apart from a search that matched nothing, and offers to clear it', async () => {
        const user = userEvent.setup();
        const admin = mountPage();
        expect(await screen.findByText('No trusted publishers are registered yet.')).toBeInTheDocument();
        expect(screen.queryByRole('button', { name: 'Clear filters' })).not.toBeInTheDocument();

        await user.type(screen.getByRole('textbox', { name: 'Extension' }), 'nothing');
        await user.click(screen.getByRole('combobox', { name: 'Status' }));
        await user.click(await screen.findByRole('option', { name: 'Pending' }));

        expect(await screen.findByText('No trusted publishers match these filters.')).toBeInTheDocument();
        await user.click(screen.getByRole('button', { name: 'Clear filters' }));

        await waitFor(() => expect(lastSearch(admin)).toEqual({ sort: 'createdTimestamp,desc', page: 0, size: 20 }));
        expect(screen.getByRole('textbox', { name: 'Extension' })).toHaveValue('');
        expect(await screen.findByText('No trusted publishers are registered yet.')).toBeInTheDocument();
    });

    // A failed load has no rows to speak of; claiming nothing is registered would be a statement about data
    // that was never received.
    it('reports a failed load without claiming nothing is registered', async () => {
        mountPage([], { getTrustedPublishers: vi.fn().mockRejectedValue({ error: 'boom' }) });

        expect(await screen.findByText(/boom/)).toBeInTheDocument();
        expect(screen.queryByText(/no trusted publishers/i)).not.toBeInTheDocument();
    });
});
