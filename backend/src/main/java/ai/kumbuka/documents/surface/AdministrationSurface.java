/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.AttachmentObject;
import ai.kumbuka.documents.domain.AttachmentService;
import ai.kumbuka.documents.domain.AttachmentUpload;
import ai.kumbuka.documents.domain.CallFacts;
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.domain.DocumentView;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.ExportJobView;
import ai.kumbuka.documents.domain.ExportListing;
import ai.kumbuka.documents.domain.ExportObject;
import ai.kumbuka.documents.domain.ExportService;
import ai.kumbuka.documents.domain.FolderDeclaration;
import ai.kumbuka.documents.domain.FolderDeclared;
import ai.kumbuka.documents.domain.FolderView;
import ai.kumbuka.documents.domain.MetaSchema;
import ai.kumbuka.documents.domain.Moved;
import ai.kumbuka.documents.domain.Page;
import ai.kumbuka.documents.domain.SchemaCompatibility;
import ai.kumbuka.documents.domain.SectionView;
import ai.kumbuka.documents.domain.TypeCatalogue;
import ai.kumbuka.documents.domain.UnreferencedObject;
import ai.kumbuka.documents.domain.UnreferencedRequest;
import ai.kumbuka.documents.domain.Uploaded;
import ai.kumbuka.documents.platform.CallFactsSource;
import ai.kumbuka.documents.platform.ScopeDirectory;
import ai.kumbuka.documents.tenancy.TenantBound;
import ai.kumbuka.documents.tenancy.TenantContext;
import io.quarkus.security.ForbiddenException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The administration surface of the lifecycle (C1.6, REA-0001 S10, S12, D10):
 * the second entry class beside {@link VerbSurface}, reached by the REST
 * adapter alone and never by the MCP adapter (C3.5, C4.8). Its sixteen calls --
 * restore a document from the trash, lift the protection of a section, empty
 * the trash of a list of documents, upload an object into the attachment
 * store of a scope, list the objects of that store no section names, erase
 * one of them, start the export of a scope, list its export jobs, read one,
 * fetch an object of its archive, delete it with its archive, create a
 * folder of a scope, read one, withdraw one, restore one and declare one --
 * are no verbs,
 * and none of them is declared or listed as a tool (C5.7); none is named
 * under {@code next} but the read of an export job, which the refusal
 * {@code EXPORT_RUNNING} of a start, a fetch and a deletion names (REA-0001
 * S13, A3).
 *
 * <p>It holds the check order of its calls (C1.3) and calls the domain
 * service; it writes nothing itself. The adapter has closed the form of the
 * arguments; then, in this order: the scope's visibility (an invisible scope
 * answers {@code NOT_FOUND}); for a restore and an unprotect the object,
 * resolved through the read as for a trash and a protect, so that an absent
 * one answers {@code NOT_FOUND} to every caller who sees the scope; then the
 * domain service, whose permission is checked by the security layer before
 * its body ({@code SCOPE_READ_ONLY} for a reader), and whose body holds the
 * reserved path first ({@code ACTOR_DELEGATED}) and the rules of the object
 * after it. An emptying resolves its documents under their locks alone, in
 * the domain service. The facts of the call the reserved path reads come from
 * the platform's {@link CallFactsSource}. The transaction opens on the public
 * methods (C1.4), with the tenant bound (C19.3).
 *
 * <p>An upload takes the order of the contract for a write (C1.3, C8.7): the
 * scope's visibility ({@code NOT_FOUND}), then the lock or the retirement of
 * the scope ({@code SCOPE_LOCKED}), then the permission, checked by the
 * security layer on the attachment store's gate before its body
 * ({@code SCOPE_READ_ONLY} for a caller who sees the scope and may not
 * upload). It is no call of the reserved path: a delegated call is admitted.
 * It opens no transaction, so that no database connection is held while the
 * bytes travel to the store; the scope is read in a transaction of its own.
 *
 * <p>The query of the unreferenced objects and the erasure of one (REA-0001
 * S11) are calls of the reserved path and of the class destroy, under
 * {@code documents.attachment.erase}. The adapter has closed their arguments;
 * then, in this order: for the query, a cursor of another tenant or scope
 * ({@code CURSOR_FOREIGN}), decided before the scope is looked at (C1.3); the
 * scope's visibility ({@code NOT_FOUND}); then the gate of the attachment
 * store, the permission before its body ({@code SCOPE_READ_ONLY}), and its
 * body, which holds the reserved path first ({@code ACTOR_DELEGATED}) and the
 * rules of the store after it. A locked or a retired scope is listed, since
 * the query only reads, and takes no erasure ({@code SCOPE_LOCKED}). Neither
 * opens a transaction, as an upload opens none: every read of a table is a
 * transaction of its own, and none spans a request to the store. An erasure
 * writes one log line.
 *
 * <p>The start of an export, the listing of the export jobs, the read of one,
 * the fetch of an object of its archive and its deletion (REA-0001 S13) are
 * calls of the reserved path and of the class export, under
 * {@code documents.scope.export}, the listing, the read and the fetch too. The
 * adapter has closed their arguments, the form of the filter, of the cursor
 * and of the object of an archive among them; then, in this order: for the
 * listing, a cursor of another tenant or scope ({@code CURSOR_FOREIGN}),
 * decided before the scope is looked at (C1.3); the scope's visibility
 * ({@code NOT_FOUND}); then the gate of the export
 * ({@code domain.ExportService}), the permission before its body
 * ({@code SCOPE_READ_ONLY}), and its body, which holds the reserved path
 * first ({@code ACTOR_DELEGATED}), then the resolution of the filter and the
 * job that waits or runs in the scope ({@code EXPORT_RUNNING}) for a start, the
 * job for a read, a fetch and a deletion. A locked or a retired scope is
 * exported, listed, fetched from and deleted from. A start opens no
 * transaction of the request: it lays the job down in a transaction of its
 * own, which has committed before the job is handed to its run
 * ({@link ExportRunner}); a start that laid a job down writes one log line,
 * a refused one none. A read and a listing run in the transaction of the
 * call. A fetch and a deletion open no transaction of the request: each step
 * that reads or writes the table is a transaction of its own, committed also
 * where it refuses, so that an overdue job failed before the refusal stays
 * failed, and none spans a request to the store; a fetch writes one log line
 * per object it opened, a deletion one when it begins to delete objects and
 * one when it completed or stopped, each naming the acting subject.
 *
 * <p>The creation, the withdrawal, the restore and the declaration of a
 * folder (REA-0002 S1, S2, S14) are calls of the reserved path, under
 * {@code documents.folder.create}, {@code documents.folder.withdraw},
 * {@code documents.folder.restore} and {@code documents.folder.declare}; the
 * read of a folder is a read under {@code documents.content.read} and admits
 * every client, as an upload does. The adapter has closed their arguments,
 * the body of a creation and of a declaration and the folder of the path
 * among them; for a declaration the stages that depend on no scope follow,
 * the types against the catalogue of the build ({@link TypeCatalogue}) and
 * the modifiers against the meta-schema ({@link SchemaCompatibility}), each
 * refused with {@code ARGUMENT_INVALID} before the scope is looked at (C1.3);
 * then, in this order: the scope's visibility ({@code NOT_FOUND}); for a
 * withdrawal, a restore and a declaration the folder, resolved through its
 * read, so that a folder the scope has not declared answers
 * {@code NOT_FOUND} to every caller who sees the scope; then the domain
 * service, whose permission is checked by the security layer before its body
 * ({@code SCOPE_READ_ONLY}), and whose body holds the reserved path first
 * ({@code ACTOR_DELEGATED}), then the lock or the retirement of the scope
 * ({@code SCOPE_LOCKED}), then the rules of the folder. A locked or a retired
 * scope is read. A read runs in the transaction of the call; a creation, a
 * withdrawal, a restore and a declaration open no transaction of the request:
 * each runs its resolution and its change in one transaction of its own, and
 * only once that has committed writes one attributable line -- the call, the
 * folder's technical address, for a declaration the number of the schema
 * version in force, the acting subject, the scope's id, {@code committed} --,
 * a creation only where it laid a row down and a declaration only where it
 * changed something; a change that rolled back writes none.
 */
