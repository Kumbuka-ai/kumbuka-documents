/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import static ai.kumbuka.documents.surface.ArgumentNames.ADDRESS;
import static ai.kumbuka.documents.surface.ArgumentNames.AFTER;
import static ai.kumbuka.documents.surface.ArgumentNames.CONFLICT_TOKEN;
import static ai.kumbuka.documents.surface.ArgumentNames.FIELDS;
import static ai.kumbuka.documents.surface.ArgumentNames.IDEMPOTENCY_KEY;
import static ai.kumbuka.documents.surface.ArgumentNames.PAGE_SIZE;
import static ai.kumbuka.documents.surface.ArgumentNames.SCOPE;
import static ai.kumbuka.documents.surface.ArgumentNames.TAG;
import static ai.kumbuka.documents.surface.ArgumentNames.TITLE;
import static ai.kumbuka.documents.surface.ArgumentNames.VALUES;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The verbs of the service, once for both surfaces: the REST name, the tool
 * name {@code <service>_<verb>} (C4.2, DEC-0043 R2), the effect class, and the
 * arguments each takes at the top level and under {@code fields}. The
 * declaration, the tool list and the closing of the arguments read them here.
 *
 * <p>{@code write} is {@code ITEM_UPDATE}, the effect class of a write in place
 * at an address the caller names: on a free section address it lays the
 * section down, and the caller, not the service, chose that address
 * (REA-0001 D7). {@code remove} is {@code ITEM_DELETE}: the section is gone.
 * {@code curate}, {@code protect} and {@code trash} are {@code ITEM_UPDATE}:
 * each changes the lifecycle of an object that stands at the address the
 * caller names, and none removes it (REA-0001 S10, A2). {@code tag_attach}
 * and {@code tag_detach} are {@code ITEM_TRANSITION}, as in the sister
 * services: each lays down or deletes a relation of the object at the
 * address, a document or a section, and changes none of its fields
 * (ADR-0054 C16); they take the address and the token alone (ADR-0054 C17).
 * {@code create}, {@code edit} and {@code write} take {@code values} at the
 * top level beside {@code fields}: the values of the declared fields of the
 * document or of the section, by field name, which the schema version of the
 * document decides and the declaration therefore describes as one object
 * rather than member by member (REA-0002 S3). {@code raise} is
 * {@code ITEM_UPDATE}: it raises the document at the address the caller names
 * to the schema version in force of its folder, under its conflict token, and
 * takes {@code values} too, so that a field that version requires can be set
 * and a field it withdrew removed in the same act (REA-0002 S4, A3); it takes
 * no {@code fields}.
 * {@code derive} is {@code ITEM_UPDATE}: it writes the machine-maintained
 * fields of the object at the address the caller names, a document or a
 * section, with the provenance the caller states, and takes no conflict token
 * and no idempotency key, since a machine field is no content of its object
 * and carries no token of its own (the data model).
 */
public enum Verb {

