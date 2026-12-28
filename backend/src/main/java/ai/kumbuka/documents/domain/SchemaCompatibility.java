/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The two stages of the check of a folder declaration that depend on no
 * scope (REA-0002 S2), after its form and before anything of the scope is
 * read: (b) every type against the catalogue of the build, and (c) the
 * modifiers of every field against the compatibility rules of the
 * meta-schema. Each stage is complete before the next: it names every field
 * it refuses in one refusal, {@code ARGUMENT_INVALID}, and the next runs only
 * where it refuses none. Both are decided before the scope's visibility, as
 * every refusal of the form is (C1.3).
 */
public final class SchemaCompatibility {

    private SchemaCompatibility() {
    }

    /**
     * Stage (b): refuses with {@code ARGUMENT_INVALID}, naming
     * {@code fields.<name>.type} of each, every field whose type
     * {@code catalogue} does not carry.
     */
    public static void types(SchemaDraft draft, TypeCatalogue catalogue) {
        Set<String> carried = catalogue.types();
        List<String> offenders = draft.fields().stream().filter(field -> !carried.contains(field.type()))
            .map(field -> field.path("type")).toList();
        if (!offenders.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, offenders);
        }
    }

    /**
     * Stage (c): refuses with {@code ARGUMENT_INVALID} every field that
     * breaks a rule of {@code meta}, naming the paths each rule names
     * ({@link MetaSchema#violations}), in the order of the fields and of the
     * rules.
     */
    public static void modifiers(SchemaDraft draft, MetaSchema meta) {
        Set<String> offenders = new LinkedHashSet<>();
        for (FieldDeclaration field : draft.fields()) {
            meta.violations(field).forEach(violation -> offenders.addAll(violation.offenders()));
        }
        if (!offenders.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, List.copyOf(offenders));
        }
    }
}
