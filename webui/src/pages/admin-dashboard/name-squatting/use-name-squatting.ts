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
import { InfiniteData, useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { MainContext } from '../../../context';
import { isNotFound } from '../../../server-request';
import type {
    NameSquattingAllowlist,
    NameSquattingAllowlistGroup,
    NameSquattingAllowRequest,
    NameSquattingCollisions,
    NameSquattingCursor,
    NameSquattingExtension,
    NameSquattingGroup,
    TargetPlatformVersion
} from '../../../extension-registry-types';

/** Candidates the server looks up per batch; each costs it a few trigram probes. */
export const COLLISIONS_BATCH_SIZE = 25;
export const ALLOWLIST_PAGE_SIZE = 25;

export const nameSquattingKeys = {
    all: ['admin', 'name-squatting'] as const,
    collisions: () => [...nameSquattingKeys.all, 'collisions'] as const,
    allowlist: () => [...nameSquattingKeys.all, 'allowlist'] as const
};

export const extensionId = (extension: Pick<NameSquattingExtension, 'namespace' | 'name'>): string =>
    `${extension.namespace}.${extension.name}`;

/**
 * Joins the batches into one list; an anchor resembled in two batches is shown as one group, and each
 * look-alike only under the first anchor it was listed with, as one not re-anchored in time can come
 * back under another.
 */
export const mergeCollisionPages = (
    data: InfiniteData<NameSquattingCollisions, NameSquattingCursor>
): NameSquattingGroup[] => {
    const groups = new Map<string, NameSquattingGroup>();
    const seen = new Set<string>();
    for (const group of data.pages.flatMap(page => page.groups)) {
        const lookalikes = group.lookalikes.filter(lookalike => {
            const id = extensionId(lookalike.extension);
            if (seen.has(id)) {
                return false;
            }
            seen.add(id);
            return true;
        });
        const key = extensionId(group.anchor);
        const existing = groups.get(key);
        if (existing) {
            existing.lookalikes.push(...lookalikes);
        } else if (lookalikes.length > 0) {
            groups.set(key, { anchor: group.anchor, lookalikes });
        }
    }
    return [...groups.values()];
};

/** Joins the pages into one list; an allowed extension split across two pages is shown once. */
export const mergeAllowlistPages = (
    data: InfiniteData<NameSquattingAllowlist, number>
): NameSquattingAllowlistGroup[] => {
    const groups = new Map<string, NameSquattingAllowlistGroup>();
    for (const group of data.pages.flatMap(page => page.groups)) {
        const key = extensionId(group.extension);
        const existing = groups.get(key);
        if (!existing) {
            groups.set(key, { extension: group.extension, allows: [...group.allows] });
            continue;
        }
        const seen = new Set(existing.allows.map(allow => allow.id));
        existing.allows.push(...group.allows.filter(allow => !seen.has(allow.id)));
    }
    return [...groups.values()];
};

/**
 * The look-alikes, looked up live a batch at a time. Never retried: a lookup that hit the server's
 * statement timeout would only be run again against the same database, and the page offers a retry.
 */
export const useNameSquattingCollisions = () => {
    const { service } = useContext(MainContext);
    return useInfiniteQuery({
        queryKey: nameSquattingKeys.collisions(),
        queryFn: ({ signal, pageParam }) =>
            service.admin.getNameSquattingCollisions(signal, pageParam, COLLISIONS_BATCH_SIZE),
        initialPageParam: {} as NameSquattingCursor,
        getNextPageParam: lastPage => (lastPage.hasMore ? lastPage.next : undefined),
        select: mergeCollisionPages,
        retry: false
    });
};

export const useNameSquattingAllowlist = () => {
    const { service } = useContext(MainContext);
    return useInfiniteQuery({
        queryKey: nameSquattingKeys.allowlist(),
        queryFn: ({ signal, pageParam }) =>
            service.admin.getNameSquattingAllowlist(signal, pageParam, ALLOWLIST_PAGE_SIZE),
        initialPageParam: 0,
        getNextPageParam: lastPage => (lastPage.hasMore ? lastPage.page + 1 : undefined),
        select: mergeAllowlistPages
    });
};

/** The loaded collision pages without the look-alike of the allowed pair, and without groups left empty. */
export const withoutAllowedPair = (
    data: InfiniteData<NameSquattingCollisions, NameSquattingCursor>,
    request: NameSquattingAllowRequest
): InfiniteData<NameSquattingCollisions, NameSquattingCursor> => {
    const anchor = `${request.otherNamespace}.${request.otherExtension}`;
    const allowed = `${request.namespace}.${request.extension}`;
    return {
        ...data,
        pages: data.pages.map(page => ({
            ...page,
            groups: page.groups
                .map(group =>
                    extensionId(group.anchor) === anchor
                        ? {
                              ...group,
                              lookalikes: group.lookalikes.filter(
                                  lookalike => extensionId(lookalike.extension) !== allowed
                              )
                          }
                        : group
                )
                .filter(group => group.lookalikes.length > 0)
        }))
    };
};

/**
 * Allows pairs one after another, taking each off the loaded collisions once the server has allowed it,
 * so pairs allowed before a failure leave too; a batch still loading is dropped, to be loaded again. The collisions are only marked stale: refetching every
 * loaded page would look all their candidates up again.
 */
export const useAllowNameSquattingPairs = () => {
    const { service } = useContext(MainContext);
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: async (requests: NameSquattingAllowRequest[]) => {
            for (const request of requests) {
                await service.admin.allowNameSquattingPair(request);
                // A batch already loading would write back the pages as they were when it started.
                await queryClient.cancelQueries({ queryKey: nameSquattingKeys.collisions() });
                queryClient.setQueryData<InfiniteData<NameSquattingCollisions, NameSquattingCursor>>(
                    nameSquattingKeys.collisions(),
                    data => data && withoutAllowedPair(data, request)
                );
            }
        },
        onSettled: () =>
            Promise.all([
                queryClient.invalidateQueries({ queryKey: nameSquattingKeys.collisions(), refetchType: 'none' }),
                queryClient.invalidateQueries({ queryKey: nameSquattingKeys.allowlist() })
            ])
    });
};

/**
 * Removes allows one after another; like allowing, refreshes both lists however far it got. An allow
 * already gone counts as removed, so retrying after a partial failure reaches the rest.
 */
export const useRemoveNameSquattingAllows = () => {
    const { service } = useContext(MainContext);
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: async (ids: number[]) => {
            for (const id of ids) {
                try {
                    await service.admin.removeNameSquattingAllow(id);
                } catch (error) {
                    if (!isNotFound(error)) {
                        throw error;
                    }
                }
            }
        },
        onSettled: () => queryClient.invalidateQueries({ queryKey: nameSquattingKeys.all })
    });
};

/** Soft-deletes the named versions of an extension, as the admin Extensions page does. */
export const useDeleteExtension = () => {
    const { service } = useContext(MainContext);
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: (req: {
            namespace: string;
            extension: string;
            targetPlatformVersions: Pick<TargetPlatformVersion, 'version' | 'targetPlatform'>[];
        }) => service.admin.deleteExtensions(req),
        onSuccess: (_result, req) =>
            Promise.all([
                queryClient.invalidateQueries({ queryKey: nameSquattingKeys.collisions() }),
                queryClient.invalidateQueries({ queryKey: ['admin', 'extension', req.namespace, req.extension] })
            ])
    });
};
