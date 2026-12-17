/********************************************************************************
 * Copyright (c) 2019 TypeFox and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0
 ********************************************************************************/

import { FunctionComponent, useContext, useId, useState } from 'react';
import {
    Alert,
    Autocomplete,
    Button,
    FormControlLabel,
    FormHelperText,
    MenuItem,
    Radio,
    RadioGroup,
    TextField,
    styled
} from '@mui/material';
import { GenerateTokenDialog } from '../../../components/generate-token-dialog';
import { SanitizedMarkdown } from '../../../components/sanitized-markdown';
import { MainContext } from '../../../context';
import { useUserNamespaces } from '../namespaces/use-user-namespaces';
import { useNamespaceExtensions } from './use-namespace-extensions';
import { useCreateAccessToken } from './use-access-tokens';
import { ACCESS_TOKEN_ACCESS } from './access-token-access';
import { AccessTokenSummary } from './access-token-summary';
import { TokenFormSection } from './token-form-section';
import { AccessTokenAccess } from '../../../extension-registry-types';

const Form = styled('div')(({ theme }) => ({
    display: 'flex',
    flexDirection: 'column',
    gap: theme.spacing(3),
    marginTop: theme.spacing(3)
}));

// lines up with the radio's label, past the radio itself
const AccessDescription = styled(FormHelperText)(({ theme }) => ({
    margin: theme.spacing(-0.5, 0, 0.5, 3.5)
}));

const ExpirationField = styled(TextField)({
    alignSelf: 'flex-start',
    minWidth: '10rem'
});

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
    const effectiveExpiresInDays =
        expirationChoices.length > 0 ? (expiresInDays ?? user?.tokenExpirationDefaultDays) : undefined;
    const id = useId();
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
                <Form>
                    {user?.tokenCreationMessage && (
                        <Alert severity='info' sx={{ '& p': { my: 0 } }}>
                            <SanitizedMarkdown content={user.tokenCreationMessage} linkify={false} linksInNewTab />
                        </Alert>
                    )}
                    <TokenFormSection title='Permissions' titleId={`${id}-permissions`}>
                        <RadioGroup
                            aria-labelledby={`${id}-permissions`}
                            value={access}
                            onChange={e => setAccess(e.target.value as AccessTokenAccess)}>
                            {(Object.keys(ACCESS_TOKEN_ACCESS) as AccessTokenAccess[]).map(value => (
                                <div key={value}>
                                    <FormControlLabel
                                        value={value}
                                        label={ACCESS_TOKEN_ACCESS[value].label}
                                        control={
                                            <Radio
                                                size='small'
                                                inputProps={{ 'aria-describedby': `${id}-access-${value}` }}
                                            />
                                        }
                                    />
                                    <AccessDescription id={`${id}-access-${value}`}>
                                        {ACCESS_TOKEN_ACCESS[value].description}
                                    </AccessDescription>
                                </div>
                            ))}
                        </RadioGroup>
                    </TokenFormSection>
                    <TokenFormSection title='Namespace and extension' titleId={`${id}-scope`}>
                        <Autocomplete
                            fullWidth
                            size='small'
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
                                            : 'Restrict the token to this namespace. Leave empty for a token that works in every namespace you are a member of.'
                                    }
                                />
                            )}
                        />
                        <Autocomplete
                            key={namespace}
                            fullWidth
                            size='small'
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
                    </TokenFormSection>
                    {expirationChoices.length > 0 && (
                        <TokenFormSection title='Expiration' titleId={`${id}-expiration`}>
                            <ExpirationField
                                select
                                size='small'
                                label='Expires in'
                                value={effectiveExpiresInDays ?? ''}
                                onChange={e => setExpiresInDays(Number(e.target.value))}>
                                {expirationChoices.map(days => (
                                    <MenuItem key={days} value={days}>
                                        {days} days
                                    </MenuItem>
                                ))}
                            </ExpirationField>
                        </TokenFormSection>
                    )}
                    <TokenFormSection title='Summary' titleId={`${id}-summary`}>
                        <AccessTokenSummary
                            access={access || undefined}
                            namespace={namespace || undefined}
                            extension={extension || undefined}
                            expiresInDays={effectiveExpiresInDays}
                        />
                    </TokenFormSection>
                </Form>
            </GenerateTokenDialog>
        </>
    );
};
