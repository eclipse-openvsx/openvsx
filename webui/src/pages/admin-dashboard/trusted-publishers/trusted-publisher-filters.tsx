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
import { Box, Button, IconButton, InputAdornment, MenuItem, TextField } from '@mui/material';
import { styled } from '@mui/material/styles';
import ClearIcon from '@mui/icons-material/Clear';
import { AdminTrustedPublishingProvider } from '../../../extension-registry-types';
import { hasFilters, TrustedPublisherFilterValues } from './use-trusted-publisher-filters';

const FilterBar = styled(Box)(({ theme }) => ({
    display: 'flex',
    flexWrap: 'wrap',
    gap: theme.spacing(1.5),
    marginBottom: theme.spacing(2)
}));

// fixed widths keep the bar compact instead of stretching to the table; it wraps when narrow
const TextFilterField = styled(TextField)({
    width: '13rem'
});

const SelectFilterField = styled(TextField)({
    width: '10.5rem'
});

type TextFilterKey = 'namespace' | 'extension' | 'repository';

interface TextFilterProps {
    label: string;
    placeholder: string;
    value: string;
    onType: (value: string) => void;
    onClear: () => void;
}

const TextFilter: FunctionComponent<TextFilterProps> = ({ label, placeholder, value, onType, onClear }) => (
    <TextFilterField
        size='small'
        label={label}
        placeholder={placeholder}
        value={value}
        onChange={event => onType(event.target.value)}
        InputLabelProps={{ shrink: true }}
        InputProps={{
            endAdornment: (
                <InputAdornment position='end'>
                    {/* always rendered, only hidden (which also takes it out of the tab order), so typing the
                        first character does not reflow the field */}
                    <IconButton
                        size='small'
                        edge='end'
                        aria-label={`Clear ${label.toLowerCase()}`}
                        onClick={onClear}
                        style={{ visibility: value ? 'visible' : 'hidden' }}>
                        <ClearIcon fontSize='small' />
                    </IconButton>
                </InputAdornment>
            )
        }}
    />
);

export interface TrustedPublisherFiltersProps {
    value: TrustedPublisherFilterValues;
    providers: readonly AdminTrustedPublishingProvider[];
    onChange: (value: TrustedPublisherFilterValues, options: { immediate: boolean }) => void;
    onClear: () => void;
}

/** One field per thing an admin looks a trusted publisher up by, each cleared on its own. */
export const TrustedPublisherFilters: FunctionComponent<TrustedPublisherFiltersProps> = ({
    value,
    providers,
    onChange,
    onClear
}) => {
    const textFilter = (key: TextFilterKey, label: string, placeholder: string) => (
        <TextFilter
            label={label}
            placeholder={placeholder}
            value={value[key]}
            onType={text => onChange({ ...value, [key]: text }, { immediate: false })}
            onClear={() => onChange({ ...value, [key]: '' }, { immediate: true })}
        />
    );

    return (
        <FilterBar>
            {textFilter('namespace', 'Namespace', 'Any namespace')}
            {textFilter('extension', 'Extension', 'Any extension')}
            {textFilter('repository', 'Repository', 'owner/repo')}
            <SelectFilterField
                select
                size='small'
                label='Provider'
                value={value.provider}
                onChange={event => onChange({ ...value, provider: event.target.value }, { immediate: true })}
                // keeps "All providers" / "All statuses" on show rather than an empty box under the label
                InputLabelProps={{ shrink: true }}
                SelectProps={{ displayEmpty: true }}>
                <MenuItem value=''>All providers</MenuItem>
                {providers.map(provider => (
                    <MenuItem key={provider.id} value={provider.id}>
                        {provider.name ?? provider.id}
                    </MenuItem>
                ))}
            </SelectFilterField>
            <SelectFilterField
                select
                size='small'
                label='Status'
                value={value.status}
                onChange={event =>
                    onChange(
                        { ...value, status: event.target.value as TrustedPublisherFilterValues['status'] },
                        { immediate: true }
                    )
                }
                InputLabelProps={{ shrink: true }}
                SelectProps={{ displayEmpty: true }}>
                <MenuItem value=''>All statuses</MenuItem>
                <MenuItem value='active'>Active</MenuItem>
                <MenuItem value='pending'>Pending</MenuItem>
                <MenuItem value='expired'>Expired</MenuItem>
            </SelectFilterField>
            {/* last in the bar, so showing it moves none of the fields */}
            {hasFilters(value) ? (
                <Button size='small' onClick={onClear} sx={{ alignSelf: 'center' }}>
                    Clear filters
                </Button>
            ) : null}
        </FilterBar>
    );
};