@ApplicationScoped
@Transactional
@TenantBound
public class AdministrationSurface {

    private final DocumentService documents;
    private final ScopeDirectory directory;
    private final AnswerShape shape;
    private final CallFactsSource facts;
    private final AttachmentService attachments;
    private final TenantContext tenants;
    private final ExportService exports;
    private final ExportRunner runner;
    private final TypeCatalogue catalogue;
    private final Transactions transactions = new Transactions();

    public AdministrationSurface(DocumentService documents, ScopeDirectory directory, AnswerShape shape,
                                 CallFactsSource facts, AttachmentService attachments, TenantContext tenants,
                                 ExportService exports, ExportRunner runner, TypeCatalogue catalogue) {
        this.documents = documents;
        this.directory = directory;
        this.shape = shape;
        this.facts = facts;
        this.attachments = attachments;
        this.tenants = tenants;
        this.exports = exports;
        this.runner = runner;
        this.catalogue = catalogue;
    }

    /**
     * Restores a document from the trash under its conflict token (REA-0001
     * S10) and answers it as it then stands, as a read of its meta shows it.
     */
    public Answer restore(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        if (moved(scope, new DocumentPath(address.folder(), address.slug(), Optional.empty())).isEmpty()) {
            permitted(() -> documents.read(scope.slug(), scope.id(), address.folder(), address.slug()));
        }
        Optional<CallFacts> call = facts.facts();
        DocumentView document = permitted(() -> documents.restore(scope.slug(), caller.subject(), address.folder(),
            address.slug(), arguments.conflictToken(), arguments.idempotencyKey(), call));
        PlatformLog.written(AdministrationCall.RESTORE.callName(), PlatformLog.TechnicalAddress.of(document),
            PlatformLog.ScopeId.of(scope));
        return shape.of(document, caller);
    }

