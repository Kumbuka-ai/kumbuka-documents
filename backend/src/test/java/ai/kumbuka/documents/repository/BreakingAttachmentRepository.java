/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.AttachmentLocation;
import software.amazon.awssdk.core.exception.SdkClientException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The attachment store of the service, reached as the service reaches it,
 * whose deletion of one bounded request -- the {@code n}-th since it was built
 * -- fails with the exception of the SDK instead of being sent, as a store
 * that breaks off in the middle of a listing would fail it; every other
 * request goes to the store. For an integration test that installs it in
 * place of the bean and needs the deletion of an archive to fail half done.
 * It holds no test.
 */
public final class BreakingAttachmentRepository extends AttachmentRepository {

    private final int failing;
    private final AtomicInteger deletions = new AtomicInteger();

    /** A store reached with {@code settings} whose {@code failing}-th bounded deletion fails. */
    public BreakingAttachmentRepository(StoreSettings settings, int failing) {
        super(settings);
        this.failing = failing;
    }

    @Override
    public void delete(AttachmentLocation location, Duration within) {
        if (deletions.incrementAndGet() == failing) {
            throw SdkClientException.create("probe: the store broke off in the middle of the listing");
        }
        super.delete(location, within);
    }

    /** How many bounded deletions were asked of it, the failed one among them. */
    public int deletions() {
        return deletions.get();
    }

    /** Closes its client. */
    public void release() {
        close();
    }
}
