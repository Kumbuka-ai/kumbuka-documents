/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.apache.olingo.commons.api.edm.Edm;
import org.apache.olingo.commons.api.edm.EdmPrimitiveTypeKind;
import org.apache.olingo.commons.api.edm.FullQualifiedName;
import org.apache.olingo.commons.api.edm.provider.CsdlAbstractEdmProvider;
import org.apache.olingo.commons.api.edm.provider.CsdlEntityContainer;
import org.apache.olingo.commons.api.edm.provider.CsdlEntityContainerInfo;
import org.apache.olingo.commons.api.edm.provider.CsdlEntitySet;
import org.apache.olingo.commons.api.edm.provider.CsdlEntityType;
import org.apache.olingo.commons.api.edm.provider.CsdlProperty;
import org.apache.olingo.commons.api.edm.provider.CsdlPropertyRef;
import org.apache.olingo.commons.api.edm.provider.CsdlSchema;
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
 * model of the system fields of a document, each named as the member the
 * caller reads it under in an answer (C7.6), its kind, whether it may be
 * absent, and whether it names a person ({@link Field#actor}). The filter is an
 * OData 4.01 {@code $filter} expression, read by the expression parser of
 * Apache Olingo against this model ({@link #parse}); nothing here parses by
 * hand, and only the parser is used -- no OData endpoint, no OData answer, no
 * {@code $metadata}.
 *
 * <p>The parser reads the grammar and resolves the names in one pass. What it
 * refuses as grammar is a form defect of the call ({@link Unreadable},
 * decided before the scope is looked at); what it refuses as a name or a type
 * -- a field the model does not know, a literal of the wrong type -- is kept in
 * the {@link Filter} as its refusal and raised only where the fields are
 * resolved, after the scope's visibility and the cursor (C1.3), because the
 * fields will depend on the folder once a folder declares its own (REA-0002).
 * A type the parser refuses before it has read the whole text -- {@code
 * title eq} with nothing after it, which the parser reads as a member of the
 * wrong type -- is a grammar defect at the character it stopped at, and so is
 * an operand the parser throws on instead of refusing it ({@code null in
 * ('a')}, see {@link #parse}).
 * The bounds of a filter ({@link #TEXT_MAXIMUM}, {@link #BRACKETS_MAXIMUM},
 * {@link #COMPARISONS_MAXIMUM}, {@link #OPERATORS_MAXIMUM},
 * {@link #NESTING_MAXIMUM}, {@link #LIST_MAXIMUM}) are provisional, as the
 * values of the annex table A4 are, until a measurement confirms them. The
 * parser calls itself once per opening bracket, for the right operand of
 * {@code eq} and {@code ne}, and after {@code in} without a bracket; it reads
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
     * text before the parser runs, which calls itself once per opening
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

    private static final String NAMESPACE = "documents";
    private static final FullQualifiedName DOCUMENT = new FullQualifiedName(NAMESPACE, "Document");
    private static final String CONTAINER = "Container";
    private static final String DOCUMENTS = "Documents";
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_]\\w{0,127}");
    private static final String UNRESOLVED = "unresolved";

    /** The kind of the value of a field. */
    public enum Kind {
        /** A text, compared as stored, upper and lower case apart. */
        TEXT,
        /** A time with its zone. */
        TIME,
        /** A whole number. */
        WHOLE,
        /** A collection of the tokens of tags. */
        TOKENS
    }

    /**
     * The fields of a document a filter of this step takes, each named as the
     * member the caller reads it under (C7.6), with the attribute of the
     * entity it reads.
     */
    public enum Field {
        SLUG("slug", "slug", Kind.TEXT, false, false),
        TITLE("title", "title", Kind.TEXT, false, false),
        PURPOSE("purpose", "purpose", Kind.TEXT, false, false),
        LANGUAGE("language", "language", Kind.TEXT, false, false),
        /** The summary an edit writes, never a derived one. */
        SUMMARY("summary", "summary", Kind.TEXT, true, false),
        EXISTENCE("existence", "existence", Kind.TEXT, false, false),
        /** Who moved the document into the trash: the one field of this step that names a person. */
        TRASHED_BY("trashed_by", "trashedBy", Kind.TEXT, true, true),
        TRASHED_AT("trashed_at", "trashedAt", Kind.TIME, true, false),
        CREATED_AT("created_at", "createdAt", Kind.TIME, false, false),
        UPDATED_AT("updated_at", "updatedAt", Kind.TIME, false, false),
        VERSION("version", "version", Kind.WHOLE, false, false),
        /** The folder of the document, of use with the folder {@code *}. */
        FOLDER("folder", "folder", Kind.TEXT, false, false),
        /** The tokens attached to the document, read in the relation of the tags. */
        TAGS("tags", "tags", Kind.TOKENS, false, false);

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

        /** The name of the field, as the caller reads the member in an answer and writes it in a filter. */
        public String member() {
            return member;
        }

        /** The attribute of the entity the field reads; the one place a filter names a column. */
        public String attribute() {
            return attribute;
        }

        public Kind kind() {
            return kind;
        }

        /** Whether a document may lack the field, so that {@code eq null} and {@code ne null} apply to it. */
        public boolean absent() {
            return absent;
        }

        /**
         * Whether the field names a person, so that a count over a filter that
         * touches it would be a figure per person (the concept of the
         * documents, section 6, "No figure per person").
         */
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

    /**
     * The filter {@code text} spells, read by Olingo's expression parser
     * against the model of the system fields; {@link Unreadable} where the
     * text is longer than {@value #TEXT_MAXIMUM} characters or holds more than
     * {@value #BRACKETS_MAXIMUM} brackets open at once -- both decided before
     * the parser runs --, holds more than {@value #COMPARISONS_MAXIMUM}
     * comparison operators or {@value #OPERATORS_MAXIMUM} other operators --
     * both counted by the tokenizer while the parser reads, which stops it --,
     * is not in the
     * grammar of a {@code $filter} expression, holds an operand the parser
     * throws on, or exceeds a bound of the filter.
     */
    public static Reading parse(String text) {
        if (text.length() > TEXT_MAXIMUM || depth(text) > BRACKETS_MAXIMUM) {
            return new Unreadable(0);
        }
        Edm edm = new EdmProviderImpl(new Provider());
        Tracking tokenizer = new Tracking(text);
        Expression expression;
        try {
            expression = new FilterParser(edm, OData.newInstance())
                .parse(tokenizer, edm.getEntityType(DOCUMENT), null, Map.of()).getExpression();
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
            Filter.Refusal refusal = refusal(unresolved, tokenizer);
            if (refusal.reason() == DocumentsException.Reason.ARGUMENT_INVALID && !tokenizer.atEnd()) {
                return new Unreadable(tokenizer.stop());
            }
            return Filter.unresolved(refusal, fingerprint(UNRESOLVED));
        } catch (UriParserException | UriValidationException unreadable) {
            return tokenizer.exceeded() ? new Unreadable(0) : new Unreadable(tokenizer.stop());
        } catch (NullPointerException | IllegalArgumentException | ClassCastException untyped) {
            // Olingo 5.0.0 does not check the type of an operand that has none or no primitive one: on
            // null in ('a') or $it in (1) the parser throws one of these instead of refusing. Such a text
            // is not taken, as above; the exception's message is neither answered nor logged. The catch
            // names these three measured types, not RuntimeException: every refusal of the service extends
            // that, and RefusalCatchProbe (C8.2) refuses a catch of it here.
            return tokenizer.exceeded() ? new Unreadable(0) : new Unreadable(tokenizer.stop());
        }
        if (comparisons(expression) > COMPARISONS_MAXIMUM || nesting(expression) > NESTING_MAXIMUM
                || longestList(expression) > LIST_MAXIMUM) {
            return new Unreadable(0);
        }
        return Filter.of(expression, fingerprint(canonical(expression)));
    }

    /**
     * The refusal of a filter the parser read and could not resolve: a field
     * the model does not know is {@code PREDICATE_UNKNOWN}, naming it under
     * {@code filter.<name>} where the name is in the grammar of an OData
     * identifier; anything else -- a literal of the wrong type, a function the
     * standard does not know -- is {@code ARGUMENT_INVALID} naming
     * {@code filter}. The name is the last token the parser read before it
     * stopped, which is the name it could not resolve.
     */
    private static Filter.Refusal refusal(UriParserSemanticException unresolved, Tracking tokenizer) {
        ODataLibraryException.MessageKey key = unresolved.getMessageKey();
        boolean unknown = key == UriParserSemanticException.MessageKeys.EXPRESSION_PROPERTY_NOT_IN_TYPE
            || key == UriParserSemanticException.MessageKeys.PROPERTY_NOT_IN_TYPE;
        String name = tokenizer.getText();
        if (unknown && IDENTIFIER.matcher(name).matches()) {
            return new Filter.Refusal(DocumentsException.Reason.PREDICATE_UNKNOWN, List.of(ARGUMENT + "." + name));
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
     * The model as Olingo reads it: one entity type of the system fields, in
     * one container. It serves the parser alone.
     */
    private static final class Provider extends CsdlAbstractEdmProvider {

        @Override
        public @Nullable CsdlEntityType getEntityType(FullQualifiedName name) {
            if (!DOCUMENT.equals(name)) {
                return null;
            }
            List<CsdlProperty> properties = Arrays.stream(Field.values()).map(field -> new CsdlProperty()
                .setName(field.member()).setType(type(field.kind()).getFullQualifiedName())
                .setCollection(field.kind() == Kind.TOKENS).setNullable(field.absent())).toList();
            return new CsdlEntityType().setName(DOCUMENT.getName()).setProperties(properties)
                .setKey(List.of(new CsdlPropertyRef().setName(Field.SLUG.member())));
        }

        @Override
        public @Nullable CsdlEntitySet getEntitySet(FullQualifiedName container, String name) {
            return DOCUMENTS.equals(name) ? new CsdlEntitySet().setName(DOCUMENTS).setType(DOCUMENT) : null;
        }

        @Override
        public CsdlEntityContainer getEntityContainer() {
            return new CsdlEntityContainer().setName(CONTAINER)
                .setEntitySets(List.of(new CsdlEntitySet().setName(DOCUMENTS).setType(DOCUMENT)));
        }

        @Override
        public CsdlEntityContainerInfo getEntityContainerInfo(@Nullable FullQualifiedName name) {
            return new CsdlEntityContainerInfo().setContainerName(new FullQualifiedName(NAMESPACE, CONTAINER));
        }

        @Override
        public List<CsdlSchema> getSchemas() {
            return List.of(new CsdlSchema().setNamespace(NAMESPACE)
                .setEntityTypes(List.of(java.util.Objects.requireNonNull(getEntityType(DOCUMENT), "the document")))
                .setEntityContainer(getEntityContainer()));
        }

        private static EdmPrimitiveTypeKind type(Kind kind) {
            return switch (kind) {
                case TEXT, TOKENS -> EdmPrimitiveTypeKind.String;
                case TIME -> EdmPrimitiveTypeKind.DateTimeOffset;
                case WHOLE -> EdmPrimitiveTypeKind.Int64;
            };
        }
    }
}
