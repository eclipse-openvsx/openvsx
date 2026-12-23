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
import { DateTime } from 'luxon';
import userEvent from '@testing-library/user-event';
import { renderWithProviders } from '../../../support/test-providers';
import { testUser } from '../../../support/trusted-publishing';
import { testNamespace } from '../../../support/user-settings';
import { GenerateAccessTokenDialog } from '../../../../../src/pages/user/tokens/generate-access-token-dialog';
import { ExtensionRegistryService } from '../../../../../src/extension-registry-service';

function renderDialog(user = testUser) {
    const createAccessToken = vi.fn().mockResolvedValue({ id: 1, value: 'the-token' });
    const getNamespaces = vi.fn().mockResolvedValue([testNamespace({ name: 'foo' }), testNamespace({ name: 'baz' })]);
    const getPublicNamespace = vi.fn().mockResolvedValue({ name: 'foo', extensions: { bar: 'u1', qux: 'u2' } });
    const service = { createAccessToken, getNamespaces, getPublicNamespace } as unknown as ExtensionRegistryService;
    renderWithProviders(<GenerateAccessTokenDialog />, {
        mainContext: { service, user }
    });
    return { createAccessToken, getPublicNamespace };
}

async function openDialog() {
    await userEvent.click(screen.getByRole('button', { name: 'Generate new token' }));
}

async function selectExtension(name: string) {
    await userEvent.click(screen.getByRole('combobox', { name: 'Extension (optional)' }));
    await userEvent.click(await screen.findByRole('option', { name }));
}

async function selectAccess(label: string) {
    await userEvent.click(screen.getByRole('radio', { name: label }));
}

async function selectNamespace(name: string) {
    await userEvent.click(screen.getByRole('combobox', { name: 'Namespace (optional)' }));
    await userEvent.click(await screen.findByRole('option', { name }));
}

