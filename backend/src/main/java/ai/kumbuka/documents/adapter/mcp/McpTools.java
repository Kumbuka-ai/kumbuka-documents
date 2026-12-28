/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.mcp;

import ai.kumbuka.documents.adapter.payload.McpPayloads;
import ai.kumbuka.documents.surface.SurfaceDeclaration;
import ai.kumbuka.documents.surface.Verb;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The tools of {@code tools/list}, generated from the declaration (C4.2): one
 * per call, named by its identity, its arguments a JSON Schema closed at every
 * level the declaration describes member by member -- {@code values} of
 * create, edit, write and raise, an object whose members the schema version
 * of the document decides, is described as an object and its members are
 * held by the service --, every fixed value of an argument enumerated as the declaration
 * declares it (C4.7), an array argument as a list of texts, each held to the
 * pattern the declaration names for its items, where it names one, a
 * member of {@code fields} the call clears with {@code null}
 * ({@link Verb#clearable}) as its type or {@code null}, and {@code fields}
 * required where a member of it is, or where the call requires the object
 * itself ({@link Verb#requiresFields}).
 */
public final class McpTools {

    private static final String DESCRIPTION = "description";
    private static final String ARGUMENTS = "arguments";

    private McpTools() {
    }

    /** The tool names, in the order of the declaration. */
    public static List<String> names() {
        return Verb.tools();
    }

    /** The tools of the declaration. */
    @SuppressWarnings("unchecked")
    public static List<McpPayloads.Tool> list(SurfaceDeclaration declaration) {
        List<McpPayloads.Tool> tools = new ArrayList<>();
        for (Map<String, Object> call : (List<Map<String, Object>>) Objects.requireNonNull(
                declaration.document().get("calls"), "calls")) {
            String identity = (String) Objects.requireNonNull(call.get("identity"), "identity");
            List<String> clearable = Verb.tool(identity).map(Verb::clearable).orElse(List.of());
            boolean fieldsRequired = Verb.tool(identity).map(Verb::requiresFields).orElse(false);
            tools.add(new McpPayloads.Tool(identity,
                (String) Objects.requireNonNull(call.get(DESCRIPTION), DESCRIPTION),
                schema((List<Map<String, Object>>) Objects.requireNonNull(call.get(ARGUMENTS), ARGUMENTS),
                    declaration.fieldsDescription(), clearable, fieldsRequired)));
        }
        return tools;
    }

    private static Map<String, Object> schema(List<Map<String, Object>> arguments, String fieldsDescription,
                                              List<String> clearable, boolean fieldsRequired) {
        Map<String, Object> top = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        Map<String, Object> fields = new LinkedHashMap<>();
        List<String> requiredFields = new ArrayList<>();
        for (Map<String, Object> argument : arguments) {
            boolean underFields = "FIELDS".equals(argument.get("placement"));
            Map<String, Object> property = property(argument);
            if (underFields && clearable.contains(argument.get("name"))) {
                property.put("type", List.of(argument.get("type"), "null"));
            }
            (underFields ? fields : top).put((String) argument.get("name"), property);
            if (Boolean.TRUE.equals(argument.get("required"))) {
                (underFields ? requiredFields : required).add((String) argument.get("name"));
            }
        }
        if (!fields.isEmpty()) {
            Map<String, Object> object = closed(fields, requiredFields);
            object.put(DESCRIPTION, fieldsDescription);
            top.put("fields", object);
            if (!requiredFields.isEmpty() || fieldsRequired) {
                required.add("fields");
            }
        }
        return closed(top, required);
    }

    /** The schema of one argument: its type and description, its fixed values, the items of an array. */
    private static Map<String, Object> property(Map<String, Object> argument) {
        Map<String, Object> property = new LinkedHashMap<>();
        property.put("type", argument.get("type"));
        property.put(DESCRIPTION, argument.get(DESCRIPTION));
        if (argument.get("values") != null) {
            property.put("enum", argument.get("values"));
        }
        if ("array".equals(argument.get("type"))) {
            property.put("items", items(argument));
        }
        return property;
    }

    /** The items of an array argument: texts, held to the declared pattern where there is one. */
    private static Map<String, Object> items(Map<String, Object> argument) {
        Map<String, Object> items = new LinkedHashMap<>();
        items.put("type", "string");
        if (argument.get("item_pattern") != null) {
            items.put("pattern", argument.get("item_pattern"));
        }
        return items;
    }

    private static Map<String, Object> closed(Map<String, Object> properties, List<String> required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }
}
