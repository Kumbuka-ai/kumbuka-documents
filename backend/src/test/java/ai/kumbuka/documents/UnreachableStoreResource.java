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
 * SeaweedFS in a container, as {@link ObjectStoreResource} starts it, which
 * the tests read through {@link ObjectStoreResource}'s helpers, while the
 * service is configured with the endpoint of the store's S3 API on a port
 * nothing listens on ({@link WithoutStore#NOWHERE}): a store the service
 * cannot reach and the test can look into, so that a test sees that the
 * service laid nothing down there. One resource sets both, so that no two
 * sources of the configuration name the endpoint.
 */
public class UnreachableStoreResource extends ObjectStoreResource {

    @Override
    public Map<String, String> start() {
        Map<String, String> reachable = new HashMap<>(super.start());
        reachable.put("documents.store.endpoint", WithoutStore.NOWHERE);
        reachable.put("documents.store.read-url", WithoutStore.NOWHERE);
        return reachable;
    }
}