    /**
     * Lifts the protection of a section under its conflict token (REA-0001
     * S10) and answers it as it then stands, as a read of its meta shows it.
     */
    public Answer unprotect(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        String section = arguments.section();
        if (moved(scope, new DocumentPath(address.folder(), address.slug(), Optional.of(section))).isEmpty()) {
            permitted(() -> documents.readSection(scope.slug(), scope.id(), address.folder(), address.slug(),
                section));
        }
        Optional<CallFacts> call = facts.facts();
        SectionView unprotected = permitted(() -> documents.unprotect(scope.slug(), caller.subject(),
            address.folder(), address.slug(), section, arguments.conflictToken(), arguments.idempotencyKey(), call));
        PlatformLog.written(AdministrationCall.UNPROTECT.callName(), PlatformLog.TechnicalAddress.of(unprotected),
            PlatformLog.ScopeId.of(scope));
        return shape.of(unprotected, caller, false);
    }

    /**
     * Deletes the documents of the list from the trash of the scope, all or
     * none (REA-0001 S12), and answers their addresses in the order of the
     * call; one log line per deleted document.
     */
    public Emptied empty(Emptying emptying, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(emptying.scope(), caller);
        List<DocumentPath> paths = emptying.addresses().stream()
            .map(address -> new DocumentPath(address.folder(), address.slug(), Optional.empty())).toList();
        Optional<CallFacts> call = facts.facts();
        List<DocumentView> deleted = permitted(() -> documents.empty(scope.slug(), caller.subject(), paths, call));
        deleted.forEach(document -> PlatformLog.written(AdministrationCall.EMPTY.callName(),
            PlatformLog.TechnicalAddress.of(document), PlatformLog.ScopeId.of(scope)));
        return new Emptied(deleted.stream()
            .map(document -> AddressParser.render(document.scope(), document.folder(), document.slug())).toList());
    }

