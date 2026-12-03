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

import { FunctionComponent, useContext, useMemo, useState } from 'react';
import { Alert, Box, Paper, Typography } from '@mui/material';
import { DataGrid, GridOverlay, GridPaginationModel, GridSortModel } from '@mui/x-data-grid';
import { MainContext } from '../../../context';
import { ADMIN_PERMISSIONS } from '../../../extension-registry-types';
import { hasPermission } from '../../../permissions';
import { handleError } from '../../../utils';
import { trustedPublisherColumns } from './trusted-publisher-columns';
import { TrustedPublisherFilters } from './trusted-publisher-filters';
import { TrustedPublishingOverview } from './trusted-publishing-overview';
import { hasFilters, NO_FILTERS, useTrustedPublisherFilters } from './use-trusted-publisher-filters';
import { useTrustedPublisherSearch, useTrustedPublishingOverview } from './use-trusted-publishers';

const DEFAULT_SORT: GridSortModel = [{ field: 'createdTimestamp', sort: 'desc' }];

// clearing is left to the button in the filter bar, right above
const NoTrustedPublishers: FunctionComponent<{ filtered: boolean }> = ({ filtered }) => (
    <Typography color='text.secondary'>
        {filtered ? 'No trusted publishers match these filters.' : 'No trusted publishers are registered yet.'}
    </Typography>
);

export const TrustedPublishersAdmin: FunctionComponent = () => {
    const { user } = useContext(MainContext);
    const [sortModel, setSortModel] = useState<GridSortModel>(DEFAULT_SORT);
    const [paginationModel, setPaginationModel] = useState<GridPaginationModel>({ page: 0, pageSize: 20 });
    // a different result set: start again from its first page
    const toFirstPage = () => setPaginationModel(prev => ({ ...prev, page: 0 }));
    const { draft, applied, change, clear } = useTrustedPublisherFilters(toFirstPage);

    const sort = sortModel[0];
    const {
        data: result,
        isFetching,
        error
    } = useTrustedPublisherSearch({
        namespace: applied.namespace || undefined,
        extension: applied.extension || undefined,
        repository: applied.repository || undefined,
        provider: applied.provider || undefined,
        status: applied.status || undefined,
        sort: sort?.sort ? `${sort.field},${sort.sort}` : undefined,
        page: paginationModel.page,
        size: paginationModel.pageSize
    });
    const { data: overview, error: overviewError } = useTrustedPublishingOverview();

    const canManageExtensions = hasPermission(user, ADMIN_PERMISSIONS.manageExtensions);
    const columns = useMemo(() => trustedPublisherColumns(canManageExtensions), [canManageExtensions]);

    const changeSort = (next: GridSortModel) => {
        setSortModel(next);
        toFirstPage();
    };

    return (
        <Box>
            <Box sx={{ mb: 3 }}>
                <Typography variant='h4' component='h1'>
                    Trusted publishers
                </Typography>
                <Typography color='text.secondary'>
                    The workflows allowed to publish without an access token, across every namespace. Namespace owners
                    manage their own from their namespace settings.
                </Typography>
            </Box>
            <TrustedPublishingOverview
                overview={overview}
                error={overviewError ? handleError(overviewError) : undefined}
                // the other filters would hide some of the registrations the count promised
                onShow={(provider, status) => change({ ...NO_FILTERS, provider, status }, { immediate: true })}
            />
            <Typography variant='h6' component='h2' sx={{ mb: 1 }}>
                Registrations
            </Typography>
            <TrustedPublisherFilters
                value={draft}
                providers={overview?.providers ?? []}
                onChange={change}
                onClear={clear}
            />
            {error ? (
                <Alert severity='error' sx={{ mb: 2 }}>
                    {handleError(error)}
                </Alert>
            ) : null}
            {/* Without a result there is nothing to say "none found" about; the alert says what went wrong. */}
            {result || !error ? (
                <Paper variant='outlined'>
                    <DataGrid
                        rows={result?.content ?? []}
                        columns={columns}
                        getRowHeight={() => 'auto'}
                        autoHeight
                        loading={isFetching}
                        rowCount={result?.page.totalElements ?? 0}
                        paginationMode='server'
                        paginationModel={paginationModel}
                        onPaginationModelChange={setPaginationModel}
                        pageSizeOptions={[20, 50, 100]}
                        sortingMode='server'
                        sortModel={sortModel}
                        onSortModelChange={changeSort}
                        sortingOrder={['desc', 'asc']}
                        disableColumnFilter
                        disableRowSelectionOnClick
                        slots={{ noRowsOverlay: GridOverlay }}
                        slotProps={{
                            noRowsOverlay: {
                                children: <NoTrustedPublishers filtered={hasFilters(applied)} />
                            }
                        }}
                    />
                </Paper>
            ) : null}
        </Box>
    );
};
