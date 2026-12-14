/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The declaration of the service (C5.3, C5.4, C5.5, C5.8): the document
 * {@code GET /api/declaration} serves, built once from the calls and the texts
 * of the bundles, the one answer built as a canonical map, because its version
 * is a hash over its canonical form (C7.1). The tool list is generated from it
 * (C4.2).
 *
 * <p>The service carries no kind of object yet, so it declares no call and no
 * effect class; the calls arrive with its first object, each with its
 * arguments and the refusals it names. The catalogue of the refusals is
 * declared in full.
 */
@ApplicationScoped
public class SurfaceDeclaration {

    /** The name of the service: the prefix of every tool, the scheme of every address. */
    public static final String SERVICE = "documents";

    /** The one shape of every declaration (C5.5). */
    public static final String SHAPE_VERSION = "3";

    /** The budget of a description (C5.6). */
    public static final int DESCRIPTION_BUDGET = 500;

    /** The form of an address of the platform (C3.2), as the declaration states it. */
    public static final String ADDRESS_FORM = SERVICE + "://<scope>/<selector>/<id>";

    private final RefusalTexts refusals;
    private volatile @Nullable Map<String, Object> document;

    public SurfaceDeclaration(RefusalTexts refusals) {
        this.refusals = refusals;
    }

    /** The declaration, as the route serves it: a map of maps, lists and values, in its order. */
    public Map<String, Object> document() {
        Map<String, Object> built = document;
        if (built == null) {
            built = build();
            document = built;
        }
        return built;
    }

    /** The version of the declaration, {@code sha256:} and the hex digest of its canonical form. */
    public String version() {
        return (String) Objects.requireNonNull(document().get("version"), "version");
    }

    /** The declaration as JSON text, as the route serves it. */
    public String text() {
        try {
            return new ObjectMapper().writeValueAsString(document());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("the declaration cannot be written as JSON", e);
        }
    }

    private Map<String, Object> build() {
        Map<String, Object> declaration = new LinkedHashMap<>();
        declaration.put("shape_version", SHAPE_VERSION);
        declaration.put("service", SERVICE);
        declaration.put("scheme", SERVICE);
        declaration.put("address_form", ADDRESS_FORM);
        declaration.put("effect_classes", List.of());
        declaration.put("rule_carrying", List.of());
        declaration.put("calls", List.of());
        List<Map<String, Object>> reasons = new ArrayList<>();
        for (RefusalCode code : RefusalCode.values()) {
            Map<String, Object> reason = new LinkedHashMap<>();
            reason.put("reason", code.name());
            reason.put("message_pattern", refusals.message(code));
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("key", RefusalTexts.key(code));
            message.put("template", refusals.message(code));
            reason.put("messages", List.of(message));
            reason.put("remedy", refusals.remedy(code));
            reasons.add(reason);
        }
        declaration.put("reasons", reasons);
        Map<String, Object> versioned = new LinkedHashMap<>();
        versioned.put("version", CanonicalJson.version(declaration));
        versioned.putAll(declaration);
        return versioned;
    }
}
