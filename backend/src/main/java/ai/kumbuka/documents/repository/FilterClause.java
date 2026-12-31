/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Availability;
import ai.kumbuka.documents.domain.DecimalForm;
import ai.kumbuka.documents.domain.Document;
import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.MachineField;
import ai.kumbuka.documents.domain.QueryField;
import ai.kumbuka.documents.domain.QueryModel;
import ai.kumbuka.documents.domain.SummaryState;
import ai.kumbuka.documents.domain.TimeRange;
import ai.kumbuka.documents.domain.ValueType;
import jakarta.persistence.Query;
import org.apache.olingo.commons.api.edm.EdmType;
import org.apache.olingo.server.api.uri.UriResource;
import org.apache.olingo.server.api.uri.UriResourceComplexProperty;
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

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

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
 * ({@link QueryModel.Property#attribute}), a declared field is named by the
 * identity of its field definition, itself a parameter, and every operator and every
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
 *
 * <p>The values of declared fields (DEC-0060 C9, C12), which only the filter
 * of {@code query} reads ({@code QueryModel#parseQuery}): {@code values/<field>}
 * on the object listed and, for the target {@code section},
 * {@code document/values/<field>} on its document, each the field definition
 * of the folder the filter was read against ({@link Filter#fields}). Each
 * predicate is an {@code EXISTS} or a {@code NOT EXISTS} over
 * {@code FieldValue} and {@code FieldValueItem} in the same statement, bound
 * to the scope read, to the owner of the value and to the identity of the
 * field definition, a parameter; a value that is not {@code many} is read at
 * position 0, so {@code eq}, {@code gt}, {@code ge}, {@code lt}, {@code le},
 * {@code in} and the text functions take an object whose element meets them,
 * {@code ne} one without an element equal to the literal, {@code eq null} one
 * without the value and {@code ne null} one with it; on a field that is
 * {@code many}, {@code any(v: ...)} takes an object with an element that
 * meets its predicate and {@code all(v: ...)} one without an element that
 * fails it, so the empty and the absent list are false for {@code any} and
 * true for {@code all}. A number and a duration are compared as
 * {@code numeric}, both sides cast through the SQL fragment of
 * {@code sql()}, the cast of the element under a {@code CASE} on the field
 * definition of its value, which PostgreSQL evaluates only where its
 * condition holds (its documentation of {@code CASE}, an assumption of this
 * class, not a guard), so that an element of another field is not cast; a
 * date, a datetime and a time of day are never cast but compared in their
 * stored form of fixed width in the collation {@code C}, whose order is their
 * order in time ({@link Element#compared}); text, choice, ref, secret_ref and boolean compare
 * as stored. The operators each type takes, the literal forms and the
 * refusals naming {@code filter.values.<field>} or
 * {@code filter.document.values.<field>} are those of {@code stored} and the
 * methods beside it; the clause names the declared fields it reads
 * ({@link #values}) for the read filter.
 */
public final class FilterClause {

    /** The alias of the document in the statement the clause belongs to. */
    static final String DOCUMENT = "d";

    /** The alias of the section in a statement of the target {@code section}. */
    static final String SECTION = "s";

    private static final String ESCAPE = "!";
    private static final Set<String> WHOLE_TYPES = Set.of("SByte", "Byte", "Int16", "Int32", "Int64");
    /** The types of a literal a number is compared with: every whole and every decimal type of OData. */
    private static final Set<String> NUMBER_TYPES = Set.of("SByte", "Byte", "Int16", "Int32", "Int64", "Decimal",
        "Single", "Double");
    /** The types of a declared field that have an order: {@code gt}, {@code ge}, {@code lt}, {@code le}. */
    private static final Set<String> ORDERED = Set.of(ValueType.NUMBER, ValueType.DATE, ValueType.DATETIME,
        ValueType.TIME, ValueType.DURATION, ValueType.TEXT);
    private static final int LAST_YEAR = 9999;
    private static final long MILLIS = 1_000L;
    private static final int NANOS_PER_MILLI = 6;
    private static final String NULL = "null";
    private static final String NOTHING = "1 = 0";
    private static final String AND = " AND ";
    private static final String EXISTS = "EXISTS (";
    private static final String NOT = "(NOT ";
    private static final String WHERE = " WHERE ";
    private static final String ID_AND = ".id AND ";
    private static final String IN_SCOPE = ".scopeId = :scope";
    private static final String CAST = "cast(? as ";
    /** The collation a stored date or datetime is compared in: by its bytes, so that text order is time order. */
    private static final String IN_C = "COLLATE \"C\"";
    /** The characters of a stored datetime before its {@code Z}: {@code YYYY-MM-DDTHH:MM:SS.sss}. */
    private static final int STORED_INSTANT_WITHOUT_ZONE = 23;
    private static final DateTimeFormatter STORED_INSTANT = DateTimeFormatter.ofPattern(
        "uuuu-MM-dd'T'HH:mm:ss.SSS", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final int NANOS_PER_MILLISECOND = 1_000_000;
    private static final DateTimeFormatter STORED_CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT);

    private static final FilterClause NONE = new FilterClause("", Map.of(), false, false, Optional.empty(), List.of());

    private final String condition;
    private final Map<String, Object> parameters;
    private final boolean actor;
    private final boolean existence;
    private final Optional<Filter.Refusal> refusal;
    private final List<ValuePath> values;

    private FilterClause(String condition, Map<String, Object> parameters, boolean actor, boolean existence,
                         Optional<Filter.Refusal> refusal, List<ValuePath> values) {
        this.condition = condition;
        this.parameters = Map.copyOf(parameters);
        this.actor = actor;
        this.existence = existence;
        this.refusal = refusal;
        this.values = List.copyOf(values);
    }

    /**
     * A declared field the filter names, under {@code values/} or
     * {@code document/values/}, with the path a refusal names it by.
     *
     * @param field the field
     * @param path  {@code filter.values.<field>} or {@code filter.document.values.<field>}
     */
    public record ValuePath(QueryField field, String path) {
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
            "", filter.fields()));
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
            "", filter.fields()));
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
        return translated(filter, new Translation(target, Optional.of(Instant.EPOCH), DOCUMENT, SECTION, "",
            filter.fields()));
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
        return translated(filter, new Translation(target, Optional.of(now), document, section, names,
            filter.fields()));
    }

    private static FilterClause translated(Filter filter, Translation translation) {
        if (filter.deferred().isPresent()) {
            throw new IllegalStateException("a filter is read against the fields of its folder before it is "
                + "translated");
        }
        if (filter.refusal().isPresent()) {
            return refused(filter.refusal().get());
        }
        try {
            String condition = translation.predicate(filter.expression()
                .orElseThrow(() -> new IllegalStateException("a filter without a refusal holds its expression")));
            return new FilterClause(condition, translation.parameters, translation.actor, translation.existence,
                Optional.empty(), List.copyOf(translation.fieldPaths.values()));
        } catch (IllegalArgumentException uncarried) {
            return refused(Filter.Refusal.invalid(String.valueOf(uncarried.getMessage())));
        }
    }

    private static FilterClause refused(Filter.Refusal refusal) {
        return new FilterClause("", Map.of(), false, false, Optional.of(refusal), List.of());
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

    /**
     * The declared fields the filter names, each with the path it names it
     * under, each pair once, in the order it names them -- a field named both
     * under {@code values/} and under {@code document/values/} twice, once per
     * path --: those the read filter is asked about before the statement
     * ({@code domain.ReadFilter#filterable}); empty for a refused clause.
     */
    public List<ValuePath> values() {
        return values;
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

    /**
     * A declared field the filter reaches: of the object listed under
     * {@code values/}, or, for the target {@code section}, of its document
     * under {@code document/values/}.
     *
     * @param field     the field
     * @param navigated whether it is reached under {@code document/}
     * @param after     the parts of the path after the field: a lambda, {@code $count}, or none
     */
    private record ValueReach(QueryField field, boolean navigated, List<UriResource> after) {

        /** The path a refusal names the field by: {@code filter.values.<f>} or {@code filter.document.values.<f>}. */
        String offender() {
            return Translation.valuePath(navigated, field.name());
        }
    }

    /**
     * An element of a value in a subquery: the aliases of the value and of
     * the element, the parameter of the field definition, and the type the
     * stored form is compared by.
     *
     * @param type       the type of the field
     * @param value      the alias of the value
     * @param item       the alias of the element
     * @param definition the parameter that holds the identity of the field definition
     */
    private record Element(String type, String value, String item, String definition) {

        /**
         * {@code element op parameter}: the stored form as it is where the
         * type compares as text -- text, choice, ref, secret_ref, boolean --,
         * else through the SQL fragment of {@code sql()}, each side in the
         * form the type compares by, so that order and equality follow the
         * type: a number and a duration cast to {@code numeric} -- a cast that
         * takes every form the type check stores --, and a date, a datetime
         * and a time of day compared as text in the collation {@code C},
         * never cast. The stored form of each is of fixed width
         * ({@code YYYY-MM-DD}, {@code YYYY-MM-DDTHH:MM:SS.sssZ} in UTC, and
         * {@code HH:MM:SS.sss}), so its order as text in that collation is its
         * order in time, for every year 0000 to 9999, the year 0000 among
         * them, which a cast to {@code date} or {@code timestamptz} refuses;
         * the literal is written in the same form ({@link Translation#stored}),
         * a datetime without its {@code Z}, against the first 23 characters of
         * the element, and a datetime and a time of day with every further
         * digit of its fraction beyond the millisecond, so that a literal
         * finer than the millisecond the service stores orders right after
         * the millisecond it begins with and never equals it, where a cast to
         * {@code time} would round it to the microsecond. A cast of
         * the element stands under a {@code CASE} on the field definition of
         * its value, a condition on two relations, which the planner cannot
         * evaluate on an element alone, and whose result PostgreSQL evaluates
         * only where the condition holds (its documentation of {@code CASE};
         * an assumption, not a guard). The fragment is built from constants
         * of the service; every value in it is a parameter.
         */
        String compared(String operator, String parameter) {
            Optional<String> element = elementForm();
            if (element.isEmpty()) {
                return item + ".value " + operator + " " + parameter;
            }
            return typed(element.get() + " " + operator + " " + literalForm(), List.of(parameter));
        }

        /** {@code element in (parameter, ...)}, compared as {@link #compared} compares. */
        String in(List<String> parameters) {
            Optional<String> element = elementForm();
            if (element.isEmpty()) {
                return item + ".value IN (" + String.join(", ", parameters) + ")";
            }
            return typed(element.get() + " IN (" + String.join(", ", parameters.stream()
                .map(parameter -> literalForm()).toList()) + ")", parameters);
        }

        /**
         * The fragment, which yields 1 where the comparison holds and 0
         * otherwise, cast to a whole number so that the query language can
         * compare it; each literal is passed as a text parameter and cast in
         * the fragment.
         */
        private String typed(String comparison, List<String> parameters) {
            return "cast(sql('(CASE WHEN ? = ? THEN (CASE WHEN " + comparison + " THEN 1 ELSE 0 END) ELSE 0 END)', "
                + value + ".fieldDefinitionId, " + definition + ", " + item + ".value, "
                + String.join(", ", parameters.stream().map(parameter -> "cast(" + parameter + " as String)")
                .toList()) + ") as Integer) = 1";
        }

        /** The form the stored element is compared in, its place {@code ?}; empty where it compares as text. */
        private Optional<String> elementForm() {
            return switch (type) {
                case ValueType.NUMBER, ValueType.DURATION -> Optional.of(CAST + "numeric)");
                case ValueType.DATE, ValueType.TIME -> Optional.of("(? " + IN_C + ")");
                case ValueType.DATETIME -> Optional.of("(left(?, " + STORED_INSTANT_WITHOUT_ZONE + ") " + IN_C + ")");
                default -> Optional.empty();
            };
        }

        /** The form a literal is compared in, its place {@code ?}, beside {@link #elementForm}. */
        private String literalForm() {
            return switch (type) {
                case ValueType.NUMBER, ValueType.DURATION -> CAST + "numeric)";
                default -> "(? " + IN_C + ")";
            };
        }
    }

    /** One walk over the tree, collecting the parameters and what the filter touches. */
    private static final class Translation {

        private final QueryModel.Target target;
        private final Optional<Instant> now;
        private final String document;
        private final String section;
        private final String names;
        private final List<QueryField> fields;
        private final Map<String, Object> parameters = new LinkedHashMap<>();
        private final Map<String, ValuePath> fieldPaths = new LinkedHashMap<>();
        private boolean actor;
        private boolean existence;
        private int lambdas;
        private int machines;
        private int subqueries;

        Translation(QueryModel.Target target, Optional<Instant> now, String document, String section,
                    String names, List<QueryField> fields) {
            this.target = target;
            this.now = now;
            this.document = document;
            this.section = section;
            this.names = names;
            this.fields = fields;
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
            if (left instanceof Literal literal && valued(right)) {
                return valueCompared(valueReach(right, binary), operator.get().mirrored(), literal);
            }
            if (valued(left) && right instanceof Literal literal) {
                return valueCompared(valueReach(left, binary), operator.get(), literal);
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
            if (valued(binary.getLeftOperand())) {
                return valueIn(valueReach(binary.getLeftOperand(), binary), binary);
            }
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
            if (valued(operands.get(0))) {
                return valueFunction(valueReach(operands.get(0), method), method.getMethod(), literal);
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
            if (valued(member)) {
                return valueLambda(valueReach(member, member));
            }
            List<UriResource> parts = member.getResourcePath().getUriResourceParts();
            int first = first(parts, member);
            Reach reach = named(parts.get(first), member, first > 0);
            if (parts.size() != first + 2 || reach.property().kind() != QueryModel.Kind.TOKENS) {
                throw invalid(reach);
            }
            String alias = names + "t" + lambdas++;
            String bound = "SELECT 1 FROM TagAttachment " + alias + WHERE + alias + "." + reach.owner() + " = "
                + alias(reach) + ID_AND + alias + IN_SCOPE;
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
            String bound = "SELECT 1 FROM MachineField " + alias + WHERE + alias + "." + reach.owner() + " = "
                + alias(reach) + ID_AND + alias + IN_SCOPE + AND + alias + ".name = "
                + bound(MachineField.SUMMARY);
            String version = alias(reach) + ".version";
            return switch (value) {
                case SummaryState.ABSENT -> "NOT " + EXISTS + bound + ")";
                case SummaryState.PRESENT -> EXISTS + bound + AND + alias + ".inputVersion = " + version + ")";
                default -> EXISTS + bound + AND + alias + ".inputVersion <> " + version + ")";
            };
        }

        /**
         * Whether {@code expression} names a declared field: a member whose
         * path begins with {@code values/}, or, for the target
         * {@code section}, with {@code document/values/}, and names a field
         * after it.
         */
        private static boolean valued(Expression expression) {
            if (!(expression instanceof Member member)) {
                return false;
            }
            List<UriResource> parts = member.getResourcePath().getUriResourceParts();
            return values(parts, parts.get(0) instanceof UriResourceNavigation ? 1 : 0);
        }

        /** Whether {@code parts} name the member {@code values} at {@code at} and a part after it. */
        private static boolean values(List<UriResource> parts, int at) {
            return parts.size() > at + 1 && parts.get(at) instanceof UriResourceComplexProperty complex
                && QueryModel.VALUES.equals(complex.getProperty().getName());
        }

        /** The path a refusal names a declared field by. */
        private static String valuePath(boolean navigated, String name) {
            return QueryModel.ARGUMENT + (navigated ? "." + QueryModel.DOCUMENT_NAVIGATION : "") + "."
                + QueryModel.VALUES + "." + name;
        }

        /**
         * The declared field {@code expression} names ({@link #valued}),
         * which the parser resolved against the fields of the folder, with
         * the parts after it, and recorded as named.
         */
        private ValueReach valueReach(Expression expression, Expression whole) {
            List<UriResource> parts = ((Member) expression).getResourcePath().getUriResourceParts();
            int first = first(parts, whole);
            if (!(parts.get(first + 1) instanceof UriResourcePrimitiveProperty property)) {
                throw invalid(whole);
            }
            String name = property.getProperty().getName();
            QueryField field = fields.stream().filter(defined -> defined.name().equals(name)).findFirst()
                .orElseThrow(Translation::unresolved);
            ValueReach reach = new ValueReach(field, first > 0, parts.subList(first + 2, parts.size()));
            fieldPaths.putIfAbsent(reach.offender(), new ValuePath(field, reach.offender()));
            return reach;
        }

        /**
         * {@code values/<field> op literal} on a field that is not
         * {@code many}: {@code eq null} where it holds no value,
         * {@code ne null} where it holds one, {@code ne} where it holds none
         * or another, every other operator where it holds one that meets it;
         * the order comparisons at the types that have an order.
         */
        private String valueCompared(ValueReach reach, Operator operator, Literal literal) {
            QueryField field = reach.field();
            boolean equality = operator == Operator.EQ || operator == Operator.NE;
            if (field.many() || !reach.after().isEmpty()) {
                throw invalid(reach);
            }
            if (absent(literal)) {
                if (!equality) {
                    throw invalid(reach);
                }
                String held = held(reach, true, element -> "");
                return operator == Operator.EQ ? "NOT " + held : held;
            }
            if (!equality && !ORDERED.contains(field.type())) {
                throw invalid(reach);
            }
            String value = bound(stored(reach, literal));
            if (operator == Operator.NE) {
                return "NOT " + held(reach, true, element -> element.compared(Operator.EQ.jpql, value));
            }
            return held(reach, true, element -> element.compared(operator.jpql, value));
        }

        /** {@code values/<field> in (literal, ...)} on a field that is not {@code many} and not a truth value. */
        private String valueIn(ValueReach reach, Binary binary) {
            QueryField field = reach.field();
            if (field.many() || !reach.after().isEmpty() || ValueType.BOOLEAN.equals(field.type())
                    || binary.getExpressions() == null) {
                throw invalid(reach);
            }
            List<String> listed = listed(reach, binary.getExpressions());
            return held(reach, true, element -> element.in(listed));
        }

        /** {@code contains}, {@code startswith} or {@code endswith} on a text field that is not {@code many}. */
        private String valueFunction(ValueReach reach, MethodKind method, Literal literal) {
            if (reach.field().many() || !reach.after().isEmpty() || !ValueType.TEXT.equals(reach.field().type())
                    || absent(literal)) {
                throw invalid(reach);
            }
            String escaped = escaped(stored(reach, literal));
            String pattern = switch (method) {
                case STARTSWITH -> escaped + "%";
                case ENDSWITH -> "%" + escaped;
                default -> "%" + escaped + "%";
            };
            String value = bound(pattern);
            return held(reach, true, element -> element.item() + ".value LIKE " + value + " ESCAPE '" + ESCAPE
                + "'");
        }

        /**
         * {@code values/<field>/any(v: ...)} or {@code values/<field>/all(v: ...)}
         * on a field that is {@code many}, each with its predicate, over the
         * elements of the value: {@code any} where an element meets it,
         * {@code all} where none fails it, so false and true on the empty and
         * on the absent value; {@code any()} without one, {@code $count} and
         * a member that is no lambda are refused naming the field.
         */
        private String valueLambda(ValueReach reach) {
            if (!reach.field().many() || reach.after().size() != 1) {
                throw invalid(reach);
            }
            return switch (reach.after().get(0)) {
                case UriResourceLambdaAny any when any.getExpression() != null -> {
                    Expression body = any.getExpression();
                    yield held(reach, false, element -> element(body, any.getLambdaVariable(), element, reach));
                }
                case UriResourceLambdaAll all when all.getExpression() != null -> {
                    Expression body = all.getExpression();
                    yield "NOT " + held(reach, false, element -> NOT + element(body, all.getLambdaVariable(),
                        element, reach) + ")");
                }
                default -> throw invalid(reach);
            };
        }

        /**
         * The body of a lambda over the elements of a value: {@code eq} and
         * {@code in} on the variable, joined by the logical operators, each
         * literal of the type of the field.
         */
        private String element(Expression expression, String variable, Element element, ValueReach reach) {
            return switch (expression) {
                case Binary binary when binary.getOperator() == BinaryOperatorKind.AND
                    || binary.getOperator() == BinaryOperatorKind.OR -> "(" + element(binary.getLeftOperand(),
                    variable, element, reach) + " " + binary.getOperator().name() + " "
                    + element(binary.getRightOperand(), variable, element, reach) + ")";
                case Unary unary when unary.getOperator() == UnaryOperatorKind.NOT -> NOT + element(
                    unary.getOperand(), variable, element, reach) + ")";
                case Binary binary when binary.getOperator() == BinaryOperatorKind.EQ -> {
                    Expression left = binary.getLeftOperand();
                    Expression right = binary.getRightOperand();
                    Literal literal = null;
                    if (variable(left, variable) && right instanceof Literal named) {
                        literal = named;
                    } else if (variable(right, variable) && left instanceof Literal named) {
                        literal = named;
                    }
                    if (literal == null || absent(literal)) {
                        throw invalid(reach);
                    }
                    yield element.compared(Operator.EQ.jpql, bound(stored(reach, literal)));
                }
                case Binary binary when binary.getOperator() == BinaryOperatorKind.IN -> {
                    if (!variable(binary.getLeftOperand(), variable) || binary.getExpressions() == null) {
                        throw invalid(reach);
                    }
                    yield element.in(listed(reach, binary.getExpressions()));
                }
                default -> throw invalid(reach);
            };
        }

        /** The parameters of the literals of a list after {@code in}, each of the type of the field. */
        private List<String> listed(ValueReach reach, List<Expression> items) {
            List<String> listed = new ArrayList<>();
            for (Expression item : items) {
                if (!(item instanceof Literal literal) || absent(literal)) {
                    throw invalid(reach);
                }
                listed.add(bound(stored(reach, literal)));
            }
            return listed;
        }

        /**
         * {@code EXISTS} over the value of the declared field of
         * {@code reach} and its elements -- only the element at position 0
         * where {@code first}, the place of a value that is not {@code many}
         * --, in the same statement, bound to the scope read, to the owner of
         * the value -- the section listed, or the document, under
         * {@code document/} the document of the section -- and to the
         * identity of the field definition, the tenant by the ORM and the
         * policy; with {@code condition} on the element where it names one.
         */
        private String held(ValueReach reach, boolean first, Function<Element, String> condition) {
            String value = names + "v" + subqueries;
            String item = names + "i" + subqueries++;
            String definition = bound(reach.field().definition());
            String owner = target == QueryModel.Target.DOCUMENT || reach.navigated()
                ? value + ".documentId = " + document + ".id" : value + ".sectionId = " + section + ".id";
            String met = condition.apply(new Element(reach.field().type(), value, item, definition));
            return EXISTS + "SELECT 1 FROM FieldValue " + value + ", FieldValueItem " + item + WHERE + item
                + ".fieldValueId = " + value + ID_AND + owner + AND + value + IN_SCOPE + AND + item + IN_SCOPE + AND
                + value + ".fieldDefinitionId = " + definition
                + (first ? AND + item + ".position = 0" : "") + (met.isEmpty() ? "" : AND + met) + ")";
        }

        /**
         * The value of {@code literal} as a parameter compares with the
         * stored form of an element of the field of {@code reach}
         * ({@code field_value_item.value}): a truth value {@code true} or
         * {@code false}; a number exact, never through a binary floating
         * point value, within the bound of a stored number; a date and a
         * datetime within the years 1 to 9999, the datetime in UTC; a time of
         * day; a duration as its milliseconds, exact; a text, a choice, a
         * reference and a secret_ref as sent. {@code ARGUMENT_INVALID} naming
         * the field where the literal is of another type or outside these.
         */
        private static String stored(ValueReach reach, Literal literal) {
            String text = literal.getText();
            try {
                return switch (reach.field().type()) {
                    case ValueType.BOOLEAN -> {
                        require(typed(literal, "Boolean"), reach);
                        yield Boolean.toString(Boolean.parseBoolean(text));
                    }
                    case ValueType.NUMBER -> {
                        EdmType type = literal.getType();
                        require(type != null && NUMBER_TYPES.contains(type.getName()), reach);
                        BigDecimal number = new BigDecimal(text);
                        require(DecimalForm.fits(number), reach);
                        yield number.toPlainString();
                    }
                    case ValueType.DATE -> {
                        require(typed(literal, "Date"), reach);
                        LocalDate day = LocalDate.parse(text);
                        require(day.getYear() >= 1 && day.getYear() <= LAST_YEAR, reach);
                        yield day.toString();
                    }
                    case ValueType.DATETIME -> {
                        require(typed(literal, "DateTimeOffset"), reach);
                        Instant time = OffsetDateTime.parse(text).toInstant();
                        require(TimeRange.holds(time), reach);
                        yield instant(time);
                    }
                    case ValueType.TIME -> {
                        require(typed(literal, "TimeOfDay"), reach);
                        yield clock(LocalTime.parse(text));
                    }
                    case ValueType.DURATION -> {
                        require(typed(literal, "Duration"), reach);
                        Duration duration = Duration.parse(text.substring(text.indexOf('\'') + 1,
                            text.lastIndexOf('\'')));
                        yield BigDecimal.valueOf(duration.getSeconds()).multiply(BigDecimal.valueOf(MILLIS))
                            .add(BigDecimal.valueOf(duration.getNano(), NANOS_PER_MILLI)).stripTrailingZeros()
                            .toPlainString();
                    }
                    case ValueType.TEXT, ValueType.CHOICE, ValueType.REF, ValueType.SECRET_REF -> {
                        require(text(literal), reach);
                        yield unquoted(literal);
                    }
                    default -> throw invalid(reach);
                };
            } catch (DateTimeException | ArithmeticException | NumberFormatException
                     | StringIndexOutOfBoundsException unreadable) {
                throw invalid(reach);
            }
        }

        /**
         * {@code time} in the stored form of a datetime without its {@code Z}
         * ({@code YYYY-MM-DDTHH:MM:SS.sss}, UTC), and every further digit of
         * its fraction beyond the millisecond, without trailing zeros; in
         * ASCII digits whatever the default locale of the JVM.
         */
        private static String instant(Instant time) {
            return STORED_INSTANT.format(time) + finer(time.getNano());
        }

        /**
         * {@code time} in the stored form of a time of day
         * ({@code HH:MM:SS.sss}), and every further digit of its fraction
         * beyond the millisecond, without trailing zeros; in ASCII digits
         * whatever the default locale of the JVM.
         */
        private static String clock(LocalTime time) {
            return STORED_CLOCK.format(time) + finer(time.getNano());
        }

        /** The digits of {@code nanos} beyond the millisecond, without trailing zeros; empty where there are none. */
        private static String finer(int nanos) {
            StringBuilder finer = new StringBuilder(String.format(Locale.ROOT, "%06d",
                nanos % NANOS_PER_MILLISECOND));
            while (!finer.isEmpty() && finer.charAt(finer.length() - 1) == '0') {
                finer.setLength(finer.length() - 1);
            }
            return finer.toString();
        }

        private static void require(boolean holds, ValueReach reach) {
            if (!holds) {
                throw invalid(reach);
            }
        }

        /** What the service does not carry on the declared field: the refusal names it. */
        private static IllegalArgumentException invalid(ValueReach reach) {
            return new IllegalArgumentException(reach.offender());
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
            int at = navigated ? 1 : 0;
            if (values(parts, at) && parts.get(at + 1) instanceof UriResourcePrimitiveProperty property) {
                return Optional.of(valuePath(navigated, property.getProperty().getName()));
            }
            UriResource named = parts.get(at);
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
