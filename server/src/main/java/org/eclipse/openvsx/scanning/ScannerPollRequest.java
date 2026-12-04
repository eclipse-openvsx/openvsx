/******************************************************************************
 * Copyright (c) 2026 Contributors to the Eclipse Foundation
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

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import org.jobrunr.jobs.lambdas.JobRequest;
import org.jspecify.annotations.Nullable;

/**
 * JobRunr request to poll a single scan job.
 * <p>
 * This request is enqueued by the AsyncScanPollingService every 30 seconds
 * for each pending async scan job. JobRunr workers process these requests
 * in parallel, calling the appropriate scanner to check job status.
 */
public class ScannerPollRequest implements JobRequest {

    /**
     * How long a poll chain keeps its lease beyond its next scheduled poll, or while a poll is running.
     * Covers JobRunr's retry backoff and a slow scanner response.
     */
    static final Duration LEASE_GRACE = Duration.ofMinutes(10);

    private long scanJobId;

    // The job's poll lease this chain owns, as epoch millis (UTC); null for requests queued before leases
    private @Nullable Long leaseUntil;

    /**
     * Default constructor required by JobRunr for deserialization.
     */
    public ScannerPollRequest() {
    }

    /**
     * Create a poll request for a specific scan job, carrying the poll lease its chain owns.
     */
    public ScannerPollRequest(long scanJobId, LocalDateTime leaseUntil) {
        this.scanJobId = scanJobId;
        this.leaseUntil = leaseUntil.toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    /**
     * The lease for a poll at the given time, in millisecond precision so it survives JobRunr and the database
     * unchanged and can be compared for equality.
     */
    static LocalDateTime leaseFor(Instant pollTime) {
        return LocalDateTime.ofInstant(pollTime.plus(LEASE_GRACE).truncatedTo(ChronoUnit.MILLIS), ZoneOffset.UTC);
    }

    /**
     * The lease this request's chain owns, or null.
     */
    static @Nullable LocalDateTime leaseOf(ScannerPollRequest request) {
        var millis = request.getLeaseUntil();
        return millis == null ? null : LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC);
    }

    /**
     * Get the scan job ID to poll.
     */
    public long getScanJobId() {
        return scanJobId;
    }

    /**
     * Set the scan job ID.
     */
    public void setScanJobId(long scanJobId) {
        this.scanJobId = scanJobId;
    }

    public @Nullable Long getLeaseUntil() {
        return leaseUntil;
    }

    public void setLeaseUntil(@Nullable Long leaseUntil) {
        this.leaseUntil = leaseUntil;
    }

    /**
     * Tell JobRunr which handler processes this request.
     */
    @Override
    public Class<ScannerPollHandler> getJobRequestHandler() {
        return ScannerPollHandler.class;
    }
}
