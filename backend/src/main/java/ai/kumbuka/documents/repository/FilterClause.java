/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Availability;
import ai.kumbuka.documents.domain.Document;
import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.MachineField;
import ai.kumbuka.documents.domain.QueryModel;
import ai.kumbuka.documents.domain.SummaryState;
import ai.kumbuka.documents.domain.TimeRange;
import jakarta.persistence.Query;
import org.apache.olingo.commons.api.edm.EdmType;
import org.apache.olingo.server.api.uri.UriResource;
import org.apache.olingo.server.api.uri.UriResourceLambdaAll;
import org.apache.olingo.server.api.uri.UriResourceLambdaAny;
import org.apache.olingo.server.api.uri.UriResourceLambdaVariable;
import org.apache.olingo.server.api.uri.UriResourceNavigation;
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

import java.time.Instant;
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
 * of a filter are resolved against the model, for both targets: the fields of
 * a document for the target {@code document}, the fields of a section and,
 * under {@code document/}, those of its document for the target
 * {@code section}. A field the model does not know is
 * {@code PREDICATE_UNKNOWN} (the parser found it, and the filter holds the
 * refusal), an operator or a function the service does not carry and a
 * literal of the wrong type, and a time outside the years 1 to 9999 in UTC
 * (the range of the service, {@link TimeRange}), are {@code ARGUMENT_INVALID}, each naming
 * {@code filter.<field>} -- {@code filter.document.<field>} for a field of the
 * document of a section -- where a field is concerned and {@code filter}
 * otherwise, and none repeating a value the caller sent. A refused filter
 * yields a clause that holds the refusal ({@link #refusal}) and no condition;
 * the domain raises it.
 *
 * <p>The translation writes no text of the caller into the statement: every
 * value is a parameter bound by name ({@code :f0}, {@code :f1}, ...), every
 * attribute comes from the fixed table of the model
 * ({@link QueryModel.Property#attribute}), and every operator and every
 * value the service computes -- the stored availabilities that can expire,
 * {@code expired}, {@code trashed} -- from a constant of the service. A value
 * of {@code contains}, {@code startswith} and {@code endswith} has {@code %},
 * {@code _} and the escape character of the pattern escaped, so that it never
 * becomes a pattern. The statement of a page names the document
 * {@value #DOCUMENT} and, for the target {@code section}, the section
 * {@value #SECTION}; a statement of an expansion, which holds a filter of a
 * relation over the object at the other end of an edge, names them by
 * aliases of its own and gives each clause a prefix of its parameters and of
 * the aliases of its subqueries ({@link #aliased}), so that several clauses
 * stand in one statement apart.
 *
 * <p>Each comparison is two-valued, as OData reads a comparison: on a field an
 * object may lack, {@code eq}, {@code gt}, {@code ge}, {@code lt},
 * {@code le}, {@code in} and the text functions are false where the field is
 * absent, and {@code ne} true, so that {@code not} turns every one into its
 * opposite. {@code tags/any(t: ...)} is an {@code EXISTS} and
 * {@code tags/all(t: ...)} a {@code NOT EXISTS} over the relation of the tags
 * in the same statement, bound to the object whose tags they are -- the
 * section, or under {@code document/} its document -- and to the scope read,
 * the tenant by the ORM and the policy; a token the scope does not declare
 * matches no row and the vocabulary is not read (ADR-0054).
 *
 * <p>On a section, {@code availability} compares the value a read shows at
 * the time of the call ({@link Availability#at}): {@code expired} where the
 * stored value is {@code active} or {@code inactive} and the window has ended
 * at that time, else the stored value; {@code existence} compares
 * {@code trashed} where the document lies in the trash, else the stored value
 * (REA-0001 A5); and {@code size} the size of the body in bytes of UTF-8, as
 * the store counts it. {@code derived_summary_state} is an {@code EXISTS} or a
 * {@code NOT EXISTS} over the relation of the machine fields in the same
 * statement, bound to the object and to the scope read, the tenant by the ORM
 * and the policy: {@code absent} where the object carries no machine summary,
 * {@code present} where its input version is the version of the object,
 * {@code stale} where it is another ({@link SummaryState}); a value that is
 * none of the three matches no object with {@code eq}, and every object with
 * {@code ne}.
 */
public final class FilterClause {

    /** The alias of the document in the statement the clause belongs to. */
    static final String DOCUMENT = "d";

    /** The alias of the section in a statement of the target {@code section}. */
    static final String SECTION = "s";

    private static final String ESCAPE = "!";
    private static final Set<String> WHOLE_TYPES = Set.of("SByte", "Byte", "Int16", "Int32", "Int64");
    private static final String NULL = "null";
    private static final String NOTHING = "1 = 0";
    private static final String AND = " AND ";
    private static final String EXISTS = "EXISTS (";
    private static final String NOT = "(NOT ";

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
     * The clause of {@code filter} of the target {@code document}, its fields
     * resolved against the model of a document; a clause that holds its
     * refusal ({@link #refusal}) where the filter holds one from the parser or
     * names what the service does not carry, which the domain raises before
     * anything is read.
     */
    public static FilterClause of(Filter filter) {
        return translated(filter, new Translation(QueryModel.Target.DOCUMENT, Optional.empty(), DOCUMENT, SECTION,
            ""));
    }

    /**
     * The clause of {@code filter} of the target {@code section}, its fields
     * resolved against the model of a section and, under {@code document/},
     * of its document, the availability compared as a read at {@code now}
     * shows it; a clause that holds its refusal where the filter holds one.
     *
     * @param filter the filter, read for the target {@code section}
     * @param now    the time of the service clock the call reads at, the one its answer computes the
     *               availability at
     */
    public static FilterClause ofSections(Filter filter, Instant now) {
        return translated(filter, new Translation(QueryModel.Target.SECTION, Optional.of(now), DOCUMENT, SECTION,
            ""));
    }

    /**
     * Whether {@code filter}, read for {@code target}, is carried as a filter
     * of a relation of {@code expand}: a clause that holds the refusal where
     * the filter holds one or names what the service does not carry, and
     * tells whether it touches a field naming a person. Its condition is
     * never part of a statement; a statement of an expansion translates the
     * filter again, under the aliases of its own ({@link #aliased}). Whether
     * a filter is carried does not depend on the time a section's
     * availability is compared at, so none is taken here.
     */
    public static FilterClause verdict(Filter filter, QueryModel.Target target) {
        return translated(filter, new Translation(target, Optional.of(Instant.EPOCH), DOCUMENT, SECTION, ""));
    }

    /**
     * The clause of {@code filter} read for {@code target}, in a statement
     * that names the document {@code document} and the section
     * {@code section}, its parameters and the aliases of its subqueries
     * beginning with {@code names}, so that several clauses stand in one
     * statement apart: the condition of an expansion over the object at the
     * other end of an edge ({@link EdgeCondition}).
     */
    static FilterClause aliased(Filter filter, QueryModel.Target target, Instant now, String document,
                                String section, String names) {
        return translated(filter, new Translation(target, Optional.of(now), document, section, names));
    }

    private static FilterClause translated(Filter filter, Translation translation) {
        if (filter.refusal().isPresent()) {
            return refused(filter.refusal().get());
        }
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
        return condition.isEmpty() ? "" : AND + condition;
    }

    /** Binds the values of the filter to {@code query}. */
    public void bind(Query query) {
        parameters.forEach(query::setParameter);
    }

    /**
     * Whether the filter touches a field that names a person
     * ({@link QueryModel.Property#actor}), in any branch, under
     * {@code document/} too.
     */
    public boolean touchesActor() {
        return actor;
    }

    /**
     * Whether the filter names {@code existence} anywhere -- of a section or,
     * under {@code document/}, of its document --, so that it alone decides
     * which objects it takes.
     */
    public boolean namesExistence() {
        return existence;
    }

    /**
     * A field the filter reaches: a field of the object listed, or, for the
     * target {@code section}, under {@code document/} a field of its document.
     *
     * @param property  the field
     * @param navigated whether it is reached under {@code document/}
     */
    private record Reach(QueryModel.Property property, boolean navigated) {

        /** The path a refusal names the field by: {@code filter.<field>} or {@code filter.document.<field>}. */
        String offender() {
            return QueryModel.ARGUMENT + (navigated ? "." + QueryModel.DOCUMENT_NAVIGATION : "") + "."
                + property.member();
        }

        /** The attribute of a machine field or of a tag attachment that names the object whose field it is. */
        String owner() {
            return property instanceof QueryModel.SectionField ? "sectionId" : "documentId";
        }
    }

    /** One walk over the tree, collecting the parameters and what the filter touches. */
    private static final class Translation {

        private final QueryModel.Target target;
        private final Optional<Instant> now;
        private final String document;
        private final String section;
        private final String names;
        private final Map<String, Object> parameters = new LinkedHashMap<>();
        private boolean actor;
        private boolean existence;
        private int lambdas;
        private int machines;

        Translation(QueryModel.Target target, Optional<Instant> now, String document, String section,
                    String names) {
            this.target = target;
            this.now = now;
            this.document = document;
            this.section = section;
            this.names = names;
        }

        /** The alias of the object whose field {@code reach} is. */
        private String alias(Reach reach) {
            return reach.property() instanceof QueryModel.SectionField ? section : document;
        }

        /** A condition that is true or false for every object. */
        String predicate(Expression expression) {
            return switch (expression) {
                case Binary binary when binary.getOperator() == BinaryOperatorKind.AND
                    || binary.getOperator() == BinaryOperatorKind.OR -> "(" + predicate(binary.getLeftOperand())
                    + " " + binary.getOperator().name() + " " + predicate(binary.getRightOperand()) + ")";
                case Unary unary when unary.getOperator() == UnaryOperatorKind.NOT -> NOT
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

        private String compared(Reach reach, Operator operator, Literal literal) {
            QueryModel.Property field = reach.property();
            boolean equality = operator == Operator.EQ || operator == Operator.NE;
            if (field.kind() == QueryModel.Kind.STATE) {
                return comparedState(reach, operator, literal);
            }
            if (absent(literal)) {
                if (!field.absent() || !equality) {
                    throw invalid(reach);
                }
                return path(reach) + (operator == Operator.EQ ? " IS NULL" : " IS NOT NULL");
            }
            if (field.kind() == QueryModel.Kind.TOKENS || (field.kind() == QueryModel.Kind.TRUTH && !equality)) {
                throw invalid(reach);
            }
            String parameter = bound(value(reach, literal));
            String compared = path(reach) + " " + operator.jpql + " " + parameter;
            if (!field.absent()) {
                return compared;
            }
            return operator == Operator.NE ? "(" + path(reach) + " IS NULL OR " + compared + ")"
                : present(reach, compared);
        }

        /** {@code derived_summary_state eq 'state'} or {@code ne}; every other comparison of it is not carried. */
        private String comparedState(Reach reach, Operator operator, Literal literal) {
            if ((operator != Operator.EQ && operator != Operator.NE) || !text(literal)) {
                throw invalid(reach);
            }
            String state = state(reach, unquoted(literal));
            return operator == Operator.EQ ? state : NOT + state + ")";
        }

        /**
         * {@code field in (literal, ...)}; {@code in} without a list
         * ({@code title in 'a'}) is not carried, nor {@code in} on the tags or
         * on a truth value.
         */
        private String in(Binary binary) {
            Reach reach = field(binary.getLeftOperand(), binary);
            QueryModel.Kind kind = reach.property().kind();
            if (kind == QueryModel.Kind.TOKENS || kind == QueryModel.Kind.TRUTH || binary.getExpressions() == null) {
                throw invalid(reach);
            }
            if (kind == QueryModel.Kind.STATE) {
                return inStates(reach, binary.getExpressions());
            }
            List<Object> values = new ArrayList<>();
            for (Expression item : binary.getExpressions()) {
                if (!(item instanceof Literal literal) || absent(literal)) {
                    throw invalid(reach);
                }
                values.add(value(reach, literal));
            }
            String compared = path(reach) + " IN " + bound(values);
            return reach.property().absent() ? present(reach, compared) : compared;
        }

        /**
         * {@code derived_summary_state in ('state', ...)}: one condition per
         * state the list names, each once; a list that names none is a
         * condition no object meets.
         */
        private String inStates(Reach reach, List<Expression> items) {
            List<String> values = new ArrayList<>();
            for (Expression item : items) {
                if (!(item instanceof Literal literal) || !text(literal)) {
                    throw invalid(reach);
                }
                values.add(unquoted(literal));
            }
            List<String> states = SummaryState.VALUES.stream().filter(values::contains).toList();
            return states.isEmpty() ? NOTHING : "(" + String.join(" OR ", states.stream()
                .map(state -> state(reach, state)).toList()) + ")";
        }

        /** {@code compared}, and false where the object lacks the field of {@code reach}. */
        private String present(Reach reach, String compared) {
            return "(" + path(reach) + " IS NOT NULL" + AND + compared + ")";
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
            Reach reach = field(operands.get(0), method);
            if (reach.property().kind() != QueryModel.Kind.TEXT || absent(literal)) {
                throw invalid(reach);
            }
            String escaped = escaped((String) value(reach, literal));
            String pattern = switch (method.getMethod()) {
                case STARTSWITH -> escaped + "%";
                case ENDSWITH -> "%" + escaped;
                default -> "%" + escaped + "%";
            };
            String compared = path(reach) + " LIKE " + bound(pattern) + " ESCAPE '" + ESCAPE + "'";
            return reach.property().absent() ? present(reach, compared) : compared;
        }

        /**
         * {@code tags/any(t: ...)} or {@code tags/all(t: ...)}, in the relation
         * of the tags, each with its predicate, on the tags of the section or,
         * under {@code document/}, of its document; {@code tags/any()} without
         * one is refused, so that every subquery holds a comparison and
         * {@link QueryModel#COMPARISONS_MAXIMUM} bounds their number. A member
         * that is no lambda -- a truth value without a comparison
         * ({@code protected}) among them -- is refused naming its field.
         */
        private String lambda(Member member) {
            List<UriResource> parts = member.getResourcePath().getUriResourceParts();
            int first = first(parts, member);
            Reach reach = named(parts.get(first), member, first > 0);
            if (parts.size() != first + 2 || reach.property().kind() != QueryModel.Kind.TOKENS) {
                throw invalid(reach);
            }
            String alias = names + "t" + lambdas++;
            String bound = "SELECT 1 FROM TagAttachment " + alias + " WHERE " + alias + "." + reach.owner() + " = "
                + alias(reach) + ".id AND " + alias + ".scopeId = :scope";
            return switch (parts.get(first + 1)) {
                case UriResourceLambdaAny any when any.getExpression() != null -> EXISTS + bound + AND
                    + token(any.getExpression(), any.getLambdaVariable(), alias, reach) + ")";
                case UriResourceLambdaAll all -> "NOT " + EXISTS + bound + " AND NOT "
                    + token(all.getExpression(), all.getLambdaVariable(), alias, reach) + ")";
                default -> throw invalid(reach);
            };
        }

        /**
         * The body of a lambda over the tokens: {@code eq} and {@code in} on
         * the variable, joined by the logical operators.
         */
        private String token(Expression expression, String variable, String alias, Reach reach) {
            return switch (expression) {
                case Binary binary when binary.getOperator() == BinaryOperatorKind.AND
                    || binary.getOperator() == BinaryOperatorKind.OR -> "(" + token(binary.getLeftOperand(),
                    variable, alias, reach) + " " + binary.getOperator().name() + " " + token(binary.getRightOperand(),
                    variable, alias, reach) + ")";
                case Unary unary when unary.getOperator() == UnaryOperatorKind.NOT -> NOT + token(
                    unary.getOperand(), variable, alias, reach) + ")";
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
                        throw invalid(reach);
                    }
                    yield "(" + alias + ".token = " + bound(unquoted(literal)) + ")";
                }
                case Binary binary when binary.getOperator() == BinaryOperatorKind.IN -> {
                    if (!variable(binary.getLeftOperand(), variable) || binary.getExpressions() == null) {
                        throw invalid(reach);
                    }
                    List<Object> tokens = new ArrayList<>();
                    for (Expression item : binary.getExpressions()) {
                        if (!(item instanceof Literal literal) || !text(literal)) {
                            throw invalid(reach);
                        }
                        tokens.add(unquoted(literal));
                    }
                    yield "(" + alias + ".token IN " + bound(tokens) + ")";
                }
                default -> throw invalid(reach);
            };
        }

        /**
         * The condition that the machine-maintained summary of the object of
         * {@code reach} is in the state {@code value}, in the relation of the
         * machine fields, bound to the object and to the scope read; for a
         * value that is no state, a condition no object meets.
         */
        private String state(Reach reach, String value) {
            if (!SummaryState.VALUES.contains(value)) {
                return NOTHING;
            }
            String alias = names + "m" + machines++;
            String bound = "SELECT 1 FROM MachineField " + alias + " WHERE " + alias + "." + reach.owner() + " = "
                + alias(reach) + ".id AND " + alias + ".scopeId = :scope" + AND + alias + ".name = "
                + bound(MachineField.SUMMARY);
            String version = alias(reach) + ".version";
            return switch (value) {
                case SummaryState.ABSENT -> "NOT " + EXISTS + bound + ")";
                case SummaryState.PRESENT -> EXISTS + bound + AND + alias + ".inputVersion = " + version + ")";
                default -> EXISTS + bound + AND + alias + ".inputVersion <> " + version + ")";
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

        /**
         * The field a member names: a property of the object listed, or, for
         * the target {@code section}, {@code document/} and a property of the
         * document; nothing after it.
         */
        private Reach field(Expression expression, Expression whole) {
            if (!(expression instanceof Member member)) {
                throw invalid(whole);
            }
            List<UriResource> parts = member.getResourcePath().getUriResourceParts();
            int first = first(parts, whole);
            Reach reach = named(parts.get(first), whole, first > 0);
            if (parts.size() != first + 1) {
                throw invalid(reach);
            }
            return reach;
        }

        /**
         * The index of the part that names the field: 0, or 1 after
         * {@code document/} on a section; {@code ARGUMENT_INVALID} on anything
         * else before it -- {@code $it}, {@code document} alone.
         */
        private int first(List<UriResource> parts, Expression whole) {
            if (parts.get(0) instanceof UriResourceNavigation navigation) {
                if (target != QueryModel.Target.SECTION || parts.size() < 2
                        || !QueryModel.DOCUMENT_NAVIGATION.equals(navigation.getProperty().getName())) {
                    throw invalid(whole);
                }
                return 1;
            }
            return 0;
        }

        /**
         * The field of the model {@code part} names, which the parser resolved
         * against the model, marked as touched: of the document where the
         * target is {@code document} or the part follows {@code document/},
         * else of the section.
         */
        private Reach named(UriResource part, Expression whole, boolean navigated) {
            if (!(part instanceof UriResourcePrimitiveProperty property)) {
                throw invalid(whole);
            }
            String name = property.getProperty().getName();
            QueryModel.Property field = target == QueryModel.Target.DOCUMENT || navigated
                ? QueryModel.Field.named(name).orElseThrow(Translation::unresolved)
                : QueryModel.SectionField.named(name).orElseThrow(Translation::unresolved);
            actor |= field.actor();
            existence |= field == QueryModel.Field.EXISTENCE || field == QueryModel.SectionField.EXISTENCE;
            return new Reach(field, navigated);
        }

        private static IllegalStateException unresolved() {
            return new IllegalStateException("the parser resolves every field against the model");
        }

        /**
         * The expression a field is compared by: its attribute, but for the
         * fields of a section a read computes -- the availability at the time
         * of the call, the existence with the trash of the document, and the
         * size of the body in bytes, counted by the store without the body
         * being read.
         */
        private String path(Reach reach) {
            QueryModel.Property field = reach.property();
            if (field == QueryModel.SectionField.SIZE) {
                return "cast(octet_length(" + section + "." + field.attribute() + ") as Long)";
            }
            if (field == QueryModel.SectionField.AVAILABILITY) {
                String stored = section + "." + field.attribute();
                return "CASE WHEN " + stored + " IN ('" + Availability.ACTIVE + "', '" + Availability.INACTIVE
                    + "')" + AND + section + ".validUntil IS NOT NULL" + AND + section + ".validUntil <= "
                    + bound(now.orElseThrow(() -> new IllegalStateException("a filter of sections reads at a time")))
                    + " THEN '" + Availability.EXPIRED + "' ELSE " + stored + " END";
            }
            if (field == QueryModel.SectionField.EXISTENCE) {
                return "CASE WHEN " + document + ".existence = '" + Document.TRASHED + "' THEN '" + Document.TRASHED
                    + "' ELSE " + section + "." + field.attribute() + " END";
            }
            return alias(reach) + "." + field.attribute();
        }

        /** The value of {@code literal} as the field holds it; {@code ARGUMENT_INVALID} where its type differs. */
        private static Object value(Reach reach, Literal literal) {
            return switch (reach.property().kind()) {
                case TEXT -> {
                    if (!text(literal)) {
                        throw invalid(reach);
                    }
                    yield unquoted(literal);
                }
                case TIME -> {
                    if (!typed(literal, "DateTimeOffset")) {
                        throw invalid(reach);
                    }
                    Instant time;
                    try {
                        time = OffsetDateTime.parse(literal.getText()).toInstant();
                    } catch (DateTimeParseException unreadable) {
                        throw invalid(reach);
                    }
                    if (!TimeRange.holds(time)) {
                        throw invalid(reach);
                    }
                    yield time;
                }
                case WHOLE -> {
                    EdmType type = literal.getType();
                    if (type == null || !WHOLE_TYPES.contains(type.getName())) {
                        throw invalid(reach);
                    }
                    try {
                        yield Long.parseLong(literal.getText());
                    } catch (NumberFormatException outOfRange) {
                        throw invalid(reach);
                    }
                }
                case TRUTH -> {
                    if (!typed(literal, "Boolean")) {
                        throw invalid(reach);
                    }
                    yield Boolean.parseBoolean(literal.getText());
                }
                case TOKENS, STATE -> throw invalid(reach);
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
            String name = names + "f" + parameters.size();
            parameters.put(name, value);
            return ":" + name;
        }

        /** What the service does not carry on the field: the refusal names the field. */
        private static IllegalArgumentException invalid(Reach reach) {
            return new IllegalArgumentException(reach.offender());
        }

        /**
         * {@code ARGUMENT_INVALID} on a part of the tree the service does not
         * carry, naming the first field in it where it names one, else
         * {@code filter}.
         */
        private static IllegalArgumentException invalid(Expression expression) {
            return new IllegalArgumentException(offender(expression).orElse(QueryModel.ARGUMENT));
        }

        /**
         * The path the first field in {@code expression} is named by:
         * {@code filter.<field>}, or {@code filter.document.<field>} after
         * {@code document/}.
         */
        private static Optional<String> offender(Expression expression) {
            return switch (expression) {
                case Binary binary -> offender(binary.getLeftOperand())
                    .or(() -> Optional.ofNullable(binary.getRightOperand()).flatMap(Translation::offender))
                    .or(() -> binary.getExpressions() == null ? Optional.empty() : binary.getExpressions().stream()
                        .map(Translation::offender).flatMap(Optional::stream).findFirst());
                case Unary unary -> offender(unary.getOperand());
                case Method method -> method.getParameters().stream().map(Translation::offender)
                    .flatMap(Optional::stream).findFirst();
                case Member member -> offender(member.getResourcePath().getUriResourceParts());
                default -> Optional.empty();
            };
        }

        private static Optional<String> offender(List<UriResource> parts) {
            boolean navigated = parts.get(0) instanceof UriResourceNavigation && parts.size() > 1;
            UriResource named = parts.get(navigated ? 1 : 0);
            if (!(named instanceof UriResourcePrimitiveProperty property)) {
                return Optional.empty();
            }
            return Optional.of(QueryModel.ARGUMENT + (navigated ? "." + QueryModel.DOCUMENT_NAVIGATION : "") + "."
                + property.getProperty().getName());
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

    /** The parameters, by name: for the tests of the translation, and for {@link EdgeCondition}. */
    Map<String, Object> parameters() {
        return parameters;
    }

    /** The condition itself: for the tests of the translation, and for {@link EdgeCondition}. */
    String condition() {
        return condition;
    }
}
