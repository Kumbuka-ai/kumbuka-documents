/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * The domain refusal of the service (C8.1): one reason, and the object the
 * refusal concerns where it names one -- for an occupied address the document
 * that occupies it, so that the refusal can name the read of it under
 * {@code next} (C8.7, DEC-0043 R18) -- or the redirect that holds it, whose
 * read leads on --, and nothing for the occupied selector of a folder, since
 * no answer names a call of the administration surface under {@code next}
 * (C4.8, C5.7), for a change on a former address the redirect, whose
 * current address the refusal names the read of under {@code next}
 * (REA-0001 A1, A3), and for a stale conflict token the
 * document or the section as the caller's own read answers it (DEC-0041), the
 * folder as {@code folder_read} answers it, or nothing where the section the
 * token was read from no longer stands. A
 * refusal of an argument that is decided against what stands -- the fields a
 * new section needs, an order that is no permutation of the sections, a token
 * the vocabulary of the scope does not admit ({@link DeclaredTag}), a target a
 * field of type {@code ref} does not take or that names the owner of the value
 * itself ({@link FieldReferences}) -- names the arguments under
 * {@code offenders}. The refusal of an erasure of an object of
 * the attachment store that sections still name carries the complete
 * addresses of those sections, which it names under {@code addresses}; the
 * refusal of an element of a field with {@code acyclic} that closes a ring
 * longer than the self-reference names the path of the element under
 * {@code offenders} and the complete addresses of the objects of the ring
 * under {@code addresses} ({@link #cycle}). The
 * refusal of a folder declaration that conflicts with what stands names the
 * paths of the declaration under {@code offenders} and carries the folder and
 * the schema version that fixed it ({@link #fixedBy}).
 * {@code surface.RefusalCode} maps every reason to its code by one exhaustive
 * switch (C8.5); the adapters answer it at the edge (C8.2).
 */
public class DocumentsException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why a call is refused. */
    public enum Reason {
        NOT_FOUND,
        ARGUMENT_UNKNOWN,
        SELECTOR_UNDECLARED,
        SELECTOR_WITHDRAWN,
        SCOPE_READ_ONLY,
        SCOPE_LOCKED,
        ADDRESS_OCCUPIED,
        IDEMPOTENCY_KEY_REUSED,
        CONFLICT_TOKEN_MISSING,
        CONFLICT_TOKEN_STALE,
        TRANSITION_REFUSED,
        ATTACHMENT_REFERENCED,
        ARGUMENT_MISSING,
        ARGUMENT_INVALID,
        CURSOR_FOREIGN,
        ADDRESS_MOVED,
        ACTOR_DELEGATED,
        VALUE_UNDECLARED,
        VALUE_WITHDRAWN,
        PREDICATE_UNKNOWN,
        EXPORT_RUNNING,
        DECLARATION_CONFLICT,
        REFERENCE_UNRESOLVED,
        RELATION_CYCLE
    }

    private final Reason reason;

    /** The document at an occupied address, or the one a stale token was presented for, as it stands; absent otherwise. */
    private final transient @Nullable DocumentView standing;

    /** The section a stale token was presented for, as it stands; absent otherwise. */
    private final transient @Nullable SectionView section;

    /** The arguments the refusal concerns; empty where it names none. */
    private final transient List<String> offenders;

    /** The redirect at the address of the call, where a redirect holds it; absent otherwise. */
    private final transient @Nullable Moved moved;

    /** The complete addresses of the further objects the refusal concerns; empty where it names none. */
    private final transient List<String> addresses;

    /** The export job that waits or runs in the scope, where a start found one; absent otherwise. */
    private final transient @Nullable RunningExport job;

    /** The folder a stale token was presented for, as it stands, with its scope; absent otherwise. */
    private final transient @Nullable StandingFolder folder;

    /** The folder and the schema version that fixed what a declaration conflicts with; absent otherwise. */
    private final transient @Nullable FixedBy fixedBy;

    /** The arguments the call accepts where the refusal is of one it does not ({@link #unknown}); absent otherwise. */
    private final transient @Nullable List<String> accepts;

    /**
     * What fixed the property or occupied the name a folder declaration
     * conflicts with ({@code DECLARATION_CONFLICT}): the folder, by the
     * selector it carries now, and the number of its schema version that
     * fixed the property or laid down the field that occupies the name.
     *
     * @param folder  the selector of the folder
     * @param version the number of its schema version
     */
    public record FixedBy(String folder, long version) {
    }

    /**
     * A folder as it stands, with the scope it belongs to, which its address
     * names.
     *
     * @param scope  the slug of the scope
     * @param folder the folder
     */
    public record StandingFolder(String scope, FolderView folder) {
    }

    public DocumentsException(Reason reason) {
        this(reason, null, null, List.of(), null);
    }

    private DocumentsException(Reason reason, @Nullable DocumentView standing, @Nullable SectionView section,
                               List<String> offenders, @Nullable Moved moved) {
        this(reason, standing, section, offenders, moved, List.of());
    }

    private DocumentsException(Reason reason, @Nullable DocumentView standing, @Nullable SectionView section,
                               List<String> offenders, @Nullable Moved moved, List<String> addresses) {
        this(reason, standing, section, offenders, moved, addresses, null);
    }

    private DocumentsException(Reason reason, @Nullable DocumentView standing, @Nullable SectionView section,
                               List<String> offenders, @Nullable Moved moved, List<String> addresses,
                               @Nullable RunningExport job) {
        super(reason.name(), null, false, false);
        this.reason = reason;
        this.standing = standing;
        this.section = section;
        this.offenders = List.copyOf(offenders);
        this.moved = moved;
        this.addresses = List.copyOf(addresses);
        this.job = job;
        this.folder = null;
        this.fixedBy = null;
        this.accepts = null;
    }

    /** The refusal of a stale conflict token presented for a folder, carrying the folder as it stands. */
    private DocumentsException(StandingFolder folder) {
        super(Reason.CONFLICT_TOKEN_STALE.name(), null, false, false);
        this.reason = Reason.CONFLICT_TOKEN_STALE;
        this.standing = null;
        this.section = null;
        this.offenders = List.of();
        this.moved = null;
        this.addresses = List.of();
        this.job = null;
        this.folder = folder;
        this.fixedBy = null;
        this.accepts = null;
    }

    /** The refusal of a folder declaration that conflicts with what stands, naming what fixed it where known. */
    private DocumentsException(List<String> offenders, @Nullable FixedBy fixedBy) {
        super(Reason.DECLARATION_CONFLICT.name(), null, false, false);
        this.reason = Reason.DECLARATION_CONFLICT;
        this.standing = null;
        this.section = null;
        this.offenders = List.copyOf(offenders);
        this.moved = null;
        this.addresses = List.of();
        this.job = null;
        this.folder = null;
        this.fixedBy = fixedBy;
        this.accepts = null;
    }

    /**
     * The refusal of undeclared members of {@code values}, naming the members
     * that are declared and the stored values of fields no longer declared.
     */
    private DocumentsException(Reason reason, List<String> accepts, List<String> offenders) {
        super(reason.name(), null, false, false);
        this.reason = reason;
        this.standing = null;
        this.section = null;
        this.offenders = List.copyOf(offenders);
        this.moved = null;
        this.addresses = List.of();
        this.job = null;
        this.folder = null;
        this.fixedBy = null;
        this.accepts = List.copyOf(accepts);
    }

    /** The refusal of an occupied address, carrying the document that occupies it. */
    public static DocumentsException occupied(DocumentView occupant) {
        return new DocumentsException(Reason.ADDRESS_OCCUPIED, occupant, null, List.of(), null);
    }

    /** The refusal of an address a redirect holds, carrying the redirect, which occupies it (REA-0001 S4). */
    public static DocumentsException occupied(Moved occupant) {
        return new DocumentsException(Reason.ADDRESS_OCCUPIED, null, null, List.of(), occupant);
    }

    /** The refusal of a change on a former address, carrying the redirect that leads on (REA-0001 A1). */
    public static DocumentsException moved(Moved redirect) {
        return new DocumentsException(Reason.ADDRESS_MOVED, null, null, List.of(), redirect);
    }

    /** The refusal of a stale conflict token, carrying the document as it stands. */
    public static DocumentsException stale(DocumentView current) {
        return new DocumentsException(Reason.CONFLICT_TOKEN_STALE, current, null, List.of(), null);
    }

    /** The refusal of a stale conflict token, carrying the section as it stands. */
    public static DocumentsException stale(SectionView current) {
        return new DocumentsException(Reason.CONFLICT_TOKEN_STALE, null, current, List.of(), null);
    }

    /** The refusal of a conflict token presented for a section that no longer stands: nothing to carry. */
    public static DocumentsException staleWithoutObject() {
        return new DocumentsException(Reason.CONFLICT_TOKEN_STALE, null, null, List.of(), null);
    }

    /**
     * The refusal of a member of {@code values} the schema version of the
     * document does not declare ({@code ARGUMENT_UNKNOWN}, DEC-0060 C5), as
     * the shared table carries an unknown argument (C8.7): {@code accepts}
     * the paths the version declares, the empty list for a document without a
     * schema version, and never the name that arrived (DEC-0043 R19), which
     * no offender names either.
     */
    public static DocumentsException unknown(List<String> accepts) {
        return new DocumentsException(Reason.ARGUMENT_UNKNOWN, accepts, List.of());
    }

    /**
     * The refusal of a raise of a document whose values name a field the
     * schema version it is raised to does not declare ({@code ARGUMENT_UNKNOWN},
     * REA-0002 S4): {@code accepts} the paths that version declares, and under
     * {@code offenders} the paths of the stored values of fields it no longer
     * declares -- {@code values.<field>} on the document,
     * {@code sections.<section>.values.<field>} on a section --, each the name
     * of a field the folder declared, never a name a caller sent; a member of
     * {@code values} the call sends that no version declares is named nowhere,
     * as {@link #unknown(List)} holds it.
     */
    public static DocumentsException unknown(List<String> accepts, List<String> standing) {
        return new DocumentsException(Reason.ARGUMENT_UNKNOWN, accepts, standing);
    }

    /** The refusal of an argument decided against what stands, naming the arguments it concerns. */
    public static DocumentsException offenders(Reason reason, List<String> offenders) {
        return new DocumentsException(reason, null, null, offenders, null);
    }

    /**
     * The refusal of an erasure of an object of the attachment store, carrying
     * the complete addresses of the sections that name it, in the order given.
     */
    public static DocumentsException referenced(List<String> addresses) {
        return new DocumentsException(Reason.ATTACHMENT_REFERENCED, null, null, List.of(), null, addresses);
    }

    /**
     * The refusal {@code RELATION_CYCLE} of the element at {@code offender}
     * of a field with {@code acyclic} whose edge closes a ring
     * ({@link FieldReferences}), carrying the complete addresses of the
     * objects of the ring in the order of the way, the owner first.
     */
    public static DocumentsException cycle(String offender, List<String> ring) {
        return new DocumentsException(Reason.RELATION_CYCLE, null, null, List.of(offender), null, ring);
    }

    /**
     * The refusal of the start of an export in a scope where a job waits or
     * runs (REA-0001 S13), carrying that job, which the refusal names the
     * read of.
     */
    public static DocumentsException running(String scope, ExportJobView standing) {
        return new DocumentsException(Reason.EXPORT_RUNNING, null, null, List.of(), null, List.of(),
            new RunningExport(scope, standing.id()));
    }

    /** The refusal of a stale conflict token, carrying the folder of {@code scope} as it stands. */
    public static DocumentsException stale(String scope, FolderView current) {
        return new DocumentsException(new StandingFolder(scope, current));
    }

    /**
     * The refusal of a folder declaration that conflicts with a fixed
     * property, an occupied name of an inverse or a selector that may no
     * longer be renamed (REA-0002 S1, S2, S7), naming the paths of the
     * declaration it concerns and, where one did, the folder and the schema
     * version that fixed the property or occupied the name.
     */
    public static DocumentsException conflict(List<String> offenders, Optional<FixedBy> fixedBy) {
        return new DocumentsException(offenders, fixedBy.orElse(null));
    }

    public Reason reason() {
        return reason;
    }

    /** The document at the address, where the address was occupied. */
    public Optional<DocumentView> occupant() {
        return reason == Reason.ADDRESS_OCCUPIED ? Optional.ofNullable(standing) : Optional.empty();
    }

    /** The document as it stands, where the conflict token presented for it was stale. */
    public Optional<DocumentView> current() {
        return reason == Reason.CONFLICT_TOKEN_STALE ? Optional.ofNullable(standing) : Optional.empty();
    }

    /** The section as it stands, where the conflict token presented for it was stale. */
    public Optional<SectionView> currentSection() {
        return reason == Reason.CONFLICT_TOKEN_STALE ? Optional.ofNullable(section) : Optional.empty();
    }

    /** The folder as it stands, with its scope, where the conflict token presented for it was stale. */
    public Optional<StandingFolder> currentFolder() {
        return reason == Reason.CONFLICT_TOKEN_STALE ? Optional.ofNullable(folder) : Optional.empty();
    }

    /** The redirect that occupies the address, where a redirect, not a document, occupies it. */
    public Optional<Moved> occupyingRedirect() {
        return reason == Reason.ADDRESS_OCCUPIED ? Optional.ofNullable(moved) : Optional.empty();
    }

    /** The redirect that leads on from the former address a change was called on. */
    public Optional<Moved> redirect() {
        return reason == Reason.ADDRESS_MOVED ? Optional.ofNullable(moved) : Optional.empty();
    }

    /** The arguments the refusal concerns; empty where it names none. */
    public List<String> offenders() {
        return offenders;
    }

    /** The arguments the call accepts, where it refused one it does not ({@link #unknown}); empty otherwise. */
    public Optional<List<String>> accepts() {
        return Optional.ofNullable(accepts);
    }

    /** The export job that waits or runs in the scope, where a start was refused for it. */
    public Optional<RunningExport> runningJob() {
        return reason == Reason.EXPORT_RUNNING ? Optional.ofNullable(job) : Optional.empty();
    }

    /**
     * The folder and the schema version that fixed what a refused declaration
     * conflicts with; empty for every other refusal, and where no schema
     * version fixed it -- a field of the same declaration, a platform field,
     * a folder that took its first document.
     */
    public Optional<FixedBy> fixedBy() {
        return reason == Reason.DECLARATION_CONFLICT ? Optional.ofNullable(fixedBy) : Optional.empty();
    }

    /**
     * The complete addresses of the further objects the refusal concerns: of
     * the sections that name an object whose erasure was refused, or of the
     * objects of the ring an element of a field with {@code acyclic} closes;
     * empty otherwise.
     */
    public List<String> addresses() {
        return addresses;
    }
}
