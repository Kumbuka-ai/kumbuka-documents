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
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Refuses the start where a verb is declared incompletely (C5.6): it builds the
 * document the declaration route serves, by the method that route calls, and
 * checks it -- distinct call names, a description for every call and every
 * argument, the description budget, and every refusal a call names declared
 * under {@code reasons}. The refusals and the catalogue are one enum here, so
 * the last condition holds by the type; it stays in the check for the day they
 * are not.
 */
@Singleton
public class DeclarationGuard {

    private final SurfaceDeclaration declaration;

    public DeclarationGuard(SurfaceDeclaration declaration) {
        this.declaration = declaration;
    }

    void refuseAnIncompleteDeclaration(@Observes StartupEvent event) {
        List<String> gaps = gaps(declaration.document());
        if (!gaps.isEmpty()) {
            PlatformLog.startRefused(PlatformLog.StartProblem.DECLARATION_INCOMPLETE);
            throw new IllegalStateException("the declaration is incomplete, description budget "
                + SurfaceDeclaration.DESCRIPTION_BUDGET + ": " + String.join("; ", gaps));
        }
    }

    /**
     * What keeps {@code document} from being a complete declaration, one entry
     * per gap -- a call or an argument and its gap ({@code twice},
     * {@code undescribed}, {@code overlong}, a refusal {@code undeclared});
     * empty where it is complete.
     */
    @SuppressWarnings("unchecked")
    static List<String> gaps(Map<String, Object> document) {
        List<String> gaps = new ArrayList<>();
        Set<String> declared = new HashSet<>();
        for (Map<String, Object> reason : (List<Map<String, Object>>) Objects.requireNonNull(document.get("reasons"), "reasons")) {
            declared.add((String) reason.get("reason"));
        }
        Set<String> names = new HashSet<>();
        for (Map<String, Object> call : (List<Map<String, Object>>) Objects.requireNonNull(document.get("calls"), "calls")) {
            String name = String.valueOf(call.get("call"));
            if (!names.add(name)) {
                gaps.add(name + " twice");
            }
            describe(name, call.get("description"), gaps);
            for (Map<String, Object> argument : (List<Map<String, Object>>) Objects.requireNonNull(call.get("arguments"), "arguments")) {
                describe(name + "." + argument.get("name"), argument.get("description"), gaps);
            }
            for (String refusal : (List<String>) Objects.requireNonNull(call.get("refusals"), "refusals")) {
                if (!declared.contains(refusal)) {
                    gaps.add(name + " refuses " + refusal + " undeclared");
                }
            }
        }
        return gaps;
    }

    private static void describe(String what, @Nullable Object description, List<String> gaps) {
        if (!(description instanceof String text) || text.isBlank()) {
            gaps.add(what + " undescribed");
        } else if (text.length() > SurfaceDeclaration.DESCRIPTION_BUDGET) {
            gaps.add(what + " overlong");
        }
    }
}
