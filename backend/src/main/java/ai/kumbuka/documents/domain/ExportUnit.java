/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * One unit of an export (REA-0001 S13; the concept of the sections,
 * section 6): one document with everything stored of it, as a tree of maps,
 * lists, texts, numbers and truth values, which the archive writes in the
 * canonical form of RFC 8785.
 *
 * <p>The tree is {@code {address, conflict_token, fields, sections}}, under
 * the names a read uses: {@code fields} holds every stored field of the
 * document, its tags under {@code tags} and its machine fields under
 * {@code derived}, each with its {@code value} and its {@code provenance},
 * the number of its schema version under {@code schema_version} where it
 * carries one, and the values of its declared fields under {@code values},
 * the empty object where it holds none;
 * {@code sections} holds every section of the document in the order of its
 * outline, each {@code {address, conflict_token, fields}}, its {@code fields}
 * with its slug, its title, its body and every other stored field, its tags,
 * its machine fields and the values of its declared fields under
 * {@code values}, the empty object where it holds none. A field without a
 * value is absent, as in an answer;
 * a document or a section without a machine field carries no {@code derived}.
 * Texts stand as they are stored: nothing is normalised, trimmed or changed in
 * its line ends. Instants are ISO-8601 in UTC at the microsecond, as an answer
 * writes them. A value of a declared field stands in the form an answer
 * carries it ({@link TypeCheck#answered}) but for a number, which stands as a
 * JSON string of the same decimal in plain notation with its stored scale:
 * the canonical form of RFC 8785 writes a JSON number as the binary floating
 * point value nearest to it, which would change a decimal such as
 * {@code 0.123456789012345678901234567890} or {@code 1.50}, so only the string
 * carries every stored value unchanged.
 *
 * <p>Not in the unit: the technical identities of the rows (their own, the
 * tenant's, the scope's, the document's), the number of the order of a
 * section, which the order of {@code sections} states, and the index of the
 * edges and of the attachment references, which are derived from the texts.
 * A machine field carries no {@code stale}: it is computed on read and not
 * stored, and the unit carries the input version and the version it is
 * computed from.
 *
 * <p>A unit is written in pieces as it is read ({@link ExportUnitWriter}):
 * its head, {@code {address, conflict_token, fields}}, first, then each of
 * its sections; this class maps a document and a section to their piece, one
 * mapping per kind of object.
 */
public final class ExportUnit {

    private ExportUnit() {
    }

    /** The complete address of {@code document} of the scope whose address begins with {@code prefix}. */
    static String address(String prefix, Document document) {
        return prefix + document.folder() + "/" + document.slug();
    }

    /** The name of the entry of the unit of {@code document} in a part: {@code <folder>/<slug>.json}. */
    static String entry(Document document) {
        return document.folder() + "/" + document.slug() + ".json";
    }

    /**
     * The head of the unit of {@code document} of the scope whose address
     * begins with {@code prefix}: {@code {address, conflict_token, fields}},
     * {@code tags} the tokens attached to the document, {@code machineFields}
     * its machine fields.
     */
    static Map<String, Object> head(String prefix, Document document, List<String> tags,
                                    List<MachineField> machineFields, FieldValuesView valued) {
        String address = address(prefix, document);
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("title", document.title());
        fields.put("purpose", document.purpose());
        fields.put("language", document.language());
        document.summary().ifPresent(text -> fields.put("summary", text));
        fields.put("existence", document.existence());
        document.trashedBy().ifPresent(subject -> fields.put("trashed_by", subject));
        document.trashedAt().ifPresent(at -> fields.put("trashed_at", instant(at)));
        fields.put("version", document.version());
        fields.put("created_at", instant(document.createdAt()));
        fields.put("updated_at", instant(document.updatedAt()));
        document.creator().ifPresent(subject -> fields.put("creator", subject));
        document.contributor().ifPresent(subject -> fields.put("contributor", subject));
        fields.put("tags", TagAttachment.inByteOrder(tags));
        derived(machineFields.stream().filter(field -> field.documentId().filter(document.id()::equals).isPresent())
            .toList()).ifPresent(derived -> fields.put("derived", derived));
        valued.schemaVersion().ifPresent(number -> fields.put("schema_version", number));
        Map<String, Object> values = new LinkedHashMap<>();
        valued.values().forEach((name, value) -> values.put(name, exact(value)));
        fields.put(SentValues.ARGUMENT, values);
        Map<String, Object> head = new LinkedHashMap<>();
        head.put("address", address);
        head.put("conflict_token", instant(document.conflictToken()));
        head.put("fields", fields);
        return head;
    }

    /**
     * The piece of the unit of {@code section} of the document at
     * {@code document}, its complete address: {@code {address,
     * conflict_token, fields}}, {@code tags} the tokens attached to the
     * sections by the identity of their owner, {@code machineFields} machine
     * fields of which those of the section are taken, {@code values} the
     * values of its declared fields as a reader is shown them
     * ({@link FieldValues#shown(Document, List)}), each written as the values
     * of the document are.
     */
    static Map<String, Object> section(String document, Section section, Map<UUID, List<String>> tags,
                                       List<MachineField> machineFields, Map<String, Object> values) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("slug", section.slug());
        fields.put("title", section.title());
        fields.put("body", section.body());
        fields.put("language_effective", section.languageEffective());
        fields.put("availability", section.availability());
        section.validFrom().ifPresent(at -> fields.put("valid_from", instant(at)));
        section.validUntil().ifPresent(at -> fields.put("valid_until", instant(at)));
        fields.put("protected", section.guarded());
        fields.put("existence", section.existence());
        fields.put("version", section.version());
        fields.put("created_at", instant(section.createdAt()));
        fields.put("updated_at", instant(section.updatedAt()));
        section.creator().ifPresent(subject -> fields.put("creator", subject));
        section.contributor().ifPresent(subject -> fields.put("contributor", subject));
        fields.put("tags", TagAttachment.inByteOrder(tags.getOrDefault(section.id(), List.of())));
        derived(machineFields.stream().filter(field -> field.sectionId().filter(section.id()::equals).isPresent())
            .toList()).ifPresent(derived -> fields.put("derived", derived));
        Map<String, Object> written = new LinkedHashMap<>();
        values.forEach((name, value) -> written.put(name, exact(value)));
        fields.put(SentValues.ARGUMENT, written);
        Map<String, Object> member = new LinkedHashMap<>();
        member.put("address", document + "/" + section.slug());
        member.put("conflict_token", instant(section.conflictToken()));
        member.put("fields", fields);
        return member;
    }

    /**
     * The member {@code derived} of the fields of an owner: one member per
     * machine field, by its name, each with its {@code value} and its
     * {@code provenance}, a node the writer did not state absent; empty where
     * the owner carries none.
     */
    private static Optional<Map<String, Object>> derived(List<MachineField> fields) {
        if (fields.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> derived = new LinkedHashMap<>();
        fields.stream().sorted(Comparator.comparing(MachineField::name)).forEach(field -> {
            Map<String, Object> provenance = new LinkedHashMap<>();
            provenance.put("written_by", field.writtenBy());
            provenance.put("model", field.model());
            field.node().ifPresent(node -> provenance.put("node", node));
            provenance.put("witnessed", field.witnessed());
            provenance.put("written_at", instant(field.writtenAt()));
            provenance.put("input_version", field.inputVersion());
            Map<String, Object> member = new LinkedHashMap<>();
            member.put("value", field.value());
            member.put("provenance", provenance);
            derived.put(field.name(), member);
        });
        return Optional.of(derived);
    }

    /**
     * A value of a declared field as the unit writes it: as an answer carries
     * it, a number and every number of a list as the JSON string of its plain
     * notation (see the class).
     */
    private static Object exact(Object value) {
        return switch (value) {
            case BigDecimal number -> number.toPlainString();
            case List<?> elements -> elements.stream().map(ExportUnit::exact).toList();
            default -> value;
        };
    }

    /** An instant as an answer writes it: ISO-8601 in UTC at the microsecond. */
    private static String instant(Instant at) {
        return at.truncatedTo(ChronoUnit.MICROS).toString();
    }
}
