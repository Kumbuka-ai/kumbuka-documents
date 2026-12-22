/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;
import org.eclipse.microprofile.config.Config;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The start check of the identity (C15.1, C15.2) with the client of the
 * console (REA-0001 S9): without the client, or with a blank one, the service
 * does not start, in every profile, the one without a realm included; the
 * checks of the bearer tenant stand down where it is switched off, and refuse
 * a missing audience and another principal claim where it is not.
 */
class StartConfigurationTest {

    @Test
    void a_configuration_with_the_console_client_the_audience_and_the_subject_starts() {
        assertThatCode(() -> IdentityConfigurationGuard.check(config(complete()))).doesNotThrowAnyException();
    }

    @Test
    void without_the_console_client_or_with_a_blank_one_the_service_does_not_start() {
        Map<String, String> missing = complete();
        missing.remove("documents.console-client-id");
        assertThatThrownBy(() -> IdentityConfigurationGuard.check(config(missing)))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("documents.console-client-id")
            .hasMessageContaining("DOCUMENTS_CONSOLE_CLIENT_ID");
        Map<String, String> blank = complete();
        blank.put("documents.console-client-id", " ");
        assertThatThrownBy(() -> IdentityConfigurationGuard.check(config(blank)))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("documents.console-client-id");
    }

    @Test
    void without_a_realm_the_console_client_is_required_all_the_same() {
        Map<String, String> withoutRealm = new HashMap<>();
        withoutRealm.put("quarkus.oidc.tenant-enabled", "false");
        assertThatThrownBy(() -> IdentityConfigurationGuard.check(config(withoutRealm)))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("documents.console-client-id");
        withoutRealm.put("documents.console-client-id", "probe-console");
        assertThatCode(() -> IdentityConfigurationGuard.check(config(withoutRealm))).doesNotThrowAnyException();
    }

    @Test
    void the_bearer_tenant_refuses_a_missing_audience_and_another_principal_claim() {
        Map<String, String> audience = complete();
        audience.remove("quarkus.oidc.token.audience");
        assertThatThrownBy(() -> IdentityConfigurationGuard.check(config(audience)))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("quarkus.oidc.token.audience");
        Map<String, String> principal = complete();
        principal.put("quarkus.oidc.token.principal-claim", "upn");
        assertThatThrownBy(() -> IdentityConfigurationGuard.check(config(principal)))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("principal-claim");
    }

    private static Map<String, String> complete() {
        Map<String, String> values = new HashMap<>();
        values.put("documents.console-client-id", "kumbuka-console");
        values.put("quarkus.oidc.token.audience", "kumbuka-documents");
        values.put("quarkus.oidc.token.principal-claim", "sub");
        return values;
    }

    private static Config config(Map<String, String> values) {
        return new SmallRyeConfigBuilder().withSources(new PropertiesConfigSource(values, "test", 500)).build();
    }
}