    /**
     * Uploads {@code upload} into the attachment store of the scope named
     * {@code scope} (REA-0001 S11) and answers the object as it stands,
     * and whether this upload laid it down; one log line where it did.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public Uploaded upload(String scope, AttachmentUpload upload, Caller caller) {
        ScopeDirectory.VisibleScope target = visible(scope, caller);
        if (target.frozen()) {
            throw new DocumentsException(DocumentsException.Reason.SCOPE_LOCKED);
        }
        Uploaded uploaded = permitted(() -> attachments.upload(target.slug(), target.id(), caller.subject(), upload));
        if (uploaded.created()) {
            PlatformLog.written(AttachmentCall.UPLOAD.callName(), PlatformLog.TechnicalAddress.of(uploaded.attachment()),
                PlatformLog.ScopeId.of(target));
        }
        return uploaded;
    }

    /**
     * One page of the objects of the attachment store of the scope of
     * {@code unreferencing} that no section of the scope names (REA-0001
     * S11), and the cursor of the next page where the bucket is not read to
     * its end.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public Page<UnreferencedObject> unreferenced(Unreferencing unreferencing, Caller caller) {
        if (unreferencing.after().filter(cursor -> !cursor.belongsTo(tenants.current(), unreferencing.scope()))
                .isPresent()) {
            throw SurfaceException.offenders(RefusalCode.CURSOR_FOREIGN, List.of("after"));
        }
        ScopeDirectory.VisibleScope target = visible(unreferencing.scope(), caller);
        Optional<CallFacts> call = facts.facts();
        return permitted(() -> attachments.unreferenced(target.slug(), target.id(),
            new UnreferencedRequest(unreferencing.size(), unreferencing.after()), call));
    }

    /**
     * Erases the object of {@code erasure} from the attachment store of its
     * scope (REA-0001 S11) and answers it; one log line.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public AttachmentObject erase(Erasure erasure, Caller caller) {
        ScopeDirectory.VisibleScope target = visible(erasure.scope(), caller);
        Optional<CallFacts> call = facts.facts();
        AttachmentObject erased = permitted(() -> attachments.erase(target.slug(), target.id(), caller.subject(),
            new AttachmentObject(erasure.kind().spelled(), erasure.sha256()), AddressParser.prefix(target.slug()),
            call));
        PlatformLog.written(AdministrationCall.ERASE.callName(), PlatformLog.TechnicalAddress.of(erased),
            PlatformLog.ScopeId.of(target));
        return erased;
    }

    /**
     * Starts the export of the scope of {@code exporting} (REA-0001 S13): the
     * job is laid down in a transaction of its own, which has committed
     * before the job is handed to its run ({@link ExportRunner#handOver}), and
     * answered as it then stands; one log line per job laid down.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public ExportJobView export(Exporting exporting, Caller caller) {
        ScopeDirectory.VisibleScope target = visible(exporting.scope(), caller);
        Optional<CallFacts> call = facts.facts();
        ExportJobView job = transactions().inOne(() -> permitted(() -> exports.start(target.slug(), target.id(),
            caller.subject(), exporting.selection(), call)));
        PlatformLog.written(ExportCall.START.callName(), PlatformLog.TechnicalAddress.of(job),
            PlatformLog.ScopeId.of(target));
        return runner.handOver(new ExportTicket(tenants.current(), job.id(), target.slug()), job);
    }

    /** The export job of {@code reading} as it stands (REA-0001 S13); an overdue job is failed first. */
    public ExportJobView exported(ExportReading reading, Caller caller) {
        ScopeDirectory.VisibleScope target = visible(reading.scope(), caller);
        Optional<CallFacts> call = facts.facts();
        return permitted(() -> exports.read(target.slug(), target.id(), reading.job(), call));
    }

