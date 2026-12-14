/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import io.quarkus.test.junit.QuarkusTestProfile;

import java.util.Map;

/**
 * The test profile of the integration tests: the bearer tenant is switched off
 * (C15.2), so that the tests carry their caller with {@code @TestSecurity};
 * the identities and their tokens are the black-box probes' business, against
 * the image and a realm of the kit.
 */
public class WithoutRealm implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of(
            "quarkus.oidc.tenant-enabled", "false",
            "quarkus.oidc.auth-server-url", "http://localhost:1/realms/none",
            "quarkus.oidc.token.audience", "documents",
            "quarkus.keycloak.devservices.enabled", "false",
            "quarkus.devservices.enabled", "false");
    }
}
