/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.Availability;
import ai.kumbuka.documents.domain.Choice;
import ai.kumbuka.documents.domain.DeclaredTag;
import ai.kumbuka.documents.domain.DocumentDraft;
import ai.kumbuka.documents.domain.DocumentEdit;
import ai.kumbuka.documents.domain.EdgePage;
import ai.kumbuka.documents.domain.Expand;
import ai.kumbuka.documents.domain.MachineField;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.Projection;
import ai.kumbuka.documents.domain.QueryModel;
import ai.kumbuka.documents.domain.SectionWrite;
import ai.kumbuka.documents.domain.SentValues;
import ai.kumbuka.documents.domain.SortKey;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The declaration of the service (C5.3, C5.4, C5.5, C5.8): the document
 * {@code GET /api/declaration} serves, built once from the calls and the texts
 * of the bundles, the one answer built as a canonical map, because its version
 * is a hash over its canonical form (C7.1). The tool list is generated from it
 * (C4.2).
 *
 * <p>The calls are those of this step: {@code create}, {@code read},
 * {@code edit}, {@code query}, {@code trash} and {@code raise} on documents,
 * {@code raise} moving a document to the schema version in force of its
 * folder (REA-0002 S4), {@code write},
 * {@code remove}, {@code curate} and {@code protect} on sections,
 * {@code read} on a section address, and {@code tag_attach} and
 * {@code tag_detach} on a document and on a section address,
 * {@code derive} on a document and on a section address, which writes their
 * machine-maintained fields, and {@code digest} on a scope, whose answer is the catalogue of the scope
 * (shape {@code catalogue}), no page of a listing (REA-0001 S8). A tag is a
 * value of a scope's vocabulary, which the platform keeps, so the declaration
 * names no fixed value for it either: the description of {@code tag} states
 * the form of a token, and the calls declare the refusals of the vocabulary.
 * A folder
 * is a selector a scope declares (ADR-0012), so the
 * declaration names no fixed value for it (C5.4); the service decides it in its
 * check order. The catalogue of the refusals is declared in full.
 */
@ApplicationScoped
public class SurfaceDeclaration {

    /** The name of the service: the prefix of every tool, the scheme of every address. */
    public static final String SERVICE = "documents";

    /** The one shape of every declaration (C5.5). */
    public static final String SHAPE_VERSION = "3";

    /** The budget of a description (C5.6). */
    public static final int DESCRIPTION_BUDGET = 500;

    private static final String DESCRIPTION = "description";
    /** The member of an argument that names the value it takes where the call leaves it out. */
    private static final String DEFAULT = "default";
    private static final String VERSION = "version";
    private static final String ANSWER_OBJECT = "object";
    /** The type of an argument that is a JSON object, the word the shape of an answer that is one uses too. */
    private static final String TYPE_OBJECT = ANSWER_OBJECT;
    private static final String ANSWER_PAGE = "page";
    private static final String ANSWER_CATALOGUE = "catalogue";

    /** The value of {@code include} that reads the fields of a document or a section. */
    public static final String INCLUDE_META = "meta";

    /** The value of {@code include} that reads the fields and the body of a section. */
    public static final String INCLUDE_BODY = "body";

    /** The value of {@code include} that reads the edges of a document or a section (REA-0001 S8). */
    public static final String INCLUDE_REFS = "refs";

    /** The pattern of every slug of an order, the grammar of a slug (REA-0001 A4). */
    private static final String SLUG_PATTERN = "^[a-z][a-z0-9_-]*$";

    private final ToolDescriptions tools;
    private final ArgumentDescriptions arguments;
    private final ValueDescriptions values;
    private final RefusalTexts refusals;
    private final Map<String, Object> document;

    public SurfaceDeclaration(ToolDescriptions tools, ArgumentDescriptions arguments, ValueDescriptions values,
                              RefusalTexts refusals) {
        this.tools = tools;
        this.arguments = arguments;
        this.values = values;
        this.refusals = refusals;
        this.document = build();
    }