    /**
     * One page of the export jobs of the scope of {@code paging}, the newest
     * first (REA-0001 S13), and the cursor of the next page where one
     * follows; the waiting or running job of the scope is failed first where
     * it is overdue. A cursor of another tenant or scope is refused before the
     * scope is looked at.
     */
    public Page<ExportJobView> exports(ExportPaging paging, Caller caller) {
        if (paging.after().filter(cursor -> !cursor.belongsTo(tenants.current(), paging.scope())).isPresent()) {
            throw SurfaceException.offenders(RefusalCode.CURSOR_FOREIGN, List.of("after"));
        }
        ScopeDirectory.VisibleScope target = visible(paging.scope(), caller);
        Optional<CallFacts> call = facts.facts();
        return permitted(() -> exports.list(target.slug(), target.id(),
            new ExportListing(tenants.current(), paging.size(), paging.after()), call));
    }

    /**
     * Opens the object of the archive of the done export job of
     * {@code fetching} in the bucket of its scope (REA-0001 S13), for the
     * adapter to stream; one log line per object opened, naming the acting
     * subject. The job is read and
     * checked in a transaction of its own, an overdue job failed first, which
     * has ended before the one request to the store is sent; the call holds no
     * transaction while it waits for the store, nor while the bytes travel.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public ExportFetched fetch(ExportFetching fetching, Caller caller) {
        ScopeDirectory.VisibleScope target = visible(fetching.scope(), caller);
        Optional<CallFacts> call = facts.facts();
        ExportJobView job = transactions().inOneKeepingRefusals(() -> permitted(() -> exports.fetch(target.slug(),
            target.id(), fetching.job(), call)));
        ExportObject opened = permitted(() -> exports.open(target.slug(), target.id(), job, fetching.file(), call));
        boolean logged = false;
        try {
            PlatformLog.delivered(ExportCall.FETCH.callName(), PlatformLog.TechnicalAddress.of(job),
                PlatformLog.TechnicalAddress.of(opened.file()), PlatformLog.TechnicalAddress.of(caller),
                PlatformLog.ScopeId.of(target));
            logged = true;
        } finally {
            if (!logged) {
                released(opened);
            }
        }
        return new ExportFetched(job, opened);
    }

    /** Drops and closes the bytes of {@code opened}, which are handed to no adapter; a failure to close is none. */
    private static void released(ExportObject opened) {
        try {
            opened.abort();
        } finally {
            try {
                opened.content().close();
            } catch (IOException unclosed) {
                // The failure that kept the object from being handed on is the one answered.
            }
        }
    }

