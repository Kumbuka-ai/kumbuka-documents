/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.Optional;

/**
 * One field of a folder declaration, in its form as the adapter closed it
 * (REA-0002 S2): its name, its type, and its modifiers -- {@code many},
 * {@code required}, its description, who maintains its value, and, where
 * the meta-schema admits them at the type ({@link MetaSchema#admits}), the
 * values of a choice, the target folders, the name of the paired inverse,
 * {@code acyclic} and the resolution obligation. A modifier the declaration
 * leaves out takes its default: false, none, an empty list, {@code caller}.
 *
 * <p>The target folders are selectors of the scope as the declaration names
 * them; once resolved ({@link #withTarget}) they are the keys of their
 * folders, which a schema version stores.
 *
 * @param name        the name of the field, {@code [a-z][a-z0-9_]{0,62}}
 * @param type        the name of its type
 * @param many        whether it takes a list of values
 * @param required    whether a document must carry it
 * @param description its description, stored as written and evaluated by nothing
 * @param maintained  who writes its value: {@link #CALLER} or {@link #MACHINE}
 * @param choices     the values of a choice, in their order; empty at every other type
 * @param target      the target folders, in their order; empty for no target restriction
 * @param inverse     the name of the paired inverse; empty for no pairing
 * @param acyclic     whether the references of the field form no cycle
 * @param resolution  whether a reference of the field carries the resolution obligation
 */
public record FieldDeclaration(String name, String type, boolean many, boolean required,
                               Optional<String> description, String maintained, List<ChoiceValue> choices,
                               List<String> target, Optional<String> inverse, boolean acyclic,
                               boolean resolution) {

    /** The value of {@code maintained} for a field whose value the caller writes, the default. */
    public static final String CALLER = "caller";

    /** The value of {@code maintained} for a field whose value a model writes. */
    public static final String MACHINE = "machine";

    /** The most characters a description holds. */
    public static final int DESCRIPTION_MAXIMUM = 1500;

    /** The most values a field of type choice takes. */
    public static final int CHOICES_MAXIMUM = 200;

    /** The most target folders a field takes. */
    public static final int TARGETS_MAXIMUM = 50;

    public FieldDeclaration {
        choices = List.copyOf(choices);
        target = List.copyOf(target);
    }

    /** The path of the field in a declaration, {@code fields.<name>}, as a refusal names it under offenders. */
    public String path() {
        return "fields." + name;
    }

    /** The path of the member {@code member} of the field, {@code fields.<name>.<member>}. */
    public String path(String member) {
        return path() + "." + member;
    }

    /**
     * Whether the modifier {@code modifier} of the meta-schema is set on the
     * field: a boolean that is true, a description or an inverse present, a
     * list that is not empty; the type and {@code maintained} always carry a
     * value.
     *
     * @throws IllegalArgumentException where the meta-schema names a modifier this declaration has no place for
     */
    public boolean set(String modifier) {
        return switch (modifier) {
            case "type", "maintained" -> true;
            case "many" -> many;
            case "required" -> required;
            case "description" -> description.isPresent();
            case "choices" -> !choices.isEmpty();
            case "target" -> !target.isEmpty();
            case "inverse" -> inverse.isPresent();
            case "acyclic" -> acyclic;
            case "resolution" -> resolution;
            default -> throw new IllegalArgumentException("the meta-schema names a modifier without a place: "
                + modifier);
        };
    }

    /**
     * The value of the property {@code property} that a rule of the
     * meta-schema compares: the type, or {@code maintained}.
     *
     * @throws IllegalArgumentException where the meta-schema compares another property
     */
    public String value(String property) {
        return switch (property) {
            case "type" -> type;
            case "maintained" -> maintained;
            default -> throw new IllegalArgumentException("the meta-schema compares a property without a value: "
                + property);
        };
    }

    /** The field with {@code resolved} in place of its target folders: their keys, in the same order. */
    public FieldDeclaration withTarget(List<String> resolved) {
        return new FieldDeclaration(name, type, many, required, description, maintained, choices, resolved, inverse,
            acyclic, resolution);
    }
}
