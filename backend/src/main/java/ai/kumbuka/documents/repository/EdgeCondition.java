/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.domain.Document;
import ai.kumbuka.documents.domain.Edge;
import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.QueryModel;
import jakarta.persistence.Query;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The filter of a relation of {@code expand} as a condition of the statements
 * that count and read the edges of an expansion ({@link EdgeRepository#countOut},
 * {@link EdgeRepository#readOut}, {@link EdgeRepository#countIn},
 * {@link EdgeRepository#readIn}): an edge passes where the object it would
 * show as {@code object} meets the filter of its kind -- of an outgoing edge
 * the live object at its target, or, where the edge is {@code moved}, at its
 * current address; of an incoming edge its live source --, always in the
 * scope of the call. An edge without such an object -- outgoing
 * {@code trashed}, {@code unresolved}, {@code cross-service-unchecked} --
 * never passes. The filter is held in the statement, so that an edge it does
 * not pass is neither counted nor read; nothing is filtered after a read.
 *
 * <p>The object at the other end of an outgoing edge is found by the rule
 * {@code include=refs} computes the states of the edges by
 * ({@code domain.EdgeIndex#computed}, {@code domain.Moved}), written into the
 * statement: the edge must not be {@code cross-service-unchecked} and its
 * target must begin with the address of the scope read, compared with
 * {@code =} on the leading characters; the path of the target, the target
 * after that address, names a live document, or a live section of a live
 * document, where one stands there; where no document stands at the path of
 * its document, live or in the trash, or where one stands and no live section
 * of the slug of the target, the redirect whose former address is the path
 * leads to the current address; where no document stands and no such
 * redirect exists, the redirect of its document leads there, followed by the
 * slug of the section. One hop. Every subquery -- the documents, the
 * sections, their documents, the redirects, and the tags and machine fields
 * of the filter -- is bound to the scope read ({@code :scope}) and joins by
 * identity and scope; the tenant is bound by the ORM and the tenant policy.
 * The target and the paths are compared with {@code =} alone, never with
 * {@code LIKE}; a {@code LIKE} stands only where the filter itself names
 * {@code contains}, {@code startswith} or {@code endswith} on a text field.
 * The filter is translated by
 * {@link FilterClause}, as on a page, its values bound as parameters and its
 * fields named only by the fixed table of {@link QueryModel}; no text of the
 * caller reaches a statement as text. A filter on {@code existence} is held
 * against live objects: an expansion has no view of the trash.
 */
public final class EdgeCondition {

    private static final EdgeCondition NONE = new EdgeCondition("", Optional.empty(), Optional.empty(),
        Instant.EPOCH, false);

    private static final String LIVE = "xlive";
    private static final String STANDING = "xstanding";
    private static final String FOREIGN = "xforeign";
    private static final String PREFIX = "xprefix";
    private static final String LENGTH = "xlength";
    private static final String START = "xstart";
    private static final String OR = " OR ";
    private static final String AND = " AND ";
    private static final String EXISTS = "EXISTS (SELECT 1 FROM ";
    private static final String NOT_EXISTS = "NOT " + EXISTS;
    private static final String IN_SCOPE = ".scopeId = :scope";
    private static final String WHERE = " WHERE ";

    /** The path of the target of an edge within its scope, {@code <folder>/<document>[/<section>]}. */
    private static final String PATH = "substring(e.targetAddress, :" + START + ")";

    /** Where the folder of the target of an edge ends. */
    private static final String FOLDER_END = "locate('/', e.targetAddress, :" + START + ")";

    /** Where the slug of the document of the target of an edge ends, where a slash follows it. */
    private static final String SLUG_END = "locate('/', e.targetAddress, " + FOLDER_END + " + 1)";

    /** Whether the target of an edge names a section: a slash follows the slug of its document. */
    private static final String SECTION_TARGET = "(" + FOLDER_END + " > 0" + AND + SLUG_END + " > 0)";

    /** The path of the document the target of an edge names, {@code <folder>/<document>}. */
    private static final String DOCUMENT_PATH = "CASE WHEN " + SECTION_TARGET + " THEN substring(e.targetAddress, :"
        + START + ", " + SLUG_END + " - :" + START + ") ELSE " + PATH + " END";

    /** The slug of the section the target of an edge names. */
    private static final String SECTION_SLUG = "substring(e.targetAddress, " + SLUG_END + " + 1)";

    /** That the target of an edge lies in the scope read: it begins with the address of the scope. */
    private static final String OWN = "substring(e.targetAddress, 1, :" + LENGTH + ") = :" + PREFIX;

    private final String scopeAddress;
    private final Optional<Filter> documents;
    private final Optional<Filter> sections;
    private final Instant now;
    private final boolean filtered;

    private EdgeCondition(String prefix, Optional<Filter> documents, Optional<Filter> sections, Instant now,
                          boolean filtered) {
        this.scopeAddress = prefix;
        this.documents = documents;
        this.sections = sections;
        this.now = now;
        this.filtered = filtered;
    }

    /** No filter: every edge of the relation passes, and the statements carry no condition. */
    public static EdgeCondition none() {
        return NONE;
    }

    /**
     * The filter of a relation in the scope whose address is {@code prefix},
     * {@code <scheme>://<scope>/}: {@code documents}, the filter read against
     * the type of a document, which a document at the other end of an edge
     * must meet, no document passing where it is empty; {@code sections}
     * likewise for a section; the availability of a section compared at
     * {@code now}, the time of the call.
     */
    public static EdgeCondition of(String prefix, Optional<Filter> documents, Optional<Filter> sections,
                                   Instant now) {
        return new EdgeCondition(prefix, documents, sections, now, true);
    }

    /**
     * A condition in the text of a statement and the parameters it binds.
     *
     * @param where      the condition, beginning with {@code AND}, to follow the conditions of the statement; empty
     *                   without a filter
     * @param parameters the values it binds, by name
     */
    record Part(String where, Map<String, Object> parameters) {

        Part {
            parameters = Map.copyOf(parameters);
        }

        /** Binds the values of the condition to {@code query}. */
        void bind(Query query) {
            parameters.forEach(query::setParameter);
        }
    }

    /**
     * The condition on an outgoing edge ({@code e}) of a statement of
     * {@link EdgeRepository}: its object -- at the target, or by the redirect
     * at the current address -- stands live and meets the filter of its kind.
     */
    Part outgoing() {
        if (!filtered) {
            return new Part("", Map.of());
        }
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put(LIVE, Document.LIVE);
        parameters.put(STANDING, List.of(Document.LIVE, Document.TRASHED));
        parameters.put(FOREIGN, Edge.CROSS_SERVICE_UNCHECKED);
        parameters.put(PREFIX, scopeAddress);
        parameters.put(LENGTH, scopeAddress.length());
        parameters.put(START, scopeAddress.length() + 1);
        String documentOnly = "(" + SECTION_TARGET + AND + EXISTS + "Document hy WHERE hy" + IN_SCOPE
            + AND + standing("hy") + AND + documentAt("hy") + " = " + DOCUMENT_PATH + ")"
            + AND + NOT_EXISTS + "Section hs JOIN Document hsd ON hsd.id = hs.documentId AND hsd.scopeId = hs.scopeId"
            + WHERE + "hs" + IN_SCOPE + AND + live("hs") + AND + standing("hsd") + AND + sectionAt("hsd", "hs") + " = "
            + PATH + "))";
        String former = "((" + absent("h1") + OR + documentOnly + ")" + AND + EXISTS + "Redirect r1 WHERE r1"
            + IN_SCOPE + " AND r1.formerAddress = " + PATH + AND + object("r1.currentAddress", "o2", parameters)
            + "))";
        String ofDocument = "(" + SECTION_TARGET + AND + absent("h2") + AND + NOT_EXISTS + "Redirect r3 WHERE r3"
            + IN_SCOPE + " AND r3.formerAddress = " + PATH + ")" + AND + EXISTS + "Redirect r2 WHERE r2" + IN_SCOPE
            + " AND r2.formerAddress = " + DOCUMENT_PATH + AND + object("concat(r2.currentAddress, '/', "
            + SECTION_SLUG + ")", "o3", parameters) + "))";
        String where = AND + "e.state <> :" + FOREIGN + AND + OWN + AND + "(" + object(PATH, "o1", parameters) + OR
            + former + OR + ofDocument + ")";
        return new Part(where, parameters);
    }

    /**
     * The condition on an incoming edge ({@code e}) of a statement of
     * {@link EdgeRepository} whose source is the section {@code s} of the
     * document {@code d}, or the document {@code d} where it has no section:
     * the source is live and meets the filter of its kind. The live document
     * the statement asks of itself.
     */
    Part incoming() {
        if (!filtered) {
            return new Part("", Map.of());
        }
        Map<String, Object> parameters = new LinkedHashMap<>();
        StringBuilder where = new StringBuilder();
        documents.ifPresent(filter -> where.append("(s.id IS NULL AND (").append(condition(filter,
            QueryModel.Target.DOCUMENT, "d", "s", "id", parameters)).append("))"));
        sections.ifPresent(filter -> {
            parameters.put(LIVE, Document.LIVE);
            where.append(where.isEmpty() ? "" : OR).append("(s.id IS NOT NULL AND ").append(live("s")).append(AND)
                .append("(").append(condition(filter, QueryModel.Target.SECTION, "d", "s", "is", parameters))
                .append("))");
        });
        return new Part(AND + "(" + where + ")", parameters);
    }

    /**
     * That no document, live or in the trash, stands at the path of the
     * document of the target, so that the rule of resolution looks up a
     * redirect.
     */
    private static String absent(String alias) {
        return NOT_EXISTS + "Document " + alias + WHERE + alias + IN_SCOPE + AND + standing(alias) + AND
            + documentAt(alias) + " = " + DOCUMENT_PATH + ")";
    }

    /** That the object {@code alias} is live. */
    private static String live(String alias) {
        return alias + ".existence = :" + LIVE;
    }

    /** That the document {@code alias} stands, live or in the trash. */
    private static String standing(String alias) {
        return alias + ".existence IN :" + STANDING;
    }

    /** The path of the document {@code alias} in its scope, {@code <folder>/<slug>}. */
    private static String documentAt(String alias) {
        return "concat(" + alias + ".folder, '/', " + alias + ".slug)";
    }

    /** The path of the section {@code section} of the document {@code document}, {@code <folder>/<slug>/<section>}. */
    private static String sectionAt(String document, String section) {
        return "concat(" + document + ".folder, '/', " + document + ".slug, '/', " + section + ".slug)";
    }

    /**
     * That a live object of the scope stands at the path {@code path} and
     * meets the filter of its kind: a live document, or a live section of a
     * live document; its aliases and parameters begin with {@code names}.
     */
    private String object(String path, String names, Map<String, Object> parameters) {
        List<String> found = new ArrayList<>();
        String document = names + "d";
        String section = names + "s";
        String held = names + "sd";
        documents.ifPresent(filter -> found.add(EXISTS + "Document " + document + WHERE + document + IN_SCOPE + AND
            + live(document) + AND + documentAt(document) + " = " + path + AND + "(" + condition(filter,
                QueryModel.Target.DOCUMENT, document, section, document, parameters) + "))"));
        sections.ifPresent(filter -> found.add(EXISTS + "Section " + section + " JOIN Document " + held + " ON "
            + held + ".id = " + section + ".documentId AND " + held + ".scopeId = " + section + ".scopeId" + WHERE
            + section + IN_SCOPE + AND + live(section) + AND + live(held) + AND + sectionAt(held, section) + " = "
            + path + AND + "("
            + condition(filter, QueryModel.Target.SECTION, held, section, section, parameters) + "))"));
        return "(" + String.join(OR, found) + ")";
    }

    /**
     * The condition of {@code filter} read for {@code target} over the
     * document {@code document} and the section {@code section}, its
     * parameters added to {@code parameters}.
     */
    private String condition(Filter filter, QueryModel.Target target, String document, String section, String names,
                             Map<String, Object> parameters) {
        FilterClause clause = FilterClause.aliased(filter, target, now, document, section, names);
        if (clause.refusal().isPresent()) {
            throw new IllegalStateException("a filter of a relation is resolved before a statement is formed");
        }
        parameters.putAll(clause.parameters());
        return clause.condition();
    }
}
