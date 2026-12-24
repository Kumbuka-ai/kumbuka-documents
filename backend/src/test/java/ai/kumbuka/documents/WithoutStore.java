/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import java.util.HashMap;
import java.util.Map;

/**
 * The test profile of a service whose attachment store cannot be reached: the
 * profile {@link WithoutRealm}, with the endpoint of the store's S3 API and the
 * base URL of its read access on a port nothing listens on.
 */
public class WithoutStore extends WithoutRealm {

    /** Where nothing answers. */
    public static final String NOWHERE = "http://127.0.0.1:1";

    @Override
    public Map<String, String> getConfigOverrides() {
        Map<String, String> overrides = new HashMap<>(super.getConfigOverrides());
        overrides.put("documents.store.endpoint", NOWHERE);
        overrides.put("documents.store.read-url", NOWHERE);
        return overrides;
    }
}
