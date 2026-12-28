/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.tenancy.StringUuidConverter;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.TenantId;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A section: the unit of content of a document, with an identity and a version
 * of its own (the sections concept, section 2; the data model of both
 * editions). Its address is the address of its document and its slug, unique
 * per document; its place in the outline is its ordinal, which is data of the
 * document. The time is read from the injected clock, and the conflict token is
 * the moment of the last change (C10.1).
 *
 * <p>A write changes the title or the body through {@link #change}, which
 * also counts a changed value of a declared field of the section, written by
 * the caller before, as a change of its content; a curate
 * sets the availability and the validity window through {@link #curate}, a
 * protect sets the protection through {@link #protect}, and an unprotect of the
 * administration surface lifts it through {@link #unprotect} (REA-0001 S10). The
 * stored availability is never {@code expired}, which a read computes
 * ({@link Availability}). The language is the language of its document when
 * the section is laid down (REA-0001 S6); no call writes it.
 *
 * <p>{@code creator} names the subject of the call that laid the section
 * down; it is set once, by the constructor, and never changed.
 * {@code contributor} names the subject of the call that last set
 * {@code updated_at}: every method that sets the time takes a {@link Stamp}
 * and sets both from it in one place ({@link #stamp}), so that neither moves
 * without the other; {@link #place}, which sets no time, sets neither. A
 * section laid down before V7, or by the image before it, carries neither; the
 * next change of such a section sets {@code contributor} and leaves
 * {@code creator} empty. A change the image before V7 makes moves
 * {@code updated_at} and leaves {@code contributor} as it stands.
 */
@Entity
@Table(name = "section")
public class Section {

    /** The availability of a section laid down by a write. */
    public static final String ACTIVE = Availability.ACTIVE;

    /** The availability of a frozen section, which no write and no remove changes. */
    public static final String ARCHIVED = Availability.ARCHIVED;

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

    @Column(name = "document_id", nullable = false, updatable = false)
    private UUID documentId;

    @Column(name = "slug", nullable = false, updatable = false)
    private String slug;

    @Column(name = "ordinal", nullable = false)
    private long ordinal;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "body", nullable = false)
    private String body;

    @Column(name = "language_effective", nullable = false, updatable = false)
    private String languageEffective;

    @Column(name = "availability", nullable = false)
    private String availability;

    @Column(name = "valid_from")
    private @Nullable Instant validFrom;

    @Column(name = "valid_until")
    private @Nullable Instant validUntil;

    @Column(name = "protected", nullable = false)
    private boolean guarded;

    @Column(name = "existence", nullable = false)
    private String existence;

    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "conflict_token", nullable = false)
    private Instant conflictToken;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Who laid it down; empty for a section laid down before V7. Never changed after the insert. */
    @Column(name = "creator", updatable = false)
    private @Nullable String creator;

    /** Who made the last change of this service that set {@code updated_at}; see the class. */
    @Column(name = "contributor")
    private @Nullable String contributor;

    /** For the ORM. */
    protected Section() {
        this.id = new UUID(0, 0);
        this.scopeId = new UUID(0, 0);
        this.documentId = new UUID(0, 0);
        this.slug = "";
        this.title = "";
        this.body = "";
        this.languageEffective = "";
        this.availability = ACTIVE;
        this.existence = Document.LIVE;
        this.conflictToken = Instant.EPOCH;
        this.createdAt = Instant.EPOCH;
        this.updatedAt = Instant.EPOCH;
    }

    /**
     * A new section of {@code document}, appended at {@code ordinal}: live,
     * active, unprotected, without a validity window, at version 1, in the
     * language of its document, its conflict token the moment it is laid down,
     * its {@code creator} and {@code contributor} the subject who lays it down
     * (REA-0001 D7).
     */
    Section(UUID id, Document document, String slug, long ordinal, String title, String body, Stamp laid) {
        this.id = id;
        this.scopeId = document.scopeId();
        this.documentId = document.id();
        this.slug = slug;
        this.ordinal = ordinal;
        this.title = title;
        this.body = body;
        this.languageEffective = document.language();
        this.availability = ACTIVE;
        this.guarded = false;
        this.existence = Document.LIVE;
        this.version = 1;
        this.createdAt = laid.at();
        this.creator = laid.by();
        stamp(laid);
    }

    /** What a write in place moved (REA-0001 S6, the sections concept, section 8). */
    enum Outcome {
        /** Nothing: every field sent equals what stands, and no value changed. */
        NOTHING,
        /** The title alone: the time and the token, not the version. */
        TITLE,
        /** A value of a declared field, perhaps the title, not the body: the version, the time and the token. */
        VALUES,
        /** The body: the version, the time and the token. */
        BODY
    }

    /**
     * Writes {@code write} in place. A write whose every field equals what
     * stands and that changed no value moves nothing, neither the version nor
     * the time nor the token nor {@code contributor}; a changed body, or a
     * changed value of a declared field (REA-0002 S3), raises the version and
     * sets the time, the token and {@code contributor} from {@code change}; a
     * changed title alone sets the time, the token and {@code contributor} and
     * leaves the version standing, since the version counts the content
     * (REA-0001 S6).
     *
     * @param write     what the call sends
     * @param revalued  whether the write changed a value of a declared field of the section, which the caller has
     *                  already written
     * @param change    who changes it and when, the time never earlier than the token it replaces
     * @return what the write moved
     */
    Outcome change(SectionWrite write, boolean revalued, Stamp change) {
        boolean newTitle = write.title().filter(text -> !text.equals(title)).isPresent();
        boolean newBody = write.body().filter(text -> !text.equals(body)).isPresent();
        if (!newTitle && !newBody && !revalued) {
            return Outcome.NOTHING;
        }
        write.title().ifPresent(text -> this.title = text);
        write.body().ifPresent(text -> this.body = text);
        if (newBody || revalued) {
            this.version = version + 1;
        }
        stamp(change);
        if (newBody) {
            return Outcome.BODY;
        }
        return revalued ? Outcome.VALUES : Outcome.TITLE;
    }

    /**
     * Gives the section its place in the outline. The place is data of the
     * document (the sections concept, section 8), so neither the version nor
     * the time nor the token nor {@code contributor} of the section moves.
     */
    void place(long at) {
        this.ordinal = at;
    }

    /**
     * Sets what {@code curation} sends: the availability, and each limit of
     * the validity window to its time, or clears it where the curation sends
     * none. A curation that changes nothing moves nothing; one that changes a
     * member sets the time, the token and {@code contributor} from
     * {@code change} and leaves the version standing, since the version counts
     * the content (REA-0001 S10). That the
     * window stays half open is decided by the caller before; the check
     * {@code ck_section_validity_window} of V3 is the second line.
     *
     * @param curation what the call sends
     * @param change   who changes it and when, the time never earlier than the token it replaces
     * @return whether the section changed
     */
    boolean curate(SectionCuration curation, Stamp change) {
        String nextAvailability = curation.availability().orElse(availability);
        Window window = windowAfter(curation);
        Instant nextFrom = window.from().orElse(null);
        Instant nextUntil = window.until().orElse(null);
        if (nextAvailability.equals(availability) && Objects.equals(nextFrom, validFrom)
                && Objects.equals(nextUntil, validUntil)) {
            return false;
        }
        this.availability = nextAvailability;
        this.validFrom = nextFrom;
        this.validUntil = nextUntil;
        stamp(change);
        return true;
    }

    /**
     * The validity window {@code curation} would leave: its start and its end,
     * each as the curation sets it or as it stands.
     */
    Window windowAfter(SectionCuration curation) {
        return new Window(curation.validFrom().map(SectionCuration.Limit::at).orElse(validFrom()),
            curation.validUntil().map(SectionCuration.Limit::at).orElse(validUntil()));
    }

    /**
     * A validity window, half open: it holds where its start lies before its
     * end, or where it lacks either.
     *
     * @param from  its start; empty where it has none
     * @param until its end; empty where it has none
     */
    record Window(Optional<Instant> from, Optional<Instant> until) {

        /** Whether the start lies before the end, where both are set. */
        boolean halfOpen() {
            return from.isEmpty() || until.isEmpty() || from.get().isBefore(until.get());
        }
    }

    /**
     * Protects the section. A section already protected moves nothing; else
     * the time, the token and {@code contributor} move as {@code change} says
     * and the version stays (REA-0001 S10).
     *
     * @param change who changes it and when, the time never earlier than the token it replaces
     * @return whether the section changed
     */
    boolean protect(Stamp change) {
        if (guarded) {
            return false;
        }
        this.guarded = true;
        stamp(change);
        return true;
    }

    /**
     * Lifts the protection of the section, archived or not (REA-0001 S10). A
     * section that is not protected moves nothing; else the time, the token
     * and {@code contributor} move as {@code change} says and the version
     * stays, since no content changed.
     *
     * @param change who changes it and when, the time never earlier than the token it replaces
     * @return whether the section changed
     */
    boolean unprotect(Stamp change) {
        if (!guarded) {
            return false;
        }
        this.guarded = false;
        stamp(change);
        return true;
    }

    /**
     * The one place that sets {@code updated_at}: the time of {@code change}
     * becomes the conflict token and {@code updated_at}, its subject
     * {@code contributor}.
     */
    private void stamp(Stamp change) {
        this.conflictToken = change.at();
        this.updatedAt = change.at();
        this.contributor = change.by();
    }

    /** Whether no write and no remove reaches it: archived, or protected (REA-0001 S6). */
    boolean frozen() {
        return ARCHIVED.equals(availability) || guarded;
    }

    /** Its internal identity, which no address names. */
    public UUID id() {
        return id;
    }

    /** The technical identity of its scope. */
    UUID scopeId() {
        return scopeId;
    }

    /** The technical identity of its document. */
    public UUID documentId() {
        return documentId;
    }

    public String slug() {
        return slug;
    }

    public long ordinal() {
        return ordinal;
    }

    public String title() {
        return title;
    }

    public String body() {
        return body;
    }

    public String languageEffective() {
        return languageEffective;
    }

    public String availability() {
        return availability;
    }

    /** The start of its validity window; empty where it has none. */
    public Optional<Instant> validFrom() {
        return Optional.ofNullable(validFrom);
    }

    /** The end of its validity window; empty where it has none. */
    public Optional<Instant> validUntil() {
        return Optional.ofNullable(validUntil);
    }

    /** Whether it is protected. */
    public boolean guarded() {
        return guarded;
    }

    public String existence() {
        return existence;
    }

    public long version() {
        return version;
    }

    public Instant conflictToken() {
        return conflictToken;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    /** Who laid it down; empty for a section laid down before V7. */
    public Optional<String> creator() {
        return Optional.ofNullable(creator);
    }

    /** Who made the last change of this service that set {@code updated_at} (see the class); empty where none did. */
    public Optional<String> contributor() {
        return Optional.ofNullable(contributor);
    }
}
