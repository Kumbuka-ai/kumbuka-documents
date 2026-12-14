/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.DocumentDraft;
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
 * <p>The calls are those of the document in this step, {@code create} and
 * {@code read}. A folder is a selector a scope declares (ADR-0012), so the
 * declaration names no fixed value for it (C5.4); the service decides it in its
 * check order. The catalogue of the refusals is declared in full.
 */
@ApplicationScoped
public class SurfaceDeclaration {

    /** The name of the service: the prefix of every tool, the scheme of every address. */
    public static final String SERVICE = "documents";

    /** The one shape of every declaration (C5.5). */
    public static final String SHAPE_VERSION = "3";

    /** The budget of a description (C5.6). */
    public static final int DESCRIPTION_BUDGET = 500;

    /** The one value of {@code include} this step carries. */
    public static final String INCLUDE_META = "meta";

    private final ToolDescriptions tools;
    private final ArgumentDescriptions arguments;
    private final ValueDescriptions values;
    private final RefusalTexts refusals;
    private volatile @Nullable Map<String, Object> document;

    public SurfaceDeclaration(ToolDescriptions tools, ArgumentDescriptions arguments, ValueDescriptions values,
                              RefusalTexts refusals) {
        this.tools = tools;
        this.arguments = arguments;
        this.values = values;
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

    /** The description of the {@code fields} of a call, as the tool schema names it. */
    public String fieldsDescription() {
        return arguments.fields();
    }

    private Map<String, Object> build() {
        List<RefusalCode> common = List.of(RefusalCode.ARGUMENT_UNKNOWN, RefusalCode.ARGUMENT_MISSING,
            RefusalCode.ARGUMENT_INVALID, RefusalCode.ADDRESS_MALFORMED, RefusalCode.NOT_FOUND,
            RefusalCode.UNEXPECTED_FAILURE);
        Map<String, Object> declaration = new LinkedHashMap<>();
        declaration.put("shape_version", SHAPE_VERSION);
        declaration.put("service", SERVICE);
        declaration.put("scheme", SERVICE);
        declaration.put("address_form", AddressParser.FORM);
        List<String> effects = new ArrayList<>();
        for (Verb verb : Verb.values()) {
            if (!effects.contains(verb.effectClass())) {
                effects.add(verb.effectClass());
            }
        }
        declaration.put("effect_classes", effects);
        declaration.put("rule_carrying", List.of());
        declaration.put("calls", List.of(
            call(Verb.CREATE, tools.create(), List.of(
                argument("scope", true, arguments.scope()),
                argument("folder", true, arguments.folder()),
                argument("slug", true, arguments.slug(Bound.of(AddressParser.SLUG_MAXIMUM))),
                argument("idempotency_key", false, arguments.idempotencyKey()),
                field("title", arguments.title(Bound.of(DocumentDraft.TITLE_MAXIMUM))),
                field("purpose", arguments.purpose(Bound.of(DocumentDraft.PURPOSE_MAXIMUM))),
                field("language", arguments.language())),
                codes(common, RefusalCode.SELECTOR_UNDECLARED, RefusalCode.SCOPE_READ_ONLY, RefusalCode.SCOPE_LOCKED,
                    RefusalCode.ADDRESS_OCCUPIED, RefusalCode.IDEMPOTENCY_KEY_REUSED)),
            call(Verb.READ, tools.read(), List.of(
                argument("address", true, arguments.address()),
                include()),
                codes(common, RefusalCode.ADDRESS_TRUNCATED))));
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

    private static List<String> codes(List<RefusalCode> common, RefusalCode... more) {
        List<String> codes = new ArrayList<>();
        common.forEach(code -> codes.add(code.name()));
        for (RefusalCode code : more) {
            codes.add(code.name());
        }
        return codes;
    }

    private static Map<String, Object> call(Verb verb, String description, List<Map<String, Object>> arguments,
                                            List<String> refusals) {
        Map<String, Object> call = new LinkedHashMap<>();
        call.put("identity", verb.tool());
        call.put("call", verb.tool());
        call.put("rest_name", verb.rest());
        call.put("effect_class", verb.effectClass());
        call.put("description", description);
        call.put("arguments", arguments);
        call.put("answer", Map.of("shape", "object"));
        call.put("refusals", refusals);
        return call;
    }

    private static Map<String, Object> argument(String name, boolean required, String description) {
        Map<String, Object> argument = new LinkedHashMap<>();
        argument.put("name", name);
        argument.put("type", "string");
        argument.put("required", required);
        argument.put("placement", "TOP");
        argument.put("description", description);
        return argument;
    }

    private static Map<String, Object> field(String name, String description) {
        Map<String, Object> argument = argument(name, true, description);
        argument.put("placement", "FIELDS");
        return argument;
    }

    /** {@code include}, required and of one value in this step; further values come additively (REA-0001 S8). */
    private Map<String, Object> include() {
        Map<String, Object> argument = argument("include", true, arguments.include());
        argument.put("values", List.of(INCLUDE_META));
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("value", INCLUDE_META);
        meta.put("description", values.includeMeta());
        argument.put("value_descriptions", List.of(meta));
        return argument;
    }
}
