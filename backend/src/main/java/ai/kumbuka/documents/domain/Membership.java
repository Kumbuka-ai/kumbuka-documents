/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.UUID;

/**
 * A field as the schema version a document carries declares it, in the form
 * the type check reads (REA-0002 S3; DEC-0060 C5): its field definition and
 * name, its type, and what the membership of that version declares of it.
 * Read as a value from {@link SchemaVersionField}, {@link FieldDefinition}
 * and {@link SchemaChoiceValue}, never held as an entity.
 *
 * @param definition the identity of its field definition, which a value references
 * @param name       its name, the member of {@code values} that carries its value
 * @param type       the name of its type, as the declaration gave it
 * @param many       whether it takes a list of values
 * @param required   whether a document must carry it; never for a section ({@link #ofSection})
 * @param maintained who writes its value: {@link FieldDeclaration#CALLER} or {@link FieldDeclaration#MACHINE}
 * @param choices    the names of the values of a choice, in their order; empty at every other type
 */
public record Membership(UUID definition, String name, String type, boolean many, boolean required,
                         String maintained, List<String> choices) {

    public Membership {
        choices = List.copyOf(choices);
    }

    /**
     * The field as a section carries it: the same field, never required. A
     * required field binds the document alone; a section carries declared
     * fields freely, checked by type, many, choice, bounds and
     * {@code maintained} as on its document (REA-0002 S3), so that no section
     * that stands under a declared folder becomes invalid at its next write
     * (REA-0002 section 4, additive).
     */
    public Membership ofSection() {
        return new Membership(definition, name, type, many, false, maintained, choices);
    }

    /** Whether a caller writes its value through its calls; a field maintained by machine is not. */
    public boolean byCaller() {
        return FieldDeclaration.CALLER.equals(maintained);
    }

    /** The path of its value in a call and in a refusal: {@code values.<name>}. */
    public String path() {
        return SentValues.ARGUMENT + "." + name;
    }
}
