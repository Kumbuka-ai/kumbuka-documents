/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.Availability;
import ai.kumbuka.documents.domain.DocumentDraft;
import ai.kumbuka.documents.domain.Expand;
import ai.kumbuka.documents.domain.BodyReferences;
import ai.kumbuka.documents.domain.Choice;
import ai.kumbuka.documents.domain.DeclaredTag;
import ai.kumbuka.documents.domain.Derivation;
import ai.kumbuka.documents.domain.DigestCursor;
import ai.kumbuka.documents.domain.DocumentEdit;
import ai.kumbuka.documents.domain.EdgeCursor;
import ai.kumbuka.documents.domain.ExportCursor;
import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.Folders;
import ai.kumbuka.documents.domain.MachineField;
import ai.kumbuka.documents.domain.OutlineCursor;
import ai.kumbuka.documents.domain.PageCursor;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.Projection;
import ai.kumbuka.documents.domain.QueryModel;
import ai.kumbuka.documents.domain.SectionCuration;
import ai.kumbuka.documents.domain.SectionWrite;
import ai.kumbuka.documents.domain.SentValues;
import ai.kumbuka.documents.domain.SortKey;
import ai.kumbuka.documents.domain.TagAttachment;
import ai.kumbuka.documents.domain.TimeRange;
import ai.kumbuka.documents.domain.UnreferencedCursor;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.FilterPosition;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceDeclaration;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * The form checks of a call, once for both adapters (C1.2): the arguments are
 * closed against the declaration -- an argument it does not declare is refused
 * at every depth (C7.8), {@code null} is an absent argument (C7.4) -- and read
 * into their declared form, the parts of an address held against its grammar.
 * Every refusal here is decided before any scope is looked at (C1.3): a missing
 * folder is {@code ARGUMENT_MISSING}, never a default (ADR-0012 C11), and an
 * upper-case part of an address is refused, never folded (REA-0001 S4). The
 * paging arguments of a query and of a digest are decided here too, the
 * cursor's form among them (C1.3, ADR-0049 C4, C16), and the body of a section: its bound in bytes,
 * the Markdown it is held against (REA-0001 S6), and the references it names
 * (REA-0001 S7).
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
    private static final String BODY = "body";
    private static final String ORDER = "order";
    private static final String CONFLICT_TOKEN = "conflict_token";
    private static final String TARGET = "target";
    private static final String PAGE_SIZE = "page_size";
    private static final String AFTER = "after";
    private static final String SORT = "sort";
    private static final String DIRECTION = "direction";
    private static final String FILTER = QueryModel.ARGUMENT;
    private static final String COUNT = "count";
    private static final String SELECT = Choice.ARGUMENT;
    private static final String EXPAND = Expand.ARGUMENT;
    private static final String AVAILABILITY = "availability";
    private static final String VALID_FROM = "valid_from";
    private static final String VALID_UNTIL = "valid_until";
    private static final String TAG = "tag";
    private static final String MODEL = "model";
    private static final String NODE = "node";
    private static final String INPUT_VERSION = "input_version";
    private static final String VALUES = SentValues.ARGUMENT;
    private static final int NANOS_PER_MICRO = 1_000;
    /** The character U+0000, which no text column of PostgreSQL holds. */
    private static final char NUL = '\u0000';
    /** The calls a document address carries, as a refusal on it names them. */
    private static final List<Verb> DOCUMENT_VERBS = List.of(Verb.READ, Verb.EDIT, Verb.TRASH, Verb.TAG_ATTACH,
        Verb.TAG_DETACH, Verb.DERIVE, Verb.RAISE);
    /** The calls a section address carries, as a refusal on it names them. */
    private static final List<Verb> SECTION_VERBS = List.of(Verb.READ, Verb.WRITE, Verb.REMOVE, Verb.CURATE,
        Verb.PROTECT, Verb.TAG_ATTACH, Verb.TAG_DETACH, Verb.DERIVE);
    /** The form of the token of a tag (ADR-0054 C18), the platform's, refused and never folded. */
    private static final Pattern TAG_SPELLING = Pattern.compile(DeclaredTag.SPELLING);
    private static final Pattern KEY = Pattern.compile("[\\x20-\\x7E]{1,255}");
    private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2,3}+(?:-[A-Za-z0-9]{1,8}+)*+");
    private static final int LANGUAGE_MAXIMUM = 35;
    /**
     * The forms of the cursors the service hands out: of a query, a view, the
     * edges, a digest, the query of the unreferenced objects of the
     * attachment store and the listing of the export jobs.
     */
    private static final List<Function<String, ?>> CURSOR_FORMS = List.of(PageCursor::read, OutlineCursor::read,
        EdgeCursor::read, DigestCursor::read, UnreferencedCursor::read, ExportCursor::read);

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
            case WRITE -> write(arguments, fields, caller);
            case REMOVE, PROTECT -> sectionAddressed(arguments, caller);
            case CURATE -> curate(arguments, fields, caller);
            case TRASH -> trash(arguments, caller);
            case TAG_ATTACH, TAG_DETACH -> tagged(arguments, caller);
            case DIGEST -> digest(arguments);
            case DERIVE -> derive(arguments, fields, caller);
            case RAISE -> raise(arguments, caller);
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
        SentValues values = values(arguments);
        String scope = AddressParser.scope(given(arguments, SCOPE));
        String folder = AddressParser.folder(given(arguments, FOLDER));
        String slug = AddressParser.slug(given(arguments, SLUG));
        return Arguments.create(scope, new DocumentDraft(folder, slug, title, purpose, language, values),
            key(arguments));
    }

    /**
     * The arguments of a read: {@code include=meta} and {@code include=refs}
     * on a document and on a section, {@code include=body} on a section alone,
     * {@code include=outline} and {@code include=fulldocument} on a document
     * alone; any other value, and a value on an address that does not take it,
     * is refused with {@code ARGUMENT_INVALID} naming {@code include}. The
     * cursor {@code after} goes with {@code outline}, {@code fulldocument} and
     * {@code refs} alone, else it is refused with {@code ARGUMENT_INVALID}
     * naming {@code after}. With a view it is read as the cursor of a view,
     * else as the cursor of another call of the service ({@link #requireReadable}),
     * which the verb surface refuses as foreign, else it is
     * {@code CURSOR_MALFORMED}. With {@code refs} it is read as the cursor of
     * the edges, else as the cursor of another call of the service, which the
     * verb surface refuses as foreign, else it is {@code CURSOR_MALFORMED}.
     */
    private static Arguments read(Map<String, Object> arguments, Caller caller) {
        required(arguments, ADDRESS, INCLUDE);
        text(arguments, ADDRESS, INCLUDE, AFTER);
        String include = given(arguments, INCLUDE);
        boolean withBody = SurfaceDeclaration.INCLUDE_BODY.equals(include);
        boolean refs = SurfaceDeclaration.INCLUDE_REFS.equals(include);
        Optional<Projection> projection = Projection.spelled(include);
        if (!withBody && !refs && projection.isEmpty() && !SurfaceDeclaration.INCLUDE_META.equals(include)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(INCLUDE));
        }
        AddressParser.Address address = complete(given(arguments, ADDRESS), caller);
        boolean onSection = address.section().isPresent();
        if ((withBody && !onSection) || (projection.isPresent() && onSection)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(INCLUDE));
        }
        Optional<String> after = Optional.ofNullable((String) arguments.get(AFTER));
        if (refs) {
            return Arguments.readRefs(address, new Arguments.Refs(after.map(ArgumentForm::edgeCursor)));
        }
        if (projection.isEmpty()) {
            if (after.isPresent()) {
                throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(AFTER));
            }
            return Arguments.read(address, withBody);
        }
        return Arguments.readPaged(address, new Arguments.Paged(projection.get(), after.map(ArgumentForm::viewCursor)));
    }

    /**
     * The cursor of a view {@code text} spells; a cursor of another call of the
     * service where it spells one, for the verb surface to refuse as foreign;
     * else {@code CURSOR_MALFORMED} naming {@code after}, never the cursor.
     */
    private static Arguments.After viewCursor(String text) {
        try {
            return new Arguments.OwnCursor(OutlineCursor.read(text));
        } catch (IllegalArgumentException notOfAView) {
            requireReadable(text);
            return new Arguments.QueryCursor();
        }
    }

    /**
     * The cursor of the edges {@code text} spells; a cursor of another call of
     * the service where it spells one, for the verb surface to refuse as
     * foreign; else {@code CURSOR_MALFORMED} naming {@code after}, never the
     * cursor.
     */
    private static Arguments.RefsAfter edgeCursor(String text) {
        try {
            return new Arguments.EdgesCursor(EdgeCursor.read(text));
        } catch (IllegalArgumentException notOfTheEdges) {
            requireReadable(text);
            return new Arguments.OtherCursor();
        }
    }

    /**
     * The cursor of the catalogue {@code text} spells; a cursor of another call
     * of the service where it spells one, for the verb surface to refuse as
     * foreign; else {@code CURSOR_MALFORMED} naming {@code after},
     * never the cursor.
     */
    private static Arguments.CatalogueAfter digestCursor(String text) {
        try {
            return new Arguments.CatalogueCursor(DigestCursor.read(text));
        } catch (IllegalArgumentException notOfTheCatalogue) {
            requireReadable(text);
            return new Arguments.ForeignCursor();
        }
    }

    /**
     * Refuses {@code text} with {@code CURSOR_MALFORMED} naming {@code after}
     * where it spells no cursor of this service: of a query, a view, the
     * edges, a digest, the query of the unreferenced objects or the listing of
     * the export jobs.
     */
    static void requireReadable(String text) {
        for (Function<String, ?> form : CURSOR_FORMS) {
            try {
                form.apply(text);
                return;
            } catch (IllegalArgumentException notOfThisForm) {
                // the next form is tried; a text of none is refused below
            }
        }
        throw SurfaceException.offenders(RefusalCode.CURSOR_MALFORMED, List.of(AFTER));
    }

    /**
     * The arguments of an edit. At least one of its fields is sent, or
     * {@code values}: an edit without either, or with every field
     * {@code null} (C7.4) and no {@code values}, is missing its
     * {@code fields}, refused with {@code ARGUMENT_MISSING} naming
     * {@code fields}. {@code values} has the form {@link #values} holds. A
     * field it sends holds its bound, holds no U+0000 and is
     * not blank, since a blank value would remove what stands, and removing is
     * no form of this step (C7.7). The conflict token is not required here: a
     * missing token is the object rule {@code CONFLICT_TOKEN_MISSING}, decided
     * once the document is resolved (C8.7). An order is a list of slugs; that it names
     * every section once is decided against the sections that stand. A
     * section address carries no edit: it is refused with
     * {@code VERB_NOT_CARRIED}, naming the calls it carries, as on REST.
     */
    private static Arguments edit(Map<String, Object> arguments, Map<String, Object> fields, Caller caller) {
        required(arguments, ADDRESS);
        text(arguments, ADDRESS, CONFLICT_TOKEN, IDEMPOTENCY_KEY);
        if (fields.isEmpty() && !arguments.containsKey(VALUES)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, List.of(FIELDS));
        }
        SentValues values = values(arguments);
        Optional<String> title = optionalBounded(fields, TITLE, DocumentDraft.TITLE_MAXIMUM);
        Optional<String> purpose = optionalBounded(fields, PURPOSE, DocumentDraft.PURPOSE_MAXIMUM);
        Optional<String> summary = optionalBounded(fields, SUMMARY, DocumentEdit.SUMMARY_MAXIMUM);
        Optional<List<String>> order = fields.containsKey(ORDER) ? Optional.of(order(fields.get(ORDER)))
            : Optional.empty();
        AddressParser.Address address = complete(given(arguments, ADDRESS), caller);
        if (address.section().isPresent()) {
            throw SurfaceException.accepts(RefusalCode.VERB_NOT_CARRIED, caller.names(SECTION_VERBS));
        }
        return Arguments.edit(address, Optional.ofNullable((String) arguments.get(CONFLICT_TOKEN)),
            new DocumentEdit(title, purpose, summary, order, values), key(arguments));
    }

    /**
     * The member {@code values} of a create, an edit, a write or a raise, in
     * its form, before any scope is looked at and before its tree is copied element by
     * element ({@link #exact}) or fingerprinted -- the MCP adapter has copied
     * the outer map of the arguments flat before, which takes this member
     * over by reference and walks nothing below it: absent,
     * none; else a JSON object of at most {@value SentValues#FIELDS_MAXIMUM}
     * members, else {@code ARGUMENT_INVALID} naming {@code values}; each
     * member's value a scalar or a list of at most
     * {@value SentValues#ELEMENTS_MAXIMUM} scalars, else
     * {@code ARGUMENT_INVALID} naming {@code values.<field>}
     * ({@link SentValues#misshapen}): an object, or a list that holds an
     * object or a list, is no value of any type. The bounds hold against
     * overload. A member sent as {@code null} is kept as such, since
     * on an edit it removes the value of its field. Every JSON number of the
     * tree is handed on as an exact decimal ({@link BigDecimal}): the adapters
     * read a number with a fraction or an exponent as one from its literal,
     * and a whole number is widened to one without loss (DEC-0060 C12). The
     * names and the form of each value against a type are decided against the
     * schema version of the document, after the scope's visibility.
     */
    @SuppressWarnings("unchecked")
    static SentValues values(Map<String, Object> arguments) {
        Object given = arguments.get(VALUES);
        if (given == null) {
            return SentValues.NONE;
        }
        if (!(given instanceof Map<?, ?> members)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(VALUES));
        }
        List<String> misshapen = SentValues.misshapen(members);
        if (!misshapen.isEmpty()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, misshapen);
        }
        Map<String, Optional<Object>> fields = new LinkedHashMap<>();
        ((Map<String, Object>) members).forEach((name, value) ->
            fields.put(name, Optional.ofNullable(value).map(ArgumentForm::exact)));
        return new SentValues(fields);
    }

    /**
     * {@code tree} with every whole number widened to an exact decimal, a
     * decimal kept as it is, and the elements of a list walked, which
     * {@link SentValues#misshapen} has held to scalars; a number of
     * any other kind -- a binary floating point value, which no adapter of the
     * service reads -- is kept as it is, for the type check to refuse.
     */
    private static Object exact(Object tree) {
        return switch (tree) {
            case Integer number -> BigDecimal.valueOf(number);
            case Long number -> BigDecimal.valueOf(number);
            case Short number -> BigDecimal.valueOf(number);
            case BigInteger number -> new BigDecimal(number);
            case List<?> elements -> elements.stream().map(element -> element == null ? null : exact(element))
                .collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
            default -> tree;
        };
    }

    /**
     * The arguments of a write. At least one of its fields is sent, or
     * {@code values}, as for an edit; that a write on a free address sends
     * both its title and its body is decided once the section is looked for
     * (REA-0001 D7). {@code values} has the form {@link #values} holds, as for
     * an edit (REA-0002 S3). A title holds its bound, holds no
     * U+0000 and is not blank. A body is held, in this order, against its
     * bound of 65536 bytes in UTF-8 ({@code BODY_OVERSIZE}), never cut and
     * never split, and against the Markdown a section takes
     * ({@code BODY_MALFORMED}, naming the violation); the guidance of 32 KB refuses nothing. The address names a
     * section: a document address is truncated for a write, as an address
     * that names a scope or a folder is for every call on an object. Then the
     * references the body names are found and checked against the scope of
     * that address ({@code REFERENCE_MALFORMED}, naming the position of the
     * first malformed one), in the same stage as the Markdown, before the
     * scope is looked at.
     */
    private static Arguments write(Map<String, Object> arguments, Map<String, Object> fields, Caller caller) {
        required(arguments, ADDRESS);
        text(arguments, ADDRESS, CONFLICT_TOKEN, IDEMPOTENCY_KEY);
        if (fields.isEmpty() && !arguments.containsKey(VALUES)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, List.of(FIELDS));
        }
        SentValues values = values(arguments);
        Optional<String> title = optionalBounded(fields, TITLE, SectionWrite.TITLE_MAXIMUM);
        Optional<String> body = fields.containsKey(BODY) ? Optional.of(body(fields.get(BODY))) : Optional.empty();
        AddressParser.Address address = section(given(arguments, ADDRESS), caller);
        BodyReferences references = body.map(text -> ReferenceForm.of(text, address.scope(), FIELD + BODY))
            .orElse(BodyReferences.NONE);
        return Arguments.write(address, Optional.ofNullable((String) arguments.get(CONFLICT_TOKEN)),
            new SectionWrite(title, body, references, values), key(arguments));
    }

    /**
     * The arguments of a raise (REA-0002 S4): the address of a document,
     * required; {@code values}, in the form {@link #values} holds, where the
     * call sends it; the conflict token and the idempotency key, texts where
     * sent, the token required by the object rule {@code CONFLICT_TOKEN_MISSING}
     * (C8.7), as for an edit. It names no version and takes no
     * {@code fields}: either is an unknown argument. The address of a section
     * carries no raise, refused with {@code VERB_NOT_CARRIED} naming the calls
     * a section address carries, as for an edit and a trash.
     */
    private static Arguments raise(Map<String, Object> arguments, Caller caller) {
        required(arguments, ADDRESS);
        text(arguments, ADDRESS, CONFLICT_TOKEN, IDEMPOTENCY_KEY);
        SentValues values = values(arguments);
        AddressParser.Address address = complete(given(arguments, ADDRESS), caller);
        if (address.section().isPresent()) {
            throw SurfaceException.accepts(RefusalCode.VERB_NOT_CARRIED, caller.names(SECTION_VERBS));
        }
        return Arguments.raise(address, Optional.ofNullable((String) arguments.get(CONFLICT_TOKEN)), values,
            key(arguments));
    }

    /**
     * The arguments of a remove and of a protect: the address of a section, as
     * for a write. The conflict token is not required here: a missing token is
     * the object rule {@code CONFLICT_TOKEN_MISSING} (C8.7).
     */
    private static Arguments sectionAddressed(Map<String, Object> arguments, Caller caller) {
        required(arguments, ADDRESS);
        text(arguments, ADDRESS, CONFLICT_TOKEN, IDEMPOTENCY_KEY);
        AddressParser.Address address = section(given(arguments, ADDRESS), caller);
        return Arguments.addressed(address, Optional.ofNullable((String) arguments.get(CONFLICT_TOKEN)),
            key(arguments));
    }

    /**
     * The arguments of a curate. At least one of its fields is sent, as for an
     * edit, else {@code ARGUMENT_MISSING} naming {@code fields}; a
     * {@code null} availability is one left out (C7.4), and a {@code null}
     * limit of the window clears it. The availability is one of the values a
     * section stores -- {@code expired}, which a read computes, is none of
     * them --, a limit a time in UTC as the service writes times, at most to
     * the microsecond, within the years 1 to 9999 in UTC ({@link TimeRange});
     * anything else is {@code ARGUMENT_INVALID} naming the field. Where the
     * call sends both limits with a time, the start lies before the end, else
     * {@code ARGUMENT_INVALID} naming both; the window a limit sent alone
     * leaves is decided against the one that stands, by the domain service.
     * The address names a section, as for a write.
     */
    private static Arguments curate(Map<String, Object> arguments, Map<String, Object> fields, Caller caller) {
        required(arguments, ADDRESS);
        text(arguments, ADDRESS, CONFLICT_TOKEN, IDEMPOTENCY_KEY);
        Optional<String> availability = Optional.ofNullable(fields.get(AVAILABILITY)).map(ArgumentForm::availability);
        Optional<SectionCuration.Limit> from = limit(fields, VALID_FROM);
        Optional<SectionCuration.Limit> until = limit(fields, VALID_UNTIL);
        if (availability.isEmpty() && from.isEmpty() && until.isEmpty()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, List.of(FIELDS));
        }
        Optional<Instant> start = from.flatMap(SectionCuration.Limit::at);
        Optional<Instant> end = until.flatMap(SectionCuration.Limit::at);
        if (start.isPresent() && end.isPresent() && !start.get().isBefore(end.get())) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID,
                List.of(FIELD + VALID_FROM, FIELD + VALID_UNTIL));
        }
        AddressParser.Address address = section(given(arguments, ADDRESS), caller);
        return Arguments.curate(address, Optional.ofNullable((String) arguments.get(CONFLICT_TOKEN)),
            new SectionCuration(availability, from, until), key(arguments));
    }

    /**
     * The arguments of a trash: the address of a document. A section address
     * carries no trash: it is refused with {@code VERB_NOT_CARRIED}, naming
     * the calls it carries, as for an edit and as on REST. The conflict token
     * is not required here: a missing token is the object rule
     * {@code CONFLICT_TOKEN_MISSING} (C8.7).
     */
    private static Arguments trash(Map<String, Object> arguments, Caller caller) {
        required(arguments, ADDRESS);
        text(arguments, ADDRESS, CONFLICT_TOKEN, IDEMPOTENCY_KEY);
        AddressParser.Address address = complete(given(arguments, ADDRESS), caller);
        if (address.section().isPresent()) {
            throw SurfaceException.accepts(RefusalCode.VERB_NOT_CARRIED, caller.names(SECTION_VERBS));
        }
        return Arguments.addressed(address, Optional.ofNullable((String) arguments.get(CONFLICT_TOKEN)),
            key(arguments));
    }

    /**
     * The arguments of a tag attach and a tag detach: the address of a
     * document or a section, and the token, both required, and nothing else
     * (ADR-0054 C17) -- a conflict token or an idempotency key is an unknown
     * argument here. The token is a text in the form of the platform's
     * vocabulary (ADR-0054 C18): missing, {@code ARGUMENT_MISSING}; any other
     * form, an upper-case letter among them, {@code ARGUMENT_INVALID}, both
     * naming {@code tag} and never folded. An address that names a scope or a
     * folder is truncated, as for every call on an object.
     */
    private static Arguments tagged(Map<String, Object> arguments, Caller caller) {
        required(arguments, ADDRESS, TAG);
        text(arguments, ADDRESS, TAG);
        String token = given(arguments, TAG);
        if (!TAG_SPELLING.matcher(token).matches()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(TAG));
        }
        return Arguments.tagged(complete(given(arguments, ADDRESS), caller), token);
    }

    /**
     * The arguments of a derive: the address of a document or a section, the
     * fields, the model and the input version required, the node free, and
     * nothing else -- a conflict token or an idempotency key is an unknown
     * argument here, as for a tag attach. {@code fields} names at least one
     * field, else {@code ARGUMENT_MISSING} naming {@code fields}; a member
     * other than the built-in fields has been refused with
     * {@code ARGUMENT_UNKNOWN} by the closing of the fields. A field sent as
     * {@code null} deletes it. A summary is a text of 1 to 1500 characters, not
     * blank, as the summary of an edit; tag suggestions a list of 1 to 20
     * tokens, each in the form of a tag ({@link DeclaredTag#SPELLING}), never
     * folded, kept once each in {@link TagAttachment#BYTE_ORDER}; anything else
     * is {@code ARGUMENT_INVALID} naming the field. The model and the node are
     * texts of 1 to 200 characters, not blank, the input version a whole
     * number from 1; anything else is {@code ARGUMENT_INVALID} naming the
     * argument. A summary, a model and a node that hold U+0000 anywhere are
     * refused the same way ({@link #holds}), the message naming no position.
     * The vocabulary of the scope is not read: a suggestion is a finding and
     * may name a token the scope does not declare. An address that
     * names a scope or a folder is truncated, as for every call on an object.
     */
    private static Arguments derive(Map<String, Object> arguments, Map<String, Object> fields, Caller caller) {
        required(arguments, ADDRESS, FIELDS, MODEL, INPUT_VERSION);
        text(arguments, ADDRESS, MODEL, NODE);
        if (fields.isEmpty()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, List.of(FIELDS));
        }
        Optional<Optional<String>> summary = fields.containsKey(MachineField.SUMMARY)
            ? Optional.of(Optional.ofNullable(fields.get(MachineField.SUMMARY))
                .map(sent -> bounded(fields, MachineField.SUMMARY, MachineField.SUMMARY_MAXIMUM)))
            : Optional.empty();
        Optional<Optional<List<String>>> suggestions = fields.containsKey(MachineField.TAG_SUGGESTIONS)
            ? Optional.of(Optional.ofNullable(fields.get(MachineField.TAG_SUGGESTIONS))
                .map(ArgumentForm::suggestions))
            : Optional.empty();
        String model = provenance(arguments, MODEL);
        Optional<String> node = arguments.containsKey(NODE) ? Optional.of(provenance(arguments, NODE))
            : Optional.empty();
        Object version = arguments.get(INPUT_VERSION);
        if (!(version instanceof Integer || version instanceof Long) || ((Number) version).longValue() < 1) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(INPUT_VERSION));
        }
        return Arguments.derive(complete(given(arguments, ADDRESS), caller),
            Derivation.of(summary, suggestions, model, node, ((Number) version).longValue()));
    }

    /**
     * The tag suggestions of a derive: a list of 1 to 20 tokens, each in the
     * form of a tag, kept once each and in byte order; anything else is
     * refused naming {@code fields.tag_suggestions}.
     */
    private static List<String> suggestions(Object sent) {
        if (!(sent instanceof List<?> tokens) || tokens.isEmpty() || tokens.size() > MachineField.TAG_SUGGESTIONS_MOST
                || !tokens.stream().allMatch(token -> token instanceof String text
                    && TAG_SPELLING.matcher(text).matches())) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID,
                List.of(FIELD + MachineField.TAG_SUGGESTIONS));
        }
        return TagAttachment.inByteOrder(new LinkedHashSet<>(tokens.stream().map(String.class::cast).toList()));
    }

    /**
     * The model or the node of a derive: a text of 1 to 200 characters, not
     * blank and without U+0000 ({@link #holds}), else refused naming it.
     */
    private static String provenance(Map<String, Object> arguments, String name) {
        String text = given(arguments, name);
        if (!holds(text, MachineField.PROVENANCE_MAXIMUM)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(name));
        }
        return text;
    }

    /** The availability a curate stores: one of the stored values, else refused. */
    private static String availability(Object sent) {
        if (!(sent instanceof String value) || !Availability.STORED.contains(value)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(FIELD + AVAILABILITY));
        }
        return value;
    }

    /**
     * The limit {@code name} of the window where the call sends it: {@code null}
     * clears it, a text is a time in UTC, written with {@code Z}, at most to
     * the microsecond, within the years 1 to 9999 in UTC, the range of the
     * service ({@link TimeRange}) as for a time of the filter of a query;
     * anything else is refused naming the field.
     */
    private static Optional<SectionCuration.Limit> limit(Map<String, Object> fields, String name) {
        if (!fields.containsKey(name)) {
            return Optional.empty();
        }
        Object sent = fields.get(name);
        if (sent == null) {
            return Optional.of(new SectionCuration.Limit(Optional.empty()));
        }
        if (sent instanceof String text && text.endsWith("Z")) {
            try {
                Instant at = Instant.parse(text);
                if (at.getNano() % NANOS_PER_MICRO == 0 && TimeRange.holds(at)) {
                    return Optional.of(new SectionCuration.Limit(Optional.of(at)));
                }
            } catch (DateTimeParseException unreadable) {
                // refused below, as every other text outside the form
            }
        }
        throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(FIELD + name));
    }

    /**
     * The address {@code text} spells, of a document or a section: an address
     * that names a scope, or a scope and a folder, is refused with
     * {@code ADDRESS_TRUNCATED}, naming the calls carried there; any other
     * address outside the grammar with {@code ADDRESS_MALFORMED}.
     */
    private static AddressParser.Address complete(String text, Caller caller) {
        Optional<List<Verb>> carried = AddressParser.truncated(text);
        if (carried.isPresent()) {
            throw SurfaceException.accepts(RefusalCode.ADDRESS_TRUNCATED, caller.names(carried.get()));
        }
        return AddressParser.read(text);
    }

    /**
     * The address of a section {@code text} spells: a document address is
     * truncated for a call on a section, refused with {@code ADDRESS_TRUNCATED}
     * naming the calls a document address carries.
     */
    private static AddressParser.Address section(String text, Caller caller) {
        AddressParser.Address address = complete(text, caller);
        if (address.section().isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ADDRESS_TRUNCATED, caller.names(DOCUMENT_VERBS));
        }
        return address;
    }

    /** The body of a section, held against its bound in bytes and then against its Markdown. */
    private static String body(Object sent) {
        if (!(sent instanceof String body)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(FIELD + BODY));
        }
        if (body.getBytes(StandardCharsets.UTF_8).length > SectionWrite.BODY_MAXIMUM) {
            throw SurfaceException.offenders(RefusalCode.BODY_OVERSIZE, List.of(FIELD + BODY));
        }
        MarkdownForm.violation(body).ifPresent(violation -> {
            throw SurfaceException.malformedBody(FIELD + BODY, violation);
        });
        return body;
    }

    /** The order of an edit: a list of slugs, else {@code ARGUMENT_INVALID} naming {@code fields.order}. */
    private static List<String> order(Object sent) {
        if (!(sent instanceof List<?> slugs)
                || !slugs.stream().allMatch(slug -> slug instanceof String text && AddressParser.isSlug(text))) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(FIELD + ORDER));
        }
        return slugs.stream().map(String.class::cast).toList();
    }

    /** The idempotency key, where the call sends one: 1 to 255 printable characters, else refused. */
    private static Optional<String> key(Map<String, Object> arguments) {
        return key(Optional.ofNullable((String) arguments.get(IDEMPOTENCY_KEY)));
    }

    /**
     * The idempotency key {@code key}, where the call sends one: 1 to 255
     * printable characters, else refused with {@code ARGUMENT_INVALID} naming
     * {@code idempotency_key} (C10.4). The calls of the administration surface
     * that take a key hold it here too.
     */
    static Optional<String> key(Optional<String> key) {
        if (key.isPresent() && !KEY.matcher(key.get()).matches()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(IDEMPOTENCY_KEY));
        }
        return key;
    }

    /**
     * The arguments of a query: the scope, the folder and the target required,
     * the folder in the grammar of a selector or {@code *} for every folder of
     * the scope, the target {@code document} or {@code section}, else
     * {@code ARGUMENT_INVALID} naming {@code target}; the page size a whole number
     * from 1 to 200, 50 where the call leaves it out, refused with
     * {@code PAGE_SIZE_REJECTED} and never capped (ADR-0049 C4); the sort one
     * of the declared keys, {@code slug} where the call leaves it out, else
     * {@code SORT_UNDECLARED}, naming {@code sort.values.<name>} for
     * {@code values/<name>}, a sort by a value no listing offers, and
     * {@code sort} otherwise ({@link #sort}); the direction {@code asc} or {@code desc},
     * {@code asc} where left out; {@code count} a truth value, {@code false}
     * where left out, else {@code ARGUMENT_INVALID} naming {@code count}; the
     * filter a text read by the parser against the model of the system fields
     * of the target and the member {@code values} without a field
     * ({@link QueryModel#parseQuery}) -- a filter that names a field under
     * {@code values/} waits for the fields of the folder, which the domain
     * service reads after the scope's visibility --, refused with {@code ARGUMENT_INVALID} naming
     * {@code filter} where it exceeds a bound or the parser does not take its
     * grammar, the message naming the character at which the parser stopped;
     * a filter that holds U+0000 anywhere is refused with
     * {@code ARGUMENT_INVALID} naming {@code filter} before the parser runs,
     * its message naming no position; {@code select} a text in the form of
     * {@link Choice#read}, else {@code ARGUMENT_INVALID} naming
     * {@code select}, the standard selection where the call leaves it out;
     * {@code expand} a text in the form of {@link Expand#read}, else
     * {@code ARGUMENT_INVALID} naming {@code expand}, no expansion where the
     * call leaves it out; and the cursor readable, else
     * {@code CURSOR_MALFORMED}, also where a part of it holds U+0000 or its
     * last time lies outside the years 1 to 9999 in UTC, the range of the
     * service ({@code domain.TimeRange}). A field the
     * model does not know, a literal of the wrong type and a time of the
     * filter outside that range are kept in the filter and refused where its
     * fields are resolved, after the scope's
     * visibility (C1.3), and so are a name of {@code select} that is no
     * member of the target, a name of {@code expand} that is no relation, a
     * name of the selection of a relation that is a member of neither a
     * document nor a section, and the expression of the filter of a relation,
     * whose literals and brackets the form of {@code expand} only reads over.
     */
    private static Arguments query(Map<String, Object> arguments) {
        required(arguments, SCOPE, FOLDER, TARGET);
        text(arguments, SCOPE, FOLDER, TARGET, AFTER, SORT, DIRECTION, FILTER, SELECT, EXPAND);
        String scope = AddressParser.scope(given(arguments, SCOPE));
        String folder = Folders.EVERY.equals(arguments.get(FOLDER)) ? Folders.EVERY
            : AddressParser.folder(given(arguments, FOLDER));
        QueryModel.Target target = QueryModel.Target.spelled(given(arguments, TARGET))
            .orElseThrow(() -> SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(TARGET)));
        int size = pageSize(arguments);
        SortKey sort = sort((String) arguments.getOrDefault(SORT, SortKey.SLUG.value()));
        String direction = (String) arguments.getOrDefault(DIRECTION, PageRequest.DIRECTION_ASCENDING);
        if (!direction.equals(PageRequest.DIRECTION_ASCENDING) && !direction.equals(PageRequest.DIRECTION_DESCENDING)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(DIRECTION));
        }
        if (!(arguments.getOrDefault(COUNT, false) instanceof Boolean count)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(COUNT));
        }
        Optional<Filter> filter = Optional.ofNullable((String) arguments.get(FILTER))
            .map(text -> read(QueryModel.parseQuery(text, target)));
        Choice select = Optional.ofNullable((String) arguments.get(SELECT)).map(ArgumentForm::select)
            .orElseGet(Choice.Standard::new);
        Expand expand = Optional.ofNullable((String) arguments.get(EXPAND)).map(ArgumentForm::expand)
            .orElse(Expand.NONE);
        Optional<PageCursor> after = Optional.ofNullable((String) arguments.get(AFTER)).map(ArgumentForm::cursor);
        return Arguments.query(scope, new Arguments.Query(folder, target, new PageRequest(size, sort,
            direction.equals(PageRequest.DIRECTION_DESCENDING), after), filter, count, select, expand));
    }

    /**
     * The expansion {@code text} spells ({@link Expand#read}), or
     * {@code ARGUMENT_INVALID} naming {@code expand}, never the expansion:
     * the message repeats nothing of the text.
     */
    private static Expand expand(String text) {
        return Expand.read(text)
            .orElseThrow(() -> SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(EXPAND)));
    }

    /**
     * The selection {@code text} spells ({@link Choice#read}), or
     * {@code ARGUMENT_INVALID} naming {@code select}, never the selection:
     * the message repeats nothing of the text.
     */
    private static Choice select(String text) {
        return Choice.read(text)
            .orElseThrow(() -> SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(SELECT)));
    }

    /**
     * The filter {@code text} spells for {@code target}, or
     * {@code ARGUMENT_INVALID} naming {@code filter}, never the filter: where
     * the parser stopped, the message names the character. The form of the
     * filter of the start of an export, which takes the filter of query for
     * the target {@code document} against the system fields alone
     * ({@link QueryModel#parse(String, QueryModel.Target)}): a name under
     * {@code values/} is a field it does not know, since an export reads
     * every folder of a scope.
     */
    static Filter filter(String text, QueryModel.Target target) {
        return read(QueryModel.parse(text, target));
    }

    /**
     * The key {@code value} spells ({@link SortKey#spelled}), or
     * {@code SORT_UNDECLARED}: naming {@code sort.values.<name>} where
     * {@code value} is {@code values/<name>} and {@code <name>} is in the
     * grammar of the name of a field ({@code [a-z][a-z0-9_]{0,62}}) -- a
     * listing offers no sort by the value of a declared field, of a field
     * that is {@code many} least of all (DEC-0060 C9) --, and naming
     * {@code sort} for every other value. Decided without the scope, as every
     * refusal of a paging argument (C1.3), so whether the folder declares the
     * name is not looked at.
     */
    private static SortKey sort(String value) {
        return SortKey.spelled(value).orElseThrow(() -> SurfaceException.offenders(RefusalCode.SORT_UNDECLARED,
            List.of(SortKey.byValue(value).map(name -> SORT + "." + QueryModel.VALUES + "." + name).orElse(SORT))));
    }

    /**
     * The filter {@code reading} holds, or {@code ARGUMENT_INVALID} naming
     * {@code filter}, never the filter: where the parser stopped, the message
     * names the character.
     */
    private static Filter read(QueryModel.Reading reading) {
        return switch (reading) {
            case Filter read -> read;
            case QueryModel.Unreadable(int position) when position > 0 ->
                throw SurfaceException.unreadableFilter(FILTER, FilterPosition.at(position));
            case QueryModel.Unreadable unreadable ->
                throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(FILTER));
        };
    }

    /**
     * The arguments of a digest (REA-0001 S8): the scope required and in its
     * grammar, else {@code ADDRESS_MALFORMED} naming {@code scope}; the page
     * size by the rule of a query ({@link #pageSize}); and the cursor a cursor
     * of the catalogue, or of another call of the service, which the verb
     * surface refuses as foreign, else {@code CURSOR_MALFORMED}. Every other
     * argument -- a sort, a direction, a folder among them -- has been refused
     * with {@code ARGUMENT_UNKNOWN} by the closing of the arguments.
     */
    private static Arguments digest(Map<String, Object> arguments) {
        required(arguments, SCOPE);
        text(arguments, SCOPE, AFTER);
        String scope = AddressParser.scope(given(arguments, SCOPE));
        int size = pageSize(arguments);
        Optional<Arguments.CatalogueAfter> after = Optional.ofNullable((String) arguments.get(AFTER))
            .map(ArgumentForm::digestCursor);
        return Arguments.digest(scope, new Arguments.Catalogued(size, after));
    }

    /**
     * The page size of a query, of a digest, of the query of the
     * unreferenced objects of the attachment store and of the listing of the
     * export jobs, the one rule of all
     * (ADR-0049 C3, C4): a whole number from 1 to 200, 50 where the call
     * leaves it out; anything else -- a text, a fraction, a number out of the
     * bounds -- is refused with {@code PAGE_SIZE_REJECTED} and never capped.
     */
    static int pageSize(Map<String, Object> arguments) {
        Object size = arguments.getOrDefault(PAGE_SIZE, PageRequest.DEFAULT_SIZE);
        if (!(size instanceof Integer number) || number < 1 || number > PageRequest.MAXIMUM_SIZE) {
            throw SurfaceException.offenders(RefusalCode.PAGE_SIZE_REJECTED, List.of(PAGE_SIZE));
        }
        return number;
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

    /**
     * The members of {@code fields}, closed against the declaration;
     * {@code null} is an absent member, but for a member the call clears with
     * it ({@link Verb#clearable}), which keeps its {@code null}.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> fields(Verb verb, Map<String, Object> arguments) {
        Object given = arguments.get(FIELDS);
        if (given == null) {
            return Map.of();
        }
        if (!(given instanceof Map<?, ?> members)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(FIELDS));
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        ((Map<String, Object>) members).forEach((name, value) -> {
            if (value != null || verb.clearable().contains(name)) {
                fields.put(name, value);
            }
        });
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

    /**
     * The text of the field {@code name}: present, a text, and held as
     * {@link #holds} holds it, else {@code ARGUMENT_INVALID} naming
     * {@code fields.<name>}, never the text.
     */
    private static String bounded(Map<String, Object> fields, String name, int maximum) {
        if (!(fields.get(name) instanceof String text) || !holds(text, maximum)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(FIELD + name));
        }
        return text;
    }

    /**
     * Whether {@code text} is not blank, at most {@code maximum} characters
     * long and free of U+0000, which no text column of the store holds: the
     * check of the fields {@link #bounded} reads -- the title, the purpose and
     * the language of a create, the title, the purpose and the summary of an
     * edit, the title of a write, the summary of a derive -- and of the model
     * and the node of a derive ({@link #provenance}), and the title and the
     * purpose of {@code folder_create} ({@link AdministrationForm#folderCreate}).
     * Every other character passes.
     */
    static boolean holds(String text, int maximum) {
        return !text.isBlank() && text.length() <= maximum && text.indexOf(NUL) < 0;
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
