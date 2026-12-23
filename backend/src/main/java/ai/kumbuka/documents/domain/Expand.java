/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The expansion of a query, its argument {@code expand} (REA-0001 S8, A4; the
 * concept of the documents, section 6, "The query surface"): the relations
 * each object of a page follows in the same call, each to a depth of its own,
 * within one budget of edges per call ({@link #BUDGET}). It has the form of
 * an OData {@code $expand} restricted to a list of relation names separated by
 * commas, each name in the grammar {@code [a-z_][a-z0-9_]{0,63}} and each
 * with at most the one option {@code (levels=n)}, {@code n} a digit from 1 to
 * {@value #LEVELS_MAXIMUM}, {@value #LEVELS_STANDARD} where the option is
 * left out; blanks around the commas, the brackets and {@code =} are
 * allowed. It is read here and not by a parser of OData, and the option is
 * named {@code levels} without {@code $}, as every argument of the service is.
 * A path, a name with a namespace, {@code *}, a relation named twice and every
 * other option fall outside that form.
 *
 * <p>The form is decided before the scope is looked at ({@link #read});
 * whether each name is a relation ({@link Relation}) is decided where the
 * names of {@code select} are resolved, after them ({@link #reaches}), because
 * the relations will depend on the folder once a folder declares its own
 * (REA-0002). An expansion binds no cursor, and changes neither the page, nor
 * its order, nor {@code count}.
 *
 * @param entries the entries, each relation name once, in the order the call sent them; empty without
 *                {@code expand}
 */
public record Expand(List<Entry> entries) {

    /** The argument, and the text a refusal path of an unknown name begins with: {@code expand.<name>}. */
    public static final String ARGUMENT = "expand";

    /** The one option of an entry. */
    public static final String LEVELS = "levels";

    /** The most characters {@code expand} holds. */
    public static final int TEXT_MAXIMUM = 2000;

    /** The most entries {@code expand} lists. */
    public static final int ENTRIES_MAXIMUM = 64;

    /** The deepest an entry reaches (REA-0001 A4). */
    public static final int LEVELS_MAXIMUM = 4;

    /** The depth of an entry without the option (REA-0001 A4). */
    public static final int LEVELS_STANDARD = 2;

    /**
     * The most edges one call shows under {@code expanded}, over every object
     * of its page, every relation and every level: an edge carries at most one
     * object, so at most as many objects besides those of the page (REA-0001
     * A4, the object budget, made stricter by counting edges). A constant, no
     * argument.
     */
    public static final int BUDGET = 200;

    /** No {@code expand}: no object carries {@code expanded}. */
    public static final Expand NONE = new Expand(List.of());

    private static final Pattern NAME = Pattern.compile("[a-z_][a-z0-9_]{0,63}");
    private static final Pattern DEPTH = Pattern.compile("[1-" + LEVELS_MAXIMUM + "]");

    public Expand {
        entries = List.copyOf(entries);
    }

    /**
     * One entry of the list: a name in the grammar, not yet held against the
     * relations, and its depth.
     *
     * @param name   the name as sent, without blanks
     * @param levels the depth, from 1 to {@value #LEVELS_MAXIMUM}
     */
    public record Entry(String name, int levels) {
    }

    /**
     * A relation the expansion follows, and how deep.
     *
     * @param relation the relation
     * @param levels   the depth, from 1 to {@value #LEVELS_MAXIMUM}
     */
    public record Reach(Relation relation, int levels) {
    }

    /** Whether the call sent no {@code expand}. */
    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /**
     * The expansion {@code text} spells; empty where its form is refused: an
     * empty text or one of blanks alone, a text that holds U+0000 or more than
     * {@value #TEXT_MAXIMUM} characters, more than {@value #ENTRIES_MAXIMUM}
     * entries, an empty entry -- two commas in a row, a comma at either end
     * --, an entry whose name lies outside the grammar of a name, which
     * {@code *}, a path ({@code a/b}) and a namespace ({@code ns.a}) do, a
     * name named twice, and an entry with an option other than
     * {@code (levels=n)} with {@code n} a digit from 1 to
     * {@value #LEVELS_MAXIMUM}: an empty option, another name or one with
     * {@code $}, two options, another value, an open bracket.
     */
    public static Optional<Expand> read(String text) {
        if (text.length() > TEXT_MAXIMUM || text.indexOf('\u0000') >= 0 || text.isBlank()) {
            return Optional.empty();
        }
        String[] parts = text.split(",", -1);
        if (parts.length > ENTRIES_MAXIMUM) {
            return Optional.empty();
        }
        List<Entry> entries = new ArrayList<>();
        Set<String> named = new HashSet<>();
        for (String part : parts) {
            Optional<Entry> entry = entry(part.strip());
            if (entry.isEmpty() || !named.add(entry.get().name())) {
                return Optional.empty();
            }
            entries.add(entry.get());
        }
        return Optional.of(new Expand(entries));
    }

    /** The entry {@code text} spells, without blanks at either end; empty where it spells none. */
    private static Optional<Entry> entry(String text) {
        int open = text.indexOf('(');
        if (open < 0) {
            return NAME.matcher(text).matches() ? Optional.of(new Entry(text, LEVELS_STANDARD)) : Optional.empty();
        }
        String name = text.substring(0, open).strip();
        if (!NAME.matcher(name).matches() || !text.endsWith(")")) {
            return Optional.empty();
        }
        String[] option = text.substring(open + 1, text.length() - 1).split("=", -1);
        if (option.length != 2 || !option[0].strip().equals(LEVELS) || !DEPTH.matcher(option[1].strip()).matches()) {
            return Optional.empty();
        }
        return Optional.of(new Entry(name, Integer.parseInt(option[1].strip())));
    }

    /**
     * The relations this expansion follows, in the order of {@link Relation},
     * each with its depth. A name that is no relation is refused with
     * {@code ARGUMENT_INVALID} naming {@code expand.<name>}, every such name
     * of the list in the order sent.
     */
    public List<Reach> reaches() {
        List<String> unknown = entries.stream().filter(entry -> Relation.named(entry.name()).isEmpty())
            .map(entry -> ARGUMENT + "." + entry.name()).toList();
        if (!unknown.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, unknown);
        }
        return entries.stream().map(entry -> new Reach(Relation.named(entry.name()).orElseThrow(), entry.levels()))
            .sorted(Comparator.comparing(Reach::relation)).toList();
    }
}
