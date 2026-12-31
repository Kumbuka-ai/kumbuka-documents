/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.EdgeRepository;
import ai.kumbuka.documents.repository.FilterClause;
import ai.kumbuka.documents.repository.FolderRepository;
import ai.kumbuka.documents.repository.SchemaRepository;
import ai.kumbuka.documents.repository.IdempotencyRepository;
import ai.kumbuka.documents.repository.KeysetClause;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import ai.kumbuka.documents.repository.SectionRepository;
import ai.kumbuka.documents.repository.TagAttachmentRepository;
import ai.kumbuka.documents.tenancy.TenantContext;
import io.quarkus.security.PermissionsAllowed;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The domain service of the documents, the gate of every call on them.
 *
 * <p>Each public method declares the one permission the platform's permission
 * catalogue gives its call (REA-0001 A2), over the scope it addresses, and the
 * security layer checks it before the body runs (ADR-0053, DEC-0054). The
 * object rules -- the lock and the retirement of the scope, the idempotency
 * key, the occupied address, the state of a document or a section, the
 * conflict token -- are decided in the body, after the permission and never
 * instead of it (C8.7, "permission before object rules"). The time comes from
 * the injected clock (C20.1).
 *
 * <p>A call that changes a section or the outline locks the document first and
 * the section after it, so that two calls on one document take their locks in
 * one order. A write that lays a section down or changes its body replaces the
 * edges of the prose and the attachment references of the section in its own
 * transaction, from what the form check of the write found in the body
 * (REA-0001 S7); a create, an edit, a write and a raise that change the value
 * of a field of type {@code ref} replace the edges of that field of its owner
 * in theirs, the one never touching the other ({@link FieldReferences}); a
 * remove takes them all with the section by the cascades of V4.
 *
 * <p>A curate, a protect and a trash change the lifecycle of a section or a
 * document and none of its content: their time and their token move, their
 * version does not (REA-0001 S10). A read computes the availability of a
 * section at the time of the clock ({@link Availability}) and writes nothing.
 *
 * <p>Wherever a call sets {@code updated_at} of a document or a section, the
 * acting subject of the call becomes its {@code contributor}, through the
 * {@link Stamp} the entity takes; a call that lays one down makes the subject
 * its {@code creator} as well, which nothing changes after. Neither is an
 * argument of any call. What moves no time moves no {@code contributor}
 * either: a write or a curation without effect, the repetition of an
 * idempotency key, a tag attach or detach, a derive. An edit that gives a
 * section a new place in the order moves the time and the
 * {@code contributor} of its document, and neither the time nor the
 * {@code contributor} of the section.
 *
 * <p>A restore, an unprotect and an emptying of the trash are calls of the
 * administration surface (REA-0001 S10, S12, D10), reserved for a person
 * acting directly (REA-0001 S9): right after the permission, before every
 * rule of the object and before anything is written, each holds the facts of
 * the call against the one rule of the reserved path ({@link #requireDirect}),
 * and refuses every other caller with {@code ACTOR_DELEGATED}, whatever
 * permissions it holds. A restore and an unprotect move the time and the
 * token and not the version, as their counterparts do; the emptying deletes.
 * The query of the unreferenced objects of the attachment store and the
 * erasure of one of them ({@link AttachmentService}), and the start, the
 * listing, the read, the fetch and the deletion of an export job
 * ({@link ExportService}), are reserved by the same rule, which they call
 * here.
 *
 * <p>The creation, the withdrawal, the restore and the declaration of a
 * folder ({@link #folderCreate}, {@link #folderWithdraw}, {@link #folderRestore},
 * {@link #folderDeclare}; REA-0002 S1, S2) are calls of the administration
 * surface reserved by the same rule. The declaration lays down the schema
 * versions of a folder ({@link FolderSchemas}), and changes its title, its
 * purpose and, before its first document, its selector; a schema version is
 * never removed. No call deletes a folder; a withdrawn one takes no new document
 * ({@code SELECTOR_WITHDRAWN}), while no other call on its documents asks
 * for its state, and a create reads its
 * folder under the lock of its row, so that a create and a withdrawal of one
 * folder are serialised. The rule of the vocabulary on the folder of a create
 * and of a query is {@link #selector}, a read the verb surface decides before
 * the permission.
 *
 * <p>A tag attach and a tag detach write the relation between a token of the
 * scope's vocabulary and one document or one section (ADR-0054), and nothing
 * of the object: neither its version, nor its time, nor its token moves
 * (ADR-0054 C16). The token reaches them only as a {@link DeclaredTag}, which
 * {@link #vocabulary} hands out after the one rule of the vocabulary; the
 * vocabulary is the platform's, read from its read contract
 * {@code platform.tag_access} and never written. Every answer that shows a
 * document or a section carries the tokens attached to it under
 * {@code fields.tags}, read with a fixed number of statements per answer,
 * but for a query, whose objects carry them only where its selection chooses
 * {@code tags} ({@link Choice}), and which reads them only then.
 *
 * <p>A derive writes the machine-maintained fields of one document or one
 * section (REA-0001 A2; the concept of the documents, section 4): a summary
 * and tag suggestions, each with its provenance, and nothing of the object:
 * neither its version, nor its time, nor its token moves. A read with
 * {@code include=meta} shows them under {@code fields.derived}, each marked
 * stale once the version of the object has moved past the version whose text
 * the writer read, read with one statement whatever their number; every other
 * answer reads none, but for a query, which shows the state of the
 * machine-maintained summary of each object of its page
 * ({@link SummaryState}) where its selection chooses it, read with one
 * statement for the page.
 *
 * <p>A create in a folder with a schema version lays the document down
 * carrying the version in force of the folder, a create and an edit write
 * the values of its declared fields, and a write those of a section
 * (REA-0002 S3, S4): checked as a whole against the version the document
 * carries -- for a section, read under the lock of its document -- before
 * anything is written, each field written as a whole, a value that changes
 * counted as an effective change of its owner ({@link FieldValues}). Every
 * answer that shows a document as a read with {@code include=meta} does shows
 * its schema version and its values ({@link DocumentView}), and every answer
 * that shows a section the values of the section ({@link SectionView}). A
 * raise alone changes the schema version of a document ({@link #raise}): to
 * the version in force of its folder, its whole stock of values checked
 * against it first; no other call changes it.
 */
@ApplicationScoped
public class DocumentService {

    /** The permission to read the content of a scope, as the permission catalogue names it. */
    public static final String PERMISSION_READ = "documents.content.read";

    /** The permission to lay down a document in a scope. */
    public static final String PERMISSION_CREATE = "documents.document.create";

    /**
     * The permission to change a document: its title, its purpose, its summary
     * and the order of its sections, and to remove a section from it.
     */
    public static final String PERMISSION_EDIT = "documents.document.edit";

    /** The permission to write a section: lay it down on a free address, or write its title and body. */
    public static final String PERMISSION_SECTION_WRITE = "documents.section.write";

    /**
     * The permission to curate a section: its availability, archiving and
     * unarchiving included, and its validity window (REA-0001 A2).
     */
    public static final String PERMISSION_SECTION_CURATE = "documents.section.curate";

    /** The permission to protect a section (REA-0001 A2). */
    public static final String PERMISSION_SECTION_PROTECT = "documents.section.protect";

    /** The permission to move a document into the trash (REA-0001 A2). */
    public static final String PERMISSION_DOCUMENT_TRASH = "documents.document.trash";

    /** The permission to restore a document from the trash, on the administration surface (REA-0001 A2). */
    public static final String PERMISSION_DOCUMENT_RESTORE = "documents.document.restore";

    /** The permission to lift the protection of a section, on the administration surface (REA-0001 A2). */
    public static final String PERMISSION_SECTION_UNPROTECT = "documents.section.unprotect";

    /** The permission to delete documents in the trash for good, on the administration surface (REA-0001 A2). */
    public static final String PERMISSION_TRASH_EMPTY = "documents.trash.empty";

    /** The permission to attach a tag to a document or a section and to detach it (REA-0001 A2). */
    public static final String PERMISSION_TAG = "documents.content.tag";

    /** The permission to write the machine-maintained fields of a document or a section (REA-0001 A2). */
    public static final String PERMISSION_DERIVE = "documents.derived.write";

    /**
     * The permission to upload an object into the attachment store of a
     * scope, on the administration surface; a write (REA-0001 A2, S11).
     */
    public static final String PERMISSION_ATTACHMENT_UPLOAD = "documents.attachment.upload";

    /**
     * The permission to query the unreferenced objects of the attachment store
     * of a scope and to erase one of them, on the administration surface; of
     * the class destroy (REA-0001 A2, S9, S11).
     */
    public static final String PERMISSION_ATTACHMENT_ERASE = "documents.attachment.erase";

    /**
     * The permission to start the export of a scope and to read the state of
     * its export jobs, on the administration surface; of the class export
     * (REA-0001 S9, S13).
     */
    public static final String PERMISSION_SCOPE_EXPORT = "documents.scope.export";

    /**
     * The permission to create a folder of a scope, on the administration
     * surface; of the class administer (REA-0002 S1, S14).
     */
    public static final String PERMISSION_FOLDER_CREATE = "documents.folder.create";

    /**
     * The permission to withdraw a folder of a scope, on the administration
     * surface; of the class administer (REA-0002 S1, S14).
     */
    public static final String PERMISSION_FOLDER_WITHDRAW = "documents.folder.withdraw";

    /**
     * The permission to restore a withdrawn folder of a scope, on the
     * administration surface; of the class restore (REA-0002 S1, S14).
     */
    public static final String PERMISSION_FOLDER_RESTORE = "documents.folder.restore";

    /**
     * The permission to declare the schema, the title, the purpose and the
     * selector of a folder of a scope, on the administration surface; of the
     * class administer (REA-0002 S2, A3).
     */
    public static final String PERMISSION_FOLDER_DECLARE = "documents.folder.declare";

    /** The most addresses an emptying of the trash takes (REA-0001 S12, as the page size bounds a listing). */
    public static final int EMPTY_MAXIMUM = 200;

    private static final String ORDER = "fields.order";
    private static final String AFTER = "after";
    private static final List<String> WINDOW = List.of("fields.valid_from", "fields.valid_until");
    private static final String INPUT_VERSION = "input_version";
    private static final String COUNT = "count";

    private final DocumentRepository documents;
    private final SectionRepository sections;
    private final EdgeIndex index;
    private final EdgeExpansion expansion;
    private final IdempotencyRepository keys;
    private final ScopeAccessRepository scopes;
    private final TagAttachmentRepository tags;
    private final MachineFieldRepository machineFields;
    private final FolderRepository folderRows;
    private final Folders folders;
    private final FolderSchemas schemas;
    private final FieldValues values;
    private final TenantContext tenants;
    private final Clock clock;

    public DocumentService(DocumentRepository documents, SectionRepository sections, EdgeRepository edges,
                           IdempotencyRepository keys, ScopeAccessRepository scopes, TagAttachmentRepository tags,
                           MachineFieldRepository machineFields, FolderRepository folders, SchemaRepository schemas,
                           FieldValues values, TenantContext tenants, Clock clock) {
        this.documents = documents;
        this.sections = sections;
        this.index = new EdgeIndex(edges, documents);
        this.expansion = new EdgeExpansion(edges, documents, sections, tags, machineFields, index);
        this.keys = keys;
        this.scopes = scopes;
        this.tags = tags;
        this.machineFields = machineFields;
        this.folderRows = folders;
        this.folders = new Folders(folders);
        this.schemas = new FolderSchemas(folders, schemas, scopes);
        this.values = values;
        this.tenants = tenants;
        this.clock = clock;
    }

    /**
     * Lays down a document in {@code scope}. The lock and the retirement of the
     * scope are read now, from the platform's read contract, and again once the
     * folder and the address are locked ({@link #requireWritableNow}); either
     * refuses the write. A repeated idempotency key answers the document its first call laid
     * down while that document stands (C10.4); an occupied address is refused
     * and never numbered, and keeps answering its first document (DEC-0013).
     *
     * <p>Two creates at the same moment are serialised, not raced: the key is
     * read under its lock and the address under its own, always in this order,
     * so the second call reads what the first committed and is answered as a
     * repeat, as {@code IDEMPOTENCY_KEY_REUSED} or as {@code ADDRESS_OCCUPIED},
     * never with a broken constraint.
     *
     * <p>An address is occupied by a document that stands there, live or in
     * the trash, and by a redirect whose former address it is, which is then
     * the object the refusal names the read of (REA-0001 S4), decided under the
     * same lock of the address.
     *
     * <p>A folder other than {@code default} is read under the lock of its row
     * before the address is locked ({@link #openFolder}): a folder the scope
     * has no row of is refused with {@code SELECTOR_UNDECLARED}, a withdrawn
     * one with {@code SELECTOR_WITHDRAWN} (REA-0002 S1), so that no document
     * arises in a folder after its withdrawal has committed. The verb surface
     * has decided both before the permission ({@link #selector}); here they
     * hold against a withdrawal that committed in between. The create sets
     * {@code first_document_at} of the row in the same transaction where it is
     * empty, and never again. {@code default} has no row to lock or to set.
     *
     * <p>A document laid down in a folder with a schema version carries the
     * version in force of the folder, read under the lock of its row in the
     * transaction of the create; one in {@code default} or in a folder without
     * a schema version carries none (REA-0002 S4). The values of the call are
     * checked against that version as a whole once the address is found free
     * and before anything is written, every required field among them, and
     * every element of a field of type {@code ref} against the targets its
     * field takes, the address of the new document its own
     * ({@link FieldValues}, {@link FieldReferences}); a refusal names the
     * paths and lays nothing down. The answer shows the schema version and
     * the values.
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param draft          what the call lays down
     * @param idempotencyKey the idempotency key, where the call sends one
     */
    @PermissionsAllowed(value = PERMISSION_CREATE, permission = ScopePermission.class, params = "scope")
    public DocumentView create(String scope, String caller, DocumentDraft draft, Optional<String> idempotencyKey) {
        Scope target = writable(scope, caller);
        Instant now = now();
        String fingerprint = draft.fingerprint(scope);
        if (idempotencyKey.isPresent()) {
            Optional<DocumentView> repeated = repeated(scope, caller, idempotencyKey.get(), fingerprint, now);
            if (repeated.isPresent()) {
                return repeated.get();
            }
        }
        Optional<Folder> folder = Folders.DEFAULT.equals(draft.folder()) ? Optional.empty()
            : Optional.of(openFolder(target.id(), draft.folder()));
        documents.lockAddress(target.id(), draft.folder(), draft.slug());
        requireWritableNow(target.id());
        Optional<Document> occupant = documents.find(target.id(), draft.folder(), draft.slug());
        if (occupant.isPresent()) {
            throw DocumentsException.occupied(view(scope, occupant.get()));
        }
        Optional<Moved> redirect = redirect(scope, target.id(), new DocumentPath(draft.folder(), draft.slug(),
            Optional.empty()), Optional.empty());
        if (redirect.isPresent()) {
            throw DocumentsException.occupied(redirect.get());
        }
        Optional<SchemaVersion> version = folder.flatMap(row -> values.inForce(target.id(), row));
        FieldValues.Write written = values.prepared(new FieldReferences.Owner(scope, target.id(),
            new DocumentPath(draft.folder(), draft.slug(), Optional.empty())), version, draft.values());
        Document document = documents.insert(new Document(UUID.randomUUID(), target.id(), draft, new Stamp(caller, now),
            version.map(SchemaVersion::id)));
        values.write(document, written, now);
        folder.ifPresent(row -> {
            row.firstDocument(now);
            folderRows.save(row);
        });
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            document.id(), now)));
        return valued(scope, document);
    }

    /**
     * The row of the folder {@code selector} of the scope {@code scopeId},
     * which a create lays a document down in, locked for the transaction
     * ({@link FolderRepository#lock}): {@code SELECTOR_UNDECLARED} where the
     * scope has no row of it, {@code SELECTOR_WITHDRAWN} where it is
     * withdrawn. Under this lock a create and a withdrawal of the folder are
     * serialised: once a withdrawal has committed, a create reads the folder
     * withdrawn and lays nothing down.
     */
    private Folder openFolder(UUID scopeId, String selector) {
        Folder row = folderRows.lock(scopeId, selector)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.SELECTOR_UNDECLARED));
        if (row.withdrawn()) {
            throw new DocumentsException(DocumentsException.Reason.SELECTOR_WITHDRAWN);
        }
        return row;
    }

    /**
     * The document at {@code folder}/{@code slug} of {@code scope}, with its
     * machine-maintained fields, its schema version and the values of its
     * declared fields.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param folder  the folder
     * @param slug    the slug
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public DocumentView read(String scope, UUID scopeId, String folder, String slug) {
        return documents.find(scopeId, folder, slug).map(document -> described(scope, document))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
    }

    /**
     * Whether the document at {@code folder}/{@code slug} of {@code scope}
     * stands, and with {@code section} its section: the resolution a call
     * that changes an object makes before its own permission, so that an
     * absent object answers {@code NOT_FOUND} to every caller who sees the
     * scope (C8.7). It reads the row of the document, and of the section, and
     * nothing else -- no tag, no machine field, no schema version and no
     * value --, without a lock: the call reads the object again under its
     * lock, and only that read is shown. So no read here can meet a schema
     * version and values that a raise committed between two of its
     * statements.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param folder  the folder of the document
     * @param slug    the slug of the document
     * @param section the slug of the section, where the call addresses one
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public void resolve(String scope, UUID scopeId, String folder, String slug, Optional<String> section) {
        Document document = documents.find(scopeId, folder, slug)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        if (section.isPresent() && sections.find(document.id(), section.get()).isEmpty()) {
            throw new DocumentsException(DocumentsException.Reason.NOT_FOUND);
        }
    }

    /**
     * The redirect at {@code path} of {@code scope}, where the address is a
     * former address by the rule of resolution ({@link Moved}): no object
     * stands there and a redirect of the scope holds it. Empty where an object
     * stands there or nothing does; the read of the object, or its
     * {@code NOT_FOUND}, is then the answer. The redirect is answered whatever
     * stands at its current address now (REA-0001 A1).
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param path    the address of the call within the scope
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public Optional<Moved> moved(String scope, UUID scopeId, DocumentPath path) {
        return redirect(scope, scopeId, path, Optional.ofNullable(documents.occupancy(scopeId, List.of(path))
            .get(path)));
    }

    /**
     * One page of the outline or of the full document of the document at
     * {@code folder}/{@code slug} of {@code scope} (REA-0001 S8): the first
     * page where the call sends no cursor, else the page after the cursor's
     * last section. The document's row is read under a shared lock
     * ({@code PESSIMISTIC_READ}), which every call that changes the outline or
     * a section waits for, since each locks the document first; so the
     * document, the sums and the rows of the page are read from one state.
     *
     * <p>A cursor handed out for another document -- the same address, another
     * identity -- is refused with {@code CURSOR_FOREIGN}; one whose conflict
     * token is no longer the document's is refused with
     * {@code CONFLICT_TOKEN_STALE} and the document as it stands, an object rule
     * decided after the document is resolved (C8.7).
     *
     * <p>The sums come from one aggregate of the store, and the rows of the
     * outline are read without their bodies; the full document reads the bodies
     * of the rows of its page alone, once the page is cut, and the tags of the
     * rows of its page by one statement for the page. Every row carries the
     * values of the declared fields of its section under {@code values}, the
     * empty object where it holds none, read for the page with the statements
     * of {@link FieldValues#shown(Document, List)}, whatever the number of its
     * rows. The availability of
     * each row is computed at the time of the read ({@link Availability}).
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param folder  the folder of the document
     * @param slug    the slug of the document
     * @param request the view asked for, and the cursor of the page before where the call sends one
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public Outline outline(String scope, UUID scopeId, String folder, String slug, OutlineRequest request) {
        Document document = documents.share(scopeId, folder, slug)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        DocumentView standing = valued(scope, document);
        long after = 0;
        if (request.after().isPresent()) {
            OutlineCursor cursor = request.after().get();
            if (!cursor.document().equals(document.id())) {
                throw DocumentsException.offenders(DocumentsException.Reason.CURSOR_FOREIGN, List.of(AFTER));
            }
            if (!cursor.token().equals(standing.conflictToken())) {
                throw DocumentsException.stale(standing);
            }
            after = cursor.lastOrdinal();
        }
        Instant now = now();
        OutlineTotals totals = sections.totals(document.id());
        List<SectionLine> page = request.projection().page(sections.lines(document.id(), after,
            Projection.MAXIMUM_SECTIONS));
        if (page.isEmpty()) {
            return new Outline(standing, List.of(), totals, 0, Optional.empty());
        }
        SectionLine last = page.get(page.size() - 1);
        Map<Long, String> bodies = request.projection().withBodies()
            ? sections.bodies(document.id(), page.get(0).ordinal(), last.ordinal()) : Map.of();
        List<UUID> ids = page.stream().map(SectionLine::id).toList();
        Map<UUID, List<String>> attached = tags.ofSections(ids);
        Map<UUID, Map<String, Object>> valued = values.shown(document, ids);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (SectionLine line : page) {
            Map<String, Object> row = line.fields(now, attached.getOrDefault(line.id(), List.of()));
            row.put(SentValues.ARGUMENT, valued.getOrDefault(line.id(), Map.of()));
            if (request.projection().withBodies()) {
                row.put("body", Objects.requireNonNull(bodies.get(line.ordinal()), "the body of a row of the page"));
            }
            rows.add(row);
        }
        long remaining = sections.countAfter(document.id(), last.ordinal());
        Optional<String> next = remaining == 0 ? Optional.empty() : Optional.of(new OutlineCursor(tenants.current(),
            scope, folder, slug, document.id(), request.projection(), standing.conflictToken(), last.ordinal(),
            last.slug()).write());
        return new Outline(standing, rows, totals, remaining, next);
    }

    /**
     * Changes the head of the document at {@code folder}/{@code slug} of
     * {@code scope} under its conflict token (REA-0001 S6, ADR-0017). The lock
     * and the retirement of the scope are read now, as for a create, and again
     * once the document is locked ({@link #requireWritableNow}). The
     * document is locked and read again under the lock before its token is
     * compared (C10.2, C11.1), so that of two writers with one token exactly one
     * changes it and the other is answered {@code CONFLICT_TOKEN_STALE} with the
     * document as it then stands. An edit whose every field equals what stands
     * moves nothing, neither the version nor the time nor the token; an
     * effective one raises the version and sets the time and the token to
     * {@code max(now, token + 1 µs)} (C10.1).
     *
     * <p>An order names the slugs of all sections of the document, each once;
     * any other list is refused with {@code ARGUMENT_INVALID} naming
     * {@code fields.order}. The sections are locked after the document and
     * given the ordinals 1 to n in one transaction, which the deferred
     * uniqueness of {@code (document_id, ordinal)} admits. The order that
     * stands is no change; another order is an effective change of the
     * document under the rule above. No section changes with its place:
     * neither its version nor its time nor its token moves.
     *
     * <p>A repeated idempotency key with the same arguments answers the
     * document its first call changed, as it now stands, and changes nothing a
     * second time, whatever token it presents; with other arguments, or where
     * the document is gone, it is refused with {@code IDEMPOTENCY_KEY_REUSED}
     * (C10.4).
     *
     * <p>A former address, where no document stands, is refused with
     * {@code ADDRESS_MOVED}, naming the read of the current address (REA-0001
     * A1); nothing is changed. A document in the trash takes no edit
     * ({@code TRANSITION_REFUSED}, REA-0001 A3), decided before its token.
     *
     * <p>The values of the call are checked once the token is compared and
     * before anything is written -- the order of the sections included --,
     * against the schema version the document carries, not the version in
     * force of its folder, and against the values that stand: each field it
     * names is written as a whole, one sent as {@code null} loses its value,
     * the others stay, and a required field is judged at the state after the
     * call (REA-0002 S4, DEC-0060 C3; {@link FieldValues}); every element of
     * a field of type {@code ref} it writes is checked against the targets
     * its field takes ({@link FieldReferences}). A value that
     * changes is an effective change of the document under the rule above;
     * values equal to those that stand change nothing. An edit never changes
     * the schema version a document carries; a raise does ({@link #raise}).
     * The answer shows the schema version and the values.
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param folder         the folder of the document
     * @param slug           the slug of the document
     * @param conflictToken  the conflict token the caller read, where the call sends one
     * @param edit           what the call changes
     * @param idempotencyKey the idempotency key, where the call sends one
     */
    @PermissionsAllowed(value = PERMISSION_EDIT, permission = ScopePermission.class, params = "scope")
    public DocumentView edit(String scope, String caller, String folder, String slug, Optional<String> conflictToken,
                             DocumentEdit edit, Optional<String> idempotencyKey) {
        Scope target = writable(scope, caller);
        Instant now = now();
        String token = conflictToken
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        String fingerprint = edit.fingerprint(scope, folder, slug, token);
        if (idempotencyKey.isPresent()) {
            Optional<DocumentView> repeated = repeated(scope, caller, idempotencyKey.get(), fingerprint, now);
            if (repeated.isPresent()) {
                return repeated.get();
            }
        }
        Document document = lockedLive(scope, target.id(), new DocumentPath(folder, slug, Optional.empty()));
        requireWritableNow(target.id());
        DocumentView standing = view(scope, document);
        if (!standing.token().equals(token)) {
            throw DocumentsException.stale(standing.withValues(values.shown(document)));
        }
        Optional<FieldValues.Write> written = edit.values().isEmpty() ? Optional.empty()
            : Optional.of(values.prepared(scope, document, edit.values()));
        boolean reordered = edit.order().map(order -> placed(document, order)).orElse(false);
        boolean revalued = written.map(write -> values.write(document, write, now)).orElse(false);
        if (document.change(edit, reordered || revalued, new Stamp(caller, after(standing.conflictToken(), now)))) {
            documents.save(document);
        }
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            document.id(), now)));
        return valued(scope, document);
    }

    /**
     * Raises the document at {@code folder}/{@code slug} of {@code scope} to
     * the schema version in force of its folder (REA-0002 S4, A3), an
     * explicit act under the permission to change a document, which it
     * implies, and under its conflict token (ADR-0017). No argument names a
     * version: the target is the version in force, read in this transaction.
     *
     * <p>The checks, in this order: the lock and the retirement of the scope,
     * read now ({@code SCOPE_LOCKED}); the conflict token required
     * ({@code CONFLICT_TOKEN_MISSING}); a repeated idempotency key with the
     * same arguments answers the document its first call raised, as it now
     * stands, with other arguments {@code IDEMPOTENCY_KEY_REUSED} (C10.4); the
     * document locked and read again under the lock, a former address refused
     * with {@code ADDRESS_MOVED} and a document in the trash with
     * {@code TRANSITION_REFUSED}, as for an edit; the row of its folder read
     * under a shared lock ({@link FolderRepository#share}), but for
     * {@code default}, which has no row; once both locks are held, the state
     * of the scope read again ({@link #requireWritableNow}), so that a scope
     * locked or retired while the call waited for them takes no raise; the
     * token compared under the lock, a stale one refused with the document as
     * it stands; then the version in force of the folder, and
     * {@code TRANSITION_REFUSED} where there is none -- the folder
     * {@code default}, which takes no declaration, and a folder without a
     * schema version -- or where the document carries it already. A withdrawn folder refuses nothing, as it
     * refuses no edit. A document laid down without a schema version in a
     * folder that has one since is raised as any other.
     *
     * <p>The values are then checked as a whole against the version in force,
     * before anything is written ({@link FieldValues#raised}): the values of
     * the document after the act, with its required fields, and the values
     * that stand on each of its sections, without them; a refusal names the
     * paths, {@code values.<field>} and {@code sections.<section>.values.<field>},
     * and no value, and writes nothing; every element of a field of type
     * {@code ref} after the act, on the document and on its sections, is
     * checked against the targets its field takes under the version in force
     * ({@link FieldReferences}). The act then deletes the values the
     * call replaces or removes, sets the schema version of the document, its
     * version raised by one and its time and token to
     * {@code max(now, token + 1 µs)} (C10.1), and lays down the values the
     * call sends, in this order, which the triggers of V10 admit. The answer
     * shows the document as it then stands, with its schema version and its
     * values, and the numbers of the schema version the document carried
     * before and carries now, which the surface writes into the attributable
     * line of the raise once it has committed; a repetition of the
     * idempotency key, which raises nothing, answers none.
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param folder         the folder of the document
     * @param slug           the slug of the document
     * @param conflictToken  the conflict token the caller read, where the call sends one
     * @param sent           the values the call sends with the raise; {@link SentValues#NONE} where it sends none
     * @param idempotencyKey the idempotency key, where the call sends one
     */
    @PermissionsAllowed(value = PERMISSION_EDIT, permission = ScopePermission.class, params = "scope")
    public DocumentRaised raise(String scope, String caller, String folder, String slug,
                                Optional<String> conflictToken, SentValues sent, Optional<String> idempotencyKey) {
        Scope target = writable(scope, caller);
        Instant now = now();
        String token = conflictToken
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        String fingerprint = raising(scope, folder, slug, token, sent);
        if (idempotencyKey.isPresent()) {
            Optional<DocumentView> repeated = repeated(scope, caller, idempotencyKey.get(), fingerprint, now);
            if (repeated.isPresent()) {
                return new DocumentRaised(repeated.get(), Optional.empty());
            }
        }
        Document document = lockedLive(scope, target.id(), new DocumentPath(folder, slug, Optional.empty()));
        Optional<Folder> row = Folders.DEFAULT.equals(folder) ? Optional.empty()
            : folderRows.share(target.id(), folder);
        requireWritableNow(target.id());
        DocumentView standing = view(scope, document);
        if (!standing.token().equals(token)) {
            throw DocumentsException.stale(standing.withValues(values.shown(document)));
        }
        Optional<SchemaVersion> inForce = row.flatMap(held -> values.inForce(target.id(), held));
        if (inForce.isEmpty() || document.schemaVersionId().equals(Optional.of(inForce.get().id()))) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        Optional<Long> carried = values.number(document);
        FieldValues.Write raised = values.raised(scope, document, inForce.get(), sent);
        values.raise(document, raised, now, () -> {
            document.raise(inForce.get().id(), new Stamp(caller, after(standing.conflictToken(), now)));
            documents.raise(document);
        });
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            document.id(), now)));
        return new DocumentRaised(valued(scope, document), Optional.of(new DocumentRaised.Transition(carried,
            inForce.get().number())));
    }

    /**
     * The section {@code section} of the document at {@code folder}/{@code slug}
     * of {@code scope}, its availability computed at the time of the read,
     * with its own machine-maintained fields; {@code NOT_FOUND} where the
     * document or the section does not stand.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param folder  the folder of the document
     * @param slug    the slug of the document
     * @param section the slug of the section
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public SectionView readSection(String scope, UUID scopeId, String folder, String slug, String section) {
        Document document = documents.find(scopeId, folder, slug)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        Instant now = now();
        return sections.find(document.id(), section).map(found -> described(scope, document, found, now))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
    }

    /**
     * One page of the edges of the document at {@code request.folder()}/
     * {@code request.slug()} of {@code scope}, or of its section
     * {@code request.section()} (REA-0001 S8): of a section, the edges that go
     * out from it and those whose target is its address; of a document, the
     * edges that go out from it and from every one of its sections, and those
     * whose target is its address or the address of one of its sections. An
     * incoming edge comes from the scope read alone: an edge from another scope
     * is stored there as one across services, whose back reference is the
     * caller's to join (the sections concept, section 5). The edges of the
     * prose and of the fields of type {@code ref} are read alike, an edge of a
     * field with the name of its field and, coming in, the name of the
     * inverse of a paired field. Edges equal in direction, source, target,
     * origin and field are one line; the lines run in
     * {@link EdgeLine#ORDER}, at most {@link EdgePage#MAXIMUM_EDGES} a page,
     * after the key of the cursor where the call sends one.
     *
     * <p>The state of a line is computed now, for the page at once, not read
     * from the row, but for {@code cross-service-unchecked}, which no read
     * resolves: an address of this scope is {@code resolved} where a live
     * document or a live section of a live document stands at it now,
     * {@code trashed} where a document in the trash or a live section of one
     * does, {@code moved} or {@code trashed} with its current address where it
     * is a former address whose current address holds a live object or one in
     * the trash, else {@code unresolved} (REA-0001 S8; {@link Moved}). The
     * stored state is not changed.
     *
     * <p>An edge whose source -- a document, or a section of one -- lies in the
     * trash is not among the incoming edges of its target; it stays among the
     * outgoing edges of its source (the sections concept, section 13).
     *
     * <p>A cursor handed out for another document -- the same address, another
     * identity -- is refused with {@code CURSOR_FOREIGN}, decided once the
     * document is resolved (C8.7).
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param request the object read, and the cursor of the page before where the call sends one
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public EdgePage refs(String scope, UUID scopeId, EdgeRequest request) {
        Document document = documents.find(scopeId, request.folder(), request.slug())
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        Optional<Section> section = request.section().map(slug -> sections.find(document.id(), slug)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND)));
        if (request.after().isPresent() && !request.after().get().document().equals(document.id())) {
            throw DocumentsException.offenders(DocumentsException.Reason.CURSOR_FOREIGN, List.of(AFTER));
        }
        Instant now = now();
        return index.page(scope, scopeId, view(scope, document), section.map(found -> bare(scope, document, found,
            now)), request, tenants.current());
    }

    /**
     * Writes the section {@code section} of the document at
     * {@code folder}/{@code slug} of {@code scope} (REA-0001 S6, D7). The lock
     * and the retirement of the scope are read now, as for a create; the
     * document is locked, and a document in the trash takes no write
     * ({@code TRANSITION_REFUSED}); a section that stands is locked after it
     * -- a free address has no row to lock, and the lock of the document holds
     * it --, and once these locks are held the state of the scope is read
     * again ({@link #requireWritableNow}), before either branch below, so that
     * a scope locked or retired while the call waited for them takes no
     * write.
     *
     * <p><strong>A free address</strong> -- no section of this slug in the
     * document -- lays the section down: title and body both sent, else
     * {@code ARGUMENT_MISSING} naming the missing ones; version 1, appended
     * after the highest ordinal of the document, active, unprotected, live, in
     * the language of the document. A conflict token sent to a free address is
     * refused with {@code CONFLICT_TOKEN_STALE} and nothing is laid down: the
     * section it was read from no longer stands, and a writer does not lay it
     * down again unawares. Appending changes the outline, which is data of the
     * document: its time and its token move, its version does not.
     *
     * <p><strong>A section that stands</strong> is locked after its document.
     * An archived or a protected one takes no write ({@code TRANSITION_REFUSED});
     * then the token is required ({@code CONFLICT_TOKEN_MISSING}) and compared
     * under the lock, a stale one refused with the section as it stands. A
     * write whose fields equal what stands moves nothing; a changed body moves
     * the version, the time and the token; a changed title alone moves the time
     * and the token and not the version. The document is not touched.
     *
     * <p><strong>The values</strong> of the declared fields of the section
     * ({@code values}, REA-0002 S3) are checked against the schema version
     * the document carries, read under the lock of the document this call
     * takes first, in its transaction, before anything is written: on a free
     * address once the title and the body are found sent, on a section that
     * stands once its token is compared, with the refusals, codes and paths
     * of an edit, but that no field is required on a section
     * ({@link FieldValues#prepared(Document, Optional, SentValues)}). A
     * section of a document without a schema version takes no field. Each
     * field the call names is written as a whole, {@code null} removes the
     * value of a section that stands, and the others stay. A changed value of
     * a section that stands moves its version, its time and its token as a
     * changed body does, and leaves the edges of its prose and the document
     * untouched, while the edges of a changed field of type {@code ref} are
     * replaced with it ({@link FieldValues}); a
     * section laid down with values moves its document as every section laid
     * down does.
     *
     * <p>A repeated idempotency key with the same arguments answers the section
     * its first call wrote, as it now stands; with other arguments, or where the
     * section is gone, it is refused with {@code IDEMPOTENCY_KEY_REUSED} (C10.4).
     *
     * <p>A write that lays the section down or changes its body replaces the
     * edges of the prose and the attachment references of the section, in
     * this transaction, by those the form check found in the body (REA-0001
     * S7), the edges of its fields staying as they stand: one edge of
     * origin {@code prose} per address the body names, as written, its state
     * {@code cross-service-unchecked} for another service or another scope,
     * else {@code resolved} where a live document or a live section of a live
     * document stands at the address now and {@code unresolved} where none
     * does -- the write goes through in either case -- and one attachment
     * reference per object. A write that leaves the body as it stands touches
     * neither.
     *
     * <p>A former address -- of the section, or of its document where no
     * document stands -- is refused with {@code ADDRESS_MOVED}, naming the read
     * of the current address, and a free address a redirect holds is never laid
     * down (REA-0001 S4, A1).
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param folder         the folder of the document
     * @param slug           the slug of the document
     * @param section        the slug of the section
     * @param conflictToken  the conflict token of the section the caller read, where the call sends one
     * @param write          what the call writes
     * @param idempotencyKey the idempotency key, where the call sends one
     */
    @PermissionsAllowed(value = PERMISSION_SECTION_WRITE, permission = ScopePermission.class, params = "scope")
    public SectionWritten write(String scope, String caller, String folder, String slug, String section,
                                Optional<String> conflictToken, SectionWrite write, Optional<String> idempotencyKey) {
        Scope target = writable(scope, caller);
        Instant now = now();
        String fingerprint = write.fingerprint(scope, folder, slug, section, conflictToken);
        if (idempotencyKey.isPresent()) {
            Optional<IdempotencyKey> spent = spent(caller, idempotencyKey.get(), fingerprint, now);
            if (spent.isPresent()) {
                return new SectionWritten(repeatedSection(scope, spent.get(), now), conflictToken.isEmpty());
            }
        }
        DocumentPath path = new DocumentPath(folder, slug, Optional.of(section));
        Document document = documents.lock(target.id(), folder, slug)
            .orElseThrow(() -> absent(scope, target.id(), path, Optional.empty()));
        if (document.trashed()) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        Optional<Section> standing = sections.lock(document.id(), section);
        requireWritableNow(target.id());
        if (standing.isEmpty()) {
            Optional<Moved> redirect = redirect(scope, target.id(), path, Optional.of(Occupancy.DOCUMENT_ONLY));
            if (redirect.isPresent()) {
                throw DocumentsException.moved(redirect.get());
            }
        }
        SectionWritten written = standing.isPresent()
            ? new SectionWritten(inPlace(scope, caller, document, standing.get(), conflictToken, write, now), false)
            : new SectionWritten(laidDown(scope, caller, document, section, conflictToken, write, now), true);
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            written.section().id(), now)));
        return written;
    }

    /**
     * Removes the section {@code section} from the document at
     * {@code folder}/{@code slug} of {@code scope} (REA-0001 S12): in the
     * community edition its row is deleted at once, its content is gone and
     * cannot be brought back, and the database takes its tag attachments, its
     * edges and its attachment references with it. Its address is free
     * afterwards; a write on it lays down a new section.
     *
     * <p>The conflict token of the section is required. The document is locked,
     * then the section; a document in the trash, an archived or a protected
     * section is refused with {@code TRANSITION_REFUSED}, a stale token with
     * the section as it stands. The outline changed: the time and the token of
     * the document move, its version does not. A repeated idempotency key with
     * the same arguments answers the document as it now stands (C10.4). A
     * former address is refused with {@code ADDRESS_MOVED}, naming the read of
     * the current address (REA-0001 A1).
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param folder         the folder of the document
     * @param slug           the slug of the document
     * @param section        the slug of the section
     * @param conflictToken  the conflict token of the section the caller read, where the call sends one
     * @param idempotencyKey the idempotency key, where the call sends one
     * @return the document as it stands after the removal
     */
    @PermissionsAllowed(value = PERMISSION_EDIT, permission = ScopePermission.class, params = "scope")
    public DocumentView remove(String scope, String caller, String folder, String slug, String section,
                               Optional<String> conflictToken, Optional<String> idempotencyKey) {
        Scope target = writable(scope, caller);
        Instant now = now();
        String token = conflictToken
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        String fingerprint = removal(scope, folder, slug, section, token);
        if (idempotencyKey.isPresent()) {
            Optional<DocumentView> repeated = repeated(scope, caller, idempotencyKey.get(), fingerprint, now);
            if (repeated.isPresent()) {
                return repeated.get();
            }
        }
        DocumentPath path = new DocumentPath(folder, slug, Optional.of(section));
        Document document = documents.lock(target.id(), folder, slug)
            .orElseThrow(() -> absent(scope, target.id(), path, Optional.empty()));
        if (document.trashed()) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        Section standing = sections.lock(document.id(), section)
            .orElseThrow(() -> absent(scope, target.id(), path, Optional.of(Occupancy.DOCUMENT_ONLY)));
        if (standing.frozen()) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        current(scope, document, standing, token, now);
        sections.delete(standing);
        document.touch(new Stamp(caller, after(DocumentView.conflictTokenOf(document), now)));
        documents.save(document);
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            document.id(), now)));
        return valued(scope, document);
    }

    /**
     * Curates the section {@code section} of the document at
     * {@code folder}/{@code slug} of {@code scope} (REA-0001 S10): its
     * availability, archiving and unarchiving included, and its validity
     * window, each member the call sends. The checks run as for a remove: the
     * lock and the retirement of the scope; the conflict token of the section
     * required ({@code CONFLICT_TOKEN_MISSING}); a repeated idempotency key; the
     * document locked, and a former address refused with {@code ADDRESS_MOVED};
     * a document in the trash refused with {@code TRANSITION_REFUSED}; the
     * section locked after it, and a protected one refused with
     * {@code TRANSITION_REFUSED}, an archived one admitted, since unarchiving is
     * curating; then the token compared under the lock, a stale one refused
     * with the section as it stands. The window the call leaves must be half
     * open -- {@code valid_from} before {@code valid_until} where both are set
     * --, else {@code ARGUMENT_INVALID} naming both and nothing is written; the
     * check {@code ck_section_validity_window} of V3 is the second line.
     *
     * <p>A curate that changes nothing moves nothing; an effective one moves
     * the time and the token of the section and not its version, which counts
     * the content. The document is not touched. A repeated idempotency key
     * with the same arguments answers the section as it now stands; with other
     * arguments, or where the section is gone, it is refused with
     * {@code IDEMPOTENCY_KEY_REUSED} (C10.4).
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param folder         the folder of the document
     * @param slug           the slug of the document
     * @param section        the slug of the section
     * @param conflictToken  the conflict token of the section the caller read, where the call sends one
     * @param curation       what the call sets
     * @param idempotencyKey the idempotency key, where the call sends one
     * @return the section as it stands after the curate
     */
    @PermissionsAllowed(value = PERMISSION_SECTION_CURATE, permission = ScopePermission.class, params = "scope")
    public SectionView curate(String scope, String caller, String folder, String slug, String section,
                              Optional<String> conflictToken, SectionCuration curation,
                              Optional<String> idempotencyKey) {
        Scope target = writable(scope, caller);
        Instant now = now();
        String token = conflictToken
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        String fingerprint = curation.fingerprint(scope, folder, slug, section, token);
        if (idempotencyKey.isPresent()) {
            Optional<IdempotencyKey> spent = spent(caller, idempotencyKey.get(), fingerprint, now);
            if (spent.isPresent()) {
                return repeatedSection(scope, spent.get(), now);
            }
        }
        Document document = lockedLive(scope, target.id(), new DocumentPath(folder, slug, Optional.of(section)));
        Section standing = lockedSection(scope, target.id(), document, section);
        if (standing.guarded()) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        SectionView current = current(scope, document, standing, token, now);
        if (!standing.windowAfter(curation).halfOpen()) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, WINDOW);
        }
        if (standing.curate(curation, new Stamp(caller, after(current.conflictToken(), now)))) {
            sections.save(standing);
        }
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            standing.id(), now)));
        return view(scope, document, standing, now);
    }

    /**
     * Protects the section {@code section} of the document at
     * {@code folder}/{@code slug} of {@code scope} (REA-0001 S10), a narrowing
     * act open on every surface; lifting the protection is the administration
     * surface's ({@link #unprotect}). The checks run as for a curate, but that a protected section
     * is no refusal and an archived one is admitted too: a section already
     * protected moves nothing, and the answer is the section as it stands; else
     * the time and the token of the section move, its version does not. A
     * document in the trash is refused with {@code TRANSITION_REFUSED}.
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param folder         the folder of the document
     * @param slug           the slug of the document
     * @param section        the slug of the section
     * @param conflictToken  the conflict token of the section the caller read, where the call sends one
     * @param idempotencyKey the idempotency key, where the call sends one
     * @return the section as it stands after the protect
     */
    @PermissionsAllowed(value = PERMISSION_SECTION_PROTECT, permission = ScopePermission.class, params = "scope")
    public SectionView protect(String scope, String caller, String folder, String slug, String section,
                               Optional<String> conflictToken, Optional<String> idempotencyKey) {
        Scope target = writable(scope, caller);
        Instant now = now();
        String token = conflictToken
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        String fingerprint = fingerprint("protect", scope, folder, slug, section, token);
        if (idempotencyKey.isPresent()) {
            Optional<IdempotencyKey> spent = spent(caller, idempotencyKey.get(), fingerprint, now);
            if (spent.isPresent()) {
                return repeatedSection(scope, spent.get(), now);
            }
        }
        Document document = lockedLive(scope, target.id(), new DocumentPath(folder, slug, Optional.of(section)));
        Section standing = lockedSection(scope, target.id(), document, section);
        SectionView current = current(scope, document, standing, token, now);
        if (standing.protect(new Stamp(caller, after(current.conflictToken(), now)))) {
            sections.save(standing);
        }
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            standing.id(), now)));
        return view(scope, document, standing, now);
    }

    /**
     * Moves the document at {@code folder}/{@code slug} of {@code scope} into
     * the trash (REA-0001 S10, A5), a narrowing act open on every surface;
     * restoring and emptying are the administration surface's ({@link #restore},
     * {@link #empty}). The lock and
     * the retirement of the scope are read now; the conflict token of the
     * document is required; a repeated idempotency key with the same arguments
     * answers the document as it now stands (C10.4). The document is locked,
     * a former address refused with {@code ADDRESS_MOVED}, a document already
     * in the trash with {@code TRANSITION_REFUSED} (only live to trashed), a
     * stale token with the document as it stands.
     *
     * <p>Its existence becomes {@code trashed}, {@code trashed_by} the acting
     * subject, as an idempotency key names it, {@code trashed_at} the time of
     * the change; the time and the token of the document move, its version
     * does not. It keeps its folder, its slug and its address, which no
     * create can take; no redirect is written, and no row of its sections,
     * edges or attachment references is changed or deleted.
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param folder         the folder of the document
     * @param slug           the slug of the document
     * @param conflictToken  the conflict token of the document the caller read, where the call sends one
     * @param idempotencyKey the idempotency key, where the call sends one
     * @return the document as it stands in the trash
     */
    @PermissionsAllowed(value = PERMISSION_DOCUMENT_TRASH, permission = ScopePermission.class, params = "scope")
    public DocumentView trash(String scope, String caller, String folder, String slug,
                              Optional<String> conflictToken, Optional<String> idempotencyKey) {
        Scope target = writable(scope, caller);
        Instant now = now();
        String token = conflictToken
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        String fingerprint = fingerprint("trash", scope, folder, slug, token);
        if (idempotencyKey.isPresent()) {
            Optional<DocumentView> repeated = repeated(scope, caller, idempotencyKey.get(), fingerprint, now);
            if (repeated.isPresent()) {
                return repeated.get();
            }
        }
        Document document = lockedLive(scope, target.id(), new DocumentPath(folder, slug, Optional.empty()));
        DocumentView standing = view(scope, document);
        if (!standing.token().equals(token)) {
            throw DocumentsException.stale(standing.withValues(values.shown(document)));
        }
        document.trash(new Stamp(caller, after(standing.conflictToken(), now)));
        documents.save(document);
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            document.id(), now)));
        return valued(scope, document);
    }

    /**
     * The token {@code token} of the vocabulary of {@code scope}, admitted for
     * {@code use} by the one rule of the vocabulary ({@link DeclaredTag}):
     * {@code VALUE_UNDECLARED} where the scope declares no tag of that token,
     * {@code VALUE_WITHDRAWN} where a {@code tag_attach} names a withdrawn one.
     * The vocabulary is read from the platform's read contract
     * {@code platform.tag_access}, by the scope and the token together, in the
     * transaction that bound the tenant and the subject when it resolved the
     * scope; it is never written and never kept (ADR-0054 C20 to C22). Decided
     * before the object is resolved (C1.3): a reader learns from it no more
     * than the vocabulary of a scope it sees.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param token   the token, in its form (ADR-0054 C18)
     * @param use     whether the call attaches or detaches it
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public DeclaredTag vocabulary(String scope, UUID scopeId, String token, DeclaredTag.Use use) {
        return DeclaredTag.admitted(scopeId, token, scopes.tag(scopeId, token), use);
    }

    /**
     * Attaches the token {@code tag} to the document at {@code folder}/
     * {@code slug} of {@code scope}, or to its section {@code section} where
     * the call names one (ADR-0054, REA-0001 A2). The checks run in this
     * order: the permission, by the security layer before the body; the lock
     * and the retirement of the scope ({@code SCOPE_LOCKED}); the document
     * locked and read again under the lock, a former address refused with
     * {@code ADDRESS_MOVED}, an absent one with {@code NOT_FOUND}, a document
     * in the trash with {@code TRANSITION_REFUSED}; for a section, the section
     * locked after it, as a protect locks them, and an archived or a protected
     * one refused with {@code TRANSITION_REFUSED} (REA-0001 A3). An inactive or
     * an expired section takes it. No conflict token and no idempotency key
     * (ADR-0054 C17).
     *
     * <p>Where the object does not carry the token, one attachment is laid
     * down: the object its one owner, the time from the service clock. Where
     * it does, nothing is written. Under the lock of the object, two attaches
     * of one token decide one after the other, and the second finds the
     * first's row. Neither the version, nor the time, nor the token of the
     * object moves (ADR-0054 C16), and no idempotency key is spent. The
     * document's tags are not the section's, and the section's not the
     * document's.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param caller  the acting subject
     * @param folder  the folder of the document
     * @param slug    the slug of the document
     * @param section the slug of the section, where the call names a section
     * @param tag     the token, as the vocabulary of the scope admitted it for an attach
     * @return the object as it stands after the attach, with its tags
     */
    @PermissionsAllowed(value = PERMISSION_TAG, permission = ScopePermission.class, params = "scope")
    public Tagged tagAttach(String scope, String caller, String folder, String slug, Optional<String> section,
                            DeclaredTag tag) {
        Scope target = writable(scope, caller);
        String token = tag.tokenFor(target.id(), DeclaredTag.Use.ATTACH);
        Instant now = now();
        Document document = lockedLive(scope, target.id(), new DocumentPath(folder, slug, section));
        if (section.isEmpty()) {
            if (tags.onDocument(document.id(), token).isEmpty()) {
                tags.insert(TagAttachment.of(document, token, now));
            }
            return valued(scope, document);
        }
        Section standing = unfrozen(scope, target.id(), document, section.get());
        if (tags.onSection(standing.id(), token).isEmpty()) {
            tags.insert(TagAttachment.of(standing, token, now));
        }
        return view(scope, document, standing, now);
    }

    /**
     * Detaches the token {@code tag} from the document at {@code folder}/
     * {@code slug} of {@code scope}, or from its section {@code section} where
     * the call names one (ADR-0054, REA-0001 A2). The checks run as for an
     * attach; a withdrawn token is detached like any other (ADR-0054 C12,
     * C13). Where the object carries the token, its one attachment is
     * deleted; where it does not, nothing is written. The object does not
     * move, as for an attach.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param caller  the acting subject
     * @param folder  the folder of the document
     * @param slug    the slug of the document
     * @param section the slug of the section, where the call names a section
     * @param tag     the token, as the vocabulary of the scope admitted it for a detach
     * @return the object as it stands after the detach, with its tags
     */
    @PermissionsAllowed(value = PERMISSION_TAG, permission = ScopePermission.class, params = "scope")
    public Tagged tagDetach(String scope, String caller, String folder, String slug, Optional<String> section,
                            DeclaredTag tag) {
        Scope target = writable(scope, caller);
        String token = tag.tokenFor(target.id(), DeclaredTag.Use.DETACH);
        Instant now = now();
        Document document = lockedLive(scope, target.id(), new DocumentPath(folder, slug, section));
        if (section.isEmpty()) {
            tags.onDocument(document.id(), token).ifPresent(tags::delete);
            return valued(scope, document);
        }
        Section standing = unfrozen(scope, target.id(), document, section.get());
        tags.onSection(standing.id(), token).ifPresent(tags::delete);
        return view(scope, document, standing, now);
    }

    /**
     * Writes the machine-maintained fields {@code derivation} names on the
     * document at {@code folder}/{@code slug} of {@code scope}, or on its
     * section {@code section} where the call names one (REA-0001 A2; the
     * concept of the documents, section 4). The checks run as for a tag
     * attach: the permission, by the security layer before the body; the lock
     * and the retirement of the scope ({@code SCOPE_LOCKED}); the document
     * locked and read again under the lock, a former address refused with
     * {@code ADDRESS_MOVED}, an absent one with {@code NOT_FOUND}, a document
     * in the trash with {@code TRANSITION_REFUSED}; for a section, the section
     * locked after it, and an archived or a protected one refused with
     * {@code TRANSITION_REFUSED} (REA-0001 A3). Then the input version against
     * the version of the object -- of the section, or of the document --: one
     * above it names a text the caller cannot have read and is refused with
     * {@code ARGUMENT_INVALID} naming {@code input_version}; one below it is
     * taken, and the field is stale at once. No conflict token and no
     * idempotency key: a machine field is no content of its object and carries
     * no token of its own.
     *
     * <p>Per field the call names: a value lays the field down where the
     * object does not carry it, and writes it anew -- value, model, node,
     * input version, the caller as the writer and the time of the service
     * clock -- where it carries it with another value, model, node or input
     * version; where all four are the same, nothing is written, not even the
     * time. An empty value deletes the field; deleting one the object lacks
     * writes nothing. {@code witnessed} is false: the platform sees no call of
     * a model in this edition. Neither the version, nor the time, nor the
     * token of the object moves, and no idempotency key is spent. The fields
     * of the document are not those of its sections, nor the other way round.
     *
     * @param scope      the slug of the scope, as the call addresses it
     * @param caller     the acting subject, the writer of every field written
     * @param folder     the folder of the document
     * @param slug       the slug of the document
     * @param section    the slug of the section, where the call names a section
     * @param derivation the fields, their values and the provenance the caller states
     * @return the object as it stands after the derive, with its machine-maintained fields
     */
    @PermissionsAllowed(value = PERMISSION_DERIVE, permission = ScopePermission.class, params = "scope")
    public Derived derive(String scope, String caller, String folder, String slug, Optional<String> section,
                          Derivation derivation) {
        Scope target = writable(scope, caller);
        Instant now = now();
        Document document = lockedLive(scope, target.id(), new DocumentPath(folder, slug, section));
        if (section.isEmpty()) {
            requireRead(derivation, document.version());
            derived(derivation, machineFields.ofDocument(document.id()),
                (name, value) -> MachineField.of(document, name, value, caller, derivation, now), caller, now);
            return described(scope, document);
        }
        Section standing = unfrozen(scope, target.id(), document, section.get());
        requireRead(derivation, standing.version());
        derived(derivation, machineFields.ofSection(standing.id()),
            (name, value) -> MachineField.of(standing, name, value, caller, derivation, now), caller, now);
        return described(scope, document, standing, now);
    }

    /**
     * Restores the document at {@code folder}/{@code slug} of {@code scope}
     * from the trash (REA-0001 S10, A5), a call of the administration surface
     * reserved for a person acting directly. The checks run in this order: the
     * permission, by the security layer before the body; the reserved path
     * ({@code ACTOR_DELEGATED}); the lock and the retirement of the scope
     * ({@code SCOPE_LOCKED}); the conflict token of the document required
     * ({@code CONFLICT_TOKEN_MISSING}); a repeated idempotency key with the
     * same arguments answers the document as it now stands (C10.4); the
     * document locked, a former address refused with {@code ADDRESS_MOVED},
     * an absent one with {@code NOT_FOUND}; a live document refused with
     * {@code TRANSITION_REFUSED} (only trashed to live); a stale token refused
     * with the document as it stands.
     *
     * <p>Its existence becomes {@code live}, {@code trashed_by} and
     * {@code trashed_at} become empty; the time and the token of the document
     * move, its version does not. It keeps its folder, its slug and its
     * address, and no row of its sections, edges, attachment references or of
     * the redirects is changed. Whether its folder is still declared is not
     * asked: a document may be restored into a folder the scope has withdrawn
     * (REA-0001 S10).
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param folder         the folder of the document
     * @param slug           the slug of the document
     * @param conflictToken  the conflict token of the document the caller read, where the call sends one
     * @param idempotencyKey the idempotency key, where the call sends one
     * @param facts          the facts of the call, where they could be established
     * @return the document as it stands after the restore
     */
    @PermissionsAllowed(value = PERMISSION_DOCUMENT_RESTORE, permission = ScopePermission.class, params = "scope")
    public DocumentView restore(String scope, String caller, String folder, String slug,
                                Optional<String> conflictToken, Optional<String> idempotencyKey,
                                Optional<CallFacts> facts) {
        requireDirect(facts);
        Scope target = writable(scope, caller);
        Instant now = now();
        String token = conflictToken
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        String fingerprint = fingerprint("restore", scope, folder, slug, token);
        if (idempotencyKey.isPresent()) {
            Optional<DocumentView> repeated = repeated(scope, caller, idempotencyKey.get(), fingerprint, now);
            if (repeated.isPresent()) {
                return repeated.get();
            }
        }
        DocumentPath path = new DocumentPath(folder, slug, Optional.empty());
        Document document = documents.lock(target.id(), folder, slug)
            .orElseThrow(() -> absent(scope, target.id(), path, Optional.empty()));
        if (!document.trashed()) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        DocumentView standing = view(scope, document);
        if (!standing.token().equals(token)) {
            throw DocumentsException.stale(standing.withValues(values.shown(document)));
        }
        document.restore(new Stamp(caller, after(standing.conflictToken(), now)));
        documents.save(document);
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            document.id(), now)));
        return valued(scope, document);
    }

    /**
     * Lifts the protection of the section {@code section} of the document at
     * {@code folder}/{@code slug} of {@code scope} (REA-0001 S10), a call of
     * the administration surface reserved for a person acting directly. The
     * checks run as for a protect, the reserved path right after the
     * permission: the lock and the retirement of the scope; the conflict token
     * of the section required; a repeated idempotency key; the document
     * locked, a former address refused with {@code ADDRESS_MOVED}, a document
     * in the trash with {@code TRANSITION_REFUSED}; the section locked after
     * it; the token compared under the lock, a stale one refused with the
     * section as it stands. An archived section is admitted: a protected
     * section takes no curate, so an archived and protected one could never be
     * opened again otherwise. A section not protected moves nothing, and the
     * answer is the section as it stands; else its time and its token move,
     * its version does not.
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param folder         the folder of the document
     * @param slug           the slug of the document
     * @param section        the slug of the section
     * @param conflictToken  the conflict token of the section the caller read, where the call sends one
     * @param idempotencyKey the idempotency key, where the call sends one
     * @param facts          the facts of the call, where they could be established
     * @return the section as it stands after the unprotect
     */
    @PermissionsAllowed(value = PERMISSION_SECTION_UNPROTECT, permission = ScopePermission.class, params = "scope")
    public SectionView unprotect(String scope, String caller, String folder, String slug, String section,
                                 Optional<String> conflictToken, Optional<String> idempotencyKey,
                                 Optional<CallFacts> facts) {
        requireDirect(facts);
        Scope target = writable(scope, caller);
        Instant now = now();
        String token = conflictToken
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        String fingerprint = fingerprint("unprotect", scope, folder, slug, section, token);
        if (idempotencyKey.isPresent()) {
            Optional<IdempotencyKey> spent = spent(caller, idempotencyKey.get(), fingerprint, now);
            if (spent.isPresent()) {
                return repeatedSection(scope, spent.get(), now);
            }
        }
        Document document = lockedLive(scope, target.id(), new DocumentPath(folder, slug, Optional.of(section)));
        Section standing = lockedSection(scope, target.id(), document, section);
        SectionView current = current(scope, document, standing, token, now);
        if (standing.unprotect(new Stamp(caller, after(current.conflictToken(), now)))) {
            sections.save(standing);
        }
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            standing.id(), now)));
        return view(scope, document, standing, now);
    }

    /**
     * Empties the trash of {@code scope} of the documents at {@code paths}
     * (REA-0001 S12, A5), a call of the administration surface reserved for a
     * person acting directly, atomic for the whole list. The checks: the
     * permission, by the security layer before the body; the reserved path
     * ({@code ACTOR_DELEGATED}); the lock and the retirement of the scope
     * ({@code SCOPE_LOCKED}). No conflict token and no idempotency key: a
     * repeated emptying finds its documents gone and is answered
     * {@code NOT_FOUND}.
     *
     * <p>Then every document of the list is locked, in one fixed order --
     * by folder, then by slug, whatever the order of the call -- so that two
     * emptyings of overlapping lists take their locks in one order and never
     * wait for each other in a circle. Each is resolved under its lock: where
     * none stands, a former address is refused with {@code ADDRESS_MOVED} and
     * any other with {@code NOT_FOUND}; once all are resolved, a live one is
     * refused with {@code TRANSITION_REFUSED}. A refusal names no address and
     * deletes nothing. A document moved into the trash after the caller drew
     * up the list is deleted only where the list names it.
     *
     * <p>Only then is every document deleted. The database takes its sections,
     * its tag attachments, its edges and its attachment references with it by
     * the cascades of V3 and V4; the redirects stay, the objects of the
     * attachment store are not touched, and no tombstone and no record is
     * written. The address is free afterwards, and an edge that names it reads
     * as {@code unresolved}.
     *
     * @param scope  the slug of the scope, as the call addresses it
     * @param caller the acting subject
     * @param paths  the addresses of the documents, each once, in the order of the call
     * @param facts  the facts of the call, where they could be established
     * @return the deleted documents as they stood before, in the order of the call
     */
    @PermissionsAllowed(value = PERMISSION_TRASH_EMPTY, permission = ScopePermission.class, params = "scope")
    public List<DocumentView> empty(String scope, String caller, List<DocumentPath> paths,
                                    Optional<CallFacts> facts) {
        requireDirect(facts);
        Scope target = writable(scope, caller);
        List<DocumentPath> ordered = paths.stream()
            .sorted(Comparator.comparing(DocumentPath::folder).thenComparing(DocumentPath::slug)).toList();
        Map<DocumentPath, Document> locked = new HashMap<>();
        for (DocumentPath path : ordered) {
            locked.put(path, documents.lock(target.id(), path.folder(), path.slug())
                .orElseThrow(() -> absent(scope, target.id(), path, Optional.empty())));
        }
        if (locked.values().stream().anyMatch(document -> !document.trashed())) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        Map<UUID, List<String>> attached = tags.ofDocuments(locked.values().stream().map(Document::id).toList());
        List<DocumentView> deleted = new ArrayList<>();
        for (DocumentPath path : paths) {
            Document document = Objects.requireNonNull(locked.get(path), "a document of the list, locked");
            deleted.add(DocumentView.of(scope, document, attached.getOrDefault(document.id(), List.of())));
            documents.delete(document);
        }
        return deleted;
    }

    /**
     * The folder {@code folder} of {@code scope}, admitted for {@code use} by
     * the rule of the vocabulary ({@link Folders#require}):
     * {@code SELECTOR_UNDECLARED} where the scope has not declared it,
     * {@code SELECTOR_WITHDRAWN} where a create names a withdrawn one; a
     * query takes every declared folder, withdrawn or not. A read under
     * {@code documents.content.read}, as {@link #vocabulary} is, so that the
     * verb surface decides it after the scope's visibility and before the
     * permission of the call (C1.3): a reader is refused a withdrawn folder
     * with {@code SELECTOR_WITHDRAWN}, never with {@code SCOPE_READ_ONLY}.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param folder  the folder, in the selector grammar
     * @param use     whether the call lays a document down in it or lists it
     * @return the folder
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public String selector(String scope, UUID scopeId, String folder, Folders.Use use) {
        folders.require(scopeId, folder, use);
        return folder;
    }

    /**
     * Creates the folder of {@code draft} in {@code scope} (REA-0002 S1), a
     * call of the administration surface reserved for a person acting
     * directly, without a schema version ({@link #folderDeclare} gives it
     * one). The checks: the permission, by the security layer before the
     * body; the reserved path ({@code ACTOR_DELEGATED}); the lock and the
     * retirement of the scope ({@code SCOPE_LOCKED}); a repeated idempotency
     * key, which answers the folder its first call created as it now stands,
     * read under the scope this call authorised, and refuses other arguments
     * and a key spent in another scope with {@code IDEMPOTENCY_KEY_REUSED}
     * (C10.4);
     * then the selector: {@code default}, which every scope has without a
     * row, and a selector the scope already declared, withdrawn or not, are
     * refused with {@code ADDRESS_OCCUPIED} -- a collision is refused, never
     * resolved (DEC-0013).
     *
     * <p>Two creations of one selector at the same moment, and a creation and a
     * rename by {@link #folderDeclare}, are serialised by
     * the lock of the selector ({@link FolderRepository#lockSelector}), taken
     * after the key's and before the selector is looked for: the second reads
     * what the first committed and is answered {@code ADDRESS_OCCUPIED}, never
     * with a broken {@code uq_folder_selector}. The folder is laid down open,
     * its time and its conflict token the time of the call.
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param draft          the selector, the title and the purpose, in their form
     * @param idempotencyKey the idempotency key, where the call sends one
     * @param facts          the facts of the call, where they could be established
     * @return the folder as it stands, and whether this call created it
     */
    @PermissionsAllowed(value = PERMISSION_FOLDER_CREATE, permission = ScopePermission.class, params = "scope")
    public FolderDeclaration folderCreate(String scope, String caller, FolderDraft draft,
                                          Optional<String> idempotencyKey, Optional<CallFacts> facts) {
        requireDirect(facts);
        Scope target = writable(scope, caller);
        Instant now = now();
        String fingerprint = draft.fingerprint(scope);
        if (idempotencyKey.isPresent()) {
            Optional<IdempotencyKey> spent = spent(caller, idempotencyKey.get(), fingerprint, now);
            if (spent.isPresent()) {
                return repeatedFolder(target.id(), spent.get());
            }
        }
        if (Folders.DEFAULT.equals(draft.selector())) {
            throw new DocumentsException(DocumentsException.Reason.ADDRESS_OCCUPIED);
        }
        folderRows.lockSelector(target.id(), draft.selector());
        if (folderRows.find(target.id(), draft.selector()).isPresent()) {
            throw new DocumentsException(DocumentsException.Reason.ADDRESS_OCCUPIED);
        }
        Folder folder = folderRows.insert(new Folder(UUID.randomUUID(), target.id(), draft, now));
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            folder.id(), now)));
        return new FolderDeclaration(FolderView.of(folder), true);
    }

    /**
     * The answer of a repeated idempotency key of {@code folder_create}: the
     * folder its first call created, as it now stands with its schema
     * version in force, as every answer about a folder shows it, read under
     * the scope this call authorised, {@code scopeId}, never under the scope
     * the ledger names; {@code IDEMPOTENCY_KEY_REUSED} where the ledger names
     * another scope, or where the folder is gone (C10.4).
     */
    private FolderDeclaration repeatedFolder(UUID scopeId, IdempotencyKey first) {
        if (!first.scopeId().equals(scopeId)) {
            throw new DocumentsException(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED);
        }
        return folderRows.findById(scopeId, first.objectId())
            .map(row -> new FolderDeclaration(schemas.shown(scopeId, row), false))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED));
    }

    /**
     * The folder {@code selector} of {@code scope} as it stands, withdrawn or
     * not, with its schema version in force where it has one: {@code default}
     * as the constant, open, without a row and without a schema version; a
     * folder the scope has not declared is {@code NOT_FOUND}. A read under
     * {@code documents.content.read}.
     *
     * @param scope    the slug of the scope, as the call addresses it
     * @param scopeId  the technical identity of that scope, as the directory resolved it
     * @param selector the selector of the folder
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public FolderView folderRead(String scope, UUID scopeId, String selector) {
        if (Folders.DEFAULT.equals(selector)) {
            return FolderView.ofDefault();
        }
        return folderRows.find(scopeId, selector).map(row -> schemas.shown(scopeId, row))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
    }

    /**
     * Declares {@code draft} for the folder {@code selector} of {@code scope}
     * under its conflict token (REA-0002 S1, S2, S7), a call of the
     * administration surface reserved for a person acting directly: the
     * schema of the folder -- every field, as the next schema version where
     * the fields differ from the version in force or the folder has none --,
     * its title, its purpose, and its selector where the call renames it.
     * The stages of the declaration that depend on no scope, its form, its
     * types and the compatibility of its modifiers, have run before
     * ({@link SchemaCompatibility}); the administration surface has resolved
     * the folder through {@link #folderRead}, so that a folder the scope has
     * not declared answers {@code NOT_FOUND} to every caller who sees the
     * scope.
     *
     * <p>In this method, in this order after the permission: the reserved
     * path ({@code ACTOR_DELEGATED}); the lock and the retirement of the scope
     * ({@code SCOPE_LOCKED}); {@code default}, which takes no schema
     * ({@code TRANSITION_REFUSED}); the conflict token required
     * ({@code CONFLICT_TOKEN_MISSING}); the row locked and read again under
     * the lock ({@code NOT_FOUND} only where no resolution came before); a
     * withdrawn folder ({@code TRANSITION_REFUSED}: it is restored first);
     * the token compared under the lock, a stale one refused with the folder
     * as it stands, the number of its schema version in force among its
     * fields (C10.2); then the stages of {@link FolderSchemas#declare}, the
     * first of which reads the state of the scope again once the lock of the
     * declarations of the scope is held. A
     * declaration that changes something moves the time and the token of the
     * folder to {@code max(now, token + 1 µs)} (C10.1), {@code now} read once
     * the lock is held; one that changes nothing writes nothing and keeps the
     * token.
     *
     * @param scope         the slug of the scope, as the call addresses it
     * @param caller        the acting subject
     * @param selector      the selector of the folder, as the path names it
     * @param draft         the declaration, in its form
     * @param conflictToken the conflict token of the folder the caller read, where the call sends one
     * @param facts         the facts of the call, where they could be established
     * @return the folder as it then stands, and whether the declaration changed anything
     */
    @PermissionsAllowed(value = PERMISSION_FOLDER_DECLARE, permission = ScopePermission.class, params = "scope")
    public FolderDeclared folderDeclare(String scope, String caller, String selector, SchemaDraft draft,
                                        Optional<String> conflictToken, Optional<CallFacts> facts) {
        requireDirect(facts);
        Scope target = writable(scope, caller);
        if (Folders.DEFAULT.equals(selector)) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        String token = conflictToken
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        Folder folder = folderRows.lock(target.id(), selector)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        Instant now = now();
        if (folder.withdrawn()) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        FolderView.Stored stored = FolderView.of(folder).stored()
            .orElseThrow(() -> new IllegalStateException("a folder of a row shows what its row stores"));
        if (!stored.token().equals(token)) {
            throw DocumentsException.stale(scope, schemas.shown(target.id(), folder));
        }
        return schemas.declare(target.id(), folder, draft, after(stored.conflictToken(), now), MetaSchema.current());
    }

    /**
     * Withdraws the open folder {@code selector} of {@code scope} under its
     * conflict token (REA-0002 S1), a call of the administration surface
     * reserved for a person acting directly: from then on it takes no new
     * document, and every other call on its documents stays as it was. The
     * checks run as {@link #folderTransition} holds them.
     *
     * @param scope         the slug of the scope, as the call addresses it
     * @param caller        the acting subject
     * @param selector      the selector of the folder
     * @param conflictToken the conflict token of the folder the caller read, where the call sends one
     * @param facts         the facts of the call, where they could be established
     * @return the folder as it stands after the withdrawal
     */
    @PermissionsAllowed(value = PERMISSION_FOLDER_WITHDRAW, permission = ScopePermission.class, params = "scope")
    public FolderView folderWithdraw(String scope, String caller, String selector, Optional<String> conflictToken,
                                     Optional<CallFacts> facts) {
        return folderTransition(scope, caller, selector, conflictToken, facts, FolderTransition.WITHDRAW);
    }

    /**
     * Restores the withdrawn folder {@code selector} of {@code scope} under its
     * conflict token (REA-0002 S1), a call of the administration surface
     * reserved for a person acting directly: from then on it takes new
     * documents again. The checks run as {@link #folderTransition} holds them.
     *
     * @param scope         the slug of the scope, as the call addresses it
     * @param caller        the acting subject
     * @param selector      the selector of the folder
     * @param conflictToken the conflict token of the folder the caller read, where the call sends one
     * @param facts         the facts of the call, where they could be established
     * @return the folder as it stands after the restore
     */
    @PermissionsAllowed(value = PERMISSION_FOLDER_RESTORE, permission = ScopePermission.class, params = "scope")
    public FolderView folderRestore(String scope, String caller, String selector, Optional<String> conflictToken,
                                    Optional<CallFacts> facts) {
        return folderTransition(scope, caller, selector, conflictToken, facts, FolderTransition.RESTORE);
    }

    /** The two transitions of a folder, each from the one state it leaves. */
    private enum FolderTransition {
        WITHDRAW,
        RESTORE;

        /** Whether {@code folder} is open for a withdrawal, or withdrawn for a restore. */
        boolean leaves(Folder folder) {
            return switch (this) {
                case WITHDRAW -> !folder.withdrawn();
                case RESTORE -> folder.withdrawn();
            };
        }

        /** Carries the transition out on {@code folder} at {@code at}. */
        void apply(Folder folder, Instant at) {
            switch (this) {
                case WITHDRAW -> folder.withdraw(at);
                case RESTORE -> folder.restore(at);
            }
        }
    }

    /**
     * A withdrawal or a restore of the folder {@code selector}. The
     * administration surface has resolved the folder through
     * {@link #folderRead} before it calls here, as it resolves the document of
     * a restore, so that a folder the scope has not declared answers
     * {@code NOT_FOUND} to every caller who sees the scope, before the
     * permission and the checks below. In this method, in this order after
     * the permission: the reserved path ({@code ACTOR_DELEGATED}); the
     * lock and the retirement of the scope ({@code SCOPE_LOCKED});
     * {@code default}, which is neither withdrawn nor restored
     * ({@code TRANSITION_REFUSED}); the conflict token required
     * ({@code CONFLICT_TOKEN_MISSING}); the row locked and read again under
     * the lock, a folder the scope has not declared {@code NOT_FOUND} (only
     * where no resolution came before); a
     * folder not in the state the transition leaves {@code TRANSITION_REFUSED};
     * the token compared under the lock, a stale one refused with the folder
     * as it stands, with its schema version in force (C10.2). Then its
     * {@code withdrawn} changes, and its time
     * and its token move to {@code max(now, token + 1 µs)} (C10.1), {@code now}
     * read once the lock is held, so that a document a create laid down before
     * the withdrawal, under the same lock, carries an earlier time; its
     * selector, title, purpose, {@code first_document_at} and schema versions
     * stay.
     */
    private FolderView folderTransition(String scope, String caller, String selector, Optional<String> conflictToken,
                                        Optional<CallFacts> facts, FolderTransition transition) {
        requireDirect(facts);
        Scope target = writable(scope, caller);
        if (Folders.DEFAULT.equals(selector)) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        String token = conflictToken
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        Folder folder = folderRows.lock(target.id(), selector)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        Instant now = now();
        if (!transition.leaves(folder)) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        FolderView.Stored stored = FolderView.of(folder).stored()
            .orElseThrow(() -> new IllegalStateException("a folder of a row shows what its row stores"));
        if (!stored.token().equals(token)) {
            throw DocumentsException.stale(scope, schemas.shown(target.id(), folder));
        }
        transition.apply(folder, after(stored.conflictToken(), now));
        folderRows.save(folder);
        return schemas.shown(target.id(), folder);
    }

    /**
     * The one rule of the reserved path (REA-0001 S9, DEC-0053 C1 to C3,
     * ADR-0053 C5, C6, C10), the same in every edition: a call is admitted only
     * where its facts were established, it carries no actor, and its token was
     * issued to the console. Every other call -- an actor present, another
     * client, no client named, facts that could not be established -- is
     * refused with {@code ACTOR_DELEGATED}. Nothing here has a default that
     * admits. Restore, unprotect and empty call it here, and the creation,
     * the withdrawal, the restore and the declaration of a folder, the query of the
     * unreferenced objects and the erasure in {@link AttachmentService}, the
     * start, the listing, the read, the fetch and the deletion of an export
     * job in {@link ExportService}.
     */
    static void requireDirect(Optional<CallFacts> facts) {
        if (facts.filter(fact -> !fact.actor() && fact.console()).isEmpty()) {
            throw new DocumentsException(DocumentsException.Reason.ACTOR_DELEGATED);
        }
    }

    /**
     * One page of the documents of {@code folder} of {@code scope} -- of every
     * folder of the scope where {@code folder} is empty, the folder
     * {@code *} -- that {@code filter} takes, by keyset on the sort asked for
     * (ADR-0049): at most {@code request.size()} heads, and the cursor of the
     * next page where one more stands, bound to this listing and to the
     * fingerprint of its filter (C9.1), not to its selection. Without a
     * predicate on {@code existence} a document in the trash leaves the
     * listing (the sections concept, section 13), and the pages run over the
     * live documents; with one, the filter alone decides (the concept of the
     * documents, section 6). Each head carries the members {@code choice}
     * chooses ({@link DocumentHit}).
     *
     * <p>The fields of the filter are resolved here, before anything is read
     * ({@link FilterClause#of}, C1.3): a filter that names a field under
     * {@code values/} is read again against the declared fields of the folder,
     * read from the scope ({@link #resolved}); a field the model does not know
     * is {@code PREDICATE_UNKNOWN}, under {@code values/} naming
     * {@code filter.values.<name>}, an operator, a function or a literal the
     * service does not carry is {@code ARGUMENT_INVALID}. Where the call asks
     * for {@code count}, a filter that touches a field naming a person is
     * refused with {@code ARGUMENT_INVALID} naming {@code count} -- no figure
     * per person (the concept of the documents, section 6) --; then the read
     * filter is asked, for each declared field the filter names, whether the
     * caller may filter by it ({@link ReadFilter#filterable}), and a refusal
     * it raises stands, before any statement of the page; then a name of
     * {@code select} that is no member of a document is refused with
     * {@code ARGUMENT_INVALID} naming {@code select.<name>} ({@link Choice#of});
     * then a name of {@code expand} that is no relation is refused with
     * {@code ARGUMENT_INVALID} naming {@code expand.<name>}, a name of the
     * selection of a relation that is a member neither of a document nor of a
     * section naming {@code expand.<relation>.select.<name>}, and an
     * expression of the filter of a relation that resolves against neither
     * type, or touches a field naming a person, with the path and the code its
     * refusal names under {@code expand.<relation>.} ({@link RelationFilter}),
     * all of them in one refusal in the order sent, {@code ARGUMENT_INVALID}
     * before {@code PREDICATE_UNKNOWN} ({@link Expand#reaches}).
     *
     * <p>With {@code expand}, each head carries what the expansion found from
     * it ({@link EdgeExpansion}): the edges of each relation asked for that its
     * filter lets through, to its depth, within {@link Expand#BUDGET} edges per
     * call, each object at the other end of an edge in the members the
     * selection of its relation chooses for its kind, read by statements of
     * their own, bounded per relation, level and selection, at the one time of
     * the call. The expansion changes neither the page, nor its selection, nor
     * its cursor, nor the count.
     *
     * <p>Without {@code expand}, the statements of a page are fixed in number
     * for a selection, whatever its size and the number of predicates the
     * filter names: the
     * page; the declared fields of the folder, one statement, where the
     * filter names one under {@code values/} in a declared folder (none for
     * {@code *} and {@code default}); the tags of its heads where the selection chose {@code tags}; the
     * input versions of their machine-maintained summaries where it chose
     * {@value SummaryState#MEMBER}; the sums over their sections, one
     * aggregate for the page grouped by document, where it chose
     * {@code totals}; and the count where asked. A page without a head reads
     * neither tags, summaries nor sums. A filter on {@code tags} or on
     * {@value SummaryState#MEMBER} is part of the page statement, whatever
     * the selection, and so is a filter on the value of a declared field.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param folder  the folder listed; empty for every folder of the scope
     * @param request the page asked for
     * @param filter  the filter of the query, as its form read it for the target {@code document}; empty where
     *                the call sends none
     * @param count   whether the answer counts the documents of every page
     * @param choice  the selection of the query, as its form read it
     * @param expand  the expansion of the query, as its form read it; {@link Expand#NONE} where the call sends none
     * @param prefix  the address of the scope, {@code <scheme>://<scope>/}, which the address of each of its
     *                objects begins with
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public Selection<DocumentHit> query(String scope, UUID scopeId, Optional<String> folder, PageRequest request,
                                        Optional<Filter> filter, boolean count, Choice choice, Expand expand,
                                        String prefix) {
        FilterClause clause = filter.map(sent -> FilterClause.of(resolved(scopeId, folder, sent)))
            .orElse(FilterClause.none());
        refuseUnresolved(clause, count);
        values.filterable(scopeId, clause.values());
        Choice.Chosen chosen = choice.of(QueryModel.Target.DOCUMENT);
        List<Expand.Reach> reaches = expand.reaches();
        List<Document> found = documents.page(scopeId, folder, request, clause);
        List<Document> shown = found.stream().limit(request.size()).toList();
        List<UUID> ids = shown.stream().map(Document::id).toList();
        Map<UUID, List<String>> attached = chosen.has(DocumentMember.TAGS) ? tags.ofDocuments(scopeId, ids) : Map.of();
        Optional<Map<UUID, Long>> summaries = chosen.has(DocumentMember.DERIVED_SUMMARY_STATE)
            ? Optional.of(machineFields.summariesOfDocuments(scopeId, ids)) : Optional.empty();
        Optional<Map<UUID, OutlineTotals>> sums = chosen.has(DocumentMember.TOTALS)
            ? Optional.of(sections.totals(scopeId, ids)) : Optional.empty();
        Map<DocumentPath, Expanded> reached = expansion.expand(scope, scopeId, prefix, shown.stream()
            .map(document -> new EdgeExpansion.Node(new DocumentPath(document.folder(), document.slug(),
                Optional.empty()), document.id())).toList(), reaches, now());
        List<DocumentHit> page = shown.stream().map(document -> hit(scope, document, attached, summaries, sums,
            chosen)).map(hit -> reached.containsKey(hit.path()) ? hit.with(reached.get(hit.path())) : hit).toList();
        Optional<String> next = Optional.empty();
        if (found.size() > request.size()) {
            DocumentHit last = page.get(page.size() - 1);
            next = Optional.of(new PageCursor(tenants.current(), scope, folder.orElse(Folders.EVERY),
                QueryModel.Target.DOCUMENT.value(), request.sort(), request.descending(),
                filter.map(Filter::fingerprint).orElse(PageCursor.UNFILTERED), last.createdAt(), last.folder(),
                last.slug()).write());
        }
        Optional<Long> counted = count ? Optional.of(documents.count(scopeId, folder, clause)) : Optional.empty();
        return new Selection<>(new Page<>(page, next), counted);
    }

    /**
     * The head of {@code document} as a query shows it under {@code chosen},
     * with what the page read for it: its tokens, the input version of its
     * machine-maintained summary and the sums over its sections, each where
     * the selection chose it; a document without a section has the sums 0.
     */
    static DocumentHit hit(String scope, Document document, Map<UUID, List<String>> attached,
                           Optional<Map<UUID, Long>> summaries, Optional<Map<UUID, OutlineTotals>> sums,
                           Choice.Chosen chosen) {
        DocumentView view = DocumentView.of(scope, document, attached.getOrDefault(document.id(), List.of()));
        DocumentView stated = summaries.map(versions -> view.withSummaryState(SummaryState.of(
            Optional.ofNullable(versions.get(document.id())), document.version()))).orElse(view);
        return DocumentHit.of(stated, sums.map(totals -> totals.getOrDefault(document.id(), OutlineTotals.NONE)),
            chosen);
    }

    /**
     * One page of the sections of the documents of {@code folder} of
     * {@code scope} -- of every folder of the scope where {@code folder} is
     * empty, the folder {@code *} -- that {@code filter} takes, the query of
     * the target {@code section} (REA-0001 S8; the concept of the documents,
     * section 6): by keyset on the sort asked for, the slug of a section or
     * the time it was laid down, then the folder with {@code *}, the slug of
     * its document and its own slug (ADR-0049); at most {@code request.size()}
     * sections, and the cursor of the next page where one more stands, of the
     * form of a listing of sections, bound to this listing and to the
     * fingerprint of its filter (C9.1), not to its selection. Without a
     * predicate on the existence of a section or of its document, a section
     * of a document in the trash leaves the listing; with one, the filter
     * alone decides.
     *
     * <p>The time of the service clock is taken once for the call: the
     * condition of the statement compares the availability at it, and the
     * answer shows the availability computed at it ({@link Availability}), so
     * that a section the filter takes as {@code expired} is shown so. No body
     * is read: the size is counted by the store, and {@code tokens_estimated}
     * is computed from it. Each section carries the members {@code choice}
     * chooses ({@link SectionHit}).
     *
     * <p>The refusals are those of {@link #query}, decided before anything is
     * read; a filter that touches a field naming a person -- {@code creator}
     * or {@code contributor} of the section, or {@code document/trashed_by},
     * {@code document/creator} or {@code document/contributor} -- refuses
     * {@code count}, and a name of
     * {@code select} that is no member of a section is refused with
     * {@code ARGUMENT_INVALID} naming {@code select.<name>}, and then a name
     * of {@code expand} that is no relation with {@code ARGUMENT_INVALID}
     * naming {@code expand.<name>}, a name of the selection of a relation
     * that is a member of neither kind naming
     * {@code expand.<relation>.select.<name>}, and an expression of the
     * filter of a relation as on a page of documents. Without {@code expand}, the
     * statements of a page are fixed in number for a selection, whatever its size, the
     * number of documents its sections belong to and the number of predicates
     * the filter names: the page; the declared fields of the folder, one
     * statement, where the filter names one under {@code values/} or
     * {@code document/values/} in a declared folder (none for {@code *} and
     * {@code default}); the tags of its sections where the
     * selection chose {@code tags}; the input versions of their
     * machine-maintained summaries where it chose
     * {@value SummaryState#MEMBER}; and the count where asked. With
     * {@code expand}, each section carries what the expansion found from it,
     * as on a page of documents ({@link #query}).
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param folder  the folder listed; empty for every folder of the scope
     * @param request the page asked for
     * @param filter  the filter of the query, as its form read it for the target {@code section}; empty where
     *                the call sends none
     * @param count   whether the answer counts the sections of every page
     * @param choice  the selection of the query, as its form read it
     * @param expand  the expansion of the query, as its form read it; {@link Expand#NONE} where the call sends none
     * @param prefix  the address of the scope, {@code <scheme>://<scope>/}, which the address of each of its
     *                objects begins with
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public Selection<SectionHit> querySections(String scope, UUID scopeId, Optional<String> folder,
                                               PageRequest request, Optional<Filter> filter, boolean count,
                                               Choice choice, Expand expand, String prefix) {
        Instant now = now();
        FilterClause clause = filter.map(sent -> FilterClause.ofSections(resolved(scopeId, folder, sent), now))
            .orElse(FilterClause.none());
        refuseUnresolved(clause, count);
        values.filterable(scopeId, clause.values());
        Choice.Chosen chosen = choice.of(QueryModel.Target.SECTION);
        List<Expand.Reach> reaches = expand.reaches();
        List<ListedSection> found = sections.page(scopeId, folder, request, clause);
        List<ListedSection> shown = found.stream().limit(request.size()).toList();
        List<UUID> ids = shown.stream().map(ListedSection::id).toList();
        Map<UUID, List<String>> attached = chosen.has(SectionMember.TAGS) ? tags.ofSections(scopeId, ids) : Map.of();
        Optional<Map<UUID, Long>> summaries = chosen.has(SectionMember.DERIVED_SUMMARY_STATE)
            ? Optional.of(machineFields.summariesOfSections(scopeId, ids)) : Optional.empty();
        Map<DocumentPath, Expanded> reached = expansion.expand(scope, scopeId, prefix, shown.stream()
            .map(row -> new EdgeExpansion.Node(new DocumentPath(row.folder(), row.document(), Optional.of(row.slug())),
                row.id())).toList(), reaches, now);
        List<SectionHit> page = shown.stream().map(row -> SectionHit.of(scope, row,
            attached.getOrDefault(row.id(), List.of()), summaries.map(versions -> SummaryState.of(
                Optional.ofNullable(versions.get(row.id())), row.version())), now, chosen))
            .map(hit -> reached.containsKey(hit.path()) ? hit.with(reached.get(hit.path())) : hit).toList();
        Optional<String> next = Optional.empty();
        if (found.size() > request.size()) {
            SectionHit last = page.get(page.size() - 1);
            next = Optional.of(new PageCursor(tenants.current(), scope, folder.orElse(Folders.EVERY),
                QueryModel.Target.SECTION.value(), request.sort(), request.descending(),
                filter.map(Filter::fingerprint).orElse(PageCursor.UNFILTERED), last.createdAt(), last.folder(),
                last.document(), last.slug()).write());
        }
        Optional<Long> counted = count ? Optional.of(sections.count(scopeId, folder, clause)) : Optional.empty();
        return new Selection<>(new Page<>(page, next), counted);
    }

    /**
     * The filter {@code sent} as it reads against the declared fields of the
     * folder listed, where it names a field under {@code values/} and so
     * waited for them ({@link Filter#against}): the fields read from the
     * folder of the scope ({@link FieldValues#queryFields}), never from the
     * text of the call, after the scope's visibility and the cursor; none for
     * the folder {@code *}, which lists every folder, and none for
     * {@code default}, so that every name under {@code values/} is
     * {@code PREDICATE_UNKNOWN} there. A filter that names no such field is
     * {@code sent} itself, and no field is read.
     */
    private Filter resolved(UUID scopeId, Optional<String> folder, Filter sent) {
        if (sent.deferred().isEmpty()) {
            return sent;
        }
        return sent.against(folder.map(selector -> values.queryFields(scopeId, selector)).orElse(List.of()));
    }

    /**
     * Raises the refusal of a filter whose fields did not resolve, and refuses
     * {@code count} over a filter that touches a field naming a person with
     * {@code ARGUMENT_INVALID} naming {@code count}.
     */
    static void refuseUnresolved(FilterClause clause, boolean count) {
        if (clause.refusal().isPresent()) {
            throw clause.refusal().get().raised();
        }
        if (count && clause.touchesActor()) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, List.of(COUNT));
        }
    }

    /**
     * One page of the catalogue of {@code scope} (REA-0001 S8): on the first
     * page the folders the scope has ({@link Folders#of}) -- {@code default}
     * and every folder it declared, withdrawn or not, by selector ascending --,
     * each with its title and purpose where the scope carries a row for it,
     * and whether it is withdrawn; on every page the live documents of the
     * scope after the cursor, by folder and slug ascending, at most
     * {@code request.size()}, with their tags; and how many live documents
     * follow the page. A document in the trash is neither on a page nor
     * counted. The documents of every folder of the scope are those of the
     * scope: a document is laid down only in a folder the scope has (the
     * create refuses every other with {@code SELECTOR_UNDECLARED}), and no
     * folder is deleted (V8 grants no DELETE on {@code folder}).
     *
     * <p>The statements are fixed in number, whatever the number of documents
     * the page shows: the page itself, one more row than it shows
     * ({@link KeysetClause.Catalogue}); the tags of its documents, which a
     * page without a document does not read; the count of what follows its
     * last document, or the cursor where it shows none, under the condition
     * the page is read with; and, on the first page, the rows of the folders.
     * The cursor of the next page follows from the one row more alone, and
     * {@code remaining} never contradicts it: the page and the count are two
     * statements, which under READ COMMITTED may see two states, so a count
     * of 0 beside a further row answers 1, and a count without a further row
     * answers 0.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param request the page asked for
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public Digest digest(String scope, UUID scopeId, DigestRequest request) {
        List<Document> found = documents.catalogue(scopeId, KeysetClause.Catalogue.of(request));
        List<Document> shown = found.stream().limit(request.size()).toList();
        Map<UUID, List<String>> attached = tags.ofDocuments(shown.stream().map(Document::id).toList());
        List<DocumentView> page = shown.stream().map(document -> DocumentView.of(scope, document,
            attached.getOrDefault(document.id(), List.of()))).toList();
        Optional<DigestCursor> last = shown.isEmpty() ? request.after() : Optional.of(new DigestCursor(
            tenants.current(), scope, shown.get(shown.size() - 1).folder(), shown.get(shown.size() - 1).slug()));
        long following = documents.following(scopeId, KeysetClause.Catalogue.following(last));
        boolean more = found.size() > request.size();
        Optional<String> next = more ? last.map(DigestCursor::write) : Optional.empty();
        long remaining = more ? Math.max(1, following) : 0;
        Optional<List<FolderView>> named = request.first() ? Optional.of(folders.of(scopeId)) : Optional.empty();
        return new Digest(scope, named, page, remaining, next);
    }

    /**
     * The answer of a repeated idempotency key, read under the key's lock: the
     * document its first call laid down or changed, as it stands; empty where
     * the key is fresh. Other arguments under the key, or a document that
     * is gone, are refused (C10.4).
     */
    private Optional<DocumentView> repeated(String scope, String caller, String key, String fingerprint,
                                            Instant now) {
        return spent(caller, key, fingerprint, now).map(first -> documents.find(first.scopeId(), first.objectId())
            .map(document -> valued(scope, document))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED)));
    }

    /**
     * The section the first call under a repeated key wrote, as it stands;
     * refused where it is gone (C10.4).
     */
    private SectionView repeatedSection(String scope, IdempotencyKey first, Instant now) {
        return sections.find(first.objectId())
            .flatMap(section -> documents.find(first.scopeId(), section.documentId())
                .map(document -> view(scope, document, section, now)))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED));
    }

    /**
     * The key {@code key} of the caller, read under the key's lock once the
     * expired keys are gone; empty where it is fresh, refused where it was
     * spent on other arguments (C10.4).
     */
    private Optional<IdempotencyKey> spent(String caller, String key, String fingerprint, Instant now) {
        keys.lockKeyUse(caller, key);
        keys.removeExpired(caller, now.minus(IdempotencyKey.HELD));
        Optional<IdempotencyKey> spent = keys.spent(caller, key);
        if (spent.isPresent() && !spent.get().fingerprint().equals(fingerprint)) {
            throw new DocumentsException(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED);
        }
        return spent;
    }

    /**
     * Lays down a section on a free address of a document this transaction has
     * locked (REA-0001 D7), {@code caller} its {@code creator} and
     * {@code contributor} and the {@code contributor} of the document.
     */
    private SectionView laidDown(String scope, String caller, Document document, String section,
                                 Optional<String> conflictToken, SectionWrite write, Instant now) {
        if (conflictToken.isPresent()) {
            throw DocumentsException.staleWithoutObject();
        }
        List<String> missing = new ArrayList<>();
        if (write.title().isEmpty()) {
            missing.add("fields.title");
        }
        if (write.body().isEmpty()) {
            missing.add("fields.body");
        }
        if (!missing.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_MISSING, missing);
        }
        Optional<FieldValues.Write> valued = write.values().isEmpty() ? Optional.empty()
            : Optional.of(values.prepared(scope, document, section, Optional.empty(), write.values()));
        Section laid = sections.insert(new Section(UUID.randomUUID(), document, section,
            sections.lastOrdinal(document.id()) + 1, write.title().orElseThrow(), write.body().orElseThrow(),
            new Stamp(caller, now)));
        valued.ifPresent(checked -> values.write(document, laid, checked, now));
        index.derive(scope, laid, write.references(), now);
        document.touch(new Stamp(caller, after(DocumentView.conflictTokenOf(document), now)));
        documents.save(document);
        return view(scope, document, laid, now);
    }

    /**
     * Writes a section that stands, locked after its document, under its
     * conflict token (REA-0001 S6); where the write changes it, {@code caller}
     * becomes its {@code contributor}.
     */
    private SectionView inPlace(String scope, String caller, Document document, Section section,
                                Optional<String> conflictToken, SectionWrite write, Instant now) {
        if (section.frozen()) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        String token = conflictToken
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_MISSING));
        SectionView current = current(scope, document, section, token, now);
        Optional<FieldValues.Write> valued = write.values().isEmpty() ? Optional.empty()
            : Optional.of(values.prepared(scope, document, section.slug(), Optional.of(section), write.values()));
        boolean revalued = valued.map(checked -> values.write(document, section, checked, now)).orElse(false);
        Section.Outcome outcome = section.change(write, revalued, new Stamp(caller,
            after(current.conflictToken(), now)));
        if (outcome != Section.Outcome.NOTHING) {
            sections.save(section);
        }
        if (outcome == Section.Outcome.BODY) {
            index.derive(scope, section, write.references(), now);
        }
        return view(scope, document, section, now);
    }

    /**
     * Places the sections of a document this transaction has locked in
     * {@code order}, the sections locked after it; whether the order differs
     * from the one that stands. A list that is no permutation of the slugs
     * that stand -- one missing, one twice, one unknown -- is refused.
     */
    private boolean placed(Document document, List<String> order) {
        List<Section> outline = sections.lockOutline(document.id());
        List<String> standing = outline.stream().map(Section::slug).toList();
        if (order.size() != standing.size() || new HashSet<>(order).size() != order.size()
                || !new HashSet<>(standing).containsAll(order)) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, List.of(ORDER));
        }
        if (order.equals(standing)) {
            return false;
        }
        Map<String, Section> bySlug = outline.stream().collect(Collectors.toMap(Section::slug, Function.identity()));
        for (int place = 0; place < order.size(); place++) {
            Objects.requireNonNull(bySlug.get(order.get(place)), "a slug of a permutation").place(place + 1L);
        }
        outline.forEach(sections::save);
        return true;
    }

    /**
     * The fingerprint of a remove call, which a repeated idempotency key is held
     * against (C10.4), written as the fingerprints of the other calls are.
     */
    private static String removal(String scope, String folder, String slug, String section, String token) {
        return fingerprint("remove", scope, folder, slug, section, token);
    }

    /**
     * The fingerprint of a raise call, which a repeated idempotency key is held
     * against (C10.4): its address and its token as a trash writes them, and
     * the values it sends as a last part where it sends a field, as an edit
     * writes them.
     */
    private static String raising(String scope, String folder, String slug, String token, SentValues sent) {
        String fingerprint = fingerprint("raise", scope, folder, slug, token);
        if (sent.isEmpty()) {
            return fingerprint;
        }
        String part = "values=" + sent.fingerprint();
        return fingerprint + part.length() + ':' + part;
    }

    /**
     * The fingerprint of a call that sends nothing but its address and its
     * token -- a remove, a protect, a trash --, the name of the call first:
     * every part written as its length, a colon and the part (C10.4).
     */
    private static String fingerprint(String... parts) {
        StringBuilder text = new StringBuilder();
        for (String part : parts) {
            text.append(part.length()).append(':').append(part);
        }
        return text.toString();
    }

    /**
     * The document of {@code path}, locked for the transaction and read again
     * under the lock; {@code ADDRESS_MOVED} or {@code NOT_FOUND} where none
     * stands there, and {@code TRANSITION_REFUSED} where it lies in the trash.
     */
    private Document lockedLive(String scope, UUID scopeId, DocumentPath path) {
        Document document = documents.lock(scopeId, path.folder(), path.slug())
            .orElseThrow(() -> absent(scope, scopeId, path, Optional.empty()));
        if (document.trashed()) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        return document;
    }

    /**
     * The section {@code section} of a document this transaction has locked,
     * locked after it; {@code ADDRESS_MOVED} or {@code NOT_FOUND} where none
     * stands there.
     */
    private Section lockedSection(String scope, UUID scopeId, Document document, String section) {
        return sections.lock(document.id(), section).orElseThrow(() -> absent(scope, scopeId,
            new DocumentPath(document.folder(), document.slug(), Optional.of(section)),
            Optional.of(Occupancy.DOCUMENT_ONLY)));
    }

    /**
     * The section {@code section} of a document this transaction has locked,
     * locked after it, as {@link #lockedSection}; {@code TRANSITION_REFUSED}
     * where it is archived or protected (REA-0001 A3).
     */
    private Section unfrozen(String scope, UUID scopeId, Document document, String section) {
        Section standing = lockedSection(scope, scopeId, document, section);
        if (standing.frozen()) {
            throw new DocumentsException(DocumentsException.Reason.TRANSITION_REFUSED);
        }
        return standing;
    }

    /**
     * Refuses {@code derivation} where its input version lies above
     * {@code version}, the version of the object now: no caller can have read
     * that text.
     */
    private static void requireRead(Derivation derivation, long version) {
        if (derivation.inputVersion() > version) {
            throw DocumentsException.offenders(DocumentsException.Reason.ARGUMENT_INVALID, List.of(INPUT_VERSION));
        }
    }

    /**
     * Writes the fields {@code derivation} names against {@code standing}, the
     * fields of one object as this transaction read them under the lock of the
     * object: a new one laid down by {@code laid}, one that changes written
     * anew, one sent empty deleted, and one that holds what the call sends
     * left as it is.
     */
    private void derived(Derivation derivation, List<MachineField> standing,
                         BiFunction<String, Object, MachineField> laid, String caller,
                         Instant now) {
        Map<String, MachineField> byName = standing.stream()
            .collect(Collectors.toMap(MachineField::name, Function.identity()));
        derivation.values().forEach((name, value) -> {
            Optional<MachineField> found = Optional.ofNullable(byName.get(name));
            if (value.isEmpty()) {
                found.ifPresent(machineFields::delete);
            } else if (found.isEmpty()) {
                machineFields.insert(laid.apply(name, value.get()));
            } else if (!found.get().holds(value.get(), derivation)) {
                found.get().write(value.get(), caller, derivation, now);
                machineFields.save(found.get());
            }
        });
    }

    /**
     * The document as a read with {@code include=meta} shows it: with its
     * tags, its machine fields, its schema version and its values.
     */
    private DocumentView described(String scope, Document document) {
        return valued(scope, document).withDerived(machineFields.ofDocument(document.id()).stream()
            .map(field -> DerivedField.of(field, document.version())).toList());
    }

    /**
     * The document as the answers of a create, an edit and a raise show it: with its
     * tags, its schema version and the values of its declared fields; for a
     * document without a schema version no statement more than for its tags.
     */
    private DocumentView valued(String scope, Document document) {
        return view(scope, document).withValues(values.shown(document));
    }

    /**
     * The section as a read with {@code include=meta} shows it at {@code now}:
     * with its tags, the values of its declared fields and its machine
     * fields.
     */
    private SectionView described(String scope, Document document, Section section, Instant now) {
        return view(scope, document, section, now).withDerived(machineFields.ofSection(section.id()).stream()
            .map(field -> DerivedField.of(field, section.version())).toList());
    }

    /** The document as a caller reads it, with its tags: one statement for them. */
    private DocumentView view(String scope, Document document) {
        return DocumentView.of(scope, document, tags.ofDocuments(List.of(document.id()))
            .getOrDefault(document.id(), List.of()));
    }

    /**
     * The section as a caller reads it at {@code now}, with its own tags and
     * the values of its declared fields: one statement for the tags, and for
     * a section of a document with a schema version the statements of
     * {@link FieldValues#shown(Document, Section)} for the values.
     */
    private SectionView view(String scope, Document document, Section section, Instant now) {
        return bare(scope, document, section, now).withValues(values.shown(document, section));
    }

    /**
     * The section at {@code now} with its own tags and without its values,
     * for what reads no field of it but its address and its token: the read
     * of its edges and the comparison of a token.
     */
    private SectionView bare(String scope, Document document, Section section, Instant now) {
        return SectionView.of(scope, document, section, tags.ofSections(List.of(section.id()))
            .getOrDefault(section.id(), List.of()), now);
    }

    /**
     * The section as it stands, where {@code token} is its token, without its
     * values; else refused with it, its values among its fields (C10.2).
     */
    private SectionView current(String scope, Document document, Section section, String token, Instant now) {
        SectionView current = bare(scope, document, section, now);
        if (!current.token().equals(token)) {
            throw DocumentsException.stale(current.withValues(values.shown(document, section)));
        }
        return current;
    }

    /**
     * The refusal of a change on {@code path}, where no object stands that the
     * change could take: {@code ADDRESS_MOVED} where the address is a former
     * address, else {@code NOT_FOUND}.
     */
    private DocumentsException absent(String scope, UUID scopeId, DocumentPath path, Optional<Occupancy> held) {
        return redirect(scope, scopeId, path, held).map(DocumentsException::moved)
            .orElseGet(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
    }

    /**
     * The redirect at {@code path} by the rule of resolution ({@link Moved}),
     * given what stands there; one statement on the redirects of the scope.
     */
    private Optional<Moved> redirect(String scope, UUID scopeId, DocumentPath path, Optional<Occupancy> held) {
        List<String> candidates = Moved.candidates(path, held);
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        return Moved.current(path, held, documents.redirects(scopeId, candidates))
            .map(current -> new Moved(scope, path, current));
    }

    /** The time of a change that replaces {@code token}: {@code max(now, token + 1 µs)} (C10.1). */
    private static Instant after(Instant token, Instant now) {
        Instant next = token.plus(1, ChronoUnit.MICROS);
        return now.isAfter(next) ? now : next;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * Refuses the write where the scope {@code scopeId}, read again now at the
     * write boundary, once the call holds its locks, no longer takes it: no
     * longer visible to the bound subject ({@code NOT_FOUND}), or locked or
     * archived ({@code SCOPE_LOCKED}). The read of {@link #writable} before
     * the locks may come from a copy this transaction holds, and the scope may
     * have been locked while the call waited for them; the read here is a
     * statement of its own ({@link ScopeAccessRepository#stateNow}), as the
     * declaration of a folder reads it.
     */
    private void requireWritableNow(UUID scopeId) {
        switch (scopes.stateNow(scopeId)) {
            case ABSENT -> throw new DocumentsException(DocumentsException.Reason.NOT_FOUND);
            case LOCKED -> throw new DocumentsException(DocumentsException.Reason.SCOPE_LOCKED);
            case WRITABLE -> {
                // the scope takes the write at its write boundary
            }
        }
    }

    /**
     * The scope a write goes to, read again from the platform's read contract:
     * a locked or a retired scope takes no write, an object rule decided after
     * the permission (C8.7, REA-0001 S2). A scope the subject no longer sees
     * answers {@code NOT_FOUND}.
     */
    private Scope writable(String scope, String caller) {
        scopes.bindSubject(caller);
        Scope target = scopes.find(scope)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        if (target.locked() || target.archived()) {
            throw new DocumentsException(DocumentsException.Reason.SCOPE_LOCKED);
        }
        return target;
    }
}
