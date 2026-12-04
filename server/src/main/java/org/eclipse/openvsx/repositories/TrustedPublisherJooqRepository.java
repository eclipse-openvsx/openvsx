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
package org.eclipse.openvsx.repositories;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.SortField;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import static org.eclipse.openvsx.jooq.Tables.EXTENSION;
import static org.eclipse.openvsx.jooq.Tables.NAMESPACE;
import static org.eclipse.openvsx.jooq.Tables.TRUSTED_PUBLISHER;
import static org.eclipse.openvsx.jooq.Tables.USER_DATA;

@Component
public class TrustedPublisherJooqRepository {

    /** The properties {@link #findIds} can sort by. */
    public static final List<String> SORT_PROPERTIES = List.of("createdTimestamp", "extension", "createdBy");

    private final DSLContext dsl;

    public TrustedPublisherJooqRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    /** The registration states {@link #findIds} can filter by. */
    public enum Status {
        /** Bound by a first publish. */
        ACTIVE,
        /** Waiting for the first publish to present a registration code that is still valid. */
        PENDING,
        /** Pending with a registration code past its expiry; removed by a scheduled job. */
        EXPIRED
    }

    /**
     * What {@link #findIds} matches; a {@code null} or blank field does not filter. Text fields match
     * case-insensitively anywhere in the value.
     *
     * @param repository matched against each registration value, and against the {@code owner/repo} and
     *                   {@code namespace/project} paths the dashboard shows
     * @param provider   exact provider id
     */
    public record Filter(
            @Nullable String namespace,
            @Nullable String extension,
            @Nullable String repository,
            @Nullable String provider,
            @Nullable Status status
    ) {}

    /**
     * Ids of the trusted publishers matching every field of the filter, in the requested order. Only ids,
     * so the caller loads the entities through JPA rather than this mapping jsonb columns by hand.
     *
     * @param now the time a registration code expiry is compared with
     */
    public Page<Long> findIds(Filter filter, LocalDateTime now, Pageable pageable) {
        var conditions = buildConditions(filter, now);

        // no filter reads user_data, only the createdBy sort does
        var total = dsl.selectCount()
                .from(TRUSTED_PUBLISHER)
                .join(EXTENSION).on(EXTENSION.ID.eq(TRUSTED_PUBLISHER.EXTENSION_ID))
                .join(NAMESPACE).on(NAMESPACE.ID.eq(EXTENSION.NAMESPACE_ID))
                .where(conditions)
                .fetchOne(0, long.class);

        var ids = dsl.select(TRUSTED_PUBLISHER.ID)
                .from(TRUSTED_PUBLISHER)
                .join(EXTENSION).on(EXTENSION.ID.eq(TRUSTED_PUBLISHER.EXTENSION_ID))
                .join(NAMESPACE).on(NAMESPACE.ID.eq(EXTENSION.NAMESPACE_ID))
                .join(USER_DATA).on(USER_DATA.ID.eq(TRUSTED_PUBLISHER.CREATED_BY))
                .where(conditions)
                .orderBy(orderBy(pageable.getSort()))
                .offset(pageable.getOffset())
                .limit(pageable.getPageSize())
                .fetch(TRUSTED_PUBLISHER.ID);

        return new PageImpl<>(ids, pageable, total != null ? total : 0);
    }

    /** How many registrations of a provider are in each {@link Status}. */
    public record StatusCounts(int active, int pending, int expired) {
        public static final StatusCounts NONE = new StatusCounts(0, 0, 0);
    }

    /**
     * The registrations per provider, for every provider that has at least one, sorted by provider id.
     *
     * @param now the time a registration code expiry is compared with
     */
    public Map<String, StatusCounts> countByProvider(LocalDateTime now) {
        var counts = new LinkedHashMap<String, StatusCounts>();
        dsl.select(
                TRUSTED_PUBLISHER.PROVIDER,
                DSL.count().filterWhere(statusCondition(Status.ACTIVE, now)),
                DSL.count().filterWhere(statusCondition(Status.PENDING, now)),
                DSL.count().filterWhere(statusCondition(Status.EXPIRED, now)))
                .from(TRUSTED_PUBLISHER)
                .groupBy(TRUSTED_PUBLISHER.PROVIDER)
                .orderBy(TRUSTED_PUBLISHER.PROVIDER)
                .forEach(row -> counts.put(row.value1(), new StatusCounts(row.value2(), row.value3(), row.value4())));
        return counts;
    }

