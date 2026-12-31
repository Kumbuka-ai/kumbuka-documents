/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.apache.olingo.commons.api.edm.Edm;
import org.apache.olingo.commons.api.edm.EdmComplexType;
import org.apache.olingo.commons.api.edm.EdmElement;
import org.apache.olingo.commons.api.edm.EdmEntityType;
import org.apache.olingo.commons.api.edm.EdmPrimitiveType;
import org.apache.olingo.commons.api.edm.EdmPrimitiveTypeException;
import org.apache.olingo.commons.api.edm.EdmProperty;
import org.apache.olingo.commons.api.edm.EdmType;
import org.apache.olingo.commons.api.edm.constants.EdmTypeKind;
import org.apache.olingo.commons.api.edm.EdmPrimitiveTypeKind;
import org.apache.olingo.commons.api.edm.FullQualifiedName;
import org.apache.olingo.commons.api.edm.provider.CsdlAbstractEdmProvider;
import org.apache.olingo.commons.api.edm.provider.CsdlComplexType;
import org.apache.olingo.commons.api.edm.provider.CsdlEntityContainer;
import org.apache.olingo.commons.api.edm.provider.CsdlEntityContainerInfo;
import org.apache.olingo.commons.api.edm.provider.CsdlEntitySet;
import org.apache.olingo.commons.api.edm.provider.CsdlEntityType;
import org.apache.olingo.commons.api.edm.provider.CsdlNavigationProperty;
import org.apache.olingo.commons.api.edm.provider.CsdlProperty;
import org.apache.olingo.commons.api.edm.provider.CsdlPropertyRef;
import org.apache.olingo.commons.api.edm.provider.CsdlSchema;
import org.apache.olingo.commons.core.edm.EdmComplexTypeImpl;
import org.apache.olingo.commons.core.edm.EdmEntityTypeImpl;
import org.apache.olingo.commons.core.edm.EdmPropertyImpl;
import org.apache.olingo.commons.core.edm.EdmProviderImpl;
import org.apache.olingo.server.api.OData;
import org.apache.olingo.server.api.ODataLibraryException;
import org.apache.olingo.server.api.uri.UriResource;
import org.apache.olingo.server.api.uri.UriResourceLambdaAll;
import org.apache.olingo.server.api.uri.UriResourceLambdaAny;
import org.apache.olingo.server.api.uri.queryoption.expression.Binary;
import org.apache.olingo.server.api.uri.queryoption.expression.BinaryOperatorKind;
import org.apache.olingo.server.api.uri.queryoption.expression.Expression;
import org.apache.olingo.server.api.uri.queryoption.expression.Literal;
import org.apache.olingo.server.api.uri.queryoption.expression.Member;
import org.apache.olingo.server.api.uri.queryoption.expression.Method;
import org.apache.olingo.server.api.uri.queryoption.expression.Unary;
import org.apache.olingo.server.core.uri.parser.FilterParser;
import org.apache.olingo.server.core.uri.parser.UriParserException;
import org.apache.olingo.server.core.uri.parser.UriParserSemanticException;
import org.apache.olingo.server.core.uri.parser.UriTokenizer;
import org.apache.olingo.server.core.uri.validator.UriValidationException;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The model the filter of {@code query} is read against (REA-0001 S8; the
 * concept of the documents, section 6, "The query surface"): the fixed entity
 * model of the system fields of a document ({@link Field}) and of a section
 * ({@link SectionField}), each named as the member the caller reads it under
 * in an answer (C7.6), its kind, whether it may be absent, and whether it
 * names a person ({@link Property#actor}); and, for {@code query} alone, the
 * member {@value #VALUES} of both types, which holds the declared fields of
 * the folder queried ({@link QueryField}), each a property of the type it
 * compares as ({@link #edmType}) and a collection where it is {@code many}
 * (DEC-0060 C9). The model of a section carries the
 * navigation property {@code document}, of the type of the document, so that
 * a filter of the target {@code section} reaches every field of its document
 * as {@code document/<field>}; the type of the document is the one the target
 * {@code document} reads, not a copy of it. The filter is an
 * OData 4.01 {@code $filter} expression, read by the expression parser of
 * Apache Olingo against the type of its target ({@link #parse}); nothing here
 * parses by hand, and only the parser is used -- no OData endpoint, no OData
 * answer, no {@code $metadata}.
 *
 * <p>The parser reads the grammar and resolves the names in one pass. What it
 * refuses as grammar is a form defect of the call ({@link Unreadable},
 * decided before the scope is looked at); what it refuses as a name or a type
 * -- a field the model does not know, a literal of the wrong type -- is kept in
 * the {@link Filter} as its refusal and raised only where the fields are
 * resolved, after the scope's visibility and the cursor (C1.3), because the
 * declared fields depend on the folder (REA-0002): the filter of
 * {@code query} is read first without them ({@link #parseQuery}), and where
 * it names one it is read again against the fields of the folder
 * ({@link #parse(String, Target, List)}). The filter of a relation of
 * {@code expand} and of the export is read against the system fields alone
 * ({@link #parse(String, Target)}).
 * A type the parser refuses before it has read the whole text -- {@code
 * title eq} with nothing after it, which the parser reads as a member of the
 * wrong type -- is a grammar defect at the character it stopped at, and so is
 * an operand the parser throws on instead of refusing it ({@code null in
 * ('a')}, see {@link #parse}).
 * The bounds of a filter ({@link #TEXT_MAXIMUM}, {@link #BRACKETS_MAXIMUM},
 * {@link #COMPARISONS_MAXIMUM}, {@link #OPERATORS_MAXIMUM},
 * {@link #NESTING_MAXIMUM}, {@link #LIST_MAXIMUM}) are provisional, as the
 * values of the annex table A4 are, until a measurement confirms them. The
 * parser calls itself at most once per opening bracket, for the right operand
 * of {@code eq} and {@code ne}, and after {@code in} without a bracket; it reads
 * {@code and}, {@code or}, {@code gt}, {@code ge}, {@code lt}, {@code le},
 * {@code add}, {@code sub}, {@code mul}, {@code div} and {@code mod} in
 * loops, but each of them makes the tree it builds one level deeper, and the
 * walks of this service over the tree recurse through every level. It keeps
 * no grouping bracket in its tree, so a bound measured on the tree alone
 * comes after the depth of the parser's own recursion. Therefore the length
 * and the brackets held open at once are counted on the text before the
 * parser runs (a count that reads no grammar and skips text literals and
 * nothing else), and the operators are counted by the tokenizer the parser
 * reads with, while it reads: the comparison operators up to
 * {@link #COMPARISONS_MAXIMUM}, every other operator up to
 * {@link #OPERATORS_MAXIMUM}, beyond which the tokenizer hands out no token
 * and the parser ends. The bounds on the tree are measured after. A JSON
 * literal and a literal of geography or geometry, which the service does not
 * carry and the tokenizer would read by descending into them, are never
 * offered to the parser, so the single quote stays the one bound of a text
 * literal.
 */
public final class QueryModel {

    /** The most characters a filter holds. */
    public static final int TEXT_MAXIMUM = 2000;

    /** The most comparisons a filter holds: every comparison, {@code in} and text function, in a lambda too. */
    public static final int COMPARISONS_MAXIMUM = 32;

    /** The deepest nesting of a filter ({@link #nesting}). */
    public static final int NESTING_MAXIMUM = 8;

    /** The most values in the list after {@code in}. */
    public static final int LIST_MAXIMUM = 50;

    /**
     * The most brackets a filter holds open at once, round, square and curly
     * together, outside its text literals ({@link #depth}): counted on the
     * text before the parser runs, which calls itself at most once per opening
     * bracket; the operators, of which each makes the tree one level deeper,
     * are counted while it reads.
     */
    public static final int BRACKETS_MAXIMUM = 32;

    /**
     * The most operators beside the comparisons a filter holds -- {@code and},
     * {@code or}, {@code not}, the sign, {@code add}, {@code sub},
     * {@code mul}, {@code div} and {@code mod} together --, counted while the
     * parser reads, as {@link #COMPARISONS_MAXIMUM} bounds the comparison
     * operators there: 32 comparisons need 31 links and at most 32
     * {@code not}.
     */
    public static final int OPERATORS_MAXIMUM = 64;

    /** The text a refusal path of the filter begins with: {@code filter}, and {@code filter.<field>} for a field. */
    public static final String ARGUMENT = "filter";

    /**
     * The navigation property of a section to its document, and the segment a
     * refusal names a field of it under; the target {@code document} is
     * spelled the same.
     */
    public static final String DOCUMENT_NAVIGATION = "document";

    /**
     * The member under which the filter of {@code query} names the values of
     * the declared fields of the folder ({@code values/<field>}), and the
     * segment a refusal names such a field under: {@code filter.values.<field>},
     * {@code filter.document.values.<field>}.
     */
    public static final String VALUES = "values";

    private static final String NAMESPACE = "documents";
    private static final FullQualifiedName DOCUMENT_TYPE = new FullQualifiedName(NAMESPACE, "Document");
    private static final FullQualifiedName SECTION_TYPE = new FullQualifiedName(NAMESPACE, "Section");
    private static final FullQualifiedName VALUES_TYPE = new FullQualifiedName(NAMESPACE, "Values");
    private static final String SLUG_MEMBER = "slug";
    private static final String TITLE_MEMBER = "title";
    private static final String EXISTENCE_MEMBER = "existence";
    private static final String VERSION_MEMBER = "version";
    private static final String TAGS_MEMBER = "tags";
    private static final String CREATOR_MEMBER = "creator";
    private static final String CONTRIBUTOR_MEMBER = "contributor";
    private static final String CONTAINER = "Container";
    private static final String DOCUMENTS = "Documents";
    private static final String SECTIONS = "Sections";
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_]\\w{0,127}");
    private static final String UNRESOLVED = "unresolved";
    /**
     * The most readings of the grammar of one filter ({@link #grammar}): each
     * adds a name or makes one a collection, and a filter within its bounds
     * holds fewer names than this.
     */
    private static final int GRAMMAR_ROUNDS = 256;
    /** What the fingerprint of a filter whose fields wait for the folder is taken over: never a form of the parser. */
    private static final String SENT = "sent<";
    /** The character U+0000, which no text column of PostgreSQL holds and so no filter compares. */
    private static final char NUL = '\u0000';

    /** The kind of the value of a field. */
    public enum Kind {
        /** A text, compared as stored, upper and lower case apart. */
        TEXT,
        /** A time with its zone. */
        TIME,
        /** A whole number. */
        WHOLE,
        /** A collection of the tokens of tags. */
        TOKENS,
        /** A truth value, compared with {@code eq} and {@code ne} alone. */
        TRUTH,
        /**
         * The state of the machine-maintained summary of an object
         * ({@link SummaryState}), a text compared with {@code eq}, {@code ne}
         * and {@code in} alone.
         */
        STATE
    }

    /** The kind of object a query lists, as {@code target} spells it (REA-0001 S8). */
    public enum Target {
        /** The documents of the folder. */
        DOCUMENT(DOCUMENT_NAVIGATION),
        /** The sections of the documents of the folder. */
        SECTION("section");

        private final String value;

        Target(String value) {
            this.value = value;
        }

        /** The target as the declaration and a caller spell it. */
        public String value() {
            return value;
        }

        /**
         * The table of the members of the objects of this target, in the
         * fixed order of the complete object: what a query shows, selects
         * and refuses in {@code select} is read from it ({@link Choice}).
         */
        public List<QueryMember> members() {
            return switch (this) {
                case DOCUMENT -> List.<QueryMember>of(DocumentMember.values());
                case SECTION -> List.<QueryMember>of(SectionMember.values());
            };
        }

        /** Every target, as spelled, in the order of the declaration. */
        public static List<String> spellings() {
            return Arrays.stream(values()).map(Target::value).toList();
        }

        /** The target spelled {@code value}, where there is one. */
        public static Optional<Target> spelled(String value) {
            return Arrays.stream(values()).filter(target -> target.value.equals(value)).findFirst();
        }
    }

    /**
     * A field of the model: of a document ({@link Field}) or of a section
     * ({@link SectionField}).
     */
    public sealed interface Property permits Field, SectionField {

        /** The name of the field, as the caller reads the member in an answer and writes it in a filter. */
        String member();

        /** The attribute of the entity the field reads; the one place a filter names a column. */
        String attribute();

        Kind kind();

        /** Whether an object may lack the field, so that {@code eq null} and {@code ne null} apply to it. */
        boolean absent();

        /**
         * Whether the field names a person, so that a count over a filter that
         * touches it would be a figure per person (the concept of the
         * documents, section 6, "No figure per person").
         */
        boolean actor();
    }

    /**
     * The fields of a document a filter takes, each named as the member the
     * caller reads it under (C7.6), with the attribute of the entity it reads;
     * with the target {@code section} each under {@code document/<field>}.
     */
    public enum Field implements Property {
        SLUG(SLUG_MEMBER, SLUG_MEMBER, Kind.TEXT, false, false),
        TITLE(TITLE_MEMBER, TITLE_MEMBER, Kind.TEXT, false, false),
        PURPOSE("purpose", "purpose", Kind.TEXT, false, false),
        LANGUAGE("language", "language", Kind.TEXT, false, false),
        /** The summary an edit writes, never a derived one. */
        SUMMARY("summary", "summary", Kind.TEXT, true, false),
        EXISTENCE(EXISTENCE_MEMBER, EXISTENCE_MEMBER, Kind.TEXT, false, false),
        /** Who moved the document into the trash: a field that names a person. */
        TRASHED_BY("trashed_by", "trashedBy", Kind.TEXT, true, true),
        TRASHED_AT("trashed_at", "trashedAt", Kind.TIME, true, false),
        CREATED_AT("created_at", "createdAt", Kind.TIME, false, false),
        UPDATED_AT("updated_at", "updatedAt", Kind.TIME, false, false),
        /** Who laid the document down: a field that names a person, absent where it was laid down before V7. */
        CREATOR(CREATOR_MEMBER, CREATOR_MEMBER, Kind.TEXT, true, true),
        /**
         * Who made the last change of this service that set {@code updated_at} ({@link Document}): a field
         * that names a person, absent before V7.
         */
        CONTRIBUTOR(CONTRIBUTOR_MEMBER, CONTRIBUTOR_MEMBER, Kind.TEXT, true, true),
        VERSION(VERSION_MEMBER, VERSION_MEMBER, Kind.WHOLE, false, false),
        /** The folder of the document, of use with the folder {@code *}. */
        FOLDER("folder", "folder", Kind.TEXT, false, false),
        /** The tokens attached to the document, read in the relation of the tags. */
        TAGS(TAGS_MEMBER, TAGS_MEMBER, Kind.TOKENS, false, false),
        /**
         * The state of the machine-maintained summary of the document, read in
         * the relation of the machine fields; never the summary an edit writes.
         */
        DERIVED_SUMMARY_STATE(SummaryState.MEMBER, "id", Kind.STATE, false, false);

        private final String member;
        private final String attribute;
        private final Kind kind;
        private final boolean absent;
        private final boolean actor;

        Field(String member, String attribute, Kind kind, boolean absent, boolean actor) {
            this.member = member;
            this.attribute = attribute;
            this.kind = kind;
            this.absent = absent;
            this.actor = actor;
        }

        @Override
        public String member() {
            return member;
        }

        @Override
        public String attribute() {
            return attribute;
        }

        @Override
        public Kind kind() {
            return kind;
        }

        @Override
        public boolean absent() {
            return absent;
        }

        @Override
        public boolean actor() {
            return actor;
        }

        /** The path a refusal names the field by: {@code filter.<field>}. */
        public String offender() {
            return ARGUMENT + "." + member;
        }

        /** The field named {@code member}, where the model has one. */
        public static Optional<Field> named(String member) {
            return Arrays.stream(values()).filter(field -> field.member.equals(member)).findFirst();
        }
    }

    /**
     * The fields of a section a filter of the target {@code section} takes,
     * each named as the member the caller reads it under in the object of a
     * section (C7.6), with the attribute of the entity it reads. Its
     * {@code availability} and {@code existence} are compared as a read shows
     * them, not as they are stored: {@code expired} computed from the validity
     * window ({@link Availability}), and {@code trashed} where the document
     * lies in the trash (REA-0001 A5); its {@code size} is the size of the
     * body in bytes of UTF-8, as the store counts it. Its {@code tags} are the
     * tokens attached to the section itself, never those of its document
     * (ADR-0054). No field reads the text of the body. Its {@code creator} and
     * {@code contributor} name a person, as {@code trashed_by} of the document
     * does; they are those of the section itself, and those of its document
     * are {@code document/creator} and {@code document/contributor}.
     */
    public enum SectionField implements Property {
        SLUG(SLUG_MEMBER, SLUG_MEMBER, Kind.TEXT, false, false),
        TITLE(TITLE_MEMBER, TITLE_MEMBER, Kind.TEXT, false, false),
        ORDINAL("ordinal", "ordinal", Kind.WHOLE, false, false),
        /** The size of the body in bytes of UTF-8, counted by the store. */
        SIZE("size", "body", Kind.WHOLE, false, false),
        LANGUAGE_EFFECTIVE("language_effective", "languageEffective", Kind.TEXT, false, false),
        /** The availability a read shows: as stored, or {@code expired}. */
        AVAILABILITY("availability", "availability", Kind.TEXT, false, false),
        VALID_FROM("valid_from", "validFrom", Kind.TIME, true, false),
        VALID_UNTIL("valid_until", "validUntil", Kind.TIME, true, false),
        PROTECTED("protected", "guarded", Kind.TRUTH, false, false),
        /** The existence a read shows: {@code trashed} where the document lies in the trash, else as stored. */
        EXISTENCE(EXISTENCE_MEMBER, EXISTENCE_MEMBER, Kind.TEXT, false, false),
        VERSION(VERSION_MEMBER, VERSION_MEMBER, Kind.WHOLE, false, false),
        CREATED_AT("created_at", "createdAt", Kind.TIME, false, false),
        UPDATED_AT("updated_at", "updatedAt", Kind.TIME, false, false),
        /** Who laid the section down: a field that names a person, absent where it was laid down before V7. */
        CREATOR(CREATOR_MEMBER, CREATOR_MEMBER, Kind.TEXT, true, true),
        /**
         * Who made the last change of this service that set {@code updated_at} ({@link Section}): a field
         * that names a person, absent before V7.
         */
        CONTRIBUTOR(CONTRIBUTOR_MEMBER, CONTRIBUTOR_MEMBER, Kind.TEXT, true, true),
        /** The tokens attached to the section itself, read in the relation of the tags. */
        TAGS(TAGS_MEMBER, TAGS_MEMBER, Kind.TOKENS, false, false),
        /** The state of the machine-maintained summary of the section, read in the relation of the machine fields. */
        DERIVED_SUMMARY_STATE(SummaryState.MEMBER, "id", Kind.STATE, false, false);

        private final String member;
        private final String attribute;
        private final Kind kind;
        private final boolean absent;
        private final boolean actor;

        SectionField(String member, String attribute, Kind kind, boolean absent, boolean actor) {
            this.member = member;
            this.attribute = attribute;
            this.kind = kind;
            this.absent = absent;
            this.actor = actor;
        }

        @Override
        public String member() {
            return member;
        }

        @Override
        public String attribute() {
            return attribute;
        }

        @Override
        public Kind kind() {
            return kind;
        }

        @Override
        public boolean absent() {
            return absent;
        }

        @Override
        public boolean actor() {
            return actor;
        }

        /** The field named {@code member}, where the model of a section has one. */
        public static Optional<SectionField> named(String member) {
            return Arrays.stream(values()).filter(field -> field.member.equals(member)).findFirst();
        }
    }

    /** What {@link #parse} reads from a text: a {@link Filter}, or an {@link Unreadable} text. */
    public sealed interface Reading permits Filter, Unreadable {
    }

    /**
     * A filter whose grammar the parser does not take, or which exceeds a
     * bound: a form defect of the call, refused before the scope is looked
     * at.
     *
     * @param position the character, counted from 1, at which the parser stopped; 0 where the filter exceeds a
     *                 bound and no position applies
     */
    public record Unreadable(int position) implements Reading {
    }

    private QueryModel() {
    }

    /** The filter {@code text} spells for the target {@code document}: {@link #parse(String, Target)}. */
    public static Reading parse(String text) {
        return parse(text, Target.DOCUMENT);
    }

    /**
     * The filter {@code text} spells, read by Olingo's expression parser
     * against the type of {@code target} -- the document, or the section with
     * its document under {@code document} -- with the system fields alone,
     * the model of the filter of a relation of {@code expand} and of the
     * export, which list objects of every folder and so know no declared
     * field: a name under {@code values/} is a field the model does not know,
     * as it was before the values were filtered. {@link Unreadable} where the
     * text is longer than {@value #TEXT_MAXIMUM} characters or holds more than
     * {@value #BRACKETS_MAXIMUM} brackets open at once -- both decided before
     * the parser runs --, holds the character U+0000, which the database
     * cannot hold, wherever it stands -- decided before the parser runs as
     * well, without a position --, holds more than {@value #COMPARISONS_MAXIMUM}
     * comparison operators or {@value #OPERATORS_MAXIMUM} other operators --
     * both counted by the tokenizer while the parser reads, which stops it --,
     * is not in the
     * grammar of a {@code $filter} expression, holds an operand the parser
     * throws on, or exceeds a bound of the filter.
     */
    public static Reading parse(String text, Target target) {
        return read(text, target, Optional.empty());
    }

    /**
     * The filter of {@code query} {@code text} spells for {@code target},
     * read before the scope is looked at and so before the folder is known:
     * against the system fields of {@link #parse(String, Target)} and the
     * member {@value #VALUES}, which holds no field yet. Where the parser
     * stops first at a name under {@code values/} -- or, for the target
     * {@code section}, under {@code document/values/} --, the whole text is
     * read once more for its grammar alone ({@link #grammar}), which refuses
     * here, with its position, every defect of the grammar wherever it stands
     * and nothing a declaration of the folder would take; a text it takes
     * waits for the fields of the folder ({@link Filter#deferred}): it is read
     * again where the fields are resolved ({@link Filter#against}), and its fingerprint, which the cursor binds
     * before the scope is looked at (C1.3, C9.1), is taken over a fixed prefix and the text as
     * sent, so that two such filters that differ in a field or a literal
     * have two, and none equals the fingerprint of a form the parser
     * delivered. Every filter that names no value is decided here as before.
     */
    public static Reading parseQuery(String text, Target target) {
        Reading reading = read(text, target, Optional.of(List.of()));
        if (reading instanceof Filter filter && filter.refusal().filter(QueryModel::waitsForFields).isPresent()) {
            Optional<Unreadable> grammar = grammar(text, target);
            if (grammar.isPresent()) {
                return grammar.get();
            }
            return Filter.deferred(text, target, fingerprint(SENT + text));
        }
        return reading;
    }

    /**
     * The grammar of the whole of {@code text}, which names a field under
     * {@code values/}, read before the scope is looked at and without the
     * fields of any folder: {@link Unreadable} where the parser does not take
     * the text whatever the folder declares, else empty. The parser reads it
     * against the system fields and a member {@value #VALUES} that holds every
     * name the text spells under {@code values/} or {@code document/values/},
     * each of a type every comparison, function and list takes
     * ({@link AnyType}); a name the parser meets unknown under
     * {@code values/} is added, and one it meets followed by a slash -- a
     * lambda or {@code $count} -- is made a collection, and the text read
     * again, until the parser takes it or stops on what no declaration
     * changes. So the reading refuses only what no declaration of the folder
     * would take: a defect of the grammar anywhere in the text, a bound, and,
     * before its end, a type the parser refuses on a system field or a name
     * used both as a collection and as a single value, as a filter without
     * values is refused; a type of a declared field, an operator it does not
     * take and an unknown name are decided where the fields are resolved
     * ({@link Filter#against}, {@code repository.FilterClause}). A system
     * field the model does not know is added in the same way, so that the
     * parser reads on past it; it is refused where the fields are resolved.
     * The readings are at most {@value #GRAMMAR_ROUNDS}, more than a filter
     * within its bounds needs; a text that needed more would wait for the
     * fields unrefused here.
     */
    private static Optional<Unreadable> grammar(String text, Target target) {
        Map<String, Boolean> names = new java.util.LinkedHashMap<>();
        Map<String, Boolean> others = new java.util.LinkedHashMap<>();
        Round round = Round.REREAD;
        for (int count = 0; count < GRAMMAR_ROUNDS && round.again(); count++) {
            round = grammarRound(text, target, names, others);
        }
        return round.unreadable();
    }

    /**
     * One reading of the grammar ({@link #grammar}): read again where it
     * added a name or made one a collection, else what it decided.
     *
     * @param again      whether the text is to be read again with the names as they now stand
     * @param unreadable the refusal of the grammar, where the reading decided one
     */
    private record Round(boolean again, Optional<Unreadable> unreadable) {

        static final Round REREAD = new Round(true, Optional.empty());
        static final Round TAKEN = new Round(false, Optional.empty());

        static Round refused(Unreadable unreadable) {
            return new Round(false, Optional.of(unreadable));
        }
    }

    private static Round grammarRound(String text, Target target, Map<String, Boolean> names,
                                      Map<String, Boolean> others) {
        Edm edm = new GrammarEdm(new Provider(Optional.of(List.of())), names, others);
        Tracking tokenizer = new Tracking(text);
        try {
            Expression expression = new FilterParser(edm, OData.newInstance())
                .parse(tokenizer, edm.getEntityType(type(target)), null, Map.of()).getExpression();
            if (tokenizer.exceeded() || comparisons(expression) > COMPARISONS_MAXIMUM
                    || nesting(expression) > NESTING_MAXIMUM || longestList(expression) > LIST_MAXIMUM) {
                return Round.refused(new Unreadable(0));
            }
            return tokenizer.next(UriTokenizer.TokenKind.EOF) ? Round.TAKEN
                : Round.refused(new Unreadable(tokenizer.stop()));
        } catch (UriParserSemanticException unresolved) {
            return unresolved(unresolved, tokenizer, target, names, others);
        } catch (UriParserException | UriValidationException
                 // The same three measured types as in read, for the same operands.
                 | NullPointerException | IllegalArgumentException | ClassCastException unreadable) {
            return untaken(tokenizer, names, others);
        }
    }

    /**
     * A reading of the grammar the parser stopped on a name or a type: a name
     * unknown under {@code values/} or outside it is added; a type before the
     * end of the text is refused, as on a filter without values; anything
     * else waits for the fields.
     */
    private static Round unresolved(UriParserSemanticException unresolved, Tracking tokenizer, Target target,
                                    Map<String, Boolean> names, Map<String, Boolean> others) {
        if (tokenizer.exceeded()) {
            return Round.refused(new Unreadable(0));
        }
        Filter.Refusal refusal = refusal(unresolved, tokenizer, target, true);
        Optional<String> named = valueName(refusal);
        Optional<String> other = otherName(refusal);
        if (named.isPresent() && !names.containsKey(named.get())) {
            names.put(named.get(), false);
            return Round.REREAD;
        }
        if (named.isEmpty() && other.isPresent() && !others.containsKey(other.get())) {
            others.put(other.get(), false);
            return Round.REREAD;
        }
        if (refusal.reason() == DocumentsException.Reason.ARGUMENT_INVALID && !tokenizer.atEnd()) {
            return Round.refused(new Unreadable(tokenizer.stop()));
        }
        return Round.TAKEN;
    }

    /**
     * A reading of the grammar the parser did not take: a name it read as a
     * single value right before a slash becomes a collection; a name the
     * model does not know that does not take a slash as a collection either
     * waits for the fields, which refuse it; else a defect of the grammar.
     */
    private static Round untaken(Tracking tokenizer, Map<String, Boolean> names, Map<String, Boolean> others) {
        if (tokenizer.exceeded()) {
            return Round.refused(new Unreadable(0));
        }
        Optional<String> listed = tokenizer.nameBeforeSlash();
        Map<String, Boolean> owner = tokenizer.valueBeforeSlash().isPresent() ? names : others;
        if (listed.isPresent() && Boolean.FALSE.equals(owner.get(listed.get()))) {
            owner.put(listed.get(), true);
            return Round.REREAD;
        }
        if (listed.isPresent() && owner == others && others.containsKey(listed.get())) {
            return Round.TAKEN;
        }
        return Round.refused(new Unreadable(tokenizer.stop()));
    }

    /**
     * The name {@code refusal} names as a field the model does not know,
     * outside {@code values/}: {@code filter.<name>} or
     * {@code filter.document.<name>}, where it names one.
     */
    private static Optional<String> otherName(Filter.Refusal refusal) {
        if (refusal.reason() != DocumentsException.Reason.PREDICATE_UNKNOWN) {
            return Optional.empty();
        }
        return refusal.offenders().stream().map(QueryModel::unknownName)
            .filter(name -> IDENTIFIER.matcher(name).matches()).findFirst();
    }

    /** The name a path of a field the model does not know names: after {@code filter.document.} or {@code filter.}. */
    private static String unknownName(String path) {
        String navigated = ARGUMENT + "." + DOCUMENT_NAVIGATION + ".";
        if (path.startsWith(navigated)) {
            return path.substring(navigated.length());
        }
        return path.startsWith(ARGUMENT + ".") ? path.substring((ARGUMENT + ".").length()) : "";
    }

    /** The name {@code refusal} names under {@code values/} or {@code document/values/}, where it names one. */
    private static Optional<String> valueName(Filter.Refusal refusal) {
        if (refusal.reason() != DocumentsException.Reason.PREDICATE_UNKNOWN) {
            return Optional.empty();
        }
        return refusal.offenders().stream().flatMap(path -> java.util.stream.Stream.of(
                ARGUMENT + "." + VALUES + ".", ARGUMENT + "." + DOCUMENT_NAVIGATION + "." + VALUES + ".")
            .filter(path::startsWith).map(prefix -> path.substring(prefix.length()))).findFirst();
    }

    /**
     * The filter of {@code query} {@code text} spells for {@code target},
     * read against the system fields and the declared fields {@code fields}
     * of the folder listed, each under {@code values/<field>} and, for the
     * target {@code section}, under {@code document/values/<field>} as well
     * ({@link QueryField}); otherwise as {@link #parse(String, Target)}. A
     * name under {@code values/} the folder does not define is
     * {@code PREDICATE_UNKNOWN} naming {@code filter.values.<name>} or
     * {@code filter.document.values.<name>}.
     */
    public static Reading parse(String text, Target target, List<QueryField> fields) {
        return read(text, target, Optional.of(List.copyOf(fields)));
    }

    /**
     * The reading of {@code text} for {@code target} against the system
     * fields and, where {@code fields} is present, the member
     * {@value #VALUES} with those fields.
     */
    private static Reading read(String text, Target target, Optional<List<QueryField>> fields) {
        if (text.length() > TEXT_MAXIMUM || text.indexOf(NUL) >= 0 || depth(text) > BRACKETS_MAXIMUM) {
            return new Unreadable(0);
        }
        Edm edm = new EdmProviderImpl(new Provider(fields));
        Tracking tokenizer = new Tracking(text);
        Expression expression;
        try {
            expression = new FilterParser(edm, OData.newInstance())
                .parse(tokenizer, edm.getEntityType(type(target)), null, Map.of()).getExpression();
            if (tokenizer.exceeded()) {
                return new Unreadable(0);
            }
            if (!tokenizer.next(UriTokenizer.TokenKind.EOF)) {
                return new Unreadable(tokenizer.stop());
            }
        } catch (UriParserSemanticException unresolved) {
            if (tokenizer.exceeded()) {
                return new Unreadable(0);
            }
            Filter.Refusal refusal = refusal(unresolved, tokenizer, target, fields.isPresent());
            if (refusal.reason() == DocumentsException.Reason.ARGUMENT_INVALID && !tokenizer.atEnd()) {
                return new Unreadable(tokenizer.stop());
            }
            return Filter.unresolved(refusal, fingerprint(UNRESOLVED));
        } catch (UriParserException | UriValidationException
                 // Olingo 5.0.0 does not check the type of an operand that has none or no primitive one: on
                 // null in ('a') or $it in (1) the parser throws one of the next three instead of refusing.
                 // Such a text is not taken either; the exception's message is neither answered nor logged.
                 // The catch names these three measured types, not RuntimeException: every refusal of the
                 // service extends that, and RefusalCatchProbe (C8.2) refuses a catch of it here.
                 | NullPointerException | IllegalArgumentException | ClassCastException unreadable) {
            return tokenizer.exceeded() ? new Unreadable(0) : new Unreadable(tokenizer.stop());
        }
        if (comparisons(expression) > COMPARISONS_MAXIMUM || nesting(expression) > NESTING_MAXIMUM
                || longestList(expression) > LIST_MAXIMUM) {
            return new Unreadable(0);
        }
        return Filter.of(expression, fingerprint(canonical(expression)), fields.orElse(List.of()));
    }

    /** Whether {@code refusal} names a field under {@code values/}, which only the folder can define. */
    private static boolean waitsForFields(Filter.Refusal refusal) {
        return refusal.reason() == DocumentsException.Reason.PREDICATE_UNKNOWN && refusal.offenders().stream()
            .anyMatch(path -> path.startsWith(ARGUMENT + "." + VALUES + ".")
                || path.startsWith(ARGUMENT + "." + DOCUMENT_NAVIGATION + "." + VALUES + "."));
    }

    /** The entity type a filter of {@code target} is read against. */
    private static FullQualifiedName type(Target target) {
        return switch (target) {
            case DOCUMENT -> DOCUMENT_TYPE;
            case SECTION -> SECTION_TYPE;
        };
    }

    /**
     * The refusal of a filter the parser read and could not resolve: a field
     * the model does not know is {@code PREDICATE_UNKNOWN}, naming it under
     * {@code filter.<name>} where the name is in the grammar of an OData
     * identifier, under {@code filter.document.<name>} where the target
     * is {@code section} and the parser read it right after
     * {@code document/}, and, where the model holds the member
     * {@value #VALUES} ({@code values}), under {@code filter.values.<name>}
     * or {@code filter.document.values.<name>} where the parser read it right
     * after {@code values/} or, for the target {@code section},
     * {@code document/values/}; anything else -- a literal of the wrong type, a
     * function the standard does not know -- is {@code ARGUMENT_INVALID}
     * naming {@code filter}. The name is the last token the parser read
     * before it stopped, which is the name it could not resolve.
     */
    private static Filter.Refusal refusal(UriParserSemanticException unresolved, Tracking tokenizer, Target target,
                                          boolean values) {
        ODataLibraryException.MessageKey key = unresolved.getMessageKey();
        boolean unknown = key == UriParserSemanticException.MessageKeys.EXPRESSION_PROPERTY_NOT_IN_TYPE
            || key == UriParserSemanticException.MessageKeys.PROPERTY_NOT_IN_TYPE;
        String name = tokenizer.getText();
        if (unknown && IDENTIFIER.matcher(name).matches()) {
            String navigated = DOCUMENT_NAVIGATION + "/";
            String under;
            if (values && target == Target.SECTION && tokenizer.after(navigated + VALUES + "/", name)) {
                under = "." + DOCUMENT_NAVIGATION + "." + VALUES;
            } else if (values && tokenizer.after(VALUES + "/", name)) {
                under = "." + VALUES;
            } else if (target == Target.SECTION && tokenizer.after(navigated, name)) {
                under = "." + DOCUMENT_NAVIGATION;
            } else {
                under = "";
            }
            return new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN,
                List.of(ARGUMENT + under + "." + name));
        }
        if (unknown) {
            return new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN, List.of(ARGUMENT));
        }
        return new Filter.Refusal(DocumentsException.Reason.ARGUMENT_INVALID, List.of(ARGUMENT));
    }

    /**
     * The most brackets {@code text} holds open at once, round, square and
     * curly together, whatever each opens -- a group, a function, the list
     * after {@code in}, a lambda --, outside its text literals: a quote opens
     * a literal and the next closes it, so a doubled quote inside a literal
     * closes and opens it again and keeps it a literal. A closing bracket
     * without an opening one counts nothing; the parser refuses it.
     */
    static int depth(String text) {
        int open = 0;
        int deepest = 0;
        boolean quoted = false;
        for (int at = 0; at < text.length(); at++) {
            char character = text.charAt(at);
            if (character == '\'') {
                quoted = !quoted;
            } else if (!quoted && (character == '(' || character == '[' || character == '{')) {
                open++;
                deepest = Math.max(deepest, open);
            } else if (!quoted && (character == ')' || character == ']' || character == '}')) {
                open = Math.max(0, open - 1);
            }
        }
        return deepest;
    }

    /** How many comparisons {@code expression} holds: every comparison, {@code in} and function, in a lambda too. */
    static int comparisons(Expression expression) {
        return switch (expression) {
            case Binary binary when logical(binary.getOperator()) -> comparisons(binary.getLeftOperand())
                + comparisons(binary.getRightOperand());
            case Binary binary -> 1 + comparisons(binary.getLeftOperand()) + operands(binary).stream()
                .mapToInt(QueryModel::comparisons).sum();
            case Unary unary -> comparisons(unary.getOperand());
            case Method method -> 1 + method.getParameters().stream().mapToInt(QueryModel::comparisons).sum();
            case Member member -> lambda(member).map(QueryModel::comparisons).orElse(0);
            default -> 0;
        };
    }

    /**
     * How deep {@code expression} nests: a comparison or a function is one
     * level above its operands, a {@code not} and a lambda one level above
     * what they hold, and a chain of one logical operator -- {@code a and b
     * and c} -- one level above its members, so that a long conjunction is
     * one level and a change between {@code and} and {@code or} another.
     */
    static int nesting(Expression expression) {
        return switch (expression) {
            case Binary binary when logical(binary.getOperator()) -> 1 + Math.max(
                chained(binary.getLeftOperand(), binary.getOperator()),
                chained(binary.getRightOperand(), binary.getOperator()));
            case Binary binary -> 1 + Math.max(nesting(binary.getLeftOperand()),
                operands(binary).stream().mapToInt(QueryModel::nesting).max().orElse(0));
            case Unary unary -> 1 + nesting(unary.getOperand());
            case Method method -> 1 + method.getParameters().stream().mapToInt(QueryModel::nesting).max().orElse(0);
            case Member member -> lambda(member).map(inner -> 1 + nesting(inner)).orElse(0);
            default -> 0;
        };
    }

    /** The longest list after {@code in} in {@code expression}; 0 where it holds none. */
    static int longestList(Expression expression) {
        return switch (expression) {
            case Binary binary when listed(binary) -> Math.max(binary.getExpressions().size(),
                longestList(binary.getLeftOperand()));
            case Binary binary -> Math.max(longestList(binary.getLeftOperand()), operands(binary).stream()
                .mapToInt(QueryModel::longestList).max().orElse(0));
            case Unary unary -> longestList(unary.getOperand());
            case Method method -> method.getParameters().stream().mapToInt(QueryModel::longestList).max().orElse(0);
            case Member member -> lambda(member).map(QueryModel::longestList).orElse(0);
            default -> 0;
        };
    }

    /**
     * The form the parser delivered, written out whole and in one way: every
     * operator, function, member and literal with its type, so that two
     * filters the parser reads alike -- which differ in their whitespace, say
     * -- have the same form, and two it reads apart have two.
     */
    static String canonical(Expression expression) {
        return switch (expression) {
            case Binary binary when listed(binary) -> "(" + canonical(binary.getLeftOperand()) + " in ["
                + binary.getExpressions().stream().map(QueryModel::canonical).collect(Collectors.joining(",")) + "])";
            case Binary binary -> "(" + canonical(binary.getLeftOperand()) + " " + binary.getOperator() + " "
                + canonical(binary.getRightOperand()) + ")";
            case Unary unary -> "(" + unary.getOperator() + " " + canonical(unary.getOperand()) + ")";
            case Method method -> method.getMethod() + "(" + method.getParameters().stream()
                .map(QueryModel::canonical).collect(Collectors.joining(",")) + ")";
            case Literal literal -> "literal<" + (literal.getType() == null ? "null"
                : literal.getType().getFullQualifiedName().getFullQualifiedNameAsString()) + ">" + literal.getText();
            case Member member -> "member<" + member.getResourcePath().getUriResourceParts().stream()
                .map(QueryModel::canonical).collect(Collectors.joining("/")) + ">";
            default -> "other<" + expression.getClass().getName() + ">";
        };
    }

    private static String canonical(UriResource part) {
        return switch (part) {
            case UriResourceLambdaAny any -> "any(" + any.getLambdaVariable() + ":" + (any.getExpression() == null
                ? "" : canonical(any.getExpression())) + ")";
            case UriResourceLambdaAll all -> "all(" + all.getLambdaVariable() + ":" + canonical(all.getExpression())
                + ")";
            default -> part.getKind() + ":" + part.getSegmentValue();
        };
    }

    /** The expression of the lambda {@code member} ends in, where it ends in one. */
    static Optional<Expression> lambda(Member member) {
        List<UriResource> parts = member.getResourcePath().getUriResourceParts();
        UriResource last = parts.get(parts.size() - 1);
        return switch (last) {
            case UriResourceLambdaAny any -> Optional.ofNullable(any.getExpression());
            case UriResourceLambdaAll all -> Optional.ofNullable(all.getExpression());
            default -> Optional.empty();
        };
    }

    /**
     * The operands right of {@code binary}: the list after {@code in}, or its
     * one right operand -- which {@code in} without a list ({@code title in
     * 'a'}) has instead of a list.
     */
    private static List<Expression> operands(Binary binary) {
        return listed(binary) ? binary.getExpressions() : List.of(binary.getRightOperand());
    }

    /** Whether {@code binary} is an {@code in} with a list after it. */
    private static boolean listed(Binary binary) {
        return binary.getOperator() == BinaryOperatorKind.IN && binary.getExpressions() != null;
    }

    private static int chained(Expression operand, BinaryOperatorKind operator) {
        return operand instanceof Binary binary && binary.getOperator() == operator ? nesting(operand) - 1
            : nesting(operand);
    }

    private static boolean logical(BinaryOperatorKind operator) {
        return operator == BinaryOperatorKind.AND || operator == BinaryOperatorKind.OR;
    }

    /** The SHA-256 of {@code form}, in hex. */
    private static String fingerprint(String form) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(form.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("every Java platform carries SHA-256", absent);
        }
    }

    /**
     * The tokenizer of the parser, which keeps the character after the last
     * token it took, so that a refusal can name where the parser stopped. It
     * follows the one saved state of its parent.
     *
     * <p>It hands the parser the text with the blanks taken out of the head of
     * a lambda -- {@code any(t: ...)} reads as {@code any(t:...)} --, outside
     * every string literal and nowhere else: the grammar of OData admits blanks
     * around the colon of a lambda (BWS), and Olingo 5.0.0 refuses them. The
     * text keeps every other character, so the tree is the one the parser
     * reads from the text, and each position names the character of the text
     * the caller sent.
     */
    private static final class Tracking extends UriTokenizer {

        private static final Pattern LAMBDA_HEAD =
            Pattern.compile("(?:any|all)\\(([\\x20\\t]*)[A-Za-z_]\\w*([\\x20\\t]*):([\\x20\\t]*)");

        /** The operators that compare, bounded by {@link #COMPARISONS_MAXIMUM}. */
        private static final Set<TokenKind> COMPARING = EnumSet.of(TokenKind.EqualsOperator,
            TokenKind.NotEqualsOperator, TokenKind.GreaterThanOperator, TokenKind.GreaterThanOrEqualsOperator,
            TokenKind.LessThanOperator, TokenKind.LessThanOrEqualsOperator, TokenKind.InOperator,
            TokenKind.HasOperator);

        /** Every other operator, bounded together by {@link #OPERATORS_MAXIMUM}. */
        private static final Set<TokenKind> OPERATING = EnumSet.of(TokenKind.AndOperator, TokenKind.OrOperator,
            TokenKind.NotOperator, TokenKind.MinusOperator, TokenKind.AddOperator, TokenKind.SubOperator,
            TokenKind.MulOperator, TokenKind.DivOperator, TokenKind.ModOperator);

        /**
         * The literal forms the service does not carry and the tokenizer reads
         * by descending into them: a JSON array or object, and the fourteen
         * literals of geography and geometry.
         */
        private static final Set<TokenKind> UNREAD = EnumSet.copyOf(Arrays.stream(TokenKind.values())
            .filter(kind -> kind == TokenKind.jsonArrayOrObject || kind.name().startsWith("Geography")
                || kind.name().startsWith("Geometry")).toList());

        private final String text;
        private final int[] origin;
        private int position;
        private int saved;
        private int comparisonsTaken;
        private int operatorsTaken;

        private Tracking(Normalised normalised) {
            super(normalised.text());
            this.text = normalised.text();
            this.origin = normalised.origin();
        }

        Tracking(String sent) {
            this(Normalised.of(sent));
        }

        /**
         * Takes the next token of {@code kind}, as the parent does, with two
         * refusals before it: a literal form of {@link #UNREAD} is never
         * offered to the parser, so that the single quote stays the one bound
         * of a text literal; and once more operators were taken than the
         * bounds admit, no token of any kind is, so that the parser ends. The
         * counts stay where they are on {@link #returnToSavedState}.
         */
        @Override
        public boolean next(TokenKind kind) {
            if (UNREAD.contains(kind) || exceeded()) {
                return false;
            }
            boolean taken = super.next(kind);
            if (taken && COMPARING.contains(kind)) {
                comparisonsTaken++;
            } else if (taken && OPERATING.contains(kind)) {
                operatorsTaken++;
            }
            if (taken) {
                String token = getText();
                int start = position;
                while (!text.startsWith(token, start) && start < text.length() && blank(text.charAt(start))) {
                    start++;
                }
                if (text.startsWith(token, start)) {
                    position = start + token.length();
                }
            }
            return taken;
        }

        @Override
        public void saveState() {
            super.saveState();
            saved = position;
        }

        @Override
        public void returnToSavedState() {
            super.returnToSavedState();
            position = saved;
        }

        /**
         * The character of the text sent, counted from 1, at which the parser
         * stopped: the first after the last token taken and its blanks.
         */
        int stop() {
            return origin[skipped()] + 1;
        }

        /**
         * Whether more operators were taken than {@link #COMPARISONS_MAXIMUM}
         * and {@link #OPERATORS_MAXIMUM} admit.
         */
        boolean exceeded() {
            return comparisonsTaken > COMPARISONS_MAXIMUM || operatorsTaken > OPERATORS_MAXIMUM;
        }

        /**
         * Whether the last token taken, {@code token}, follows {@code prefix}
         * directly in the text the parser reads.
         */
        boolean after(String prefix, String token) {
            int start = position - token.length();
            return start >= prefix.length() && text.startsWith(token, start) && text.startsWith(prefix,
                start - prefix.length());
        }

        /**
         * The name the parser read right before the slash it took last, where
         * that name follows {@code values/}: the field of a lambda or a
         * {@code $count} the parser read as a single value.
         */
        Optional<String> valueBeforeSlash() {
            String prefix = VALUES + "/";
            return nameBeforeSlash().filter(name -> text.startsWith(prefix, position - 1 - name.length()
                - prefix.length()));
        }

        /** The name the parser read right before the slash it took last, where it took one after a name. */
        Optional<String> nameBeforeSlash() {
            if (position < 2 || text.charAt(position - 1) != '/') {
                return Optional.empty();
            }
            int start = position - 1;
            while (start > 0 && (Character.isLetterOrDigit(text.charAt(start - 1)) || text.charAt(start - 1) == '_')) {
                start--;
            }
            return start < position - 1 ? Optional.of(text.substring(start, position - 1)) : Optional.empty();
        }

        /** Whether the parser took every character but blanks. */
        boolean atEnd() {
            return skipped() == text.length();
        }

        private int skipped() {
            int at = position;
            while (at < text.length() && blank(text.charAt(at))) {
                at++;
            }
            return at;
        }

        private static boolean blank(char character) {
            return character == ' ' || character == '\t';
        }

        /**
         * The text the parser reads, and for each of its characters, and the
         * end, the index of that character in the text sent.
         */
        private static final class Normalised {

            private final StringBuilder text;
            private final int[] origin;
            private final String sent;

            private Normalised(String sent) {
                this.sent = sent;
                this.text = new StringBuilder(sent.length());
                this.origin = new int[sent.length() + 1];
            }

            static Normalised of(String sent) {
                Normalised normalised = new Normalised(sent);
                boolean quoted = false;
                int at = 0;
                while (at < sent.length()) {
                    char character = sent.charAt(at);
                    int head = quoted ? at : normalised.lambdaHead(at);
                    if (head > at) {
                        at = head;
                        continue;
                    }
                    if (character == '\'') {
                        quoted = !quoted;
                    }
                    normalised.keep(at);
                    at++;
                }
                normalised.origin[normalised.text.length()] = sent.length();
                return normalised;
            }

            /**
             * Where a lambda head begins at {@code at} -- {@code any(} or
             * {@code all(} after a slash --, keeps it without its blanks and
             * answers the index after it; else answers {@code at}.
             */
            private int lambdaHead(int at) {
                if (sent.charAt(at) != 'a' || at == 0 || sent.charAt(at - 1) != '/') {
                    return at;
                }
                java.util.regex.Matcher head = LAMBDA_HEAD.matcher(sent).region(at, sent.length());
                if (!head.lookingAt()) {
                    return at;
                }
                for (int index = at; index < head.end(); index++) {
                    if (!blank(sent.charAt(index))) {
                        keep(index);
                    }
                }
                return head.end();
            }

            private void keep(int index) {
                origin[text.length()] = index;
                text.append(sent.charAt(index));
            }

            String text() {
                return text.toString();
            }

            int[] origin() {
                return Arrays.copyOf(origin, text.length() + 1);
            }
        }
    }

    /**
     * The model of the reading of the grammar ({@link #grammar}): that of
     * {@link Provider} without a declared field, but for the member
     * {@value #VALUES}, whose type holds each name of {@code names}, a
     * collection where its value is {@code true}, every one of the type
     * {@link AnyType}. It serves that reading alone; no filter is read
     * against it.
     */
    private static final class GrammarEdm extends EdmProviderImpl {

        private final Provider provider;
        private final Map<String, Boolean> names;
        private final Map<String, Boolean> others;

        GrammarEdm(Provider provider, Map<String, Boolean> names, Map<String, Boolean> others) {
            super(provider);
            this.provider = provider;
            this.names = Map.copyOf(names);
            this.others = Map.copyOf(others);
        }

        /**
         * The type of the document or of the section, with each name of
         * {@code others} -- a name the model does not know, which no folder
         * declares and which is refused where the fields are resolved -- as a
         * property of {@link AnyType}, so that the parser reads on past it.
         */
        @Override
        public EdmEntityType createEntityType(FullQualifiedName name) {
            CsdlEntityType declared = provider.getEntityType(name);
            if (declared == null) {
                return super.createEntityType(name);
            }
            Map<String, EdmProperty> extra = properties(others);
            return new EdmEntityTypeImpl(this, name, declared) {
                @Override
                public @Nullable EdmElement getProperty(String field) {
                    EdmElement known = super.getProperty(field);
                    return known != null ? known : extra.get(field);
                }

                @Override
                public @Nullable EdmProperty getStructuralProperty(String field) {
                    EdmProperty known = super.getStructuralProperty(field);
                    return known != null ? known : extra.get(field);
                }
            };
        }

        /** Each name of {@code declared} as a property of {@link AnyType}, a collection where it maps to true. */
        private Map<String, EdmProperty> properties(Map<String, Boolean> declared) {
            Map<String, EdmProperty> properties = new java.util.LinkedHashMap<>();
            declared.forEach((field, many) -> properties.put(field, new EdmPropertyImpl(this, new CsdlProperty()
                .setName(field).setType(EdmPrimitiveTypeKind.String.getFullQualifiedName()).setCollection(many)
                .setNullable(true)) {
                @Override
                public EdmType getType() {
                    return AnyType.INSTANCE;
                }
            }));
            return properties;
        }

        @Override
        public EdmComplexType createComplexType(FullQualifiedName name) {
            if (!VALUES_TYPE.equals(name)) {
                return super.createComplexType(name);
            }
            Map<String, EdmProperty> properties = properties(names);
            return new EdmComplexTypeImpl(this, VALUES_TYPE, new CsdlComplexType().setName(VALUES_TYPE.getName())) {
                @Override
                public @Nullable EdmElement getProperty(String field) {
                    return properties.get(field);
                }

                @Override
                public @Nullable EdmProperty getStructuralProperty(String field) {
                    return properties.get(field);
                }

                @Override
                public List<String> getPropertyNames() {
                    return List.copyOf(properties.keySet());
                }
            };
        }
    }

    /**
     * The type of a name under {@code values/} in the reading of the grammar:
     * a primitive type the parser holds equal to and compatible with every
     * primitive type, so that no comparison, function or list it checks
     * refuses an operand of it, and only the grammar stops the parser. It
     * converts no value; the reading of the grammar converts none.
     */
    private static final class AnyType implements EdmPrimitiveType {

        static final AnyType INSTANCE = new AnyType();

        @Override
        public boolean isCompatible(EdmPrimitiveType primitiveType) {
            return true;
        }

        @Override
        public Class<?> getDefaultType() {
            return String.class;
        }

        @Override
        public boolean validate(String value, Boolean isNullable, Integer maxLength, Integer precision,
                                Integer scale, Boolean isUnicode) {
            return true;
        }

        @Override
        public <T> T valueOfString(String value, Boolean isNullable, Integer maxLength, Integer precision,
                                   Integer scale, Boolean isUnicode, Class<T> returnType)
            throws EdmPrimitiveTypeException {
            throw new EdmPrimitiveTypeException(AnyType.class.getSimpleName());
        }

        @Override
        public String valueToString(Object value, Boolean isNullable, Integer maxLength, Integer precision,
                                    Integer scale, Boolean isUnicode) throws EdmPrimitiveTypeException {
            throw new EdmPrimitiveTypeException(AnyType.class.getSimpleName());
        }

        @Override
        public String toUriLiteral(String literal) {
            return literal;
        }

        @Override
        public String fromUriLiteral(String literal) {
            return literal;
        }

        @Override
        public FullQualifiedName getFullQualifiedName() {
            return EdmPrimitiveTypeKind.String.getFullQualifiedName();
        }

        @Override
        public String getNamespace() {
            return EDM_NAMESPACE;
        }

        @Override
        public String getName() {
            return EdmPrimitiveTypeKind.String.name();
        }

        @Override
        public EdmTypeKind getKind() {
            return EdmTypeKind.PRIMITIVE;
        }

        /** Equal to every primitive type, as the parser checks a type: {@code type.equals(kind)}. */
        @Override
        public boolean equals(Object other) {
            return other instanceof EdmPrimitiveType;
        }

        @Override
        public int hashCode() {
            return AnyType.class.hashCode();
        }
    }

    /**
     * The model as Olingo reads it: the entity type of the system fields of a
     * document, and that of a section with the navigation property
     * {@code document} to the type of the document, in one container; where
     * the fields of a folder are given, each type carries the member
     * {@value #VALUES} of the complex type of those fields, one property per
     * field, of the type that compares as its type does and a collection
     * where the field is {@code many} ({@link #edmType(QueryField)}). It serves
     * the parser alone.
     */
    private static final class Provider extends CsdlAbstractEdmProvider {

        private final Optional<List<QueryField>> fields;

        Provider(Optional<List<QueryField>> fields) {
            this.fields = fields;
        }

        @Override
        public @Nullable CsdlEntityType getEntityType(FullQualifiedName name) {
            if (DOCUMENT_TYPE.equals(name)) {
                return new CsdlEntityType().setName(DOCUMENT_TYPE.getName())
                    .setProperties(withValues(properties(Field.values())))
                    .setKey(List.of(new CsdlPropertyRef().setName(Field.SLUG.member())));
            }
            if (SECTION_TYPE.equals(name)) {
                return new CsdlEntityType().setName(SECTION_TYPE.getName())
                    .setProperties(withValues(properties(SectionField.values())))
                    .setNavigationProperties(List.of(new CsdlNavigationProperty().setName(DOCUMENT_NAVIGATION)
                        .setType(DOCUMENT_TYPE).setNullable(false)))
                    .setKey(List.of(new CsdlPropertyRef().setName(SectionField.SLUG.member())));
            }
            return null;
        }

        @Override
        public @Nullable CsdlComplexType getComplexType(FullQualifiedName name) {
            if (!VALUES_TYPE.equals(name) || fields.isEmpty()) {
                return null;
            }
            return new CsdlComplexType().setName(VALUES_TYPE.getName()).setProperties(fields.get().stream()
                .map(field -> new CsdlProperty().setName(field.name()).setType(edmType(field).getFullQualifiedName())
                    .setCollection(field.many()).setNullable(true)).toList());
        }

        @Override
        public @Nullable CsdlEntitySet getEntitySet(FullQualifiedName container, String name) {
            return sets().stream().filter(set -> set.getName().equals(name)).findFirst().orElse(null);
        }

        @Override
        public CsdlEntityContainer getEntityContainer() {
            return new CsdlEntityContainer().setName(CONTAINER).setEntitySets(sets());
        }

        @Override
        public CsdlEntityContainerInfo getEntityContainerInfo(@Nullable FullQualifiedName name) {
            return new CsdlEntityContainerInfo().setContainerName(new FullQualifiedName(NAMESPACE, CONTAINER));
        }

        @Override
        public List<CsdlSchema> getSchemas() {
            CsdlSchema schema = new CsdlSchema().setNamespace(NAMESPACE)
                .setEntityTypes(List.of(java.util.Objects.requireNonNull(getEntityType(DOCUMENT_TYPE), "the document"),
                    java.util.Objects.requireNonNull(getEntityType(SECTION_TYPE), "the section")))
                .setEntityContainer(getEntityContainer());
            CsdlComplexType values = getComplexType(VALUES_TYPE);
            return List.of(values == null ? schema : schema.setComplexTypes(List.of(values)));
        }

        /** {@code system}, and the member {@value #VALUES} where the fields of a folder are given. */
        private List<CsdlProperty> withValues(List<CsdlProperty> system) {
            if (fields.isEmpty()) {
                return system;
            }
            List<CsdlProperty> all = new java.util.ArrayList<>(system);
            all.add(new CsdlProperty().setName(VALUES).setType(VALUES_TYPE).setNullable(false));
            return all;
        }

        private static List<CsdlEntitySet> sets() {
            return List.of(new CsdlEntitySet().setName(DOCUMENTS).setType(DOCUMENT_TYPE),
                new CsdlEntitySet().setName(SECTIONS).setType(SECTION_TYPE));
        }

        private static List<CsdlProperty> properties(Property[] fields) {
            return Arrays.stream(fields).map(field -> new CsdlProperty().setName(field.member())
                .setType(type(field.kind()).getFullQualifiedName()).setCollection(field.kind() == Kind.TOKENS)
                .setNullable(field.absent())).toList();
        }

        private static EdmPrimitiveTypeKind type(Kind kind) {
            return switch (kind) {
                case TEXT, TOKENS, STATE -> EdmPrimitiveTypeKind.String;
                case TRUTH -> EdmPrimitiveTypeKind.Boolean;
                case TIME -> EdmPrimitiveTypeKind.DateTimeOffset;
                case WHOLE -> EdmPrimitiveTypeKind.Int64;
            };
        }
    }

    /**
     * The type of the property a declared field is read as (DEC-0060 C1):
     * boolean {@code Edm.Boolean}, number {@code Edm.Decimal}, date
     * {@code Edm.Date}, datetime {@code Edm.DateTimeOffset}, time
     * {@code Edm.TimeOfDay}, duration {@code Edm.Duration}, and text, choice,
     * ref, secret_ref -- and a type this build does not carry, which takes
     * {@code eq null} and {@code ne null} alone ({@code repository.FilterClause})
     * -- {@code Edm.String}.
     */
    static EdmPrimitiveTypeKind edmType(QueryField field) {
        return switch (field.type()) {
            case ValueType.BOOLEAN -> EdmPrimitiveTypeKind.Boolean;
            case ValueType.NUMBER -> EdmPrimitiveTypeKind.Decimal;
            case ValueType.DATE -> EdmPrimitiveTypeKind.Date;
            case ValueType.DATETIME -> EdmPrimitiveTypeKind.DateTimeOffset;
            case ValueType.TIME -> EdmPrimitiveTypeKind.TimeOfDay;
            case ValueType.DURATION -> EdmPrimitiveTypeKind.Duration;
            default -> EdmPrimitiveTypeKind.String;
        };
    }
}
