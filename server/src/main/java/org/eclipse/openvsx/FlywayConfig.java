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

import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.database.postgresql.PostgreSQLConfigurationExtension;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class FlywayConfig {

    /**
     * Takes Flyway's advisory lock per session instead of in a transaction held open for the whole run,
     * which a {@code CREATE INDEX CONCURRENTLY} migration would wait on forever. Not left to
     * {@code spring.flyway.postgresql.transactional-lock}: a deployment that missed it would hang on
     * startup. Runs after Boot's own customizer, so it also overrides that property.
     */
    @Bean
    FlywayConfigurationCustomizer sessionAdvisoryLock() {
        return FlywayConfig::withSessionLock;
    }

    /** For a Flyway configured outside Spring, which has to migrate the same way. */
    public static FluentConfiguration withSessionLock(FluentConfiguration configuration) {
        configuration.getPluginRegister().getExact(PostgreSQLConfigurationExtension.class).setTransactionalLock(false);
        return configuration;
    }
}