    private List<Condition> buildConditions(Filter filter, LocalDateTime now) {
        var namespace = filter.namespace();
        var extension = filter.extension();
        var repository = filter.repository();
        var provider = filter.provider();
        var status = filter.status();
        var conditions = new ArrayList<Condition>();
        if (StringUtils.isNotBlank(namespace)) {
            conditions.add(NAMESPACE.NAME.containsIgnoreCase(namespace.trim()));
        }
        if (StringUtils.isNotBlank(extension)) {
            conditions.add(EXTENSION.NAME.containsIgnoreCase(extension.trim()));
        }
        if (StringUtils.isNotBlank(repository)) {
            conditions.add(registrationMatches(repository.trim()));
        }
        if (StringUtils.isNotBlank(provider)) {
            conditions.add(TRUSTED_PUBLISHER.PROVIDER.eq(provider));
        }
        if (status != null) {
            conditions.add(statusCondition(status, now));
        }
        return conditions;
    }

    private static Condition statusCondition(Status status, LocalDateTime now) {
        var hash = TRUSTED_PUBLISHER.REGISTRATION_CODE_HASH;
        var expiry = TRUSTED_PUBLISHER.REGISTRATION_CODE_EXPIRY;
        return switch (status) {
            case ACTIVE -> hash.isNull();
            case PENDING -> hash.isNotNull().and(expiry.isNull().or(expiry.gt(now)));
            case EXPIRED -> hash.isNotNull().and(expiry.le(now));
        };
    }

    private static Condition registrationMatches(String text) {
        var registration = TRUSTED_PUBLISHER.REGISTRATION;
        // values only: matching the jsonb text would also hit keys such as "owner" on every row
        var value = DSL.field(DSL.name("r", "value"), String.class);
        var anyValue = DSL.exists(
                DSL.selectOne()
                        .from(DSL.table("jsonb_each_text({0})", registration).as("r"))
                        .where(value.containsIgnoreCase(text)));
        return DSL.or(
                anyValue,
                registrationPath(registration, "owner", "repo").containsIgnoreCase(text),
                registrationPath(registration, "namespace", "project").containsIgnoreCase(text));
    }

    private static Field<String> registrationPath(Field<JSONB> registration, String first, String second) {
        return DSL.field(
                "({0} ->> {1}) || '/' || ({0} ->> {2})",
                String.class,
                registration,
                DSL.inline(first),
                DSL.inline(second));
    }

    private List<SortField<?>> orderBy(Sort sort) {
        var fields = new ArrayList<SortField<?>>();
        for (var order : sort.isSorted() ? sort : Sort.by(Sort.Direction.DESC, "createdTimestamp")) {
            var ascending = order.isAscending();
            switch (order.getProperty()) {
                case "createdTimestamp" -> fields.add(
                        ascending
                                ? TRUSTED_PUBLISHER.CREATED_TIMESTAMP.asc()
                                : TRUSTED_PUBLISHER.CREATED_TIMESTAMP.desc());
                case "extension" -> {
                    fields.add(ascending ? DSL.lower(NAMESPACE.NAME).asc() : DSL.lower(NAMESPACE.NAME).desc());
                    fields.add(ascending ? DSL.lower(EXTENSION.NAME).asc() : DSL.lower(EXTENSION.NAME).desc());
                }
                case "createdBy" -> fields.add(
                        ascending ? DSL.lower(USER_DATA.LOGIN_NAME).asc() : DSL.lower(USER_DATA.LOGIN_NAME).desc());
                default -> throw new IllegalArgumentException("Unsupported sort property: " + order.getProperty());
            }
        }
        // stable paging when the requested order has ties
        fields.add(TRUSTED_PUBLISHER.ID.desc());
        return fields;
    }
}