    /**
     * Deletes the export job of {@code deleting} with every object of its
     * archive (REA-0001 S13) and answers the job as its row stood just before
     * it was deleted. Three steps, no transaction across a request to the
     * store: the job read, an overdue job failed first, and its state checked
     * in a transaction of its own; every object under {@code export/<job>/}
     * deleted outside any transaction; then the row deleted in a transaction
     * of its own. Where the second step fails or runs out of its time, or the
     * third finds no row or fails, the row stays and a further deletion goes
     * on with what is left: a failure of the store or of the statement reaches
     * the edge as it was thrown, the time run out as an
     * {@link IllegalStateException}, both answered as a failure nobody
     * foresaw, and a row not found as {@code NOT_FOUND}.
     *
     * <p>The log names the acting subject on every line: one line once the
     * job is checked, before any object is deleted ({@code deletion begun});
     * one where the deletion stops after that, with why it stopped
     * ({@code deletion interrupted}, beside the line of an unexpected
     * failure where the call is answered so); one where it completed.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public ExportJobView delete(ExportReading deleting, Caller caller) {
        ScopeDirectory.VisibleScope target = visible(deleting.scope(), caller);
        Optional<CallFacts> call = facts.facts();
        ExportJobView job = transactions().inOneKeepingRefusals(() -> permitted(() -> exports.delete(target.slug(),
            target.id(), deleting.job(), call)));
        VerbName named = ExportCall.DELETE.callName();
        PlatformLog.TechnicalAddress address = PlatformLog.TechnicalAddress.of(job);
        PlatformLog.TechnicalAddress actor = PlatformLog.TechnicalAddress.of(caller);
        PlatformLog.ScopeId scope = PlatformLog.ScopeId.of(target);
        PlatformLog.deletionBegun(named, address, actor, scope);
        PlatformLog.Status interrupted = PlatformLog.Status.STORE_FAILED;
        boolean completed = false;
        try {
            if (!Boolean.TRUE.equals(permitted(() -> exports.purge(target.slug(), target.id(), job, call)))) {
                interrupted = PlatformLog.Status.DEADLINE_PASSED;
                throw new IllegalStateException("the deletion of the objects of an export job ran out of its time");
            }
            interrupted = PlatformLog.Status.ROW_FAILED;
            Optional<ExportJobView> deleted = transactions().inOne(() -> permitted(() -> exports.forget(
                target.slug(), target.id(), job, call)));
            if (deleted.isEmpty()) {
                interrupted = PlatformLog.Status.ROW_NOT_FOUND;
                throw new DocumentsException(DocumentsException.Reason.NOT_FOUND);
            }
            completed = true;
            PlatformLog.deleted(named, address, actor, scope);
            return deleted.get();
        } finally {
            if (!completed) {
                PlatformLog.deletionInterrupted(named, address, actor, scope, interrupted);
            }
        }
    }

    /**
     * Creates the folder of {@code creation} in its scope (REA-0002 S1) and
     * answers it as it stands, and whether this call created it. The change
     * runs in a transaction of its own; once it has committed, and only where
     * this call laid the row down, one attributable line is written
     * ({@link #committed}).
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public FolderDeclaration folderCreate(FolderCreation creation, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(creation.scope(), caller);
        Optional<CallFacts> call = facts.facts();
        FolderDeclaration declared = transactions().inOne(() -> permitted(() -> documents.folderCreate(
            scope.slug(), caller.subject(), creation.draft(), creation.idempotencyKey(), call)));
        if (declared.created()) {
            committed(FolderCall.CREATE, declared.folder(), caller, scope);
        }
        return declared;
    }

    /** The folder of {@code addressing} as it stands (REA-0002 S1). */
    public FolderView folderRead(FolderAddressing addressing, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(addressing.scope(), caller);
        return permitted(() -> documents.folderRead(scope.slug(), scope.id(), addressing.folder()));
    }