    /** The declaration, as the route serves it: a map of maps, lists and values, in its order. */
    public Map<String, Object> document() {
        return document;
    }

    /** The version of the declaration, {@code sha256:} and the hex digest of its canonical form. */
    public String version() {
        return (String) Objects.requireNonNull(document().get(VERSION), VERSION);
    }

    /** The declaration as JSON text, as the route serves it. */
    public String text() {
        try {
            return new ObjectMapper().writeValueAsString(document());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("the declaration cannot be written as JSON", e);
        }
    }

    /** The description of the {@code fields} of a call, as the tool schema names it. */
    public String fieldsDescription() {
        return arguments.fields();
    }

    private Map<String, Object> build() {
        List<RefusalCode> common = List.of(RefusalCode.ARGUMENT_UNKNOWN, RefusalCode.ARGUMENT_MISSING,
            RefusalCode.ARGUMENT_INVALID, RefusalCode.ADDRESS_MALFORMED, RefusalCode.NOT_FOUND,
            RefusalCode.UNEXPECTED_FAILURE);
        Map<String, Object> declaration = new LinkedHashMap<>();
        declaration.put("shape_version", SHAPE_VERSION);
        declaration.put("service", SERVICE);
        declaration.put("scheme", SERVICE);
        declaration.put("address_form", AddressParser.FORM);
        List<String> effects = new ArrayList<>();
        for (Verb verb : Verb.values()) {
            if (!effects.contains(verb.effectClass())) {
                effects.add(verb.effectClass());
            }
        }
        declaration.put("effect_classes", effects);
        declaration.put("rule_carrying", List.of());
        declaration.put("calls", List.of(
            call(Verb.CREATE, tools.create(), ANSWER_OBJECT, List.of(
                argument(ArgumentNames.SCOPE, true, arguments.scope()),
                argument("folder", true, arguments.folder()),
                argument("slug", true, arguments.slug(Bound.of(AddressParser.SLUG_MAXIMUM))),
                argument(ArgumentNames.IDEMPOTENCY_KEY, false, arguments.idempotencyKey()),
                values(),
                field(ArgumentNames.TITLE, true, arguments.title(Bound.of(DocumentDraft.TITLE_MAXIMUM))),
                field("purpose", true, arguments.purpose(Bound.of(DocumentDraft.PURPOSE_MAXIMUM))),
                field("language", true, arguments.language())),
                codes(common, RefusalCode.SELECTOR_UNDECLARED, RefusalCode.SELECTOR_WITHDRAWN,
                    RefusalCode.SCOPE_READ_ONLY, RefusalCode.SCOPE_LOCKED, RefusalCode.ADDRESS_OCCUPIED,
                    RefusalCode.IDEMPOTENCY_KEY_REUSED, RefusalCode.VALUE_UNDECLARED,
                    RefusalCode.REFERENCE_UNRESOLVED, RefusalCode.RELATION_CYCLE)),
            call(Verb.READ, tools.read(), ANSWER_OBJECT, List.of(
                argument(ArgumentNames.ADDRESS, true, arguments.readAddress()),
                include(),
                argument(ArgumentNames.AFTER, false, arguments.readAfter())),
                codes(common, RefusalCode.ADDRESS_TRUNCATED, RefusalCode.CURSOR_FOREIGN, RefusalCode.CURSOR_MALFORMED,
                    RefusalCode.CONFLICT_TOKEN_STALE)),
            call(Verb.EDIT, tools.edit(), ANSWER_OBJECT, List.of(
                argument(ArgumentNames.ADDRESS, true, arguments.address()),
                argument(ArgumentNames.CONFLICT_TOKEN, false, arguments.conflictToken()),
                argument(ArgumentNames.IDEMPOTENCY_KEY, false, arguments.idempotencyKey()),
                values(),
                field(ArgumentNames.TITLE, false, arguments.titleChange(Bound.of(DocumentDraft.TITLE_MAXIMUM))),
                field("purpose", false, arguments.purposeChange(Bound.of(DocumentDraft.PURPOSE_MAXIMUM))),
                field("summary", false, arguments.summaryChange(Bound.of(DocumentEdit.SUMMARY_MAXIMUM))),
                order()),
                codes(common, RefusalCode.ADDRESS_TRUNCATED, RefusalCode.VERB_NOT_CARRIED, RefusalCode.SCOPE_READ_ONLY,
                    RefusalCode.SCOPE_LOCKED, RefusalCode.TRANSITION_REFUSED, RefusalCode.ADDRESS_MOVED,
                    RefusalCode.CONFLICT_TOKEN_MISSING, RefusalCode.CONFLICT_TOKEN_STALE,
                    RefusalCode.IDEMPOTENCY_KEY_REUSED, RefusalCode.VALUE_UNDECLARED,
                    RefusalCode.REFERENCE_UNRESOLVED, RefusalCode.RELATION_CYCLE)),
            call(Verb.QUERY, tools.query(), ANSWER_PAGE, List.of(
                argument(ArgumentNames.SCOPE, true, arguments.scope()),
                argument("folder", true, arguments.listedFolder()),
                target(),
                argument(QueryModel.ARGUMENT, false, arguments.filter(Bound.of(QueryModel.TEXT_MAXIMUM),
                    Bound.of(QueryModel.BRACKETS_MAXIMUM), Bound.of(QueryModel.COMPARISONS_MAXIMUM),
                    Bound.of(QueryModel.NESTING_MAXIMUM), Bound.of(QueryModel.LIST_MAXIMUM))),
                argument(Choice.ARGUMENT, false, arguments.select(Bound.of(Choice.TEXT_MAXIMUM),
                    Bound.of(Choice.NAMES_MAXIMUM))),
                argument(Expand.ARGUMENT, false, arguments.expand(Bound.of(Expand.LEVELS_MAXIMUM),
                    Bound.of(Expand.LEVELS_STANDARD), Bound.of(Expand.BUDGET), Bound.of(Expand.TEXT_MAXIMUM))),
                count(),
                pageSize(),
                argument(ArgumentNames.AFTER, false, arguments.after()),
                fixed(argument("sort", false, arguments.sort()), SortKey.SLUG.value(), SortKey.spellings(),
                    List.of(values.sortSlug(), values.sortCreatedAt())),
                fixed(argument("direction", false, arguments.direction()), PageRequest.DIRECTION_ASCENDING,
                    List.of(PageRequest.DIRECTION_ASCENDING, PageRequest.DIRECTION_DESCENDING),
                    List.of(values.directionAscending(), values.directionDescending()))),
                codes(common, RefusalCode.SELECTOR_UNDECLARED, RefusalCode.PREDICATE_UNKNOWN,
                    RefusalCode.PAGE_SIZE_REJECTED, RefusalCode.CURSOR_FOREIGN, RefusalCode.CURSOR_MALFORMED,
                    RefusalCode.SORT_UNDECLARED)),
            call(Verb.WRITE, tools.write(), ANSWER_OBJECT, List.of(
                argument(ArgumentNames.ADDRESS, true, arguments.sectionAddress()),
                argument(ArgumentNames.CONFLICT_TOKEN, false, arguments.sectionConflictToken()),
                argument(ArgumentNames.IDEMPOTENCY_KEY, false, arguments.idempotencyKey()),
                values(arguments.sectionValues(Bound.of(SentValues.FIELDS_MAXIMUM),
                    Bound.of(SentValues.ELEMENTS_MAXIMUM))),
                field(ArgumentNames.TITLE, false, arguments.sectionTitle(Bound.of(SectionWrite.TITLE_MAXIMUM))),
                field("body", false, arguments.sectionBody(Bound.of(SectionWrite.BODY_MAXIMUM),
                    Bound.of(SectionWrite.BODY_GUIDANCE)))),
                codes(common, RefusalCode.ADDRESS_TRUNCATED, RefusalCode.BODY_OVERSIZE, RefusalCode.BODY_MALFORMED,
                    RefusalCode.REFERENCE_MALFORMED, RefusalCode.SCOPE_READ_ONLY, RefusalCode.SCOPE_LOCKED, RefusalCode.TRANSITION_REFUSED,
                    RefusalCode.ADDRESS_MOVED, RefusalCode.CONFLICT_TOKEN_MISSING, RefusalCode.CONFLICT_TOKEN_STALE,
                    RefusalCode.IDEMPOTENCY_KEY_REUSED, RefusalCode.VALUE_UNDECLARED,
                    RefusalCode.REFERENCE_UNRESOLVED, RefusalCode.RELATION_CYCLE)),
            call(Verb.REMOVE, tools.remove(), ANSWER_OBJECT, List.of(
                argument(ArgumentNames.ADDRESS, true, arguments.sectionAddress()),
                argument(ArgumentNames.CONFLICT_TOKEN, false, arguments.sectionConflictToken()),
                argument(ArgumentNames.IDEMPOTENCY_KEY, false, arguments.idempotencyKey())),
                codes(common, RefusalCode.ADDRESS_TRUNCATED, RefusalCode.SCOPE_READ_ONLY, RefusalCode.SCOPE_LOCKED,
                    RefusalCode.TRANSITION_REFUSED, RefusalCode.ADDRESS_MOVED, RefusalCode.CONFLICT_TOKEN_MISSING,
                    RefusalCode.CONFLICT_TOKEN_STALE, RefusalCode.IDEMPOTENCY_KEY_REUSED)),
            call(Verb.CURATE, tools.curate(), ANSWER_OBJECT, List.of(
                argument(ArgumentNames.ADDRESS, true, arguments.sectionAddress()),
                argument(ArgumentNames.CONFLICT_TOKEN, false, arguments.sectionConflictToken()),
                argument(ArgumentNames.IDEMPOTENCY_KEY, false, arguments.idempotencyKey()),
                fixed(field("availability", false, arguments.availability()), Optional.empty(), Availability.STORED,
                    List.of(values.availabilityActive(), values.availabilityInactive(),
                        values.availabilityArchived())),
                field("valid_from", false, arguments.validFrom()),
                field("valid_until", false, arguments.validUntil())),
                codes(common, RefusalCode.ADDRESS_TRUNCATED, RefusalCode.SCOPE_READ_ONLY, RefusalCode.SCOPE_LOCKED,
                    RefusalCode.TRANSITION_REFUSED, RefusalCode.ADDRESS_MOVED, RefusalCode.CONFLICT_TOKEN_MISSING,
                    RefusalCode.CONFLICT_TOKEN_STALE, RefusalCode.IDEMPOTENCY_KEY_REUSED)),
            call(Verb.PROTECT, tools.protect(), ANSWER_OBJECT, List.of(
                argument(ArgumentNames.ADDRESS, true, arguments.sectionAddress()),
                argument(ArgumentNames.CONFLICT_TOKEN, false, arguments.sectionConflictToken()),
                argument(ArgumentNames.IDEMPOTENCY_KEY, false, arguments.idempotencyKey())),
                codes(common, RefusalCode.ADDRESS_TRUNCATED, RefusalCode.SCOPE_READ_ONLY, RefusalCode.SCOPE_LOCKED,
                    RefusalCode.TRANSITION_REFUSED, RefusalCode.ADDRESS_MOVED, RefusalCode.CONFLICT_TOKEN_MISSING,
                    RefusalCode.CONFLICT_TOKEN_STALE, RefusalCode.IDEMPOTENCY_KEY_REUSED)),
            call(Verb.TRASH, tools.trash(), ANSWER_OBJECT, List.of(
                argument(ArgumentNames.ADDRESS, true, arguments.address()),
                argument(ArgumentNames.CONFLICT_TOKEN, false, arguments.documentConflictToken()),
                argument(ArgumentNames.IDEMPOTENCY_KEY, false, arguments.idempotencyKey())),
                codes(common, RefusalCode.ADDRESS_TRUNCATED, RefusalCode.VERB_NOT_CARRIED, RefusalCode.SCOPE_READ_ONLY,
                    RefusalCode.SCOPE_LOCKED, RefusalCode.TRANSITION_REFUSED, RefusalCode.ADDRESS_MOVED,
                    RefusalCode.CONFLICT_TOKEN_MISSING, RefusalCode.CONFLICT_TOKEN_STALE,
                    RefusalCode.IDEMPOTENCY_KEY_REUSED)),
            call(Verb.TAG_ATTACH, tools.tagAttach(), ANSWER_OBJECT, tagged(),
                codes(common, RefusalCode.ADDRESS_TRUNCATED, RefusalCode.VALUE_UNDECLARED,
                    RefusalCode.VALUE_WITHDRAWN, RefusalCode.SCOPE_READ_ONLY, RefusalCode.SCOPE_LOCKED,
                    RefusalCode.TRANSITION_REFUSED, RefusalCode.ADDRESS_MOVED)),
            call(Verb.TAG_DETACH, tools.tagDetach(), ANSWER_OBJECT, tagged(),
                codes(common, RefusalCode.ADDRESS_TRUNCATED, RefusalCode.VALUE_UNDECLARED,
                    RefusalCode.SCOPE_READ_ONLY, RefusalCode.SCOPE_LOCKED, RefusalCode.TRANSITION_REFUSED,
                    RefusalCode.ADDRESS_MOVED)),
            call(Verb.DIGEST, tools.digest(), ANSWER_CATALOGUE, List.of(
                argument(ArgumentNames.SCOPE, true, arguments.scope()),
                pageSize(),
                argument(ArgumentNames.AFTER, false, arguments.after())),
                codes(common, RefusalCode.PAGE_SIZE_REJECTED, RefusalCode.CURSOR_FOREIGN,
                    RefusalCode.CURSOR_MALFORMED)),
            call(Verb.DERIVE, tools.derive(), ANSWER_OBJECT, derived(),
                codes(common, RefusalCode.ADDRESS_TRUNCATED, RefusalCode.SCOPE_READ_ONLY, RefusalCode.SCOPE_LOCKED,
                    RefusalCode.TRANSITION_REFUSED, RefusalCode.ADDRESS_MOVED)),
            call(Verb.RAISE, tools.raise(), ANSWER_OBJECT, List.of(
                argument(ArgumentNames.ADDRESS, true, arguments.address()),
                argument(ArgumentNames.CONFLICT_TOKEN, false, arguments.documentConflictToken()),
                argument(ArgumentNames.IDEMPOTENCY_KEY, false, arguments.idempotencyKey()),
                values(arguments.raiseValues(Bound.of(SentValues.FIELDS_MAXIMUM),
                    Bound.of(SentValues.ELEMENTS_MAXIMUM)))),
                codes(common, RefusalCode.ADDRESS_TRUNCATED, RefusalCode.VERB_NOT_CARRIED, RefusalCode.SCOPE_READ_ONLY,
                    RefusalCode.SCOPE_LOCKED, RefusalCode.TRANSITION_REFUSED, RefusalCode.ADDRESS_MOVED,
                    RefusalCode.CONFLICT_TOKEN_MISSING, RefusalCode.CONFLICT_TOKEN_STALE,
                    RefusalCode.IDEMPOTENCY_KEY_REUSED, RefusalCode.VALUE_UNDECLARED,
                    RefusalCode.REFERENCE_UNRESOLVED, RefusalCode.RELATION_CYCLE))));
        List<Map<String, Object>> reasons = new ArrayList<>();
        for (RefusalCode code : RefusalCode.values()) {
            Map<String, Object> reason = new LinkedHashMap<>();
            reason.put("reason", code.name());
            reason.put("message_pattern", refusals.message(code));
            List<Map<String, Object>> messages = new ArrayList<>();
            refusals.messages(code).forEach((key, template) -> {
                Map<String, Object> message = new LinkedHashMap<>();
                message.put("key", key);
                message.put("template", template);
                messages.add(message);
            });
            reason.put("messages", messages);
            reason.put("remedy", refusals.remedy(code));
            reasons.add(reason);
        }
        declaration.put("reasons", reasons);
        Map<String, Object> versioned = new LinkedHashMap<>();
        versioned.put(VERSION, CanonicalJson.version(declaration));
        versioned.putAll(declaration);
        return versioned;
    }

