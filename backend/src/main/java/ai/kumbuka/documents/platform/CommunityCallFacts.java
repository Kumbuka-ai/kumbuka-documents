/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.platform;

import ai.kumbuka.documents.domain.CallFacts;
import io.quarkus.arc.DefaultBean;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.json.JsonString;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.jspecify.annotations.Nullable;

import java.util.Optional;
import java.util.Set;

/**
 * The facts of a call as the community edition establishes them: from the
 * verified token of the call and from nothing else (ADR-0050 C14, C21;
 * ADR-0053 C5).
 *
 * <ul>
 *   <li><b>Actor</b>: whether the name {@code act} stands among the claim
 *       names of the token, whatever the claim holds, {@code null} included.
 *       Its presence alone is read; its value is never fetched, used as an
 *       identity, stored or logged (ADR-0050 C21). The community edition
 *       issues no delegated identity, and a token that carries one all the
 *       same closes the reserved path.</li>
 *   <li><b>Console</b>: whether the claim {@code azp} of the token, the
 *       client it was issued to, is the console's client, the configured
 *       {@code documents.console-client-id}. A token without {@code azp}, with
 *       an empty one or with one that is no text came from no console.</li>
 * </ul>
 *
 * <p>A call whose identity carries no verified token has no facts: the rule of
 * the domain refuses it. The configuration has no default; the service does
 * not start without it ({@code surface.IdentityConfigurationGuard}).
 *
 * <p>A default bean: an edition that establishes the facts otherwise brings
 * its own {@link CallFactsSource} and this one stands down.
 */
@DefaultBean
@ApplicationScoped
public class CommunityCallFacts implements CallFactsSource {

    /** The claim that names the client a token was issued to. */
    static final String CLIENT_CLAIM = "azp";

    /** The claim of a delegated identity, whose name alone is read. */
    static final String ACTOR_CLAIM = "act";

    private final SecurityIdentity identity;
    private final String consoleClient;

    public CommunityCallFacts(SecurityIdentity identity,
                              @ConfigProperty(name = "documents.console-client-id") String consoleClient) {
        this.identity = identity;
        this.consoleClient = consoleClient;
    }

    @Override
    public Optional<CallFacts> facts() {
        if (identity.isAnonymous() || !(identity.getPrincipal() instanceof JsonWebToken token)) {
            return Optional.empty();
        }
        return Optional.of(of(token, consoleClient));
    }

    /** The facts {@code token} states, for the console client {@code consoleClient}. */
    static CallFacts of(JsonWebToken token, String consoleClient) {
        boolean console = !consoleClient.isBlank() && text(token.getClaim(CLIENT_CLAIM))
            .filter(client -> !client.isEmpty()).filter(consoleClient::equals).isPresent();
        // A token that names no claims cannot show that act is absent, so it counts as carrying one.
        Set<String> names = token.getClaimNames();
        return new CallFacts(names == null || names.contains(ACTOR_CLAIM), console);
    }

    private static Optional<String> text(@Nullable Object claim) {
        if (claim instanceof String text) {
            return Optional.of(text);
        }
        if (claim instanceof JsonString text) {
            return Optional.of(text.getString());
        }
        return Optional.empty();
    }
}
