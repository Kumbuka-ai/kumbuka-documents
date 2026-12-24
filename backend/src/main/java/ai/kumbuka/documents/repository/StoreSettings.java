/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import io.smallrye.config.ConfigMapping;

import java.net.URI;

/**
 * The connection to the attachment store, from the environment alone
 * (C21.1): the variables {@code DOCUMENTS_STORE_*} that
 * {@code application.properties} reads into {@code documents.store.*}.
 */
@ConfigMapping(prefix = "documents.store")
public interface StoreSettings {

    /** The endpoint of the store's S3 API ({@code DOCUMENTS_STORE_ENDPOINT}). */
    URI endpoint();

    /** The region the requests are signed for ({@code DOCUMENTS_STORE_REGION}). */
    String region();

    /** The access key of the service's one identity at the store ({@code DOCUMENTS_STORE_ACCESS_KEY}). */
    String accessKey();

    /** The secret of that identity ({@code DOCUMENTS_STORE_SECRET_KEY}); never logged and never answered. */
    String secretKey();

    /**
     * The base URL of the store's internal read access ({@code DOCUMENTS_STORE_READ_URL}),
     * which the proxy reaches and a caller never does: the value of the
     * redirect header of a delivery is this URL, the bucket and the key.
     */
    String readUrl();
}