    private static List<String> codes(List<RefusalCode> common, RefusalCode... more) {
        List<String> codes = new ArrayList<>();
        common.forEach(code -> codes.add(code.name()));
        for (RefusalCode code : more) {
            codes.add(code.name());
        }
        return codes;
    }

    private static Map<String, Object> call(Verb verb, String description, String shape,
                                            List<Map<String, Object>> arguments, List<String> refusals) {
        Map<String, Object> call = new LinkedHashMap<>();
        call.put("identity", verb.tool());
        call.put("call", verb.tool());
        call.put("rest_name", verb.rest());
        call.put("effect_class", verb.effectClass());
        call.put(DESCRIPTION, description);
        call.put("arguments", arguments);
        call.put("answer", Map.of("shape", shape));
        call.put("refusals", refusals);
        return call;
    }

    private static Map<String, Object> argument(String name, boolean required, String description) {
        return argument(name, "string", required, description);
    }

    private static Map<String, Object> argument(String name, String type, boolean required, String description) {
        Map<String, Object> argument = new LinkedHashMap<>();
        argument.put("name", name);
        argument.put("type", type);
        argument.put("required", required);
        argument.put("placement", "TOP");
        argument.put(DESCRIPTION, description);
        return argument;
    }

    private static Map<String, Object> field(String name, boolean required, String description) {
        Map<String, Object> argument = argument(name, required, description);
        argument.put("placement", "FIELDS");
        return argument;
    }

