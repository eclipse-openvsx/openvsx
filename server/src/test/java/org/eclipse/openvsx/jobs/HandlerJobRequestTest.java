/******************************************************************************
 * Copyright (c) 2027 Contributors to the Eclipse Foundation.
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
package org.eclipse.openvsx.jobs;

import org.jobrunr.jobs.Job;
import org.jobrunr.jobs.JobDetails;
import org.jobrunr.jobs.lambdas.JobRequestHandler;
import org.jobrunr.jobs.mappers.JobMapper;
import org.jobrunr.utils.mapper.jackson3.Jackson3JsonMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HandlerJobRequestTest {

    @Test
    void survivesTheJobRunrJsonRoundTrip() {
        var mapper = new JobMapper(new Jackson3JsonMapper());

        var json = mapper.serializeJob(new Job(new JobDetails(new HandlerJobRequest<>(TestHandler.class))));
        var details = mapper.deserializeJob(json).getJobDetails();

        assertThat(details.getClassName()).isEqualTo(TestHandler.class.getName());
        assertThat(details.getJobParameterValues())
                .singleElement()
                .isInstanceOfSatisfying(
                        HandlerJobRequest.class,
                        request -> assertThat((Object) request.getJobRequestHandler()).isEqualTo(TestHandler.class));
    }

    static class TestHandler implements JobRequestHandler<HandlerJobRequest<?>> {
        @Override
        public void run(HandlerJobRequest<?> jobRequest) {
            // only referenced by class
        }
    }
}
