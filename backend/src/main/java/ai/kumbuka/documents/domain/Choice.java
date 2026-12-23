/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The selection of a query, its argument {@code select} (REA-0001 S8; the
 * concept of the documents, section 6, "The query surface", and section 7,
 * "The answer names the fields it left out"): the members each object of a
 * page carries, and the members it leaves out, which each object names under
 * {@code omitted} beside its {@code fields} ({@link Chosen#omitted}). It has the form of
 * an OData {@code $select} restricted to two shapes, read here and not by a
 * parser of OData: {@code *} alone, the complete object, or a list of member
 * names separated by commas, each in the grammar
 * {@code [a-z_][a-z0-9_]{0,63}}, with blanks around the commas, a name named
 * twice counted once. A path, a nested option and a name with a namespace
 * fall outside that grammar. Without {@code select} a query carries the
 * cheap members of its target ({@link QueryMember#standard}).
 *
 * <p>The form is decided before the scope is looked at ({@link #read});
 * whether each name is a member of the target is decided where the fields of
 * the filter are resolved ({@link #of}), after the scope's visibility and the
 * cursor (C1.3), because the members will depend on the folder once a folder
 * declares its own fields (REA-0002). A selection binds no cursor: a cursor
 * continues a listing under another selection.
 *
 * <p>The same form is the option {@code select} of a relation of
 * {@code expand} ({@link Expand}), which chooses the members of the objects
 * at the other end of its edges and not of the page: its names are held
 * against the tables of both targets ({@link #unknown}), and it chooses for
 * each object by the table of its kind ({@link #within}).
 */
public sealed interface Choice {

    /** The argument, and the text a refusal path of an unknown name begins with: {@code select.<name>}. */
    String ARGUMENT = "select";

    /** The most characters {@code select} holds. */
    int TEXT_MAXIMUM = 2000;

    /** The most distinct names {@code select} lists. */
    int NAMES_MAXIMUM = 64;

    /** The value of {@code select} that chooses the complete object. */
    String EVERY = "*";

    /** The grammar of one name of the list. */
    Pattern NAME = Pattern.compile("[a-z_][a-z0-9_]{0,63}");

    /** No {@code select}: the cheap members of the target. */
    record Standard() implements Choice {
    }

    /** {@code select=*}: every member of the target. */
    record Every() implements Choice {
    }

    /**
     * A list of names, each in the grammar of a name, not yet held against
     * the members of the target.
     *
     * @param names the names, each once, in the order the call sent them first
     */
    record Named(List<String> names) implements Choice {

        public Named {
            names = List.copyOf(names);
        }
    }

    /**
     * The selection {@code text} spells; empty where its form is refused:
     * an empty text or one of blanks alone, a text that holds U+0000 or more
     * than {@value #TEXT_MAXIMUM} characters, an empty entry -- two commas in
     * a row, a comma at either end --, {@code *} beside another entry, an
     * entry outside the grammar of a name, which a path ({@code a/b}), a
     * nested option ({@code a($select=b)}) and a namespace ({@code ns.a},
     * {@code ns.*}) are, or more than {@value #NAMES_MAXIMUM} distinct names.
     */
    static Optional<Choice> read(String text) {
        if (text.length() > TEXT_MAXIMUM || text.indexOf('\u0000') >= 0 || text.isBlank()) {
            return Optional.empty();
        }
        String[] entries = text.split(",", -1);
        if (entries.length == 1 && entries[0].strip().equals(EVERY)) {
            return Optional.of(new Every());
        }
        Set<String> names = new LinkedHashSet<>();
        for (String entry : entries) {
            String name = entry.strip();
            if (!NAME.matcher(name).matches()) {
                return Optional.empty();
            }
            names.add(name);
        }
        return names.size() > NAMES_MAXIMUM ? Optional.empty() : Optional.of(new Named(new ArrayList<>(names)));
    }

    /**
     * The members of {@code target} this selection chooses, by the table of
     * the target: its cheap members without {@code select}, every member with
     * {@code *}, the members named with a list. A name that is no member of
     * the target is refused with {@code ARGUMENT_INVALID} naming
     * {@code select.<name>}, every such name of the list in the order sent.
     */
    default Chosen of(QueryModel.Target target) {
        List<String> unknown = unknown(List.of(target)).stream().map(name -> ARGUMENT + "." + name).toList();
        if (!unknown.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, unknown);
        }
        return within(target);
    }

    /**
     * The names of the list that are a member of none of {@code targets}, in
     * the order sent; none without {@code select} and with {@code *}.
     */
    default List<String> unknown(List<QueryModel.Target> targets) {
        if (!(this instanceof Named(List<String> names))) {
            return List.of();
        }
        return names.stream().filter(name -> targets.stream().flatMap(target -> target.members().stream())
            .noneMatch(member -> member.member().equals(name))).toList();
    }

    /**
     * The members of {@code target} this selection chooses, by the table of
     * the target, refusing nothing: its cheap members without {@code select},
     * every member with {@code *}, the members a list names, a name that is
     * no member of the target taking no effect on it. The selection of a
     * relation of {@code expand} chooses so for each kind of object at the
     * other end of its edges, once its names are held against both tables
     * ({@link Expand#reaches}); with a list that names no member of the
     * target, it chooses none and leaves out every one.
     */
    default Chosen within(QueryModel.Target target) {
        List<QueryMember> table = target.members();
        List<QueryMember> chosen = switch (this) {
            case Standard standard -> table.stream().filter(QueryMember::standard).toList();
            case Every every -> table;
            case Named(List<String> names) -> table.stream().filter(member -> names.contains(member.member()))
                .toList();
        };
        return new Chosen(chosen, table.stream().filter(member -> !chosen.contains(member))
            .map(QueryMember::member).toList());
    }

    /**
     * The members a selection chose for a target, in the order of its table,
     * and the names of the members of the table it left out, in that order:
     * formed once for a query from the one table of the target, the same for
     * every object of the page, and decided by the table and the selection
     * alone, never by the values an object carries -- a member chosen without
     * a value is absent from {@code fields} and not named here, a member left
     * out is named here whatever its value. Empty where the selection leaves
     * out none, with {@code *} or a list that names every member. The
     * selection of a relation of {@code expand} forms one for each kind of
     * object at the other end of its edges, once per call
     * ({@link Expand.Reach}).
     *
     * @param members the members chosen, in the order of the table
     * @param omitted the names of the members of the table not chosen, in the order of the table
     */
    record Chosen(List<QueryMember> members, List<String> omitted) {

        public Chosen {
            members = List.copyOf(members);
            omitted = List.copyOf(omitted);
        }

        /** Whether the selection chose {@code member}, so that a page reads what it needs. */
        public boolean has(QueryMember member) {
            return members.contains(member);
        }

        /**
         * The content of {@code fields} of one object: the members chosen, in
         * the order of the table, each with its value in {@code complete}, the
         * complete object; a member without a value there stays absent (C7.2).
         */
        Map<String, Object> shown(Map<String, Object> complete) {
            Map<String, Object> fields = new LinkedHashMap<>();
            for (QueryMember member : members) {
                if (complete.containsKey(member.member())) {
                    fields.put(member.member(), complete.get(member.member()));
                }
            }
            return fields;
        }
    }
}
