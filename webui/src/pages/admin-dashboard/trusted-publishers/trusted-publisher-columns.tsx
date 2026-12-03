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

import { GridColDef, GridRenderCellParams } from '@mui/x-data-grid';
import { AdminTrustedPublisher } from '../../../extension-registry-types';
import {
    CreatorCell,
    ExtensionCell,
    ProviderCell,
    CreatedCell,
    RegistrationCell,
    StatusCell
} from './trusted-publisher-cells';

/**
 * The sortable columns are named after the server's sort properties, so a sort model passes through as is.
 *
 * @param adminLinks link extensions to their admin page rather than the public one; only for users
 * who may open it
 */
export const trustedPublisherColumns = (adminLinks: boolean): GridColDef<AdminTrustedPublisher>[] => [
    {
        field: 'extension',
        headerName: 'Extension',
        flex: 1,
        minWidth: 180,
        renderCell: (params: GridRenderCellParams<AdminTrustedPublisher>) => (
            <ExtensionCell publisher={params.row} adminLinks={adminLinks} />
        )
    },
    {
        field: 'provider',
        headerName: 'Provider',
        width: 210,
        sortable: false,
        renderCell: (params: GridRenderCellParams<AdminTrustedPublisher>) => <ProviderCell publisher={params.row} />
    },
    {
        field: 'registration',
        headerName: 'Trusted source',
        flex: 2,
        minWidth: 240,
        sortable: false,
        renderCell: (params: GridRenderCellParams<AdminTrustedPublisher>) => <RegistrationCell publisher={params.row} />
    },
    {
        field: 'status',
        headerName: 'Status',
        width: 200,
        sortable: false,
        renderCell: (params: GridRenderCellParams<AdminTrustedPublisher>) => <StatusCell publisher={params.row} />
    },
    {
        field: 'createdBy',
        headerName: 'Created by',
        width: 170,
        renderCell: (params: GridRenderCellParams<AdminTrustedPublisher>) => <CreatorCell publisher={params.row} />
    },
    {
        field: 'createdTimestamp',
        headerName: 'Created',
        width: 140,
        renderCell: (params: GridRenderCellParams<AdminTrustedPublisher>) => <CreatedCell publisher={params.row} />
    }
];