    /**
     * Withdraws the folder of {@code addressing} under its conflict token
     * (REA-0002 S1) and answers it as it then stands. The resolution of the
     * folder and the change run in one transaction of their own; once it has
     * committed, one attributable line is written ({@link #committed}).
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public FolderView folderWithdraw(FolderAddressing addressing, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(addressing.scope(), caller);
        Optional<CallFacts> call = facts.facts();
        FolderView withdrawn = transactions().inOne(() -> {
            permitted(() -> documents.folderRead(scope.slug(), scope.id(), addressing.folder()));
            return permitted(() -> documents.folderWithdraw(scope.slug(), caller.subject(), addressing.folder(),
                addressing.conflictToken(), call));
        });
        committed(FolderCall.WITHDRAW, withdrawn, caller, scope);
        return withdrawn;
    }

    /**
     * Restores the withdrawn folder of {@code addressing} under its conflict
     * token (REA-0002 S1) and answers it as it then stands. The resolution of
     * the folder and the change run in one transaction of their own; once it
     * has committed, one attributable line is written ({@link #committed}).
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public FolderView folderRestore(FolderAddressing addressing, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(addressing.scope(), caller);
        Optional<CallFacts> call = facts.facts();
        FolderView restored = transactions().inOne(() -> {
            permitted(() -> documents.folderRead(scope.slug(), scope.id(), addressing.folder()));
            return permitted(() -> documents.folderRestore(scope.slug(), caller.subject(), addressing.folder(),
                addressing.conflictToken(), call));
        });
        committed(FolderCall.RESTORE, restored, caller, scope);
        return restored;
    }

    /**
     * Declares the folder of {@code declaring} under its conflict token
     * (REA-0002 S1, S2) and answers it as it then stands, with its schema
     * version in force. The types and the modifiers of the declaration are
     * decided first, against the catalogue of the build and the meta-schema,
     * before the scope is looked at; the resolution of the folder and the
     * declaration run in one transaction of their own; once it has committed,
     * and only where the declaration changed something, one attributable line
     * is written, naming the number of the schema version in force.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public FolderView folderDeclare(FolderDeclaring declaring, Caller caller) {
        SchemaCompatibility.types(declaring.draft(), catalogue);
        SchemaCompatibility.modifiers(declaring.draft(), MetaSchema.current());
        ScopeDirectory.VisibleScope scope = visible(declaring.scope(), caller);
        Optional<CallFacts> call = facts.facts();
        FolderDeclared declared = transactions().inOne(() -> {
            permitted(() -> documents.folderRead(scope.slug(), scope.id(), declaring.folder()));
            return permitted(() -> documents.folderDeclare(scope.slug(), caller.subject(), declaring.folder(),
                declaring.draft(), declaring.conflictToken(), call));
        });
        if (declared.changed()) {
            FolderView folder = declared.folder();
            FolderView.Stored row = folder.stored()
                .orElseThrow(() -> new IllegalStateException("a declared folder has a row"));
            PlatformLog.declared(FolderCall.DECLARE.callName(), PlatformLog.TechnicalAddress.of(row),
                PlatformLog.TechnicalAddress.of(folder.schema()
                    .orElseThrow(() -> new IllegalStateException("a declared folder has a schema version"))),
                PlatformLog.TechnicalAddress.of(caller), PlatformLog.ScopeId.of(scope));
        }
        return declared.folder();
    }

    /**
     * The attributable line of a committed change of the folder
     * {@code folder}: the call, the technical address of its row
     * ({@code folder/<id>}), the acting subject of the verified token, the
     * scope's id and the outcome {@code committed}, the time from the format
     * (C13.3); never its selector, its title, its purpose, an idempotency key,
     * a conflict token or a request id a caller sent.
     */
    private static void committed(FolderCall named, FolderView folder, Caller caller,
                                  ScopeDirectory.VisibleScope scope) {
        FolderView.Stored row = folder.stored()
            .orElseThrow(() -> new IllegalStateException("a committed folder has a row"));
        PlatformLog.committed(named.callName(), PlatformLog.TechnicalAddress.of(row),
            PlatformLog.TechnicalAddress.of(caller), PlatformLog.ScopeId.of(scope));
    }

    /**
     * The transactions the own steps of the surface run in -- the start of an
     * export, the read of the job of a fetch, the steps of a deletion that
     * read or write the table, the changes and the declaration of a folder --; a test of the
     * order of the steps watches them.
     */
    Transactions transactions() {
        return transactions;
    }

    /** The redirect at {@code path}, where it is a former address of the scope. */
    private Optional<Moved> moved(ScopeDirectory.VisibleScope scope, DocumentPath path) {
        return permitted(() -> documents.moved(scope.slug(), scope.id(), path));
    }

    private ScopeDirectory.VisibleScope visible(String slug, Caller caller) {
        return directory.visible(caller.subject(), caller.roles(), slug)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
    }

    /**
     * The call of a gate, where the security layer admits it; its refusal of
     * the permission is the permission refusal of the contract: the caller
     * sees the scope, so it holds the read permission there, and a refused
     * call is one its read permission does not admit (C8.7,
     * {@code SCOPE_READ_ONLY}).
     */
    private static <T> T permitted(Supplier<T> call) {
        try {
            return call.get();
        } catch (ForbiddenException denied) {
            throw new DocumentsException(DocumentsException.Reason.SCOPE_READ_ONLY);
        }
    }
}
