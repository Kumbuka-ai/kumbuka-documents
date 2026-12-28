/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.ChoiceValue;
import ai.kumbuka.documents.domain.FieldDeclaration;
import ai.kumbuka.documents.domain.FolderSchemaView;
import ai.kumbuka.documents.domain.FolderView;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A folder of a scope as the calls of the administration surface answer it
 * ({@code folder_create}, {@code folder_read}, {@code folder_withdraw},
 * {@code folder_restore}, {@code folder_declare}; REA-0002 S1, S2): exactly
 * {@code folder}, {@code title}, {@code purpose}, {@code withdrawn},
 * {@code created_at}, {@code updated_at}, and, where the folder has a schema
 * version, {@code schema_version}, the number of the version in force,
 * {@code meta_schema_version}, the version of the meta-schema it was checked
 * against, and {@code fields}, its fields. A member without a value is absent
 * (C7.2): the folder {@code default}, which has no row and no schema version,
 * answers {@code folder} and {@code withdrawn} alone, and a folder without a
 * schema version answers no {@code schema_version}, {@code meta_schema_version}
 * or {@code fields}. Its conflict token travels in the header {@code ETag}
 * (C10.3), never in the body.
 *
 * <p>{@code fields} is an object from the name of each field to the field in
 * the form of the body of {@code folder_declare}, in the order of the
 * declaration: {@code type}, {@code many}, {@code required} and
 * {@code maintained} always; {@code description}, {@code choices} (each
 * {@code name} and, where it has one, {@code description}), {@code target}
 * (the selectors the target folders carry at the time of the read),
 * {@code inverse}, {@code acyclic} and {@code resolution} where the field
 * carries them; and {@code acyclic_from}, the number of the schema version
 * from which {@code acyclic} holds, where it holds.
 *
 * @param folder            the selector of the folder
 * @param title             its title
 * @param purpose           its purpose
 * @param withdrawn         whether it is withdrawn
 * @param createdAt         when it was created
 * @param updatedAt         when it last changed
 * @param schemaVersion     the number of its schema version in force
 * @param metaSchemaVersion the version of the meta-schema that version was checked against
 * @param fields            the fields of that version
 */
public record FolderStatePayload(@JsonProperty("folder") String folder,
                                 @JsonProperty("title") Optional<String> title,
                                 @JsonProperty("purpose") Optional<String> purpose,
                                 @JsonProperty("withdrawn") boolean withdrawn,
                                 @JsonProperty("created_at") Optional<Instant> createdAt,
                                 @JsonProperty("updated_at") Optional<Instant> updatedAt,
                                 @JsonProperty("schema_version") Optional<Long> schemaVersion,
                                 @JsonProperty("meta_schema_version") Optional<Integer> metaSchemaVersion,
                                 @JsonProperty("fields") Optional<Map<String, Object>> fields) {

    /** The payload of {@code folder}. */
    public static FolderStatePayload of(FolderView folder) {
        return new FolderStatePayload(folder.folder(), folder.title(), folder.purpose(), folder.withdrawn(),
            folder.stored().map(FolderView.Stored::createdAt), folder.stored().map(FolderView.Stored::updatedAt),
            folder.schema().map(FolderSchemaView::number), folder.schema().map(FolderSchemaView::metaSchemaVersion),
            folder.schema().map(FolderStatePayload::fields));
    }

    private static Map<String, Object> fields(FolderSchemaView version) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (FolderSchemaView.Field field : version.fields()) {
            fields.put(field.declaration().name(), field(field));
        }
        return fields;
    }

    private static Map<String, Object> field(FolderSchemaView.Field shown) {
        FieldDeclaration field = shown.declaration();
        Map<String, Object> members = new LinkedHashMap<>();
        members.put("type", field.type());
        members.put("many", field.many());
        members.put("required", field.required());
        field.description().ifPresent(text -> members.put("description", text));
        members.put("maintained", field.maintained());
        if (!field.choices().isEmpty()) {
            members.put("choices", field.choices().stream().map(FolderStatePayload::choice).toList());
        }
        if (!field.target().isEmpty()) {
            members.put("target", List.copyOf(field.target()));
        }
        field.inverse().ifPresent(name -> members.put("inverse", name));
        if (field.acyclic()) {
            members.put("acyclic", true);
        }
        shown.acyclicFrom().ifPresent(version -> members.put("acyclic_from", version));
        if (field.resolution()) {
            members.put("resolution", true);
        }
        return members;
    }

    private static Map<String, Object> choice(ChoiceValue value) {
        Map<String, Object> members = new LinkedHashMap<>();
        members.put("name", value.name());
        value.description().ifPresent(text -> members.put("description", text));
        return members;
    }
}
