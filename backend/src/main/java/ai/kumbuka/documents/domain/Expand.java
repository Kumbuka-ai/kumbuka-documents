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
 * each object of a page follows in the same call, each to a depth of its own
 * and with a selection of its own, within one budget of edges per call
 * ({@link #BUDGET}). It has the form of an OData {@code $expand} restricted to
 * a list of entries separated by the commas outside brackets, each a relation
 * name in the grammar {@code [a-z_][a-z0-9_]{0,63}}, followed where the call
 * wants by one bracket with one or two options separated by {@code ;}, each
 * at most once, in either order: {@code levels=n}, {@code n} a digit from 1
 * to {@value #LEVELS_MAXIMUM}, {@value #LEVELS_STANDARD} where the option is
 * left out; and {@code select=<selection>}, the selection in the form of the
 * argument {@code select} ({@link Choice#read}), the standard selection of
 * each kind where the option is left out. A comma inside a bracket separates
 * the names of a selection, not entries. Blanks around the commas, the
 * brackets, {@code ;} and {@code =} are allowed. It is read here and not by a
 * parser of OData, and the options are named {@code levels} and
 * {@code select} without {@code $}, as every argument of the service is. A
 * path, a name with a namespace, {@code *}, a relation named twice, a bracket
 * inside a bracket and every other option fall outside that form;
 * {@code filter} per relation among them.
 *
 * <p>The form is decided before the scope is looked at ({@link #read});
 * whether each name is a relation ({@link Relation}), and each name of the
 * selection of a relation a member of a document or of a section, is decided
 * where the names of {@code select} are resolved, after them
 * ({@link #reaches}), because the relations and the members will depend on the
 * folder once a folder declares its own (REA-0002). The selection of a
 * relation chooses the members of every object shown under that relation, on
 * every level, never those of the objects of the page. An expansion binds no
 * cursor, and changes neither the page, nor its order, nor {@code count}, nor
 * the budget.
 *
 * @param entries the entries, each relation name once, in the order the call sent them; empty without
 *                {@code expand}
 */
public record Expand(List<Entry> entries) {

    /** The argument, and the text a refusal path of an unknown name begins with: {@code expand.<name>}. */
    public static final String ARGUMENT = "expand";

    /** The option of the depth of an entry. */
    public static final String LEVELS = "levels";

    /**
     * The option of the selection of an entry, and the segment a refusal path
     * of an unknown member names it under: {@code expand.<relation>.select.<name>}.
     */
    public static final String SELECT = "select";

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
    private static final List<QueryModel.Target> BOTH = List.of(QueryModel.Target.values());

    public Expand {
        entries = List.copyOf(entries);
    }

    /**
     * One entry of the list: a name in the grammar, not yet held against the
     * relations, its depth and its selection, whose names are not yet held
     * against the members.
     *
     * @param name   the name as sent, without blanks
     * @param levels the depth, from 1 to {@value #LEVELS_MAXIMUM}
     * @param choice the selection of the objects at the other end of its edges; {@link Choice.Standard} without the
     *               option
     */
    public record Entry(String name, int levels, Choice choice) {

        /** An entry without the option {@code select}. */
        public Entry(String name, int levels) {
            this(name, levels, new Choice.Standard());
        }
    }

    /**
     * A relation the expansion follows, how deep, and the members it shows of
     * the objects at the other end of its edges: of a document, and of a
     * section, each formed once per call from the selection of the relation
     * by the table of its kind ({@link Choice#within}).
     *
     * @param relation  the relation
     * @param levels    the depth, from 1 to {@value #LEVELS_MAXIMUM}
     * @param documents the members chosen of a document at the other end of an edge
     * @param sections  the members chosen of a section at the other end of an edge
     */
    public record Reach(Relation relation, int levels, Choice.Chosen documents, Choice.Chosen sections) {

        /** A relation the expansion follows with the standard selection of each kind. */
        public Reach(Relation relation, int levels) {
            this(relation, levels, new Choice.Standard());
        }

        /** A relation the expansion follows with {@code choice}, its names held against both tables already. */
        Reach(Relation relation, int levels, Choice choice) {
            this(relation, levels, choice.within(QueryModel.Target.DOCUMENT), choice.within(QueryModel.Target.SECTION));
        }
    }

    /** Whether the call sent no {@code expand}. */
    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /**
     * The expansion {@code text} spells; empty where its form is refused: an
     * empty text or one of blanks alone, a text that holds U+0000 or more than
     * {@value #TEXT_MAXIMUM} characters, a bracket left open, closed without
     * opening or opened inside another, more than {@value #ENTRIES_MAXIMUM}
     * entries, an empty entry -- two commas in a row outside brackets, a comma
     * at either end --, an entry whose name lies outside the grammar of a name,
     * which {@code *}, a path ({@code a/b}) and a namespace ({@code ns.a}) do,
     * a name named twice, text after the closing bracket, and a bracket that
     * holds anything but one or two options separated by {@code ;}: an empty
     * bracket or option, another name of an option or one with {@code $} or
     * in capitals, an option named twice, a value of {@code levels} other than
     * a digit from 1 to {@value #LEVELS_MAXIMUM}, and a value of
     * {@code select} outside the form of {@link Choice#read}.
     */
    public static Optional<Expand> read(String text) {
        if (text.length() > TEXT_MAXIMUM || text.indexOf('\u0000') >= 0 || text.isBlank()) {
            return Optional.empty();
        }
        Optional<List<String>> parts = parts(text);
        if (parts.isEmpty() || parts.get().size() > ENTRIES_MAXIMUM) {
            return Optional.empty();
        }
        List<Entry> entries = new ArrayList<>();
        Set<String> named = new HashSet<>();
        for (String part : parts.get()) {
            Optional<Entry> entry = entry(part.strip());
            if (entry.isEmpty() || !named.add(entry.get().name())) {
                return Optional.empty();
            }
            entries.add(entry.get());
        }
        return Optional.of(new Expand(entries));
    }

    /**
     * The entries of {@code text}, cut at the commas outside brackets; empty
     * where a bracket is left open, closed without opening or opened inside
     * another.
     */
    private static Optional<List<String>> parts(String text) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == ',' && depth == 0) {
                parts.add(text.substring(start, i));
                start = i + 1;
            }
            if (depth < 0 || depth > 1) {
                return Optional.empty();
            }
        }
        if (depth != 0) {
            return Optional.empty();
        }
        parts.add(text.substring(start));
        return Optional.of(parts);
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
        return options(name, text.substring(open + 1, text.length() - 1));
    }

    /**
     * The entry {@code name} with the options {@code text}, the content of its
     * bracket; empty where an option is empty, unknown, named twice or of a
     * value outside its form.
     */
    private static Optional<Entry> options(String name, String text) {
        Optional<Integer> levels = Optional.empty();
        Optional<Choice> choice = Optional.empty();
        for (String option : text.split(";", -1)) {
            int equals = option.indexOf('=');
            String key = equals < 0 ? "" : option.substring(0, equals).strip();
            String value = equals < 0 ? "" : option.substring(equals + 1).strip();
            if (key.equals(LEVELS) && levels.isEmpty() && DEPTH.matcher(value).matches()) {
                levels = Optional.of(Integer.parseInt(value));
            } else if (key.equals(SELECT) && choice.isEmpty()) {
                choice = Choice.read(value);
                if (choice.isEmpty()) {
                    return Optional.empty();
                }
            } else {
                return Optional.empty();
            }
        }
        return Optional.of(new Entry(name, levels.orElse(LEVELS_STANDARD), choice.orElse(new Choice.Standard())));
    }

    /**
     * The relations this expansion follows, in the order of {@link Relation},
     * each with its depth and its selection for each kind of object. Refused
     * with {@code ARGUMENT_INVALID}, every defect of the list in one refusal,
     * in the order of the entries sent and, within an entry, of the names of
     * its selection: a name that is no relation, naming
     * {@code expand.<name>}, its selection not looked at; and a name of the
     * selection of a relation that is a member neither of a document nor of a
     * section ({@link QueryModel.Target#members}), naming
     * {@code expand.<relation>.select.<name>}.
     */
    public List<Reach> reaches() {
        List<String> refused = new ArrayList<>();
        for (Entry entry : entries) {
            if (Relation.named(entry.name()).isEmpty()) {
                refused.add(ARGUMENT + "." + entry.name());
            } else {
                entry.choice().unknown(BOTH).forEach(name -> refused.add(ARGUMENT + "." + entry.name() + "." + SELECT
                    + "." + name));
            }
        }
        if (!refused.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, refused);
        }
        return entries.stream().map(entry -> new Reach(Relation.named(entry.name()).orElseThrow(), entry.levels(),
            entry.choice())).sorted(Comparator.comparing(Reach::relation)).toList();
    }
}
