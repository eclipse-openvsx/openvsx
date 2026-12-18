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
package org.eclipse.openvsx;

import java.util.UUID;
import java.util.function.Consumer;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import org.eclipse.openvsx.cache.CacheService;
import org.eclipse.openvsx.entities.UserData;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A login that takes over a login name from another account renames that account in the same
 * transaction, which only works against the real unique constraint on (provider, login_name).
 */
@SpringBootTest
class UserServiceLoginTest extends AbstractPostgresContainerTest {

    @Autowired
    UserService users;

    @Autowired
    EntityManager entityManager;

    @Autowired
    PlatformTransactionManager txManager;

    // The real eviction queries the database, which flushes the rename early and would hide a missing flush.
    @MockitoBean
    CacheService cache;

    @Test
    void aNewUserTakesTheLoginNameOfAnotherAccount() {
        inRolledBackTransaction(suffix -> {
            var formerOwner = persistUser("name-" + suffix, "auth-a-" + suffix);

            var newUser = users.upsertUser(user("name-" + suffix, "auth-b-" + suffix));
            entityManager.flush();

            assertThat(newUser.getId()).isNotEqualTo(formerOwner.getId());
            assertThat(formerOwner.getLoginName()).isEqualTo("name-" + suffix + "~renamed-" + formerOwner.getId());
        });
    }

    @Test
    void aRenamedUserTakesTheLoginNameOfAnotherAccount() {
        inRolledBackTransaction(suffix -> {
            var renamed = persistUser("old-" + suffix, "auth-a-" + suffix);
            var formerOwner = persistUser("new-" + suffix, "auth-b-" + suffix);

            var result = users.upsertUser(user("new-" + suffix, "auth-a-" + suffix));
            entityManager.flush();

            assertThat(result.getId()).isEqualTo(renamed.getId());
            assertThat(result.getLoginName()).isEqualTo("new-" + suffix);
            assertThat(formerOwner.getLoginName()).isEqualTo("new-" + suffix + "~renamed-" + formerOwner.getId());
        });
    }

    // The database is shared JVM-wide, so every test rolls its rows back.
    private void inRolledBackTransaction(Consumer<String> test) {
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            status.setRollbackOnly();
            test.accept(UUID.randomUUID().toString());
        });
    }

    private UserData persistUser(String loginName, String authId) {
        var user = user(loginName, authId);
        entityManager.persist(user);
        entityManager.flush();
        return user;
    }

    private UserData user(String loginName, String authId) {
        var user = new UserData();
        user.setProvider("github");
        user.setLoginName(loginName);
        user.setAuthId(authId);
        return user;
    }
}
