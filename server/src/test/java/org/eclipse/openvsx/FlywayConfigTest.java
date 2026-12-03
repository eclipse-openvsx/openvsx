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

import org.flywaydb.core.Flyway;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FlywayConfigTest {

    // A transactional lock keeps a transaction open that CREATE INDEX CONCURRENTLY (V1_87) waits on forever.
    @Test
    void takesTheAdvisoryLockPerSession() {
        var configuration = Flyway.configure();
        var extension = configuration.getPluginRegister().getExact(PostgreSQLConfigurationExtension.class);
        assertThat(extension.isTransactionalLock()).isTrue();

        new FlywayConfig().sessionAdvisoryLock().customize(configuration);

        assertThat(extension.isTransactionalLock()).isFalse();
    }
}
