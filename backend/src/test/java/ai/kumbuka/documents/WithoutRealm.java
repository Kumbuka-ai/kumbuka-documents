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
 * (C15.2), so that the tests carry their caller with {@code @TestSecurity},
 * and the claims of its token, where a test needs them, with
 * {@code @OidcSecurity}; the identities and their tokens are the black-box
 * probes' business, against the image and a realm of the kit. The client of
 * the console is configured as it is in a deployment, without a default.
 */
public class WithoutRealm implements QuarkusTestProfile {

    /**
     * The client the console's tokens are issued to in the tests, the value of
     * {@code documents.console-client-id}; a test sets it as the claim
     * {@code azp} of its caller where the call comes from the console.
     */
    public static final String CONSOLE = "probe-console";

    /** Another client, whose tokens are no console's. */
    public static final String OTHER_CLIENT = "probe-agent";

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of(
            "quarkus.oidc.tenant-enabled", "false",
            "quarkus.oidc.auth-server-url", "http://localhost:1/realms/none",
            "quarkus.oidc.token.audience", "documents",
            "documents.console-client-id", CONSOLE,
            "quarkus.keycloak.devservices.enabled", "false",
            "quarkus.devservices.enabled", "false");
    }
}
