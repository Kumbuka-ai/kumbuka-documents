/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.AttachmentService;
import ai.kumbuka.documents.domain.AttachmentUpload;
import ai.kumbuka.documents.domain.CallFacts;
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.domain.DocumentView;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.Moved;
import ai.kumbuka.documents.domain.SectionView;
import ai.kumbuka.documents.domain.Uploaded;
import ai.kumbuka.documents.platform.CallFactsSource;
import ai.kumbuka.documents.platform.ScopeDirectory;
import ai.kumbuka.documents.tenancy.TenantBound;
import io.quarkus.security.ForbiddenException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The administration surface of the lifecycle (C1.6, REA-0001 S10, S12, D10):
 * the second entry class beside {@link VerbSurface}, reached by the REST
 * adapter alone and never by the MCP adapter (C3.5, C4.8). Its four calls --
 * restore a document from the trash, lift the protection of a section, empty
 * the trash of a list of documents, upload an object into the attachment
 * store of a scope -- are no verbs, and none of them is declared, listed as a
 * tool or named under {@code next} (C5.7).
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

    public AdministrationSurface(DocumentService documents, ScopeDirectory directory, AnswerShape shape,
                                 CallFactsSource facts, AttachmentService attachments) {
        this.documents = documents;
        this.directory = directory;
        this.shape = shape;
        this.facts = facts;
        this.attachments = attachments;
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
