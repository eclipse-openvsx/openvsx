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
import { InfiniteData, keepPreviousData, useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { MainContext } from '../../../context';
import type { ExtensionRegistryService } from '../../../extension-registry-service';
import { isNotFound } from '../../../server-request';
import type {
    NameSquattingAllowlist,
    NameSquattingAllowlistGroup,
    NameSquattingAllowRequest,
    NameSquattingCollisions,
    NameSquattingCursor,
    NameSquattingExtension,
    NameSquattingGroup,
    NameSquattingNamespaceAllowlist,
    NameSquattingNamespaceAllowRequest,
    NameSquattingNamespaceCursor,
    NameSquattingNamespacePair,
    NameSquattingNamespacePairs,
    NameSquattingNamespaceSort,
    TargetPlatformVersion
} from '../../../extension-registry-types';

/** Candidates the server looks up per batch; each costs it a few trigram probes. */
export const COLLISIONS_BATCH_SIZE = 25;
export const ALLOWLIST_PAGE_SIZE = 25;
export const NAMESPACE_PAIRS_PAGE_SIZE = 25;

export const nameSquattingKeys = {
    all: ['admin', 'name-squatting'] as const,
    collisions: () => [...nameSquattingKeys.all, 'collisions'] as const,
    allowlist: () => [...nameSquattingKeys.all, 'allowlist'] as const,
    /** Both views of the Namespaces tab and the namespace allowlist, which no allow of extensions changes. */
    allNamespaces: () => [...nameSquattingKeys.all, 'namespaces'] as const,
    namespaces: (view: NamespacePairsView) =>
        [...nameSquattingKeys.allNamespaces(), view.popularOnly, view.sort] as const,
    namespaceAllowlist: (search: string) => [...nameSquattingKeys.allNamespaces(), 'allowlist', search] as const
};

export interface NamespacePairsView {
    popularOnly: boolean;
    sort: NameSquattingNamespaceSort;
}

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

/** The key a selection holds a pair under: the extension published first and the look-alike. */
export const collisionPairKey = (anchor: NameSquattingExtension, lookalike: NameSquattingExtension): string =>
    `${extensionId(anchor)}/${extensionId(lookalike)}`;

/**
 * The key a pair is selected and listed under, whichever namespace is its target: downloads can change
 * which one is, between two lookups of the server.
 */
export const namespacePairKey = (pair: NameSquattingNamespacePair): string =>
    [pair.target.name, pair.lookalike.name]
        .map(name => name.toLowerCase())
        .sort()
        .join('/');

export interface NamespacePairList {
    pairs: NameSquattingNamespacePair[];
    total: number;
    popularTotal: number;
}

/**
 * Joins the pages into one list, the totals from the latest. The server looks the pairs up again once
 * its cached copy expires, which can move a pair onto the next page; it is shown once.
 */
export const mergeNamespacePairPages = (
    data: InfiniteData<NameSquattingNamespacePairs, NameSquattingNamespaceCursor>
): NamespacePairList => {
    const pairs = new Map<string, NameSquattingNamespacePair>();
    for (const pair of data.pages.flatMap(page => page.pairs)) {
        const key = namespacePairKey(pair);
        if (!pairs.has(key)) {
            pairs.set(key, pair);
        }
    }
    const last = data.pages[data.pages.length - 1] as NameSquattingNamespacePairs | undefined;
    return { pairs: [...pairs.values()], total: last?.total ?? 0, popularTotal: last?.popularTotal ?? 0 };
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

/** Never retried, for the same reason as the collisions: a 503 means the lookup ran out of time. */
export const useNameSquattingNamespacePairs = (view: NamespacePairsView) => {
    const { service } = useContext(MainContext);
    return useInfiniteQuery({
        queryKey: nameSquattingKeys.namespaces(view),
        queryFn: ({ signal, pageParam }) =>
            service.admin.getNameSquattingNamespacePairs(
                signal,
                view.popularOnly,
                view.sort,
                pageParam,
                NAMESPACE_PAIRS_PAGE_SIZE
            ),
        initialPageParam: {} as NameSquattingNamespaceCursor,
        getNextPageParam: lastPage => (lastPage.hasMore ? lastPage.next : undefined),
        select: mergeNamespacePairPages,
        retry: false
    });
};

/** The allowed namespace pairs the server finds for `search`, every one when it is empty. */
export const useNameSquattingNamespaceAllowlist = (search: string) => {
    const { service } = useContext(MainContext);
    return useInfiniteQuery({
        queryKey: nameSquattingKeys.namespaceAllowlist(search),
        queryFn: ({ signal, pageParam }) =>
            service.admin.getNameSquattingNamespaceAllowlist(signal, search, pageParam, ALLOWLIST_PAGE_SIZE),
        initialPageParam: 0,
        getNextPageParam: (lastPage: NameSquattingNamespaceAllowlist) =>
            lastPage.hasMore ? lastPage.page + 1 : undefined,
        // An allow added meanwhile shifts the next page on by one, repeating its first entry.
        select: data => [...new Map(data.pages.flatMap(page => page.allows).map(allow => [allow.id, allow])).values()],
        placeholderData: keepPreviousData
    });
};

/**
 * Allows pairs of namespaces one after another, then refreshes the namespace lists however far it got. No
 * collision changes, so those loaded stay as they are rather than each being looked up again.
 */
export const useAllowNameSquattingNamespaces = () => {
    const { service } = useContext(MainContext);
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: async (requests: NameSquattingNamespaceAllowRequest[]) => {
            for (const request of requests) {
                await service.admin.allowNameSquattingNamespaces(request);
            }
        },
        onSettled: () => queryClient.invalidateQueries({ queryKey: nameSquattingKeys.allNamespaces() })
    });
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

/** An allow already gone counts as removed, so retrying after a partial failure reaches the rest. */
const removeAllows = async (service: ExtensionRegistryService, ids: number[]) => {
    for (const id of ids) {
        try {
            await service.admin.removeNameSquattingAllow(id);
        } catch (error) {
            if (!isNotFound(error)) {
                throw error;
            }
        }
    }
};

/** Removes allows of extensions one after another; like allowing, refreshes both lists however far it got. */
export const useRemoveNameSquattingAllows = () => {
    const { service } = useContext(MainContext);
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: (ids: number[]) => removeAllows(service, ids),
        onSettled: () => queryClient.invalidateQueries({ queryKey: nameSquattingKeys.all })
    });
};

/** Removes an allow of namespaces, refreshing only the namespace lists, as allowing does. */
export const useRemoveNameSquattingNamespaceAllow = () => {
    const { service } = useContext(MainContext);
    const queryClient = useQueryClient();
    return useMutation({
        mutationFn: (id: number) => removeAllows(service, [id]),
        onSettled: () => queryClient.invalidateQueries({ queryKey: nameSquattingKeys.allNamespaces() })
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
