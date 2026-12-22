/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.platform;

import ai.kumbuka.documents.domain.CallFacts;
import io.quarkus.oidc.AccessTokenCredential;
import io.quarkus.oidc.runtime.OidcJwtCallerPrincipal;
import io.quarkus.security.runtime.QuarkusPrincipal;
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import org.jose4j.jwt.JwtClaims;
import org.jose4j.jwt.consumer.InvalidJwtException;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The community edition's facts of a call, read from the claims of a token as
 * the bearer path of the platform hands them on -- the principal of the
 * verified token, built here from real claims -- and from nothing else
 * (ADR-0050 C14, C21; ADR-0053 C5): the actor is the presence of the name
 * {@code act} among the claims, whatever it holds, {@code null} included; the
 * console is {@code azp} equal to the configured client. A missing, empty or non-text {@code azp} is no console, and an
 * identity without a token has no facts.
 */
class CommunityCallFactsTest {

    private static final String CONSOLE = "kumbuka-console";

    @Test
    void a_token_of_the_console_without_an_actor_is_a_direct_call() {
        assertThat(facts("{\"sub\":\"s\",\"azp\":\"" + CONSOLE + "\"}")).contains(new CallFacts(false, true));
    }

    @Test
    void the_presence_of_act_is_an_actor_whatever_it_holds() {
        assertThat(facts("{\"sub\":\"s\",\"azp\":\"" + CONSOLE + "\",\"act\":{\"sub\":\"agent\"}}"))
            .contains(new CallFacts(true, true));
        assertThat(facts("{\"sub\":\"s\",\"azp\":\"" + CONSOLE + "\",\"act\":{}}")).contains(new CallFacts(true, true));
        assertThat(facts("{\"sub\":\"s\",\"azp\":\"" + CONSOLE + "\",\"act\":\"\"}"))
            .contains(new CallFacts(true, true));
    }

    @Test
    void an_act_that_holds_null_is_an_actor() {
        assertThat(facts("{\"sub\":\"s\",\"azp\":\"" + CONSOLE + "\",\"act\":null}"))
            .as("the name act stands among the claims of the token, so the token carries an actor")
            .contains(new CallFacts(true, true));
    }

    @Test
    void another_client_a_missing_an_empty_and_a_non_text_azp_are_no_console() {
        assertThat(facts("{\"sub\":\"s\",\"azp\":\"probe-agent\"}")).contains(new CallFacts(false, false));
        assertThat(facts("{\"sub\":\"s\"}")).contains(new CallFacts(false, false));
        assertThat(facts("{\"sub\":\"s\",\"azp\":\"\"}")).contains(new CallFacts(false, false));
        assertThat(facts("{\"sub\":\"s\",\"azp\":[\"" + CONSOLE + "\"]}")).contains(new CallFacts(false, false));
        assertThat(facts("{\"sub\":\"s\",\"azp\":\"" + CONSOLE.toUpperCase(Locale.ROOT) + "\"}"))
            .as("the client is compared as it is configured").contains(new CallFacts(false, false));
    }

    @Test
    void an_identity_without_a_token_has_no_facts() {
        QuarkusSecurityIdentity plain = QuarkusSecurityIdentity.builder().setPrincipal(new QuarkusPrincipal("s"))
            .addRole("owner").build();
        assertThat(new CommunityCallFacts(plain, CONSOLE).facts()).isEmpty();
        QuarkusSecurityIdentity anonymous = QuarkusSecurityIdentity.builder().setAnonymous(true).build();
        assertThat(new CommunityCallFacts(anonymous, CONSOLE).facts()).isEmpty();
    }

    /** The facts of a call whose verified token carries {@code claims}. */
    private static Optional<CallFacts> facts(String claims) {
        try {
            OidcJwtCallerPrincipal token = new OidcJwtCallerPrincipal(JwtClaims.parse(claims),
                new AccessTokenCredential("not-read"));
            QuarkusSecurityIdentity identity = QuarkusSecurityIdentity.builder().setPrincipal(token).build();
            return new CommunityCallFacts(identity, CONSOLE).facts();
        } catch (InvalidJwtException unreadable) {
            throw new IllegalStateException("the claims of the test are no JSON object", unreadable);
        }
    }
}
