/********************************************************************************
 * Copyright (c) 2019 TypeFox and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 ********************************************************************************/

import { FunctionComponent, useContext, useState } from 'react';
import { Alert, Autocomplete, Box, Button, MenuItem, TextField } from '@mui/material';
import { GenerateTokenDialog } from '../../../components/generate-token-dialog';
import { SanitizedMarkdown } from '../../../components/sanitized-markdown';
import { MainContext } from '../../../context';
import { useUserNamespaces } from '../namespaces/use-user-namespaces';
import { useNamespaceExtensions } from './use-namespace-extensions';
import { useCreateAccessToken } from './use-access-tokens';
import { ACCESS_TOKEN_ACCESS } from './access-token-access';
import { AccessTokenAccess } from '../../../extension-registry-types';

export const GenerateAccessTokenDialog: FunctionComponent = () => {
    const { user } = useContext(MainContext);
    const { data: namespaces = [], isLoading } = useUserNamespaces();
    const { mutateAsync: createAccessToken } = useCreateAccessToken();
    const [open, setOpen] = useState(false);
    const [namespace, setNamespace] = useState('');
    const [extension, setExtension] = useState('');
    const [namespaceInput, setNamespaceInput] = useState('');
    const [extensionInput, setExtensionInput] = useState('');
    const { data: extensions = [], isLoading: extensionsLoading } = useNamespaceExtensions(namespace);
    // no default: what the token may do is always the user's explicit choice
    const [access, setAccess] = useState<AccessTokenAccess | ''>('');
    // undefined until the user picks one, so the server applies its configured lifetime exactly
    const [expiresInDays, setExpiresInDays] = useState<number>();
    const expirationChoices = user?.tokenExpirationDays ?? [];
    // typed text that is not a picked option would otherwise be silently dropped from the scope
    const namespaceInvalid = namespaceInput !== namespace;
    const extensionInvalid = extensionInput !== extension;

    const handleGenerate = async (description: string): Promise<string> => {
        if (!user) {
            throw new Error('Not logged in');
        }
        if (!access) {
            // unreachable: generating stays disabled until the access is chosen
            throw new Error('No access chosen');
        }
        const token = await createAccessToken({
            user,
            description,
            scope: {
                access,
                namespace: namespace || undefined,
                extension: extension || undefined,
                expiresInDays
            }
        });
        return token.value!;
    };

    return (
        <>
            <Button variant='outlined' onClick={() => setOpen(true)}>
                Generate new token
            </Button>
            <GenerateTokenDialog
                open={open}
                onClose={() => {
                    setOpen(false);
                    setNamespace('');
                    setExtension('');
                    setNamespaceInput('');
                    setExtensionInput('');
                    setAccess('');
                    setExpiresInDays(undefined);
                }}
                canGenerate={access !== '' && !namespaceInvalid && !extensionInvalid}
                onGenerate={handleGenerate}>
                <Box mt={2} display='flex' flexDirection='column' gap={2}>
                    {user?.tokenCreationMessage && (
                        <Alert severity='info' sx={{ '& p': { my: 0 } }}>
                            <SanitizedMarkdown content={user.tokenCreationMessage} linkify={false} linksInNewTab />
                        </Alert>
                    )}
                    <TextField
                        select
                        required
                        fullWidth
                        label='Access'
                        value={access}
                        onChange={e => setAccess(e.target.value as AccessTokenAccess)}
                        helperText={access ? ACCESS_TOKEN_ACCESS[access].description : 'Choose what the token may do.'}>
                        {(Object.keys(ACCESS_TOKEN_ACCESS) as AccessTokenAccess[]).map(value => (
                            <MenuItem key={value} value={value}>
                                {ACCESS_TOKEN_ACCESS[value].label}
                            </MenuItem>
                        ))}
                    </TextField>
                    {expirationChoices.length > 0 && (
                        <TextField
                            select
                            fullWidth
                            label='Expiration'
                            value={expiresInDays ?? user?.tokenExpirationDefaultDays ?? ''}
                            onChange={e => setExpiresInDays(Number(e.target.value))}
                            helperText='The token stops working after this many days.'>
                            {expirationChoices.map(days => (
                                <MenuItem key={days} value={days}>
                                    {days} days
                                </MenuItem>
                            ))}
                        </TextField>
                    )}
                    <Autocomplete
                        fullWidth
                        options={namespaces.map(ns => ns.name)}
                        loading={isLoading}
                        clearOnBlur={false}
                        value={namespace || null}
                        inputValue={namespaceInput}
                        onInputChange={(_, value) => setNamespaceInput(value)}
                        onChange={(_, value) => {
                            setNamespace(value ?? '');
                            // the extension belongs to the namespace, so a stale one must not outlive it
                            setExtension('');
                            setExtensionInput('');
                        }}
                        renderInput={params => (
                            <TextField
                                {...params}
                                label='Namespace (optional)'
                                error={namespaceInvalid}
                                helperText={
                                    namespaceInvalid
                                        ? 'Select a namespace from the list or clear the field.'
                                        : 'Restrict the token to this namespace. Leave empty for a token that works everywhere you can publish.'
                                }
                            />
                        )}
                    />
                    <Autocomplete
                        key={namespace}
                        fullWidth
                        options={extensions}
                        loading={extensionsLoading}
                        disabled={!namespace}
                        clearOnBlur={false}
                        value={extension || null}
                        inputValue={extensionInput}
                        onInputChange={(_, value) => setExtensionInput(value)}
                        onChange={(_, value) => setExtension(value ?? '')}
                        renderInput={params => (
                            <TextField
                                {...params}
                                label='Extension (optional)'
                                error={extensionInvalid}
                                helperText={
                                    extensionInvalid
                                        ? 'Select an extension from the list or clear the field.'
                                        : 'Restrict the token to one extension of the namespace.'
                                }
                            />
                        )}
                    />
                </Box>
            </GenerateTokenDialog>
        </>
    );
};