    CREATE("create", "ITEM_CREATE", List.of(SCOPE, "folder", "slug", FIELDS, VALUES, IDEMPOTENCY_KEY),
        List.of(TITLE, "purpose", "language")),
    READ("read", "ITEM_READ", List.of(ADDRESS, "include", AFTER), List.of()),
    EDIT("edit", Effect.ITEM_UPDATE, List.of(ADDRESS, CONFLICT_TOKEN, FIELDS, VALUES, IDEMPOTENCY_KEY),
        List.of(TITLE, "purpose", "summary", "order")),
    QUERY("query", Effect.COLLECTION_READ, List.of(SCOPE, "folder", "target", "filter", "select", "expand", "count",
        PAGE_SIZE, AFTER, "sort", "direction"), List.of()),
    WRITE("write", Effect.ITEM_UPDATE, List.of(ADDRESS, CONFLICT_TOKEN, FIELDS, VALUES, IDEMPOTENCY_KEY),
        List.of(TITLE, "body")),
    REMOVE("remove", "ITEM_DELETE", List.of(ADDRESS, CONFLICT_TOKEN, IDEMPOTENCY_KEY), List.of()),
    CURATE("curate", Effect.ITEM_UPDATE, List.of(ADDRESS, CONFLICT_TOKEN, FIELDS, IDEMPOTENCY_KEY),
        List.of("availability", "valid_from", "valid_until")),
    PROTECT("protect", Effect.ITEM_UPDATE, List.of(ADDRESS, CONFLICT_TOKEN, IDEMPOTENCY_KEY), List.of()),
    TRASH("trash", Effect.ITEM_UPDATE, List.of(ADDRESS, CONFLICT_TOKEN, IDEMPOTENCY_KEY), List.of()),
    TAG_ATTACH("tag_attach", Effect.ITEM_TRANSITION, List.of(ADDRESS, TAG), List.of()),
    TAG_DETACH("tag_detach", Effect.ITEM_TRANSITION, List.of(ADDRESS, TAG), List.of()),
    DIGEST("digest", Effect.COLLECTION_READ, List.of(SCOPE, PAGE_SIZE, AFTER), List.of()),
    DERIVE("derive", Effect.ITEM_UPDATE, List.of(ADDRESS, FIELDS, "model", "node", "input_version"),
        List.of("summary", "tag_suggestions")),
    RAISE("raise", Effect.ITEM_UPDATE, List.of(ADDRESS, CONFLICT_TOKEN, VALUES, IDEMPOTENCY_KEY), List.of());

    /** The effect class several verbs share, named once. */
    private static final class Effect {
        static final String ITEM_UPDATE = "ITEM_UPDATE";
        static final String ITEM_TRANSITION = "ITEM_TRANSITION";
        static final String COLLECTION_READ = "COLLECTION_READ";

        private Effect() {
        }
    }

    private final String rest;
    private final String effectClass;
    private final List<String> top;
    private final List<String> fields;

    Verb(String rest, String effectClass, List<String> top, List<String> fields) {
        this.rest = rest;
        this.effectClass = effectClass;
        this.top = top;
        this.fields = fields;
    }

    /** The REST name: the verb without the service prefix. */
    public String rest() {
        return rest;
    }

    /** The tool name, which is the identity of the call in the declaration. */
    public String tool() {
        return SurfaceDeclaration.SERVICE + "_" + rest;
    }

    public String effectClass() {
        return effectClass;
    }

    /** The arguments at the top level, as the declaration names them. */
    public List<String> top() {
        return top;
    }

    /** The members of {@code fields}, as the declaration names them. */
    public List<String> fields() {
        return fields;
    }

    /**
     * The members of {@code fields} that take {@code null} as a value, which
     * clears what stands, where every other member takes {@code null} as left
     * out (C7.4): the limits of the validity window of a curate, and every
     * field of a derive, which it deletes.
     */
    public List<String> clearable() {
        return switch (this) {
            case CURATE -> List.of("valid_from", "valid_until");
            case DERIVE -> fields;
            case CREATE, READ, EDIT, QUERY, WRITE, REMOVE, PROTECT, TRASH, TAG_ATTACH, TAG_DETACH, DIGEST, RAISE ->
                List.of();
        };
    }

    /**
     * Whether the call requires {@code fields} itself, beside the members it
     * requires in it: a derive names at least one field, and no single one
     * of them is required.
     */
    public boolean requiresFields() {
        return this == DERIVE;
    }

    /** The name of the verb on a surface: the tool name for an assistant, the REST name otherwise (C6.2). */
    public VerbName name(boolean assistant) {
        return VerbName.of(assistant ? tool() : rest);
    }

    /** The verb a tool name names. */
    public static Optional<Verb> tool(String name) {
        return Arrays.stream(values()).filter(verb -> verb.tool().equals(name)).findFirst();
    }

    /** Every tool name, in the order of the declaration. */
    public static List<String> tools() {
        return Arrays.stream(values()).map(Verb::tool).toList();
    }
}
