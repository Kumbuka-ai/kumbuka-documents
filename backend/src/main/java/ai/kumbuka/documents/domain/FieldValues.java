/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.FieldValueRepository;
import ai.kumbuka.documents.repository.FilterClause;
import ai.kumbuka.documents.repository.SchemaRepository;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The values of the declared fields of a document and of its sections
 * (REA-0002 S3, S4; DEC-0060 C2 to C5, C11): their check against the schema
 * version the document carries, their write, each field as a whole, their
 * read, and the raise of a document to the schema version in force of its
 * folder. The domain service calls it from {@code create}, {@code edit},
 * {@code write}, {@code raise}, the reads and {@code query} within its transaction, after the
 * permission and the object rules it decides itself; the export calls it for
 * the unit of a document and its sections. It checks no permission and is no
 * gate: it is reached only through those.
 *
 * <p>It holds the three parts replaceable at build time (DEC-0060 C11) and
 * calls each: the type check on every write that names a field, on every
 * raise and for the stored and the answer form of every value
 * ({@link TypeCheck}), the additional storage on every write that changes a
 * value ({@link AdditionalStorage}), and the read filter on every read of the
 * values of a document or a section ({@link ReadFilter}) and, for the filter
 * of {@code query}, on every declared field it names ({@link #filterable}),
 * whose definitions it reads from the folder listed ({@link #queryFields}).
 *
 * <p><strong>The check</strong> runs as a whole before anything is written
 * ({@link #prepared}): the refusals of the type check of the fields the call
 * names ({@link TypeCheck#check}), and, on a document, of the required fields
 * absent from the state after the call ({@link TypeCheck#missing}) -- on a
 * create the fields it sends, on an edit the fields that stand with those it
 * writes, less those it removes -- refused with {@code ARGUMENT_MISSING}
 * naming {@code values.<field>}. A section is checked against the schema
 * version its document carries, with the fields of that version as a section
 * carries them ({@link Membership#ofSection}): never required, so neither a
 * missing field nor the empty list of a required field that is many is
 * refused there. Several refusals decide the call by {@link ValueRefusal#ORDER};
 * the refusal names paths and never a value, and for a field the version does
 * not declare the paths it declares under {@code accepts}, never the name that
 * arrived. A document without a schema version declares no field, nor do its
 * sections, so every field a call names is {@code ARGUMENT_UNKNOWN}, and the
 * empty object is no refusal.
 *
 * <p><strong>The write</strong> ({@link #write}) takes each field a call
 * names as a whole (DEC-0060 C3): a field whose stored elements equal those
 * that stand is left as it is; any other is deleted where it stands and laid
 * down anew, a field sent as {@code null} on an edit or a write in place
 * deleted. It answers whether a value changed, which an edit counts as an
 * effective change of the document and a write as one of the section.
 *
 * <p><strong>The raise</strong> ({@link #raised}, {@link #raise}) checks the
 * whole stock of values after the act against the version it raises to,
 * before anything is written: the values of the document -- those that stand,
 * where the call does not name them, and those it sends, {@code null}
 * removing one -- with its required fields, and the values that stand on each
 * of its sections, without them. A stored value of a field that version no
 * longer declares is refused with {@code ARGUMENT_UNKNOWN} naming its path,
 * {@code values.<field>} or {@code sections.<section>.values.<field>}; no
 * value is dropped without the call naming it. The write then deletes what
 * the call replaces or removes, lets the caller set the version of the
 * document, and lays down what the call sends, in this order, which the
 * triggers of V10 admit: each value it lays down is checked against the
 * version its owner carries at the insert, and every value that stands when
 * the version changes against the new one.
 *
 * <p>A value is read against the schema version its document carries, which
 * only a raise changes, and a raise is refused while a value stands of a
 * field the version it raises to does not declare: so a field a later
 * version of the folder withdrew stays readable on a document that carries
 * an earlier one, and on its sections, until a call removes it.
 */
@ApplicationScoped
public class FieldValues {

    private static final String SECTIONS = "sections.";

    private final SchemaRepository schemas;
    private final FieldValueRepository values;
    private final TypeCheck check;
    private final ReadFilter filter;
    private final AdditionalStorage storage;

    public FieldValues(SchemaRepository schemas, FieldValueRepository values, TypeCheck check, ReadFilter filter,
                       AdditionalStorage storage) {
        this.schemas = schemas;
        this.values = values;
        this.check = check;
        this.filter = filter;
        this.storage = storage;
    }

    /**
     * The declared fields the filter of {@code query} on the folder
     * {@code selector} of the scope {@code scopeId} is read against
     * ({@link SchemaRepository#queryFields}): none for {@code default}, which
     * declares no field, without a statement.
     */
    List<QueryField> queryFields(UUID scopeId, String selector) {
        return Folders.DEFAULT.equals(selector) ? List.of() : schemas.queryFields(scopeId, selector);
    }

    /**
     * Asks the read filter, for each declared field in {@code named}, whether
     * the caller may filter the query of the scope {@code scopeId} by it
     * ({@link ReadFilter#filterable}); a refusal of the read filter stands.
     */
    void filterable(UUID scopeId, List<FilterClause.ValuePath> named) {
        named.forEach(value -> filter.filterable(scopeId, value.field(), value.path()));
    }

    /**
     * A checked write of {@code sent} on a document or a section: the fields
     * of the schema version of the document, the values that stand, and what
     * the call writes of each field it names.
     *
     * @param members  the fields of the schema version the document carries, or, for a raise, the version it is
     *                 raised to; empty where it carries none
     * @param standing the values that stand on the owner, by field definition; empty for an owner the call lays
     *                 down
     * @param fields   what the call writes, by field: its stored elements, or empty where the call removes it
     */
    record Write(List<Membership> members, Map<UUID, StoredValue> standing,
                 Map<Membership, Optional<List<String>>> fields) {
    }

    /** The schema version in force of the folder of {@code row}, read in the transaction of the call. */
    Optional<SchemaVersion> inForce(UUID scopeId, Folder row) {
        return schemas.inForce(scopeId, row.id());
    }

    /**
     * The check of {@code sent} on a create of a document under
     * {@code version}, the schema version in force of its folder, or none:
     * the write it makes once the document is laid down; refused as a whole,
     * where the call names a field the version does not declare or of another
     * form, or leaves out a required field.
     */
    Write prepared(UUID scopeId, Optional<SchemaVersion> version, SentValues sent) {
        List<Membership> members = version.map(found -> members(scopeId, found.id())).orElse(List.of());
        return prepared(members, Map.of(), sent, true, true);
    }

    /**
     * The check of {@code sent} on an edit of {@code document}, against the
     * schema version it carries -- not the version in force of its folder --
     * and the values that stand; refused as a whole, as on a create, a
     * required field judged at the state after the call.
     */
    Write prepared(Document document, SentValues sent) {
        List<Membership> members = document.schemaVersionId().map(id -> members(document.scopeId(), id))
            .orElse(List.of());
        Map<UUID, StoredValue> standing = document.schemaVersionId().isEmpty() ? Map.of()
            : byDefinition(values.ofDocument(document.scopeId(), document.id()));
        return prepared(members, standing, sent, false, true);
    }

    /**
     * The check of {@code sent} on a write of a section of {@code document},
     * which this transaction holds under its lock: against the schema version
     * the document carries, read under that lock, with its fields as a section
     * carries them ({@link Membership#ofSection}), and against the values that
     * stand on {@code section}, or none where the write lays the section down.
     * Refused as a whole, as on an edit, but that no field is required: a
     * section is laid down and written without the required fields of its
     * document, and {@code null} removes the value of any field of a section
     * that stands; on a section the write lays down, {@code null} is a field
     * not sent, as on a create.
     */
    Write prepared(Document document, Optional<Section> section, SentValues sent) {
        List<Membership> members = document.schemaVersionId().map(id -> members(document.scopeId(), id).stream()
            .map(Membership::ofSection).toList()).orElse(List.of());
        Map<UUID, StoredValue> standing = document.schemaVersionId().isEmpty() || section.isEmpty() ? Map.of()
            : byDefinition(values.ofSection(document.scopeId(), section.get().id()));
        return prepared(members, standing, sent, section.isEmpty(), false);
    }

    private Write prepared(List<Membership> members, Map<UUID, StoredValue> standing, SentValues sent,
                           boolean creating, boolean requiring) {
        List<ValueRefusal> refusals = new ArrayList<>(check.check(members, sent));
        if (requiring) {
            refusals.addAll(check.missing(members, members.stream().filter(member -> heldAfter(member, standing,
                sent)).map(Membership::name).collect(Collectors.toSet())));
        }
        Optional<DocumentsException> refused = ValueRefusal.of(refusals,
            members.stream().map(Membership::path).toList());
        if (refused.isPresent()) {
            throw refused.get();
        }
        Map<Membership, Optional<List<String>>> fields = new LinkedHashMap<>();
        for (Membership member : members) {
            Optional<Object> tree = sent.fields().getOrDefault(member.name(), Optional.empty());
            boolean written = sent.fields().containsKey(member.name()) && (tree.isPresent() || !creating);
            if (written) {
                fields.put(member, tree.map(value -> check.stored(member, value)));
            }
        }
        return new Write(members, standing, fields);
    }

    /** Whether {@code member} holds a value after a call that sends {@code sent} on {@code standing}. */
    private static boolean heldAfter(Membership member, Map<UUID, StoredValue> standing, SentValues sent) {
        if (sent.fields().containsKey(member.name())) {
            return sent.fields().getOrDefault(member.name(), Optional.empty()).isPresent();
        }
        return standing.containsKey(member.definition());
    }

    /**
     * The check of a raise of {@code document}, which this transaction holds
     * under its lock, to {@code target}, the schema version in force of its
     * folder, with {@code sent}, the values the call sends (REA-0002 S4): the
     * write the raise makes, or the refusal of the whole act, decided before
     * anything is written. Checked as a whole against the fields of
     * {@code target}, as if every value were written:
     * <ul>
     *   <li>the values of the document after the act -- each field the call
     *       sends as it sends it, {@code null} removing it; each other value
     *       that stands as it stands --, by the type check
     *       ({@link TypeCheck#check}), and the required fields of
     *       {@code target} without a value then ({@link TypeCheck#missing});</li>
     *   <li>the values that stand on each section of the document, with the
     *       fields of {@code target} as a section carries them
     *       ({@link Membership#ofSection}), never required.</li>
     * </ul>
     * A value that stands is checked in the form an answer carries it, from
     * the version the document carries now ({@link TypeCheck#answered}): one
     * element where {@code target} takes the field as a single value, the
     * list of its elements where it takes it as many, so that a field that
     * becomes many keeps its value as a list of one, a list of one element
     * stays where the field is no longer many, and a list of any other length
     * there is refused with {@code ARGUMENT_INVALID}; the rows of a value that
     * stands are left as they are. A value that stands of a field
     * {@code target} does not declare is refused with
     * {@code ARGUMENT_UNKNOWN} naming its path; the call removes such a field
     * of the document by sending it as {@code null}, which no other field
     * that {@code target} does not declare may be sent as. The paths of a
     * section stand below {@code sections.<section>.}. The fields the call
     * sends are bounded as those of every call ({@link SentValues}); no
     * refusal names a value.
     */
    Write raised(Document document, SchemaVersion target, SentValues sent) {
        UUID scopeId = document.scopeId();
        List<Membership> members = members(scopeId, target.id());
        List<Membership> carried = document.schemaVersionId().map(id -> members(scopeId, id)).orElse(List.of());
        Map<UUID, StoredValue> standing = carried.isEmpty() ? Map.of()
            : byDefinition(values.ofDocument(scopeId, document.id()));
        Map<Membership, Optional<List<String>>> fields = new LinkedHashMap<>();
        Map<String, Optional<Object>> checked = new LinkedHashMap<>();
        Set<String> names = members.stream().map(Membership::name).collect(Collectors.toSet());
        Map<String, Membership> carriedByName = carried.stream()
            .collect(Collectors.toMap(Membership::name, Function.identity()));
        sent.fields().forEach((name, tree) -> {
            if (!names.contains(name) && tree.isEmpty() && carriedByName.containsKey(name)) {
                fields.put(carriedByName.get(name), Optional.empty());
            } else {
                checked.put(name, tree);
            }
        });
        List<ValueRefusal> refusals = new ArrayList<>(check.check(members, new SentValues(checked)));
        List<String> undeclared = new ArrayList<>();
        refusals.addAll(check.check(members, kept(carried, members, standing, sent, undeclared)));
        refusals.addAll(check.missing(members, members.stream().filter(member -> heldAfter(member, standing, sent))
            .map(Membership::name).collect(Collectors.toSet())));
        if (!carried.isEmpty()) {
            sectionsChecked(document, carried, members, refusals, undeclared);
        }
        Optional<DocumentsException> refused = ValueRefusal.of(refusals,
            members.stream().map(Membership::path).toList(), undeclared);
        if (refused.isPresent()) {
            throw refused.get();
        }
        members.stream().filter(member -> sent.fields().containsKey(member.name())).forEach(member -> fields
            .put(member, sent.fields().getOrDefault(member.name(), Optional.empty())
                .map(value -> check.stored(member, value))));
        return new Write(members, standing, fields);
    }

    /**
     * The values that stand on a document and that a raise with {@code sent}
     * does not name, each by the name {@code members} declare it under and in
     * the form a call that writes it there sends it ({@link #reshaped});
     * {@code carried} are the fields of the version the document carries now,
     * {@code standing} its values. The path of each value of a field
     * {@code members} do not declare is added to {@code undeclared} instead.
     */
    private SentValues kept(List<Membership> carried, List<Membership> members, Map<UUID, StoredValue> standing,
                            SentValues sent, List<String> undeclared) {
        Map<UUID, Membership> declared = members.stream()
            .collect(Collectors.toMap(Membership::definition, Function.identity()));
        Map<String, Optional<Object>> kept = new LinkedHashMap<>();
        for (Membership was : carried) {
            StoredValue value = standing.get(was.definition());
            if (value == null || sent.fields().containsKey(was.name())) {
                continue;
            }
            Membership now = declared.get(was.definition());
            if (now == null) {
                undeclared.add(was.path());
            } else {
                kept.put(now.name(), Optional.of(reshaped(was, now, value.elements())));
            }
        }
        return new SentValues(kept);
    }

    /**
     * Adds to {@code refusals} and {@code undeclared} what the values that
     * stand on the sections of {@code document} meet against
     * {@code members}, the fields of the version a raise raises it to, as a
     * section carries them; {@code carried} are the fields of the version the
     * document carries now, whose values the sections hold. One statement
     * reads the values of every section.
     */
    private void sectionsChecked(Document document, List<Membership> carried, List<Membership> members,
                                 List<ValueRefusal> refusals, List<String> undeclared) {
        Map<UUID, Membership> was = carried.stream()
            .collect(Collectors.toMap(Membership::definition, Function.identity()));
        Map<UUID, Membership> declared = members.stream().map(Membership::ofSection)
            .collect(Collectors.toMap(Membership::definition, Function.identity()));
        List<Membership> asSection = members.stream().map(Membership::ofSection).toList();
        values.ofSectionsOfDocument(document.scopeId(), document.id()).forEach((slug, stored) -> {
            String prefix = SECTIONS + slug + ".";
            Map<String, Optional<Object>> kept = new LinkedHashMap<>();
            for (StoredValue value : stored) {
                Membership before = Objects.requireNonNull(was.get(value.definition()),
                    "a value of a section belongs to a member of the version its document carries");
                Membership now = declared.get(value.definition());
                if (now == null) {
                    undeclared.add(prefix + before.path());
                } else {
                    kept.put(now.name(), Optional.of(reshaped(before, now, value.elements())));
                }
            }
            check.check(asSection, new SentValues(kept)).forEach(refusal -> refusals.add(refusal.under(prefix)));
        });
    }

    /**
     * The value of {@code was} that stands, from its stored elements, in the
     * form a call that writes it under {@code now} sends it: its answer form
     * under {@code was}, a list of it where {@code now} is many and
     * {@code was} is not, its one element where {@code was} is many and
     * {@code now} is not and it holds one, and else the list as it is, which
     * the type check refuses at a field that is not many.
     */
    private Object reshaped(Membership was, Membership now, List<String> elements) {
        Object answered = check.answered(was, elements);
        if (now.many() == was.many()) {
            return answered;
        }
        if (now.many()) {
            return new ArrayList<>(List.of(answered));
        }
        List<?> list = (List<?>) answered;
        return list.size() == 1 ? list.get(0) : answered;
    }

    /**
     * Writes {@code write} on {@code document}, which this transaction laid
     * down or holds under its lock: each field it names as a whole; answers
     * whether a value changed. Hands what it changed to the additional
     * storage.
     */
    boolean write(Document document, Write write) {
        return written(document, Optional.empty(), write, () -> {
            // the document carries the version the values were checked against
        });
    }

    /**
     * Writes {@code write} on {@code section} of {@code document}, which this
     * transaction laid down or holds under its lock, after the lock of the
     * document: each field it names as a whole; answers whether a value
     * changed. Hands what it changed to the additional storage.
     */
    boolean write(Document document, Section section, Write write) {
        return written(document, Optional.of(section), write, () -> {
            // the document carries the version the values were checked against
        });
    }

    /**
     * Writes the raise {@code write} on {@code document}, which this
     * transaction holds under its lock (see the class): deletes the values
     * the call replaces or removes, then runs {@code raiseVersion}, which sets
     * the schema version of the document to the version {@code write} was
     * checked against and writes it, then lays down the values the call
     * sends. Answers whether a value changed; hands what changed to the
     * additional storage.
     */
    boolean raise(Document document, Write write, Runnable raiseVersion) {
        return written(document, Optional.empty(), write, raiseVersion);
    }

    private boolean written(Document document, Optional<Section> section, Write write, Runnable between) {
        Map<Membership, List<String>> laid = new LinkedHashMap<>();
        Map<String, Optional<List<String>>> written = new LinkedHashMap<>();
        write.fields().forEach((member, elements) -> {
            Optional<StoredValue> stands = Optional.ofNullable(write.standing().get(member.definition()));
            if (stands.map(StoredValue::elements).equals(elements)) {
                return;
            }
            stands.ifPresent(value -> values.delete(document.scopeId(), value.id()));
            elements.ifPresent(elementsLaid -> laid.put(member, elementsLaid));
            written.put(member.name(), elements);
        });
        between.run();
        laid.forEach((member, elements) -> lay(section.map(owner -> new FieldValue(UUID.randomUUID(), owner,
            member.definition())).orElseGet(() -> new FieldValue(UUID.randomUUID(), document, member.definition())),
            elements));
        if (written.isEmpty()) {
            return false;
        }
        values.save();
        storage.written(document.scopeId(), document.id(), section.map(Section::id), write.members(), written);
        return true;
    }

    /** Lays down {@code value} with its elements, the empty list without one. */
    private void lay(FieldValue value, List<String> elements) {
        values.insert(value);
        for (int position = 0; position < elements.size(); position++) {
            values.insert(new FieldValueItem(UUID.randomUUID(), value, position, elements.get(position)));
        }
    }

    /** The number of the schema version {@code document} carries; empty where it carries none. */
    Optional<Long> number(Document document) {
        return document.schemaVersionId().flatMap(id -> schemas.version(document.scopeId(), id))
            .map(SchemaVersion::number);
    }

    /**
     * The schema version of {@code document} and its values as a reader is
     * shown them, in the order of the declaration of its version, each in its
     * answer form and passed through the read filter; for a document without
     * a schema version, which holds no value, nothing is read. A field a later
     * version of the folder withdrew is shown as long as the document carries
     * a version that declares it.
     */
    FieldValuesView shown(Document document) {
        if (document.schemaVersionId().isEmpty()) {
            return FieldValuesView.NONE;
        }
        UUID versionId = document.schemaVersionId().get();
        long number = schemas.version(document.scopeId(), versionId).map(SchemaVersion::number)
            .orElseThrow(() -> new IllegalStateException("a document carries a schema version its scope holds"));
        List<Membership> members = members(document.scopeId(), versionId);
        Map<String, Object> shown = answered(members, values.ofDocument(document.scopeId(), document.id()));
        return new FieldValuesView(Optional.of(number),
            filter.filter(document.scopeId(), document.id(), Optional.empty(), members, shown));
    }

    /**
     * The values of {@code section} of {@code document} as a reader is shown
     * them, as {@link #shown(Document)} shows those of the document: against
     * the schema version the document carries, the empty object where the
     * section holds none, and for a section of a document without a schema
     * version, which holds none, nothing read.
     */
    Map<String, Object> shown(Document document, Section section) {
        return shown(document, List.of(section.id())).getOrDefault(section.id(), Map.of());
    }

    /**
     * The values of the sections {@code sections} of {@code document}, by
     * section, as {@link #shown(Document, Section)} shows those of one, every
     * section named, the empty object for one that holds none: the fields of
     * the version as {@link #members} reads them and the values of every
     * section with one statement, whatever the number of the sections, and
     * for a document without a schema version nothing read.
     */
    Map<UUID, Map<String, Object>> shown(Document document, List<UUID> sections) {
        Map<UUID, Map<String, Object>> shown = new LinkedHashMap<>();
        if (document.schemaVersionId().isEmpty() || sections.isEmpty()) {
            sections.forEach(section -> shown.put(section, Map.of()));
            return shown;
        }
        List<Membership> members = members(document.scopeId(), document.schemaVersionId().get());
        Map<UUID, List<StoredValue>> stored = values.ofSections(document.scopeId(), sections);
        for (UUID section : sections) {
            shown.put(section, filter.filter(document.scopeId(), document.id(), Optional.of(section), members,
                answered(members, stored.getOrDefault(section, List.of()))));
        }
        return shown;
    }

    /**
     * {@code stored}, the values of one owner, in their answer form by field
     * name, in the order of {@code members}, the fields of the version its
     * document carries.
     */
    private Map<String, Object> answered(List<Membership> members, List<StoredValue> stored) {
        Map<UUID, StoredValue> byDefinition = new LinkedHashMap<>(byDefinition(stored));
        Map<String, Object> shown = new LinkedHashMap<>();
        for (Membership member : members) {
            StoredValue value = byDefinition.remove(member.definition());
            if (value != null) {
                shown.put(member.name(), check.answered(member, value.elements()));
            }
        }
        if (!byDefinition.isEmpty()) {
            throw new IllegalStateException("an owner holds a value of a field the schema version of its document "
                + "does not declare");
        }
        return shown;
    }

    private static Map<UUID, StoredValue> byDefinition(List<StoredValue> stored) {
        return stored.stream().collect(Collectors.toMap(StoredValue::definition, Function.identity()));
    }

    /**
     * The fields of the schema version {@code versionId}, in the order of its
     * declaration, each with its definition and the values of its choice:
     * three statements, whatever their number.
     */
    List<Membership> members(UUID scopeId, UUID versionId) {
        Map<UUID, FieldDefinition> definitions = schemas.definitionsOf(scopeId, versionId).stream()
            .collect(Collectors.toMap(FieldDefinition::id, Function.identity()));
        Map<UUID, List<String>> choices = new LinkedHashMap<>();
        schemas.choicesOf(scopeId, versionId).forEach(choice -> choices
            .computeIfAbsent(choice.schemaVersionFieldId(), key -> new ArrayList<>()).add(choice.value().name()));
        List<Membership> members = new ArrayList<>();
        for (SchemaVersionField member : schemas.members(scopeId, versionId)) {
            FieldDefinition defined = Objects.requireNonNull(definitions.get(member.fieldDefinitionId()),
                "the field definition a membership names");
            members.add(new Membership(defined.id(), defined.name(), defined.type(), member.many(), member.required(),
                member.maintained(), choices.getOrDefault(member.id(), List.of())));
        }
        return List.copyOf(members);
    }
}
