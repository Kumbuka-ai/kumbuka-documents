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
 * Refuses the start without the client of the console, without the audience
 * and with a principal claim other than the token's subject (C15.1, C15.2), a
 * blank value counting as none. The client of the console has no default and
 * is required in every profile, since the reserved path of the administration
 * surface reads it on every call (REA-0001 S9, ADR-0053 C6). The checks of the
 * bearer tenant stand down only where it is switched off explicitly
 * ({@code quarkus.oidc.tenant-enabled=false}), which is what a test profile
 * without a realm says; a deployment never switches it off (C21.1).
 */
@Singleton
public class IdentityConfigurationGuard {

    /**
     * The client the console's tokens are issued to, which the reserved path
     * of the administration surface admits alone ({@code platform.CommunityCallFacts}).
     */
    static final String CONSOLE_CLIENT = "documents.console-client-id";

    void refuseToStartWithoutTheIdentity(@Observes StartupEvent event) {
        check(ConfigProvider.getConfig());
    }

    /**
     * Refuses {@code config} where it names no audience or another principal claim.
     *
     * @throws IllegalStateException naming the key to set
     */
    public static void check(Config config) {
        if (read(config, CONSOLE_CLIENT).filter(client -> !client.isBlank()).isEmpty()) {
            PlatformLog.startRefused(PlatformLog.StartProblem.CONSOLE_CLIENT_NOT_SET);
            throw new IllegalStateException(CONSOLE_CLIENT + " is not set; set the environment variable "
                + SurfaceDeclaration.SERVICE.toUpperCase(java.util.Locale.ROOT) + "_CONSOLE_CLIENT_ID to the client "
                + "the console's tokens are issued to");
        }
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
