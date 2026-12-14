/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * Refuses the start without the audience and with a principal claim other
 * than the token's subject (C15.1, C15.2), a blank value counting as none. It
 * stands down only where the bearer tenant is switched off explicitly
 * ({@code quarkus.oidc.tenant-enabled=false}), which is what a test profile
 * without a realm says; a deployment never switches it off (C21.1).
 */
@Singleton
public class IdentityConfigurationGuard {

    void refuseToStartWithoutTheIdentity(@Observes StartupEvent event) {
        check(ConfigProvider.getConfig());
    }

    /**
     * Refuses {@code config} where it names no audience or another principal claim.
     *
     * @throws IllegalStateException naming the key to set
     */
    public static void check(Config config) {
        if (read(config, "quarkus.oidc.tenant-enabled").filter("false"::equals).isPresent()) {
            return;
        }
        if (read(config, "quarkus.oidc.token.audience").filter(audience -> !audience.isBlank()).isEmpty()) {
            PlatformLog.startRefused(PlatformLog.StartProblem.AUDIENCE_NOT_SET);
            throw new IllegalStateException("quarkus.oidc.token.audience is not set; set the environment variable "
                + SurfaceDeclaration.SERVICE.toUpperCase(java.util.Locale.ROOT) + "_OIDC_AUDIENCE to the audience every token of "
                + "this service carries");
        }
        if (read(config, "quarkus.oidc.token.principal-claim").filter("sub"::equals).isEmpty()) {
            PlatformLog.startRefused(PlatformLog.StartProblem.PRINCIPAL_CLAIM_NOT_SUBJECT);
            throw new IllegalStateException("quarkus.oidc.token.principal-claim is not sub; the acting identity is "
                + "the token's subject");
        }
    }

    private static Optional<String> read(Config config, String key) {
        try {
            return Optional.ofNullable(config.getConfigValue(key).getValue());
        } catch (NoSuchElementException unresolvable) {
            return Optional.empty();
        }
    }
}
