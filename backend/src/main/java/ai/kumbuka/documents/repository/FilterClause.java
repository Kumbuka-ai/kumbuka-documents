/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.QueryModel;
import jakarta.persistence.Query;
import org.apache.olingo.commons.api.edm.EdmType;
import org.apache.olingo.server.api.uri.UriResource;
import org.apache.olingo.server.api.uri.UriResourceLambdaAll;
import org.apache.olingo.server.api.uri.UriResourceLambdaAny;
import org.apache.olingo.server.api.uri.UriResourceLambdaVariable;
import org.apache.olingo.server.api.uri.UriResourcePrimitiveProperty;
import org.apache.olingo.server.api.uri.queryoption.expression.Binary;
import org.apache.olingo.server.api.uri.queryoption.expression.BinaryOperatorKind;
import org.apache.olingo.server.api.uri.queryoption.expression.Expression;
import org.apache.olingo.server.api.uri.queryoption.expression.Literal;
import org.apache.olingo.server.api.uri.queryoption.expression.Member;
import org.apache.olingo.server.api.uri.queryoption.expression.Method;
import org.apache.olingo.server.api.uri.queryoption.expression.MethodKind;
import org.apache.olingo.server.api.uri.queryoption.expression.Unary;
import org.apache.olingo.server.api.uri.queryoption.expression.UnaryOperatorKind;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The condition of a filter of {@code query}, in JPQL, translated from the tree
 * Olingo's parser delivered ({@link QueryModel}), and the one place the fields
 * of a filter are resolved against the model: a field the model does not know
 * is {@code PREDICATE_UNKNOWN} (the parser found it, and the filter holds the
 * refusal), an operator or a function the service does not carry and a
 * literal of the wrong type are {@code ARGUMENT_INVALID}, each naming
 * {@code filter.<field>} where a field is concerned and {@code filter}
 * otherwise, and none repeating a value the caller sent. A refused filter
 * yields a clause that holds the refusal ({@link #refusal}) and no condition;
 * the domain raises it.
 *
 * <p>The translation writes no text of the caller into the statement: every
 * value is a parameter bound by name ({@code :f0}, {@code :f1}, ...), every
 * attribute comes from the fixed table of the model
 * ({@link QueryModel.Field#attribute}), and every operator from a constant of
 * this class. A value of {@code contains}, {@code startswith} and
 * {@code endswith} has {@code %}, {@code _} and the escape character of the
 * pattern escaped, so that it never becomes a pattern.
 *
 * <p>Each comparison is two-valued, as OData reads a comparison: on a field a
 * document may lack, {@code eq}, {@code gt}, {@code ge}, {@code lt},
 * {@code le}, {@code in} and the text functions are false where the field is
 * absent, and {@code ne} true, so that {@code not} turns every one into its
 * opposite. {@code tags/any(t: ...)} is an {@code EXISTS} and
 * {@code tags/all(t: ...)} a {@code NOT EXISTS} over the relation of the tags
 * in the same statement, bound to the document and to the scope read -- the
 * tenant by the ORM and the policy --; a token the scope does not declare
 * matches no row and the vocabulary is not read (ADR-0054).
 */
public final class FilterClause {

    /** The alias of the document in the statement the clause belongs to. */
    static final String DOCUMENT = "d";

    private static final String ESCAPE = "!";
    private static final Set<String> WHOLE_TYPES = Set.of("SByte", "Byte", "Int16", "Int32", "Int64");
    private static final String NULL = "null";

    private static final FilterClause NONE = new FilterClause("", Map.of(), false, false, Optional.empty());

    private final String condition;
    private final Map<String, Object> parameters;
    private final boolean actor;
    private final boolean existence;
    private final Optional<Filter.Refusal> refusal;

    private FilterClause(String condition, Map<String, Object> parameters, boolean actor, boolean existence,
                         Optional<Filter.Refusal> refusal) {
        this.condition = condition;
        this.parameters = Map.copyOf(parameters);
        this.actor = actor;
        this.existence = existence;
        this.refusal = refusal;
    }

    /** The clause of a query without a filter: no condition. */
    public static FilterClause none() {
        return NONE;
    }

    /**
     * The clause of {@code filter}, its fields resolved against the model; a
     * clause that holds its refusal ({@link #refusal}) where the filter holds
     * one from the parser or names what the service does not carry, which the
     * domain raises before anything is read.
     */
    public static FilterClause of(Filter filter) {
        if (filter.refusal().isPresent()) {
            return refused(filter.refusal().get());
        }
        Translation translation = new Translation();
        try {
            String condition = translation.predicate(filter.expression()
                .orElseThrow(() -> new IllegalStateException("a filter without a refusal holds its expression")));
            return new FilterClause(condition, translation.parameters, translation.actor, translation.existence,
                Optional.empty());
        } catch (IllegalArgumentException uncarried) {
            return refused(Filter.Refusal.invalid(String.valueOf(uncarried.getMessage())));
        }
    }

    private static FilterClause refused(Filter.Refusal refusal) {
        return new FilterClause("", Map.of(), false, false, Optional.of(refusal));
    }

    /**
     * Why the filter is refused, where it is: {@code PREDICATE_UNKNOWN} or
     * {@code ARGUMENT_INVALID}, as the class names them; such a clause holds
     * no condition and is never part of a statement.
     */
    public Optional<Filter.Refusal> refusal() {
        return refusal;
    }

    /** The condition, to follow the conditions of the statement; empty where the query has no filter. */
    public String where() {
        return condition.isEmpty() ? "" : " AND " + condition;
    }

    /** Binds the values of the filter to {@code query}. */
    public void bind(Query query) {
        parameters.forEach(query::setParameter);
    }

    /** Whether the filter touches a field that names a person ({@link QueryModel.Field#actor}), in any branch. */
    public boolean touchesActor() {
        return actor;
    }

    /** Whether the filter names {@code existence} anywhere, so that it alone decides which documents it takes. */
    public boolean namesExistence() {
        return existence;
    }

    /** One walk over the tree, collecting the parameters and what the filter touches. */
    private static final class Translation {

        private final Map<String, Object> parameters = new LinkedHashMap<>();
        private boolean actor;
        private boolean existence;
        private int lambdas;

        /** A condition that is true or false for every document. */
        String predicate(Expression expression) {
            return switch (expression) {
                case Binary binary when binary.getOperator() == BinaryOperatorKind.AND
                    || binary.getOperator() == BinaryOperatorKind.OR -> "(" + predicate(binary.getLeftOperand())
                    + " " + binary.getOperator().name() + " " + predicate(binary.getRightOperand()) + ")";
                case Unary unary when unary.getOperator() == UnaryOperatorKind.NOT -> "(NOT "
                    + predicate(unary.getOperand()) + ")";
                case Binary binary when binary.getOperator() == BinaryOperatorKind.IN -> in(binary);
                case Binary binary -> comparison(binary);
                case Method method -> function(method);
                case Member member -> lambda(member);
                default -> throw invalid(expression);
            };
        }

        /** {@code field op literal}, or {@code literal op field}, which reads the other way round. */
        private String comparison(Binary binary) {
            Optional<Operator> operator = Operator.of(binary.getOperator());
            Expression left = binary.getLeftOperand();
            Expression right = binary.getRightOperand();
            if (operator.isEmpty()) {
                throw invalid(binary);
            }
            if (left instanceof Literal && right instanceof Member) {
                return compared(field(right, binary), operator.get().mirrored(), (Literal) left);
            }
            if (left instanceof Member && right instanceof Literal literal) {
                return compared(field(left, binary), operator.get(), literal);
            }
            throw invalid(binary);
        }

        private String compared(QueryModel.Field field, Operator operator, Literal literal) {
            String path = path(field);
            if (absent(literal)) {
                if (!field.absent() || (operator != Operator.EQ && operator != Operator.NE)) {
                    throw invalid(field);
                }
                return path + (operator == Operator.EQ ? " IS NULL" : " IS NOT NULL");
            }
            if (field.kind() == QueryModel.Kind.TOKENS) {
                throw invalid(field);
            }
            String parameter = bound(value(field, literal));
            String compared = path + " " + operator.jpql + " " + parameter;
            if (!field.absent()) {
                return compared;
            }
            return operator == Operator.NE ? "(" + path + " IS NULL OR " + compared + ")" : present(field, compared);
        }

        /** {@code field in (literal, ...)}; {@code in} without a list ({@code title in 'a'}) is not carried. */
        private String in(Binary binary) {
            QueryModel.Field field = field(binary.getLeftOperand(), binary);
            if (field.kind() == QueryModel.Kind.TOKENS || binary.getExpressions() == null) {
                throw invalid(field);
            }
            List<Object> values = new ArrayList<>();
            for (Expression item : binary.getExpressions()) {
                if (!(item instanceof Literal literal) || absent(literal)) {
                    throw invalid(field);
                }
                values.add(value(field, literal));
            }
            String compared = path(field) + " IN " + bound(values);
            return field.absent() ? present(field, compared) : compared;
        }

        /** {@code compared}, and false where the document lacks {@code field}. */
        private static String present(QueryModel.Field field, String compared) {
            return "(" + path(field) + " IS NOT NULL AND " + compared + ")";
        }

        /** {@code contains}, {@code startswith} or {@code endswith} on a text field and a text literal. */
        private String function(Method method) {
            List<Expression> operands = method.getParameters();
            boolean carried = method.getMethod() == MethodKind.CONTAINS || method.getMethod() == MethodKind.STARTSWITH
                || method.getMethod() == MethodKind.ENDSWITH;
            if (!carried || operands.size() != 2 || !(operands.get(0) instanceof Member)
                    || !(operands.get(1) instanceof Literal literal)) {
                throw invalid(method);
            }
            QueryModel.Field field = field(operands.get(0), method);
            if (field.kind() != QueryModel.Kind.TEXT || absent(literal)) {
                throw invalid(field);
            }
            String escaped = escaped((String) value(field, literal));
            String pattern = switch (method.getMethod()) {
                case STARTSWITH -> escaped + "%";
                case ENDSWITH -> "%" + escaped;
                default -> "%" + escaped + "%";
            };
            String compared = path(field) + " LIKE " + bound(pattern) + " ESCAPE '" + ESCAPE + "'";
            return field.absent() ? present(field, compared) : compared;
        }

        /**
         * {@code tags/any(t: ...)} or {@code tags/all(t: ...)}, in the relation
         * of the tags, each with its predicate; {@code tags/any()} without one is
         * refused, so that every subquery holds a comparison and
         * {@link QueryModel#COMPARISONS_MAXIMUM} bounds their number.
         */
        private String lambda(Member member) {
            List<UriResource> parts = member.getResourcePath().getUriResourceParts();
            if (parts.size() != 2 || !(parts.get(0) instanceof UriResourcePrimitiveProperty property)) {
                throw invalid(member);
            }
            QueryModel.Field field = named(property.getProperty().getName());
            if (field.kind() != QueryModel.Kind.TOKENS) {
                throw invalid(field);
            }
            String alias = "t" + lambdas++;
            String bound = "SELECT 1 FROM TagAttachment " + alias + " WHERE " + alias + ".documentId = " + DOCUMENT
                + ".id AND " + alias + ".scopeId = :scope";
            return switch (parts.get(1)) {
                case UriResourceLambdaAny any when any.getExpression() != null -> "EXISTS (" + bound + " AND "
                    + token(any.getExpression(), any.getLambdaVariable(), alias, field) + ")";
                case UriResourceLambdaAll all -> "NOT EXISTS (" + bound + " AND NOT "
                    + token(all.getExpression(), all.getLambdaVariable(), alias, field) + ")";
                default -> throw invalid(field);
            };
        }

        /**
         * The body of a lambda over the tokens: {@code eq} and {@code in} on
         * the variable, joined by the logical operators.
         */
        private String token(Expression expression, String variable, String alias, QueryModel.Field field) {
            return switch (expression) {
                case Binary binary when binary.getOperator() == BinaryOperatorKind.AND
                    || binary.getOperator() == BinaryOperatorKind.OR -> "(" + token(binary.getLeftOperand(),
                    variable, alias, field) + " " + binary.getOperator().name() + " " + token(binary.getRightOperand(),
                    variable, alias, field) + ")";
                case Unary unary when unary.getOperator() == UnaryOperatorKind.NOT -> "(NOT " + token(
                    unary.getOperand(), variable, alias, field) + ")";
                case Binary binary when binary.getOperator() == BinaryOperatorKind.EQ -> {
                    Expression left = binary.getLeftOperand();
                    Expression right = binary.getRightOperand();
                    Literal literal = null;
                    if (variable(left, variable) && right instanceof Literal named) {
                        literal = named;
                    } else if (variable(right, variable) && left instanceof Literal named) {
                        literal = named;
                    }
                    if (literal == null || !text(literal)) {
                        throw invalid(field);
                    }
                    yield "(" + alias + ".token = " + bound(unquoted(literal)) + ")";
                }
                case Binary binary when binary.getOperator() == BinaryOperatorKind.IN -> {
                    if (!variable(binary.getLeftOperand(), variable) || binary.getExpressions() == null) {
                        throw invalid(field);
                    }
                    List<Object> tokens = new ArrayList<>();
                    for (Expression item : binary.getExpressions()) {
                        if (!(item instanceof Literal literal) || !text(literal)) {
                            throw invalid(field);
                        }
                        tokens.add(unquoted(literal));
                    }
                    yield "(" + alias + ".token IN " + bound(tokens) + ")";
                }
                default -> throw invalid(field);
            };
        }

        private static boolean variable(Expression expression, String variable) {
            if (!(expression instanceof Member member)) {
                return false;
            }
            List<UriResource> parts = member.getResourcePath().getUriResourceParts();
            return parts.size() == 1 && parts.get(0) instanceof UriResourceLambdaVariable named
                && named.getVariableName().equals(variable);
        }

        /** The field a member names: a property of the document, and nothing after it. */
        private QueryModel.Field field(Expression expression, Expression whole) {
            if (!(expression instanceof Member member)) {
                throw invalid(whole);
            }
            List<UriResource> parts = member.getResourcePath().getUriResourceParts();
            if (!(parts.get(0) instanceof UriResourcePrimitiveProperty property)) {
                throw invalid(whole);
            }
            QueryModel.Field field = named(property.getProperty().getName());
            if (parts.size() != 1) {
                throw invalid(field);
            }
            return field;
        }

        /**
         * The field of the model named {@code name}, which the parser resolved
         * against the model, marked as touched.
         */
        private QueryModel.Field named(String name) {
            QueryModel.Field field = QueryModel.Field.named(name)
                .orElseThrow(() -> new IllegalStateException("the parser resolves every field against the model"));
            actor |= field.actor();
            existence |= field == QueryModel.Field.EXISTENCE;
            return field;
        }

        /** The value of {@code literal} as {@code field} holds it; {@code ARGUMENT_INVALID} where its type differs. */
        private static Object value(QueryModel.Field field, Literal literal) {
            return switch (field.kind()) {
                case TEXT -> {
                    if (!text(literal)) {
                        throw invalid(field);
                    }
                    yield unquoted(literal);
                }
                case TIME -> {
                    if (!typed(literal, "DateTimeOffset")) {
                        throw invalid(field);
                    }
                    try {
                        yield OffsetDateTime.parse(literal.getText()).toInstant();
                    } catch (DateTimeParseException unreadable) {
                        throw invalid(field);
                    }
                }
                case WHOLE -> {
                    EdmType type = literal.getType();
                    if (type == null || !WHOLE_TYPES.contains(type.getName())) {
                        throw invalid(field);
                    }
                    try {
                        yield Long.parseLong(literal.getText());
                    } catch (NumberFormatException outOfRange) {
                        throw invalid(field);
                    }
                }
                case TOKENS -> throw invalid(field);
            };
        }

        /** Whether {@code literal} is {@code null}, which names no value. */
        private static boolean absent(Literal literal) {
            return NULL.equals(literal.getText()) && literal.getType() == null;
        }

        private static boolean text(Literal literal) {
            return typed(literal, "String");
        }

        private static boolean typed(Literal literal, String name) {
            EdmType type = literal.getType();
            return type != null && "Edm".equals(type.getNamespace()) && name.equals(type.getName());
        }

        /** The text of a string literal: its quotes taken off, each doubled quote in it one. */
        private static String unquoted(Literal literal) {
            String text = literal.getText();
            String quote = text.startsWith("%27") ? "%27" : "'";
            String inner = text.substring(quote.length(), text.length() - (text.endsWith("%27") ? 3 : 1));
            return inner.replace("''", "'");
        }

        private static String escaped(String value) {
            return value.replace(ESCAPE, ESCAPE + ESCAPE).replace("%", ESCAPE + "%").replace("_", ESCAPE + "_");
        }

        private String bound(Object value) {
            String name = "f" + parameters.size();
            parameters.put(name, value);
            return ":" + name;
        }

        private static String path(QueryModel.Field field) {
            return DOCUMENT + "." + field.attribute();
        }

        /** What the service does not carry on the field: the refusal names the field. */
        private static IllegalArgumentException invalid(QueryModel.Field field) {
            return new IllegalArgumentException(field.offender());
        }

        /**
         * {@code ARGUMENT_INVALID} on a part of the tree the service does not
         * carry, naming the first field in it where it names one, else
         * {@code filter}.
         */
        private static IllegalArgumentException invalid(Expression expression) {
            return new IllegalArgumentException(first(expression).map(QueryModel.Field::offender)
                .orElse(QueryModel.ARGUMENT));
        }

        private static Optional<QueryModel.Field> first(Expression expression) {
            return switch (expression) {
                case Binary binary -> first(binary.getLeftOperand())
                    .or(() -> Optional.ofNullable(binary.getRightOperand()).flatMap(Translation::first))
                    .or(() -> binary.getExpressions() == null ? Optional.empty() : binary.getExpressions().stream()
                        .map(Translation::first).flatMap(Optional::stream).findFirst());
                case Unary unary -> first(unary.getOperand());
                case Method method -> method.getParameters().stream().map(Translation::first).flatMap(Optional::stream)
                    .findFirst();
                case Member member when member.getResourcePath().getUriResourceParts().get(0)
                    instanceof UriResourcePrimitiveProperty property -> {
                    yield QueryModel.Field.named(property.getProperty().getName());
                }
                default -> Optional.empty();
            };
        }
    }

    /** The comparisons the service carries, each with its operator in JPQL. */
    private enum Operator {
        EQ("="), NE("<>"), GT(">"), GE(">="), LT("<"), LE("<=");

        private final String jpql;

        Operator(String jpql) {
            this.jpql = jpql;
        }

        static Optional<Operator> of(BinaryOperatorKind kind) {
            return switch (kind) {
                case EQ -> Optional.of(EQ);
                case NE -> Optional.of(NE);
                case GT -> Optional.of(GT);
                case GE -> Optional.of(GE);
                case LT -> Optional.of(LT);
                case LE -> Optional.of(LE);
                default -> Optional.empty();
            };
        }

        /** The operator that compares the same with the operands swapped. */
        Operator mirrored() {
            return switch (this) {
                case GT -> LT;
                case GE -> LE;
                case LT -> GT;
                case LE -> GE;
                case EQ, NE -> this;
            };
        }
    }

    /** For the tests of the translation: the parameters, by name. */
    Map<String, Object> parameters() {
        return parameters;
    }

    /** For the tests of the translation: the condition itself. */
    String condition() {
        return condition;
    }
}
