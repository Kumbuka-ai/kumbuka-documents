/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.DocumentDraft;
import ai.kumbuka.documents.domain.DocumentEdit;
import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.domain.PageCursor;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.SortKey;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceDeclaration;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The form checks of a call, once for both adapters (C1.2): the arguments are
 * closed against the declaration -- an argument it does not declare is refused
 * at every depth (C7.8), {@code null} is an absent argument (C7.4) -- and read
 * into their declared form, the parts of an address held against its grammar.
 * Every refusal here is decided before any scope is looked at (C1.3): a missing
 * folder is {@code ARGUMENT_MISSING}, never a default (ADR-0012 C11), and an
 * upper-case part of an address is refused, never folded (REA-0001 S4). The
 * paging arguments of a query are decided here too, the cursor's form among
 * them (C1.3, ADR-0049 C4, C16).
 */
public final class ArgumentForm {

    private static final String SCOPE = "scope";
    private static final String FOLDER = "folder";
    private static final String SLUG = "slug";
    private static final String FIELDS = "fields";
    private static final String FIELD = "fields.";
    private static final String IDEMPOTENCY_KEY = "idempotency_key";
    private static final String ADDRESS = "address";
    private static final String INCLUDE = "include";
    private static final String TITLE = "title";
    private static final String PURPOSE = "purpose";
    private static final String LANGUAGE_FIELD = "language";
    private static final String SUMMARY = "summary";
    private static final String CONFLICT_TOKEN = "conflict_token";
    private static final String TARGET = "target";
    private static final String PAGE_SIZE = "page_size";
    private static final String AFTER = "after";
    private static final String SORT = "sort";
    private static final String DIRECTION = "direction";
    private static final Pattern KEY = Pattern.compile("[\\x20-\\x7E]{1,255}");
    private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2,3}+(?:-[A-Za-z0-9]{1,8}+)*+");
    private static final int LANGUAGE_MAXIMUM = 35;

    private ArgumentForm() {
    }

    /** The arguments of {@code verb}, closed and in their declared form. */
    public static Arguments close(Verb verb, Map<String, Object> sent, Caller caller) {
        Map<String, Object> arguments = present(sent);
        if (arguments.keySet().stream().anyMatch(name -> !verb.top().contains(name))) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, verb.top());
        }
        Map<String, Object> fields = fields(verb, arguments);
        return switch (verb) {
            case CREATE -> create(arguments, fields);
            case READ -> read(arguments, caller);
            case EDIT -> edit(arguments, fields, caller);
            case QUERY -> query(arguments);
        };
    }

    private static Arguments create(Map<String, Object> arguments, Map<String, Object> fields) {
        required(arguments, SCOPE, FOLDER, SLUG, FIELDS);
        text(arguments, SCOPE, FOLDER, SLUG, IDEMPOTENCY_KEY);
        List<String> missing = verbFields(fields);
        if (!missing.isEmpty()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, missing);
        }
        String title = bounded(fields, TITLE, DocumentDraft.TITLE_MAXIMUM);
        String purpose = bounded(fields, PURPOSE, DocumentDraft.PURPOSE_MAXIMUM);
        String language = bounded(fields, LANGUAGE_FIELD, LANGUAGE_MAXIMUM);
        if (!LANGUAGE.matcher(language).matches()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(FIELD + LANGUAGE_FIELD));
        }
        String scope = AddressParser.scope(given(arguments, SCOPE));
        String folder = AddressParser.folder(given(arguments, FOLDER));
        String slug = AddressParser.slug(given(arguments, SLUG));
        Optional<String> key = Optional.ofNullable((String) arguments.get(IDEMPOTENCY_KEY));
        if (key.isPresent() && !KEY.matcher(key.get()).matches()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(IDEMPOTENCY_KEY));
        }
        return Arguments.create(scope, new DocumentDraft(folder, slug, title, purpose, language), key);
    }

    private static Arguments read(Map<String, Object> arguments, Caller caller) {
        required(arguments, ADDRESS, INCLUDE);
        text(arguments, ADDRESS, INCLUDE);
        if (!SurfaceDeclaration.INCLUDE_META.equals(arguments.get(INCLUDE))) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(INCLUDE));
        }
        String text = given(arguments, ADDRESS);
        Optional<List<Verb>> carried = AddressParser.truncated(text);
        if (carried.isPresent()) {
            throw SurfaceException.accepts(RefusalCode.ADDRESS_TRUNCATED, caller.names(carried.get()));
        }
        return Arguments.read(AddressParser.read(text));
    }

    /**
     * The arguments of an edit. At least one of its fields is sent: an edit
     * without one, or with every one {@code null} (C7.4), is missing its
     * {@code fields}, refused with {@code ARGUMENT_MISSING} naming
     * {@code fields}. A field it sends holds its bound and is not blank, since
     * a blank value would remove what stands, and removing is no form of this
     * step (C7.7). The conflict token is not required here: a missing token is
     * the object rule {@code CONFLICT_TOKEN_MISSING}, decided once the
     * document is resolved (C8.7).
     */
    private static Arguments edit(Map<String, Object> arguments, Map<String, Object> fields, Caller caller) {
        required(arguments, ADDRESS);
        text(arguments, ADDRESS, CONFLICT_TOKEN, IDEMPOTENCY_KEY);
        if (fields.isEmpty()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, List.of(FIELDS));
        }
        Optional<String> title = optionalBounded(fields, TITLE, DocumentDraft.TITLE_MAXIMUM);
        Optional<String> purpose = optionalBounded(fields, PURPOSE, DocumentDraft.PURPOSE_MAXIMUM);
        Optional<String> summary = optionalBounded(fields, SUMMARY, DocumentEdit.SUMMARY_MAXIMUM);
        String text = given(arguments, ADDRESS);
        Optional<List<Verb>> carried = AddressParser.truncated(text);
        if (carried.isPresent()) {
            throw SurfaceException.accepts(RefusalCode.ADDRESS_TRUNCATED, caller.names(carried.get()));
        }
        Optional<String> key = Optional.ofNullable((String) arguments.get(IDEMPOTENCY_KEY));
        if (key.isPresent() && !KEY.matcher(key.get()).matches()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(IDEMPOTENCY_KEY));
        }
        return Arguments.edit(AddressParser.read(text), Optional.ofNullable((String) arguments.get(CONFLICT_TOKEN)),
            new DocumentEdit(title, purpose, summary), key);
    }

    /**
     * The arguments of a query: the scope, the folder and the target required,
     * the target of its one value; the page size a whole number from 1 to 200,
     * 50 where the call leaves it out, refused with {@code PAGE_SIZE_REJECTED}
     * and never capped (ADR-0049 C4); the sort one of the declared keys,
     * {@code slug} where the call leaves it out, else {@code SORT_UNDECLARED};
     * the direction {@code asc} or {@code desc}, {@code asc} where left out;
     * and the cursor readable, else {@code CURSOR_MALFORMED}.
     */
    private static Arguments query(Map<String, Object> arguments) {
        required(arguments, SCOPE, FOLDER, TARGET);
        text(arguments, SCOPE, FOLDER, TARGET, AFTER, SORT, DIRECTION);
        String scope = AddressParser.scope(given(arguments, SCOPE));
        String folder = AddressParser.folder(given(arguments, FOLDER));
        if (!DocumentService.TARGET_DOCUMENT.equals(arguments.get(TARGET))) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(TARGET));
        }
        Object size = arguments.getOrDefault(PAGE_SIZE, PageRequest.DEFAULT_SIZE);
        if (!(size instanceof Integer number) || number < 1 || number > PageRequest.MAXIMUM_SIZE) {
            throw SurfaceException.offenders(RefusalCode.PAGE_SIZE_REJECTED, List.of(PAGE_SIZE));
        }
        SortKey sort = SortKey.spelled((String) arguments.getOrDefault(SORT, SortKey.SLUG.value()))
            .orElseThrow(() -> SurfaceException.offenders(RefusalCode.SORT_UNDECLARED, List.of(SORT)));
        String direction = (String) arguments.getOrDefault(DIRECTION, PageRequest.DIRECTION_ASCENDING);
        if (!direction.equals(PageRequest.DIRECTION_ASCENDING) && !direction.equals(PageRequest.DIRECTION_DESCENDING)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(DIRECTION));
        }
        Optional<PageCursor> after = Optional.ofNullable((String) arguments.get(AFTER)).map(ArgumentForm::cursor);
        return Arguments.query(scope, folder, new PageRequest(number, sort,
            direction.equals(PageRequest.DIRECTION_DESCENDING), after));
    }

    /** The cursor {@code text} spells, or {@code CURSOR_MALFORMED} naming {@code after}, never the cursor. */
    private static PageCursor cursor(String text) {
        try {
            return PageCursor.read(text);
        } catch (IllegalArgumentException unreadable) {
            throw SurfaceException.offenders(RefusalCode.CURSOR_MALFORMED, List.of(AFTER));
        }
    }

    /** The arguments that carry a value: {@code null} is an absent argument (C7.4). */
    private static Map<String, Object> present(Map<String, Object> sent) {
        Map<String, Object> present = new LinkedHashMap<>();
        sent.forEach((name, value) -> {
            if (value != null) {
                present.put(name, value);
            }
        });
        return present;
    }

    /** The members of {@code fields}, closed against the declaration; {@code null} is an absent member. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> fields(Verb verb, Map<String, Object> arguments) {
        Object given = arguments.get(FIELDS);
        if (given == null) {
            return Map.of();
        }
        if (!(given instanceof Map<?, ?> members)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(FIELDS));
        }
        Map<String, Object> fields = present((Map<String, Object>) members);
        if (fields.keySet().stream().anyMatch(name -> !verb.fields().contains(name))) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN,
                verb.fields().stream().map(name -> FIELD + name).toList());
        }
        return fields;
    }

    /** The members of {@code fields} a create requires and that are missing, as paths. */
    private static List<String> verbFields(Map<String, Object> fields) {
        return Verb.CREATE.fields().stream().filter(name -> !fields.containsKey(name))
            .map(name -> FIELD + name).toList();
    }

    private static void required(Map<String, Object> arguments, String... names) {
        List<String> missing = new ArrayList<>();
        for (String name : names) {
            if (!arguments.containsKey(name)) {
                missing.add(name);
            }
        }
        if (!missing.isEmpty()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, missing);
        }
    }

    private static void text(Map<String, Object> arguments, String... names) {
        for (String name : names) {
            if (arguments.containsKey(name) && !(arguments.get(name) instanceof String)) {
                throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(name));
            }
        }
    }

    /** The text of the field {@code name}: present, a text, not blank, and at most {@code maximum} characters. */
    private static String bounded(Map<String, Object> fields, String name, int maximum) {
        if (!(fields.get(name) instanceof String text) || text.isBlank() || text.length() > maximum) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(FIELD + name));
        }
        return text;
    }

    /** The text of the field {@code name} where the call sends it, held as {@link #bounded} holds it. */
    private static Optional<String> optionalBounded(Map<String, Object> fields, String name, int maximum) {
        return fields.containsKey(name) ? Optional.of(bounded(fields, name, maximum)) : Optional.empty();
    }

    /** A text argument {@link #required} has found present and {@link #text} a text. */
    private static String given(Map<String, Object> arguments, String name) {
        return (String) Objects.requireNonNull(arguments.get(name), name);
    }
}
