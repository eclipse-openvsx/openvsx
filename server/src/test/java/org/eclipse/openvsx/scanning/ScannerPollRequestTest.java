/******************************************************************************
 * Copyright (c) 2026 Eclipse Foundation and others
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
package org.eclipse.openvsx.scanning;

import java.time.Instant;

import org.jobrunr.utils.mapper.jackson3.Jackson3JsonMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ScannerPollRequestTest {

    @Test
    void survivesTheJobRunrJsonRoundTrip() {
        var lease = ScannerPollRequest.leaseFor(Instant.now());
        var mapper = new Jackson3JsonMapper();

        var json = mapper.serialize(ScannerPollRequest.of(42L, lease));
        var request = mapper.deserialize(json, ScannerPollRequest.class);

        assertThat(request.getScanJobId()).isEqualTo(42L);
        assertThat(ScannerPollRequest.leaseOf(request)).isEqualTo(lease);
    }
}
