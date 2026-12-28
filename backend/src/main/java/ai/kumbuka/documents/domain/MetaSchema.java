/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The meta-schema of the folder declarations (REA-0002 D9), read from the
 * artefact {@value #RESOURCE} of the service: a declared, versioned artefact
 * that is to grow only -- an obligation on the author of its next version,
 * which no guard holds yet --, and that defines no type -- it names a type of the
 * catalogue of the build only where a modifier is admitted at it. It names the modifiers a field
 * declaration takes and the types each is admitted at, the properties of a
 * field name that stay fixed across the schema versions of its folder
 * ({@code fixed}) or, once set, stay set ({@code addable}), the names no
 * declared field takes (the platform fields and the fields the service sets),
 * and the compatibility rules of the modifiers. A modifier marked
 * {@code required} must be given wherever it is admitted.
 *
 * <p>The rules are read from the artefact and nowhere else: this class holds
 * the small language they are written in -- a rule holds where its
 * {@code if} does not hold or its {@code then} does; a condition is
 * {@code set} (a modifier set on the field, {@link FieldDeclaration#set}),
 * {@code equals} (a property of the field equal to a value),
 * {@code name_in} (the name of the field in a list of the artefact),
 * {@code anyOf} and {@code not} -- and no rule of its own. A rule that fails
 * names, under offenders, the paths of the parts of its {@code if} that hold
 * and of every part of its {@code then}: both sides of the conflict, and, for
 * a rule on the name of a field, whose {@code then} has no part, the path of
 * the field alone. An
 * artefact this class cannot read, or that names a modifier the declaration
 * has no place for, fails the start of the service
 * ({@code surface.MetaSchemaGuard}), before any call.
 *
 * <p>Every schema version stores the {@link #version} of the meta-schema it
 * was checked against.
 */
public final class MetaSchema {

    /** The path of the artefact on the class path. */
    public static final String RESOURCE = "/meta-schema.json";

    /** The kind of an invariant whose value never changes for a field name. */
    public static final String FIXED = "fixed";

    /** The kind of an invariant that may be set in a later version and is never unset. */
    public static final String ADDABLE = "addable";

    private static final String EVERY_TYPE = "*";

    /** The list of the artefact that names the fields the service sets. */
    private static final String RESERVED_NAMES = "reserved_names";

    private static final MetaSchema CURRENT = read(RESOURCE);

    private final int version;
    private final Modifiers modifiers;
    private final Map<String, String> invariants;
    private final Map<String, Set<String>> lists;
    private final List<Rule> rules;

    private MetaSchema(int version, Modifiers modifiers, Map<String, String> invariants,
                       Map<String, Set<String>> lists, List<Rule> rules) {
        this.version = version;
        this.modifiers = modifiers;
        this.invariants = invariants;
        this.lists = lists;
        this.rules = rules;
    }

    /** The meta-schema of the service, as its artefact {@value #RESOURCE} holds it. */
    public static MetaSchema current() {
        return CURRENT;
    }

    /**
     * The meta-schema the artefact at {@code resource} on the class path
     * holds.
     *
     * @throws IllegalStateException    where the artefact is absent or names a form this class cannot read
     * @throws IllegalArgumentException where it names a modifier a field declaration has no place for
     * @throws UncheckedIOException     where it cannot be read or is no JSON
     */
    public static MetaSchema read(String resource) {
        try (InputStream in = MetaSchema.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("the meta-schema " + resource + " is not on the class path");
            }
            return of(new ObjectMapper().readTree(in));
        } catch (IOException unreadable) {
            throw new UncheckedIOException("the meta-schema " + resource + " cannot be read", unreadable);
        }
    }

    /** The meta-schema {@code root} holds. */
    static MetaSchema of(JsonNode root) {
        int version = root.path("version").asInt(0);
        if (version < 1) {
            throw new IllegalStateException("the meta-schema names no version from 1");
        }
        List<String> modifiers = new ArrayList<>();
        Set<String> everywhere = new LinkedHashSet<>();
        Map<String, Set<String>> admittedAt = new LinkedHashMap<>();
        Set<String> required = new LinkedHashSet<>();
        Iterator<Map.Entry<String, JsonNode>> declared = root.path("modifiers").fields();
        while (declared.hasNext()) {
            Map.Entry<String, JsonNode> modifier = declared.next();
            JsonNode types = modifier.getValue().path("types");
            modifiers.add(modifier.getKey());
            if (types.isTextual() && EVERY_TYPE.equals(types.asText())) {
                everywhere.add(modifier.getKey());
            } else {
                admittedAt.put(modifier.getKey(), texts(types));
            }
            if (modifier.getValue().path("required").asBoolean(false)) {
                required.add(modifier.getKey());
            }
        }
        Map<String, String> invariants = new LinkedHashMap<>();
        root.path("invariants").fields().forEachRemaining(invariant -> {
            String kind = invariant.getValue().asText();
            if (!FIXED.equals(kind) && !ADDABLE.equals(kind)) {
                throw new IllegalStateException("the meta-schema names an invariant of no known kind: " + kind);
            }
            invariants.put(invariant.getKey(), kind);
        });
        Map<String, Set<String>> lists = Map.of(RESERVED_NAMES, texts(root.path(RESERVED_NAMES)));
        List<Rule> rules = new ArrayList<>();
        for (JsonNode rule : root.path("rules")) {
            rules.add(new Rule(rule.path("id").asInt(), condition(rule.path("if")), condition(rule.path("then"))));
        }
        MetaSchema schema = new MetaSchema(version, new Modifiers(List.copyOf(modifiers), Set.copyOf(everywhere),
            Map.copyOf(admittedAt), Set.copyOf(required)), Map.copyOf(invariants), lists, List.copyOf(rules));
        schema.verify();
        return schema;
    }

    /** The version of the meta-schema, which every schema version checked against it stores. */
    public int version() {
        return version;
    }

    /** Whether the member {@code member} of a field declaration is a modifier of the meta-schema. */
    public boolean known(String member) {
        return modifiers.order().contains(member);
    }

    /** Whether the meta-schema admits the modifier {@code member} at the type {@code type}. */
    public boolean admits(String member, String type) {
        return modifiers.everywhere().contains(member)
            || modifiers.admittedAt().getOrDefault(member, Set.of()).contains(type);
    }

    /** The modifiers the meta-schema admits at the type {@code type}, in their declared order. */
    public List<String> members(String type) {
        return modifiers.order().stream().filter(member -> admits(member, type)).toList();
    }

    /** Whether a declaration must give the modifier {@code member} at every type it is admitted at. */
    public boolean required(String member) {
        return modifiers.required().contains(member);
    }

    /** Whether no declared field may take the name {@code name}: a platform field, or a field the service sets. */
    public boolean reserved(String name) {
        return lists.getOrDefault(RESERVED_NAMES, Set.of()).contains(name);
    }

    /**
     * The invariants across the schema versions of a folder: each property of
     * a field name with its kind, {@link #FIXED} or {@link #ADDABLE}.
     */
    public Map<String, String> invariants() {
        return invariants;
    }

    /** The identities of the rules of the meta-schema, in their order. */
    public List<Integer> rules() {
        return rules.stream().map(Rule::id).toList();
    }

    /**
     * The rules {@code field} breaks, each with the paths of both sides of the
     * conflict, in the order of the rules.
     */
    public List<Violation> violations(FieldDeclaration field) {
        List<Violation> violations = new ArrayList<>();
        for (Rule rule : rules) {
            if (rule.premise().holds(field, lists) && !rule.conclusion().holds(field, lists)) {
                Set<String> offenders = new LinkedHashSet<>(rule.premise().holding(field, lists));
                offenders.addAll(rule.conclusion().named(field));
                violations.add(new Violation(rule.id(), List.copyOf(offenders)));
            }
        }
        return List.copyOf(violations);
    }

    /**
     * A rule of the meta-schema a field breaks.
     *
     * @param rule      the identity of the rule
     * @param offenders the paths of both sides of the conflict
     */
    public record Violation(int rule, List<String> offenders) {
    }

    /** Fails the start where a rule or an invariant names a modifier the declaration has no place for. */
    private void verify() {
        FieldDeclaration probe = new FieldDeclaration("probe", "text", false, false, Optional.empty(),
            FieldDeclaration.CALLER, List.of(), List.of(), Optional.empty(), false, false);
        modifiers.order().forEach(probe::set);
        rules.forEach(rule -> {
            rule.premise().named(probe);
            rule.conclusion().named(probe);
        });
        if (modifiers.order().isEmpty() || rules.isEmpty()) {
            throw new IllegalStateException("the meta-schema names no modifier or no rule");
        }
        invariants.keySet().forEach(property -> {
            if (!known(property)) {
                throw new IllegalStateException("the meta-schema names an invariant of no modifier: " + property);
            }
        });
    }

    private static Set<String> texts(JsonNode list) {
        Set<String> texts = new LinkedHashSet<>();
        list.forEach(text -> texts.add(text.asText()));
        return Set.copyOf(texts);
    }

    private static Condition condition(JsonNode node) {
        if (node.has("set")) {
            return new IsSet(node.get("set").asText());
        }
        if (node.has("equals")) {
            Map.Entry<String, JsonNode> compared = node.get("equals").fields().next();
            return new Equals(compared.getKey(), compared.getValue().asText());
        }
        if (node.has("name_in")) {
            return new NameIn(node.get("name_in").asText());
        }
        if (node.has("anyOf")) {
            List<Condition> any = new ArrayList<>();
            node.get("anyOf").forEach(part -> any.add(condition(part)));
            return new AnyOf(List.copyOf(any));
        }
        if (node.has("not")) {
            return new Not(condition(node.get("not")));
        }
        throw new IllegalStateException("the meta-schema holds a condition of no known form: " + node);
    }

    /**
     * The modifiers of the artefact: in their declared order, those admitted
     * at every type, the types each other one is admitted at, and those
     * required wherever they are admitted.
     */
    private record Modifiers(List<String> order, Set<String> everywhere, Map<String, Set<String>> admittedAt,
                             Set<String> required) {
    }

    /** A rule: it holds where its premise does not hold or its conclusion does. */
    private record Rule(int id, Condition premise, Condition conclusion) {
    }

    /** A condition of a rule over one field. */
    private sealed interface Condition permits IsSet, Equals, NameIn, AnyOf, Not {

        /** Whether the condition holds for {@code field}. */
        boolean holds(FieldDeclaration field, Map<String, Set<String>> lists);

        /** The paths of the parts of the condition that hold for {@code field}. */
        List<String> holding(FieldDeclaration field, Map<String, Set<String>> lists);

        /** The paths of every part of the condition. */
        List<String> named(FieldDeclaration field);
    }

    private record IsSet(String modifier) implements Condition {
        @Override
        public boolean holds(FieldDeclaration field, Map<String, Set<String>> lists) {
            return field.set(modifier);
        }

        @Override
        public List<String> holding(FieldDeclaration field, Map<String, Set<String>> lists) {
            return holds(field, lists) ? named(field) : List.of();
        }

        @Override
        public List<String> named(FieldDeclaration field) {
            field.set(modifier);
            return List.of(field.path(modifier));
        }
    }

    private record Equals(String property, String expected) implements Condition {
        @Override
        public boolean holds(FieldDeclaration field, Map<String, Set<String>> lists) {
            return field.value(property).equals(expected);
        }

        @Override
        public List<String> holding(FieldDeclaration field, Map<String, Set<String>> lists) {
            return holds(field, lists) ? named(field) : List.of();
        }

        @Override
        public List<String> named(FieldDeclaration field) {
            field.value(property);
            return List.of(field.path(property));
        }
    }

    private record NameIn(String list) implements Condition {
        @Override
        public boolean holds(FieldDeclaration field, Map<String, Set<String>> lists) {
            Set<String> names = lists.get(list);
            if (names == null) {
                throw new IllegalStateException("the meta-schema names no list " + list);
            }
            return names.contains(field.name());
        }

        @Override
        public List<String> holding(FieldDeclaration field, Map<String, Set<String>> lists) {
            return holds(field, lists) ? named(field) : List.of();
        }

        @Override
        public List<String> named(FieldDeclaration field) {
            return List.of(field.path());
        }
    }

    private record AnyOf(List<Condition> parts) implements Condition {
        @Override
        public boolean holds(FieldDeclaration field, Map<String, Set<String>> lists) {
            return parts.stream().anyMatch(part -> part.holds(field, lists));
        }

        @Override
        public List<String> holding(FieldDeclaration field, Map<String, Set<String>> lists) {
            return parts.stream().flatMap(part -> part.holding(field, lists).stream()).distinct().toList();
        }

        @Override
        public List<String> named(FieldDeclaration field) {
            return parts.stream().flatMap(part -> part.named(field).stream()).distinct().toList();
        }
    }

    private record Not(Condition inner) implements Condition {
        @Override
        public boolean holds(FieldDeclaration field, Map<String, Set<String>> lists) {
            return !inner.holds(field, lists);
        }

        @Override
        public List<String> holding(FieldDeclaration field, Map<String, Set<String>> lists) {
            return holds(field, lists) ? inner.named(field) : List.of();
        }

        @Override
        public List<String> named(FieldDeclaration field) {
            return inner.named(field);
        }
    }
}