describe('GenerateAccessTokenDialog', () => {
    it('requires the access to be chosen before generating', async () => {
        const { createAccessToken } = renderDialog();

        await openDialog();
        expect(screen.getByRole('button', { name: 'Generate Token' })).toBeDisabled();
        await userEvent.type(screen.getByLabelText('Description (optional)'), '{Enter}');
        expect(createAccessToken).not.toHaveBeenCalled();

        await selectAccess('Read only');
        await userEvent.click(screen.getByRole('button', { name: 'Generate Token' }));

        await waitFor(() => expect(createAccessToken).toHaveBeenCalledOnce());
        expect(createAccessToken.mock.calls[0][2]).toEqual({
            access: 'readOnly',
            namespace: undefined,
            extension: undefined
        });
    });

    it('shows the message the server sends, with its links opening in a new tab', async () => {
        renderDialog({
            ...testUser,
            tokenCreationMessage: 'Read the [token policy](https://example.com/policy) first.'
        });

        await openDialog();

        expect(screen.getByRole('alert')).toHaveTextContent('Read the token policy first.');
        const link = screen.getByRole('link', { name: 'token policy' });
        expect(link).toHaveAttribute('href', 'https://example.com/policy');
        expect(link).toHaveAttribute('target', '_blank');
        expect(link).toHaveAttribute('rel', 'noopener noreferrer');
    });

    it('shows no message when the server sends none', async () => {
        renderDialog();

        await openDialog();

        expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    });

    it('offers read only, publish only and read and write access', async () => {
        renderDialog();

        await openDialog();

        const radios = within(screen.getByRole('radiogroup', { name: 'Permissions' })).getAllByRole('radio');
        expect(radios.map(radio => radio.getAttribute('value'))).toEqual(['readOnly', 'publishOnly', 'readWrite']);
        radios.forEach(radio => expect(radio).not.toBeChecked());
        expect(screen.getByRole('radio', { name: 'Read only' })).toHaveAccessibleDescription(
            'The token can only read. It cannot publish, delete or change anything.'
        );
    });

    it('summarizes the access, scope and expiration of the token being configured', async () => {
        renderDialog({ ...testUser, tokenExpirationDays: [7, 30], tokenExpirationDefaultDays: 30 });

        await openDialog();
        const summary = screen.getByRole('region', { name: 'Summary' });
        const expiresOn = (days: number) =>
            `Expire on ${DateTime.now().plus({ days }).toLocaleString(DateTime.DATE_HUGE)}`;
        expect(
            within(summary)
                .getAllByRole('listitem')
                .map(item => item.textContent)
        ).toEqual([
            'Provide no access until you choose its permissions',
            'Work in every namespace you are a member of',
            expiresOn(30)
        ]);

        await selectAccess('Publish only');
        await selectNamespace('foo');
        await userEvent.click(screen.getByRole('combobox', { name: 'Expires in' }));
        await userEvent.click(screen.getByRole('option', { name: '7 days' }));
        expect(
            within(summary)
                .getAllByRole('listitem')
                .map(item => item.textContent)
        ).toEqual(['Provide publish only access', 'Be restricted to the namespace foo', expiresOn(7)]);

        await selectExtension('bar');
        expect(within(summary).getByText('foo.bar')).toBeInTheDocument();
    });

    it('summarizes a token as never expiring when the server does not expire tokens', async () => {
        renderDialog();

        await openDialog();

        expect(within(screen.getByRole('region', { name: 'Summary' })).getByText(/expire/)).toHaveTextContent(
            'Never expire'
        );
    });

    it('passes the entered scope and the chosen access', async () => {
        const { createAccessToken } = renderDialog();

        await openDialog();
        await selectAccess('Publish only');
        await selectNamespace('foo');
        await selectExtension('bar');
        await userEvent.click(screen.getByRole('button', { name: 'Generate Token' }));

        await waitFor(() => expect(createAccessToken).toHaveBeenCalledOnce());
        expect(createAccessToken.mock.calls[0][2]).toEqual({
            access: 'publishOnly',
            namespace: 'foo',
            extension: 'bar'
        });
    });

    it('preselects the configured expiration and leaves it to the server', async () => {
        const { createAccessToken } = renderDialog({
            ...testUser,
            tokenExpirationDays: [7, 30, 45, 90, 180, 365],
            tokenExpirationDefaultDays: 45
        });

        await openDialog();
        expect(screen.getByRole('combobox', { name: 'Expires in' })).toHaveTextContent('45 days');
        await selectAccess('Read and write');
        await userEvent.click(screen.getByRole('button', { name: 'Generate Token' }));

        await waitFor(() => expect(createAccessToken).toHaveBeenCalledOnce());
        expect(createAccessToken.mock.calls[0][2].expiresInDays).toBeUndefined();
    });

    it('sends the expiration the user picks', async () => {
        const { createAccessToken } = renderDialog({
            ...testUser,
            tokenExpirationDays: [7, 30, 90, 180, 365],
            tokenExpirationDefaultDays: 90
        });

        await openDialog();
        expect(screen.getByRole('combobox', { name: 'Expires in' })).toHaveTextContent('90 days');
        await userEvent.click(screen.getByRole('combobox', { name: 'Expires in' }));
        expect(screen.getAllByRole('option').map(option => option.textContent)).toEqual([
            '7 days',
            '30 days',
            '90 days',
            '180 days',
            '365 days'
        ]);
        await userEvent.click(screen.getByRole('option', { name: '365 days' }));
        await selectAccess('Read and write');
        await userEvent.click(screen.getByRole('button', { name: 'Generate Token' }));

        await waitFor(() => expect(createAccessToken).toHaveBeenCalledOnce());
        expect(createAccessToken.mock.calls[0][2].expiresInDays).toBe(365);
    });

    it('offers no expiration when the server does not expire tokens', async () => {
        const { createAccessToken } = renderDialog();

        await openDialog();
        expect(screen.queryByRole('combobox', { name: 'Expires in' })).not.toBeInTheDocument();
        await selectAccess('Read and write');
        await userEvent.click(screen.getByRole('button', { name: 'Generate Token' }));

        await waitFor(() => expect(createAccessToken).toHaveBeenCalledOnce());
        expect(createAccessToken.mock.calls[0][2].expiresInDays).toBeUndefined();
    });

    it('offers only the namespaces the user is a member of', async () => {
        renderDialog();

        await openDialog();
        await userEvent.click(screen.getByRole('combobox', { name: 'Namespace (optional)' }));

        expect(await screen.findAllByRole('option')).toHaveLength(2);
        expect(screen.getByRole('option', { name: 'baz' })).toBeInTheDocument();
    });

    it('offers the active extensions of the chosen namespace', async () => {
        const { getPublicNamespace } = renderDialog();

        await openDialog();
        await selectNamespace('foo');
        await userEvent.click(screen.getByRole('combobox', { name: 'Extension (optional)' }));

        expect(getPublicNamespace.mock.calls[0][1]).toBe('foo');
        expect(await screen.findAllByRole('option')).toHaveLength(2);
        expect(screen.getByRole('option', { name: 'qux' })).toBeInTheDocument();
    });

    it('does not allow an extension scope without a namespace', async () => {
        renderDialog();

        await openDialog();

        expect(screen.getByLabelText('Extension (optional)')).toBeDisabled();
        await selectNamespace('foo');
        expect(screen.getByLabelText('Extension (optional)')).toBeEnabled();
    });

    it('drops the extension when the namespace is cleared', async () => {
        const { createAccessToken } = renderDialog();

        await openDialog();
        await selectNamespace('foo');
        await selectExtension('bar');
        await userEvent.click(screen.getAllByTitle('Clear')[0]);
        expect(screen.getByLabelText('Extension (optional)')).toHaveValue('');
        await selectAccess('Read and write');
        await userEvent.click(screen.getByRole('button', { name: 'Generate Token' }));

        await waitFor(() => expect(createAccessToken).toHaveBeenCalledOnce());
        expect(createAccessToken.mock.calls[0][2]).toEqual({
            access: 'readWrite',
            namespace: undefined,
            extension: undefined
        });
    });

    it('starts afresh the next time it is opened', async () => {
        renderDialog();

        await openDialog();
        await selectNamespace('foo');
        await selectAccess('Publish only');
        await userEvent.click(screen.getByRole('button', { name: 'Cancel' }));
        await waitFor(() => expect(screen.queryByLabelText('Namespace (optional)')).not.toBeInTheDocument());
        await openDialog();

        expect(screen.getByLabelText('Namespace (optional)')).toHaveValue('');
        expect(screen.getByRole('radio', { name: 'Publish only' })).not.toBeChecked();
        expect(screen.getByRole('button', { name: 'Generate Token' })).toBeDisabled();
    });

    it('blocks generation while the typed text is not a listed option', async () => {
        const { createAccessToken } = renderDialog();

        await openDialog();
        await selectAccess('Read and write');
        await userEvent.type(screen.getByRole('combobox', { name: 'Namespace (optional)' }), 'nope');
        await userEvent.click(screen.getByLabelText('Description (optional)'));

        expect(screen.getByText('Select a namespace from the list or clear the field.')).toBeInTheDocument();
        expect(screen.getByRole('button', { name: 'Generate Token' })).toBeDisabled();
        await userEvent.type(screen.getByLabelText('Description (optional)'), '{Enter}');
        expect(createAccessToken).not.toHaveBeenCalled();

        await userEvent.clear(screen.getByRole('combobox', { name: 'Namespace (optional)' }));
        expect(screen.getByRole('button', { name: 'Generate Token' })).toBeEnabled();
    });

    it('blocks generation while the typed extension is not a listed option', async () => {
        renderDialog();

        await openDialog();
        await selectAccess('Read and write');
        await selectNamespace('foo');
        await userEvent.type(screen.getByRole('combobox', { name: 'Extension (optional)' }), 'nope');

        expect(screen.getByRole('button', { name: 'Generate Token' })).toBeDisabled();
        await userEvent.click(screen.getAllByTitle('Clear')[0]);
        expect(screen.getByRole('button', { name: 'Generate Token' })).toBeEnabled();
    });
});
