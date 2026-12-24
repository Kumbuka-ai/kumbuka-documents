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
 * with a selection of its own and with a filter of its own, within one budget
 * of edges per call ({@link #BUDGET}). It has the form of an OData
 * {@code $expand} restricted to a list of entries separated by the commas
 * outside brackets, each a relation name in the grammar
 * {@code [a-z_][a-z0-9_]{0,63}}, followed where the call wants by one bracket
 * with one, two or three options separated by {@code ;}, each at most once, in
 * any order: {@code levels=n}, {@code n} a digit from 1 to
 * {@value #LEVELS_MAXIMUM}, {@value #LEVELS_STANDARD} where the option is left
 * out; {@code select=<selection>}, the selection in the form of the argument
 * {@code select} ({@link Choice#read}), the standard selection of each kind
 * where the option is left out; and {@code filter=<expression>}, an
 * expression in the grammar of the argument {@code filter}
 * ({@link RelationFilter}), every edge of the relation where the option is
 * left out. A comma inside a bracket separates the names of a selection, not
 * entries. In the value of {@code filter}, a literal in single quotes -- a
 * doubled quote inside it one quote -- is read over, and the round brackets
 * of the expression nest, so that {@code ;}, {@code ,}, {@code (} and
 * {@code )} inside a literal or a bracket of the expression separate neither
 * options nor entries; outside the value of {@code filter}, no bracket stands
 * inside the bracket of an entry. Blanks around the commas, the brackets,
 * {@code ;} and {@code =} are allowed. The list is read here and not by a
 * parser of OData, the expression of {@code filter} by Olingo's parser where
 * it is resolved, and the options are named {@code levels}, {@code select}
 * and {@code filter} without {@code $}, as every argument of the service is.
 * A path, a name with a namespace, {@code *}, a relation named twice, a
 * bracket inside a bracket outside the value of {@code filter} and every
 * other option fall outside that form.
 *
 * <p>The form is decided before the scope is looked at ({@link #read});
 * whether each name is a relation ({@link Relation}), each name of the
 * selection of a relation a member of a document or of a section, and the
 * expression of the filter of a relation resolves, is decided where the names
 * of {@code select} are resolved, after them ({@link #reaches}), because the
 * relations, the members and the fields will depend on the folder once a
 * folder declares its own (REA-0002). The selection and the filter of a
 * relation apply to every object shown under that relation, on every level,
 * never to the objects of the page nor to another relation. An expansion
 * binds no cursor, and changes neither the page, nor its order, nor
 * {@code count}, nor the budget.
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

    /**
     * The option of the filter of an entry, and the segment a refusal path of
     * its expression names it under: {@code expand.<relation>.filter...}.
     */
    public static final String FILTER = RelationFilter.OPTION;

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
     * relations, its depth, its selection, whose names are not yet held
     * against the members, and the expression of its filter, not yet read.
     *
     * @param name   the name as sent, without blanks
     * @param levels the depth, from 1 to {@value #LEVELS_MAXIMUM}
     * @param choice the selection of the objects at the other end of its edges; {@link Choice.Standard} without the
     *               option
     * @param filter the expression of the option {@code filter}, without blanks at either end; empty without the
     *               option
     */
    public record Entry(String name, int levels, Choice choice, Optional<String> filter) {

        /** An entry without the option {@code filter}. */
        public Entry(String name, int levels, Choice choice) {
            this(name, levels, choice, Optional.empty());
        }

        /** An entry without the options {@code select} and {@code filter}. */
        public Entry(String name, int levels) {
            this(name, levels, new Choice.Standard());
        }
    }

    /**
     * A relation the expansion follows, how deep, the members it shows of
     * the objects at the other end of its edges -- of a document, and of a
     * section, each formed once per call from the selection of the relation
     * by the table of its kind ({@link Choice#within}) --, and the filter its
     * edges are shown by.
     *
     * @param relation  the relation
     * @param levels    the depth, from 1 to {@value #LEVELS_MAXIMUM}
     * @param documents the members chosen of a document at the other end of an edge
     * @param sections  the members chosen of a section at the other end of an edge
     * @param filter    the filter of the relation; empty where it shows every edge
     */
    public record Reach(Relation relation, int levels, Choice.Chosen documents, Choice.Chosen sections,
                        Optional<RelationFilter> filter) {

        /** A relation the expansion follows with the standard selection of each kind and no filter. */
        public Reach(Relation relation, int levels) {
            this(relation, levels, new Choice.Standard(), Optional.empty());
        }

        /**
         * A relation the expansion follows with {@code choice}, its names held
         * against both tables already, and {@code filter}.
         */
        Reach(Relation relation, int levels, Choice choice, Optional<RelationFilter> filter) {
            this(relation, levels, choice.within(QueryModel.Target.DOCUMENT), choice.within(QueryModel.Target.SECTION),
                filter);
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
     * opening or opened inside another outside the value of {@code filter},
     * more than {@value #ENTRIES_MAXIMUM} entries, an empty entry -- two commas
     * in a row outside brackets, a comma at either end --, an entry whose name
     * lies outside the grammar of a name, which {@code *}, a path
     * ({@code a/b}) and a namespace ({@code ns.a}) do, a name named twice,
     * text after the closing bracket, and a bracket that holds anything but
     * one, two or three options separated by {@code ;}: an empty bracket or
     * option, another name of an option or one with {@code $} or in capitals,
     * an option named twice, a value of {@code levels} other than a digit from
     * 1 to {@value #LEVELS_MAXIMUM}, a value of {@code select} outside the form
     * of {@link Choice#read}, and a value of {@code filter} that is empty or
     * of blanks alone, holds a literal left open, or a bracket of the
     * expression left open or closed without opening. Whether the expression
     * itself is valid is decided where it is resolved ({@link #reaches}).
     */
    public static Optional<Expand> read(String text) {
        if (text.length() > TEXT_MAXIMUM || text.indexOf('\u0000') >= 0 || text.isBlank()) {
            return Optional.empty();
        }
        Scan scan = new Scan(text);
        List<Entry> entries = new ArrayList<>();
        Set<String> named = new HashSet<>();
        do {
            Optional<Entry> entry = scan.entry();
            if (entry.isEmpty() || !named.add(entry.get().name()) || entries.size() == ENTRIES_MAXIMUM) {
                return Optional.empty();
            }
            entries.add(entry.get());
        } while (scan.comma());
        return Optional.of(new Expand(entries));
    }

    /**
     * One pass over the text of {@code expand}, entry by entry, from left to
     * right; every method answers empty where the text leaves the form.
     */
    private static final class Scan {

        private final String text;
        private int at;

        private Scan(String text) {
            this.text = text;
        }

        /**
         * Takes the comma after an entry and answers true, or answers false at
         * the end of the text.
         */
        private boolean comma() {
            if (at < text.length() && text.charAt(at) == ',') {
                at++;
                return true;
            }
            return false;
        }

        /**
         * The entry that begins here, up to the comma after it or the end of
         * the text, blanks at either end allowed.
         */
        private Optional<Entry> entry() {
            int start = at;
            while (at < text.length() && text.charAt(at) != '(' && text.charAt(at) != ',') {
                if (text.charAt(at) == ')') {
                    return Optional.empty();
                }
                at++;
            }
            String name = text.substring(start, at).strip();
            if (!NAME.matcher(name).matches()) {
                return Optional.empty();
            }
            if (at == text.length() || text.charAt(at) == ',') {
                return Optional.of(new Entry(name, LEVELS_STANDARD));
            }
            at++;
            Optional<Entry> entry = options(name);
            while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
                at++;
            }
            if (at < text.length() && text.charAt(at) != ',') {
                return Optional.empty();
            }
            return entry;
        }

        /**
         * The entry {@code name} with the options that begin here, after its
         * opening bracket, up to and with its closing bracket; empty where an
         * option is empty, unknown, named twice or of a value outside its form.
         */
        private Optional<Entry> options(String name) {
            Options options = new Options();
            while (true) {
                Optional<String> key = key();
                Optional<String> value = key.flatMap(named -> named.equals(FILTER) ? expression() : plain());
                if (value.isEmpty() || !options.take(key.get(), value.get())) {
                    return Optional.empty();
                }
                if (text.charAt(at++) == ')') {
                    return Optional.of(new Entry(name, options.levels.orElse(LEVELS_STANDARD),
                        options.choice.orElse(new Choice.Standard()), options.filter));
                }
            }
        }

        /** The name of the option that begins here, without blanks, and its {@code =} taken. */
        private Optional<String> key() {
            int start = at;
            while (at < text.length() && text.charAt(at) != '=') {
                if ("();,".indexOf(text.charAt(at)) >= 0) {
                    return Optional.empty();
                }
                at++;
            }
            if (at == text.length()) {
                return Optional.empty();
            }
            return Optional.of(text.substring(start, at++).strip());
        }

        /**
         * The value of {@code levels} or {@code select} that begins here,
         * without blanks, up to the {@code ;} or the closing bracket after it,
         * which stays; empty where a bracket opens before or the text ends.
         */
        private Optional<String> plain() {
            int start = at;
            while (at < text.length() && text.charAt(at) != ';' && text.charAt(at) != ')') {
                if (text.charAt(at) == '(') {
                    return Optional.empty();
                }
                at++;
            }
            return at == text.length() ? Optional.empty() : Optional.of(text.substring(start, at).strip());
        }

        /**
         * The expression of {@code filter} that begins here, without blanks,
         * up to the {@code ;} or the closing bracket after it outside its
         * literals and outside every bracket of its own (depth 0), which
         * stays, so that a {@code ;} inside a bracket of the expression
         * separates no options: a quote opens a literal and the next one
         * closes it, so that a doubled quote inside a literal keeps it one;
         * empty where the text ends inside a literal or inside a bracket of
         * the expression, or before the closing bracket of the entry.
         */
        private Optional<String> expression() {
            int start = at;
            int depth = 0;
            boolean quoted = false;
            for (; at < text.length(); at++) {
                char character = text.charAt(at);
                if (character == '\'') {
                    quoted = !quoted;
                } else if (!quoted && character == '(') {
                    depth++;
                } else if (!quoted && character == ')' && depth > 0) {
                    depth--;
                } else if (!quoted && depth == 0 && (character == ')' || character == ';')) {
                    return Optional.of(text.substring(start, at).strip());
                }
            }
            return Optional.empty();
        }
    }

    /** The options of one entry as they are taken, each at most once. */
    private static final class Options {

        private Optional<Integer> levels = Optional.empty();
        private Optional<Choice> choice = Optional.empty();
        private Optional<String> filter = Optional.empty();

        /**
         * Takes the option {@code key} with {@code value}; false where the
         * option is unknown, taken already or of a value outside its form.
         */
        private boolean take(String key, String value) {
            if (key.equals(LEVELS) && levels.isEmpty() && DEPTH.matcher(value).matches()) {
                levels = Optional.of(Integer.parseInt(value));
                return true;
            }
            if (key.equals(SELECT) && choice.isEmpty()) {
                choice = Choice.read(value);
                return choice.isPresent();
            }
            if (key.equals(FILTER) && filter.isEmpty() && !value.isEmpty()) {
                filter = Optional.of(value);
                return true;
            }
            return false;
        }
    }

    /**
     * The relations this expansion follows, in the order of {@link Relation},
     * each with its depth, its selection for each kind of object and its
     * filter. Refused with every defect of the list in one refusal, in the
     * order of the entries sent and, within an entry, first the names of its
     * selection, then its filter: a name that is no relation, naming
     * {@code expand.<name>}, neither its selection nor its filter looked at; a
     * name of the selection of a relation that is a member neither of a
     * document nor of a section ({@link QueryModel.Target#members}), naming
     * {@code expand.<relation>.select.<name>}; and an expression of the filter
     * of a relation that does not resolve or touches a field naming a person
     * ({@link RelationFilter#resolve}), naming the path its refusal names
     * under {@code expand.<relation>.}, with its code. Where any defect is
     * {@code ARGUMENT_INVALID}, the refusal is {@code ARGUMENT_INVALID} and
     * names every defect of that code; else {@code PREDICATE_UNKNOWN}, naming
     * every defect.
     */
    public List<Reach> reaches() {
        List<String> invalid = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        List<Reach> reaches = new ArrayList<>();
        for (Entry entry : entries) {
            Optional<Relation> relation = Relation.named(entry.name());
            if (relation.isEmpty()) {
                invalid.add(ARGUMENT + "." + entry.name());
                continue;
            }
            entry.choice().unknown(BOTH).forEach(name -> invalid.add(ARGUMENT + "." + entry.name() + "." + SELECT
                + "." + name));
            Optional<RelationFilter> filter = Optional.empty();
            if (entry.filter().isPresent()) {
                RelationFilter.Resolution resolution = RelationFilter.resolve(entry.filter().get());
                resolution.refusal().ifPresent(refusal -> (refusal.reason()
                    == DocumentsException.Reason.ARGUMENT_INVALID ? invalid : unknown)
                    .addAll(RelationFilter.under(entry.name(), refusal)));
                filter = resolution.filter();
            }
            reaches.add(new Reach(relation.get(), entry.levels(), entry.choice(), filter));
        }
        if (!invalid.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, invalid);
        }
        if (!unknown.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.PREDICATE_UNKNOWN, unknown);
        }
        reaches.sort(Comparator.comparing(Reach::relation));
        return List.copyOf(reaches);
    }
}
