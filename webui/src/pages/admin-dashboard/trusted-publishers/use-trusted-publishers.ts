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

import { useContext } from 'react';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { MainContext } from '../../../context';
import { TrustedPublisherSearchParams } from '../../../extension-registry-types';

/**
 * A page of the registry's trusted publishers. The previous page stays on screen while the next one
 * (or a changed filter) loads, so the grid shows its loading overlay instead of flashing empty.
 */
export const useTrustedPublisherSearch = (params: TrustedPublisherSearchParams) => {
    const { service } = useContext(MainContext);
    return useQuery({
        queryKey: ['admin', 'trusted-publishers', params] as const,
        queryFn: ({ signal }) => service.admin.getTrustedPublishers(signal, params),
        placeholderData: keepPreviousData
    });
};

/** The instance's trusted publishing setup: whether it is on, and each provider with its registrations. */
export const useTrustedPublishingOverview = () => {
    const { service } = useContext(MainContext);
    return useQuery({
        queryKey: ['admin', 'trusted-publishers', 'overview'] as const,
        queryFn: ({ signal }) => service.admin.getTrustedPublishingOverview(signal)
    });
};
