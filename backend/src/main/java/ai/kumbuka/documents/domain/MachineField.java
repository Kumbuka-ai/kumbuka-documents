/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.tenancy.StringUuidConverter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.TenantId;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A machine-maintained field (the concept of the documents, section 4; the
 * data model, class MachineField; V6): metadata whose value a model writes, on
 * exactly one owner, a document or a section, each for itself, with its
 * provenance -- the identity that wrote it, the model and the node, whether
 * the platform witnessed the call, the version of the text it was derived
 * from, and the time of the service clock. It is no content of its owner and
 * carries no conflict token of its own: writing it moves neither the version,
 * nor the time, nor the token of the owner.
 *
 * <p>The built-in fields of this step are {@link #SUMMARY} and
 * {@link #TAG_SUGGESTIONS}, on a document and on a section alike; the names
 * are the service's, not the database's, so the declared machine fields of a
 * folder join them later without a change of the table. A tag suggestion is a
 * finding, no attachment: its tokens are held to the form of a token and to
 * nothing of the vocabulary of the scope, and act only once a caller attaches
 * one with {@code tag_attach}.
 *
 * <p>The value is stored as JSON ({@code jsonb}, C17.3): the summary as a
 * string, the tag suggestions as an array of strings. The service compares
 * values as read back, never as text, since the database writes JSON in its
 * own form. In this edition the platform witnesses no call of a model, so
 * {@code witnessed} is always false; the witnessed write is the generation
 * adapter of the enterprise edition.
 */
@Entity
@Table(name = "machine_field")
public class MachineField {

    /** The built-in field of a summary, on a document and on a section. */
    public static final String SUMMARY = "summary";

    /** The built-in field of the tag suggestions, on a document and on a section. */
    public static final String TAG_SUGGESTIONS = "tag_suggestions";

    /** The built-in fields, in the order a read shows them. */
    public static final List<String> NAMES = List.of(SUMMARY, TAG_SUGGESTIONS);

    /** The most characters a derived summary holds: the bound of the summary an edit writes. */
    public static final int SUMMARY_MAXIMUM = DocumentEdit.SUMMARY_MAXIMUM;

    /** The most tokens the tag suggestions hold. */
    public static final int TAG_SUGGESTIONS_MOST = 20;

    /** The most characters the model and the node a caller states hold. */
    public static final int PROVENANCE_MAXIMUM = 200;

    private static final ObjectMapper JSON = new ObjectMapper();

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /** The tenancy axis, layer 1 of the enforcement model: set and filtered by the ORM. */
    @TenantId
    @Convert(converter = StringUuidConverter.class)
    @Column(name = "tenant_id", nullable = false, updatable = false)
    private @Nullable String tenantId;

    @Column(name = "scope_id", nullable = false, updatable = false)
    private UUID scopeId;

    @Column(name = "document_id", updatable = false)
    private @Nullable UUID documentId;

    @Column(name = "section_id", updatable = false)
    private @Nullable UUID sectionId;

    @Column(name = "name", nullable = false, updatable = false)
    private String name;

    /** The value as JSON text, handed to and read from the column unchanged. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "value", nullable = false)
    private String value;

    @Column(name = "written_by", nullable = false)
    private String writtenBy;

    @Column(name = "model", nullable = false)
    private String model;

    @Column(name = "node")
    private @Nullable String node;

    @Column(name = "witnessed", nullable = false)
    private boolean witnessed;

    @Column(name = "input_version", nullable = false)
    private long inputVersion;

    @Column(name = "written_at", nullable = false)
    private Instant writtenAt;

    /** For the ORM. */
    protected MachineField() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.name = "";
        this.value = "null";
        this.writtenBy = "";
        this.model = "";
        this.writtenAt = Instant.EPOCH;
    }

    private MachineField(UUID scopeId, @Nullable UUID documentId, @Nullable UUID sectionId, String name) {
        this();
        this.id = UUID.randomUUID();
        this.scopeId = scopeId;
        this.documentId = documentId;
        this.sectionId = sectionId;
        this.name = name;
    }

    /** The field {@code name} of {@code document}, written by {@code caller} at {@code now}. */
    static MachineField of(Document document, String name, Object value, String caller, Derivation derivation,
                           Instant now) {
        MachineField field = new MachineField(document.scopeId(), document.id(), null, name);
        field.write(value, caller, derivation, now);
        return field;
    }

    /** The field {@code name} of {@code section}, written by {@code caller} at {@code now}. */
    static MachineField of(Section section, String name, Object value, String caller, Derivation derivation,
                           Instant now) {
        MachineField field = new MachineField(section.scopeId(), null, section.id(), name);
        field.write(value, caller, derivation, now);
        return field;
    }

    /**
     * Whether the field holds {@code value} under the model, the node and the
     * input version {@code derivation} states: a derive that finds this for a
     * field writes nothing to it, not even its time.
     */
    boolean holds(Object value, Derivation derivation) {
        return value().equals(value) && model.equals(derivation.model())
            && node().equals(derivation.node()) && inputVersion == derivation.inputVersion();
    }

    /** Writes {@code value} and the provenance anew: {@code caller}, the model, the node, the input version, {@code now}. */
    void write(Object value, String caller, Derivation derivation, Instant now) {
        this.value = encoded(value);
        this.writtenBy = caller;
        this.model = derivation.model();
        this.node = derivation.node().orElse(null);
        this.witnessed = false;
        this.inputVersion = derivation.inputVersion();
        this.writtenAt = now;
    }

    /** The document it hangs on; empty where it hangs on a section. */
    public Optional<UUID> documentId() {
        return Optional.ofNullable(documentId);
    }

    /** The section it hangs on; empty where it hangs on a document. */
    public Optional<UUID> sectionId() {
        return Optional.ofNullable(sectionId);
    }

    /** The name of the field. */
    public String name() {
        return name;
    }

    /** The value as read back: a text for a summary, a list of texts for the tag suggestions. */
    public Object value() {
        try {
            return Objects.requireNonNull(JSON.readValue(value, Object.class), "the value of a machine field");
        } catch (JsonProcessingException unreadable) {
            throw new IllegalStateException("the stored value of a machine field is no JSON", unreadable);
        }
    }

    /** The subject of the caller who wrote it. */
    public String writtenBy() {
        return writtenBy;
    }

    /** The model the writer stated. */
    public String model() {
        return model;
    }

    /** The node the writer stated; empty where it stated none. */
    public Optional<String> node() {
        return Optional.ofNullable(node);
    }

    /** Whether the platform witnessed the call of the model; false in this edition. */
    public boolean witnessed() {
        return witnessed;
    }

    /** The version of the owner whose text the writer read. */
    public long inputVersion() {
        return inputVersion;
    }

    /** When it was written, from the service clock, at the microsecond. */
    public Instant writtenAt() {
        return writtenAt.truncatedTo(ChronoUnit.MICROS);
    }

    private static String encoded(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (JsonProcessingException unwritable) {
            throw new IllegalStateException("the value of a machine field cannot be written as JSON", unwritable);
        }
    }
}
