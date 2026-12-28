/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.FieldValueRepository;
import ai.kumbuka.documents.repository.SchemaRepository;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The values of the declared fields of a document (REA-0002 S3, S4; DEC-0060
 * C2 to C5, C11): their check against the schema version the document
 * carries, their write, each field as a whole, and their read. The domain
 * service calls it from {@code create}, {@code edit} and {@code read} within
 * its transaction, after the permission and the object rules it decides
 * itself; the export calls it for the unit of a document. It checks no
 * permission and is no gate: it is reached only through those.
 *
 * <p>It holds the three parts replaceable at build time (DEC-0060 C11) and
 * calls each: the type check on every write that names a field and for the
 * stored and the answer form of every value ({@link TypeCheck}), the
 * additional storage on every write that changes a value
 * ({@link AdditionalStorage}), and the read filter on every read of the values
 * of a document ({@link ReadFilter}).
 *
 * <p><strong>The check</strong> runs as a whole before anything is written
 * ({@link #prepared}): the refusals of the type check of the fields the call
 * names ({@link TypeCheck#check}), and of the required fields absent from the
 * state after the call ({@link TypeCheck#missing}) -- on a create the fields
 * it sends, on an edit the fields that stand with those it writes, less those
 * it removes -- refused with {@code ARGUMENT_MISSING} naming
 * {@code values.<field>}. Several refusals decide the call by
 * {@link ValueRefusal#ORDER}; the refusal names paths and never a value, and
 * for a field the version does not declare the paths it declares under
 * {@code accepts}, never the name that arrived. A document without a schema
 * version declares no field, so every field a call names is
 * {@code ARGUMENT_UNKNOWN}, and the empty object is no refusal.
 *
 * <p><strong>The write</strong> ({@link #write}) takes each field a call
 * names as a whole (DEC-0060 C3): a field whose stored elements equal those
 * that stand is left as it is; any other is deleted where it stands and laid
 * down anew, a field sent as {@code null} on an edit deleted. It answers
 * whether a value changed, which an edit counts as an effective change of the
 * document.
 */
@ApplicationScoped
public class FieldValues {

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
     * A checked write of {@code sent} on a document: the fields of its schema
     * version, the values that stand, and what the call writes of each field
     * it names.
     *
     * @param members  the fields of the schema version the document carries; empty where it carries none
     * @param standing the values that stand, by field definition; empty for a document a create lays down
     * @param fields   what the call writes, by field: its stored elements, or empty where an edit removes it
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
        return prepared(members, Map.of(), sent, true);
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
            : values.ofDocument(document.scopeId(), document.id()).stream()
                .collect(Collectors.toMap(StoredValue::definition, Function.identity()));
        return prepared(members, standing, sent, false);
    }

    private Write prepared(List<Membership> members, Map<UUID, StoredValue> standing, SentValues sent,
                           boolean creating) {
        List<ValueRefusal> refusals = new ArrayList<>(check.check(members, sent));
        refusals.addAll(check.missing(members, members.stream().filter(member -> heldAfter(member, standing, sent))
            .map(Membership::name).collect(Collectors.toSet())));
        Optional<DocumentsException> refused = ValueRefusal.of(refusals,
            members.stream().map(Membership::path).toList());
        if (refused.isPresent()) {
            throw refused.get();
        }
        Map<Membership, Optional<List<String>>> fields = new LinkedHashMap<>();
        for (Membership member : members) {
            if (!sent.fields().containsKey(member.name())) {
                continue;
            }
            Optional<Object> tree = sent.fields().getOrDefault(member.name(), Optional.empty());
            if (creating && tree.isEmpty()) {
                continue;
            }
            fields.put(member, tree.map(value -> check.stored(member, value)));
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
     * Writes {@code write} on {@code document}, which this transaction laid
     * down or holds under its lock: each field it names as a whole; answers
     * whether a value changed. Hands what it changed to the additional
     * storage.
     */
    boolean write(Document document, Write write) {
        Map<String, Optional<List<String>>> written = new LinkedHashMap<>();
        write.fields().forEach((member, elements) -> {
            Optional<StoredValue> stands = Optional.ofNullable(write.standing().get(member.definition()));
            if (stands.map(StoredValue::elements).equals(elements)) {
                return;
            }
            stands.ifPresent(value -> values.delete(document.scopeId(), value.id()));
            elements.ifPresent(laid -> lay(document, member, laid));
            written.put(member.name(), elements);
        });
        if (written.isEmpty()) {
            return false;
        }
        values.save();
        storage.written(document.scopeId(), document.id(), write.members(), written);
        return true;
    }

    /** Lays down the value of {@code member} on {@code document} with its elements, the empty list without one. */
    private void lay(Document document, Membership member, List<String> elements) {
        FieldValue value = new FieldValue(UUID.randomUUID(), document, member.definition());
        values.insert(value);
        for (int position = 0; position < elements.size(); position++) {
            values.insert(new FieldValueItem(UUID.randomUUID(), value, position, elements.get(position)));
        }
    }

    /**
     * The schema version of {@code document} and its values as a reader is
     * shown them, in the order of the declaration of its version, each in its
     * answer form and passed through the read filter; for a document without
     * a schema version, which holds no value, nothing is read.
     */
    FieldValuesView shown(Document document) {
        if (document.schemaVersionId().isEmpty()) {
            return FieldValuesView.NONE;
        }
        UUID versionId = document.schemaVersionId().get();
        long number = schemas.version(document.scopeId(), versionId).map(SchemaVersion::number)
            .orElseThrow(() -> new IllegalStateException("a document carries a schema version its scope holds"));
        List<Membership> members = members(document.scopeId(), versionId);
        Map<UUID, StoredValue> stored = values.ofDocument(document.scopeId(), document.id()).stream()
            .collect(Collectors.toMap(StoredValue::definition, Function.identity()));
        Map<String, Object> shown = new LinkedHashMap<>();
        for (Membership member : members) {
            StoredValue value = stored.remove(member.definition());
            if (value != null) {
                shown.put(member.name(), check.answered(member, value.elements()));
            }
        }
        if (!stored.isEmpty()) {
            throw new IllegalStateException("a document holds a value of a field its schema version does not "
                + "declare");
        }
        return new FieldValuesView(Optional.of(number),
            filter.filter(document.scopeId(), document.id(), members, shown));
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
