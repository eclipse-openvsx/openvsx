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

import { useState } from 'react';
import { TrustedPublisherSearchParams } from '../../../extension-registry-types';
import { useDebouncedCallback } from '../../../hooks/use-debounced-callback';

export interface TrustedPublisherFilterValues {
    namespace: string;
    extension: string;
    repository: string;
    provider: string;
    status: '' | NonNullable<TrustedPublisherSearchParams['status']>;
}

export const NO_FILTERS: TrustedPublisherFilterValues = {
    namespace: '',
    extension: '',
    repository: '',
    provider: '',
    status: ''
};

export const hasFilters = (filters: TrustedPublisherFilterValues): boolean =>
    Object.values(filters).some(value => value !== '');

/**
 * The filters as the fields show them (`draft`) and as the search uses them (`applied`). Typing applies
 * once it pauses, so a search is not sent per keystroke; anything else applies at once.
 *
 * @param onApply called whenever the applied filters change, e.g. to go back to the first page
 */
export const useTrustedPublisherFilters = (onApply: () => void) => {
    const [draft, setDraft] = useState<TrustedPublisherFilterValues>(NO_FILTERS);
    const [applied, setApplied] = useState<TrustedPublisherFilterValues>(NO_FILTERS);

    const apply = (next: TrustedPublisherFilterValues) => {
        setApplied(next);
        onApply();
    };
    const applyLater = useDebouncedCallback(apply);

    const change = (next: TrustedPublisherFilterValues, { immediate }: { immediate: boolean }) => {
        setDraft(next);
        if (immediate) {
            applyLater.cancel();
            apply(next);
        } else {
            applyLater(next);
        }
    };

    return { draft, applied, change, clear: () => change(NO_FILTERS, { immediate: true }) };
};