    /**
     * An argument of fixed values, each with its description in the same
     * order, and the value it takes where the call leaves it out, where it has
     * one (C5.4).
     */
    private static Map<String, Object> fixed(Map<String, Object> argument, Optional<String> fallback,
                                             List<String> values, List<String> descriptions) {
        fallback.ifPresent(value -> argument.put(DEFAULT, value));
        argument.put("values", values);
        List<Map<String, Object>> described = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("value", values.get(i));
            value.put(DESCRIPTION, descriptions.get(i));
            described.add(value);
        }
        argument.put("value_descriptions", described);
        return argument;
    }

    private static Map<String, Object> fixed(Map<String, Object> argument, String fallback, List<String> values,
                                             List<String> descriptions) {
        return fixed(argument, Optional.of(fallback), values, descriptions);
    }

    /**
     * {@code include}, required and without a default (DEC-0023): {@code meta}
     * on a document and on a section, {@code body} on a section,
     * {@code outline} and {@code fulldocument} on a document, {@code refs} on
     * a document and on a section; further values come additively (REA-0001
     * S8).
     */
    private Map<String, Object> include() {
        return fixed(argument("include", true, arguments.include()), Optional.empty(),
            List.of(INCLUDE_META, INCLUDE_BODY, Projection.OUTLINE.value(), Projection.FULLDOCUMENT.value(),
                INCLUDE_REFS),
            List.of(values.includeMeta(), values.includeBody(),
                values.includeOutline(Bound.of(Projection.MAXIMUM_SECTIONS)),
                values.includeFulldocument(Bound.of(Projection.MAXIMUM_SECTIONS),
                    Bound.of(Projection.MAXIMUM_BODY_BYTES)),
                values.includeRefs(Bound.of(EdgePage.MAXIMUM_EDGES))));
    }

    /**
     * The two arguments of {@code tag_attach} and {@code tag_detach}, both at
     * the top level and both required, and no other (ADR-0054 C17): the
     * address of a document or a section, and the token.
     */
    private List<Map<String, Object>> tagged() {
        return List.of(argument(ArgumentNames.ADDRESS, true, arguments.taggedAddress()),
            argument(ArgumentNames.TAG, true, arguments.tag(Bound.of(DeclaredTag.LONGEST))));
    }

    /**
     * The arguments of {@code derive}: the address of a document or a
     * section, the model and the input version required, the node free, and
     * under {@code fields} the built-in machine fields, each optional and each
     * taking {@code null}, which deletes it; the tag suggestions an array of
     * tokens in the form of a tag (C5.4: {@code item_pattern}). No conflict
     * token and no idempotency key.
     */
    private List<Map<String, Object>> derived() {
        Map<String, Object> inputVersion = argument("input_version", "integer", true, arguments.inputVersion());
        inputVersion.put("minimum", 1);
        Map<String, Object> suggestions = field(MachineField.TAG_SUGGESTIONS, false,
            arguments.tagSuggestions(Bound.of(MachineField.TAG_SUGGESTIONS_MOST), Bound.of(DeclaredTag.LONGEST)));
        suggestions.put("type", "array");
        suggestions.put("item_pattern", DeclaredTag.SPELLING);
        return List.of(argument(ArgumentNames.ADDRESS, true, arguments.derivedAddress()),
            argument("model", true, arguments.model(Bound.of(MachineField.PROVENANCE_MAXIMUM))),
            argument("node", false, arguments.node(Bound.of(MachineField.PROVENANCE_MAXIMUM))),
            inputVersion,
            field(MachineField.SUMMARY, false, arguments.derivedSummary(Bound.of(MachineField.SUMMARY_MAXIMUM))),
            suggestions);
    }

    /**
     * {@code values} of a create and an edit, an object at the top level
     * (REA-0002 S3): the values of the declared fields by field name, which
     * the schema version of the document decides, so the declaration names
     * the object and not its members; so too for a write and a raise
     * ({@link #values(String)}).
     */
    private Map<String, Object> values() {
        return values(arguments.values(Bound.of(SentValues.FIELDS_MAXIMUM), Bound.of(SentValues.ELEMENTS_MAXIMUM)));
    }

    /**
     * {@code values} as an object at the top level with {@code description}:
     * of a create and an edit ({@link #values()}), of a write, the values of
     * the declared fields of the section, and of a raise, the values it writes
     * in the same act (REA-0002 S3, S4).
     */
    private Map<String, Object> values(String description) {
        return argument(ArgumentNames.VALUES, TYPE_OBJECT, false, description);
    }

    /** {@code order}, an array of slugs under {@code fields} (C5.4: {@code item_pattern}). */
    private Map<String, Object> order() {
        Map<String, Object> argument = field("order", false, arguments.order());
        argument.put("type", "array");
        argument.put("item_pattern", SLUG_PATTERN);
        return argument;
    }

    /**
     * {@code target}, required and without a default (DEC-0023): it says which
     * kind of object the listing holds, documents or sections, so a default
     * would answer documents to a caller who meant sections (REA-0001 S8).
     */
    private Map<String, Object> target() {
        return fixed(argument("target", true, arguments.target()), Optional.empty(),
            QueryModel.Target.spellings(), List.of(values.targetDocument(), values.targetSection()));
    }

    /** {@code count}, a truth value, {@code false} where the call leaves it out (REA-0001 S8). */
    private Map<String, Object> count() {
        Map<String, Object> argument = argument("count", "boolean", false, arguments.count());
        argument.put(DEFAULT, false);
        return argument;
    }

    /** {@code page_size}, a whole number from 1 to 200, 50 where the call leaves it out (ADR-0049 C3). */
    private Map<String, Object> pageSize() {
        Map<String, Object> argument = argument(ArgumentNames.PAGE_SIZE, "integer", false, arguments.pageSize(Bound.of(1),
            Bound.of(PageRequest.MAXIMUM_SIZE), Bound.of(PageRequest.DEFAULT_SIZE)));
        argument.put(DEFAULT, PageRequest.DEFAULT_SIZE);
        argument.put("minimum", 1);
        argument.put("maximum", PageRequest.MAXIMUM_SIZE);
        return argument;
    }
}
