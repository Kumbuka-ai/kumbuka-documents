/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.DocumentDraft;
import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.domain.DocumentView;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.Folders;
import ai.kumbuka.documents.domain.Page;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.SectionView;
import ai.kumbuka.documents.domain.SectionWritten;
import ai.kumbuka.documents.platform.ScopeDirectory;
import ai.kumbuka.documents.tenancy.TenantBound;
import ai.kumbuka.documents.tenancy.TenantContext;
import io.quarkus.security.ForbiddenException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.function.Supplier;

/**
 * The verb surface: the one entry of every call, from both adapters (C1.1),
 * and the place of the check order (C1.3). The adapters hand it arguments
 * whose form and grammar they have closed; it then decides, in this order, the
 * scope's visibility (an invisible scope answers {@code NOT_FOUND} whatever
 * else is wrong), the vocabulary of the scope (the folder), the permission of
 * the call -- checked by the security layer on the domain service, before its
 * body -- and the object rules the domain service holds. The transaction opens
 * on its public methods (C1.4), with the tenant bound (C19.3).
 *
 * <p>An edit and a write resolve their document, and a remove its section,
 * through the read before their own permission is checked, so that an absent
 * document or section answers {@code NOT_FOUND} to every caller who sees the
 * scope, and a reader is refused {@code SCOPE_READ_ONLY} only for an object
 * that stands (C8.7, status class 403). A query decides a
 * foreign cursor before the scope, as every refusal of a paging argument is
 * decided without knowing the scope (C1.3).
 */
@ApplicationScoped
@Transactional
@TenantBound
public class VerbSurface {

    private final DocumentService documents;
    private final ScopeDirectory directory;
    private final AnswerShape shape;
    private final TenantContext tenants;

    public VerbSurface(DocumentService documents, ScopeDirectory directory, AnswerShape shape,
                       TenantContext tenants) {
        this.documents = documents;
        this.directory = directory;
        this.shape = shape;
        this.tenants = tenants;
    }

    public Answer create(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        DocumentDraft draft = arguments.laid();
        Folders.requireDeclared(draft.folder());
        DocumentView document = permitted(() -> documents.create(scope.slug(), caller.subject(), draft,
            arguments.idempotencyKey()));
        PlatformLog.written(Verb.CREATE.name(false), PlatformLog.TechnicalAddress.of(document),
            PlatformLog.ScopeId.of(scope));
        return shape.of(document, caller);
    }

    /**
     * Reads a document, or a section where the address names one, its body
     * where the call asks for it. A folder the scope has not declared holds no
     * document, so an address in it answers {@code NOT_FOUND} as an absent
     * document does; an absent section answers the same.
     */
    public Answer read(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        if (address.section().isPresent()) {
            SectionView section = permitted(() -> documents.readSection(scope.slug(), scope.id(), address.folder(),
                address.slug(), address.section().get()));
            return shape.of(section, caller, arguments.withBody());
        }
        DocumentView document = permitted(() -> documents.read(scope.slug(), scope.id(), address.folder(),
            address.slug()));
        return shape.of(document, caller);
    }

    /** Changes the head of a document, or the order of its sections, under its conflict token. */
    public Answer edit(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        permitted(() -> documents.read(scope.slug(), scope.id(), address.folder(), address.slug()));
        DocumentView document = permitted(() -> documents.edit(scope.slug(), caller.subject(), address.folder(),
            address.slug(), arguments.conflictToken(), arguments.changed(), arguments.idempotencyKey()));
        PlatformLog.written(Verb.EDIT.name(false), PlatformLog.TechnicalAddress.of(document),
            PlatformLog.ScopeId.of(scope));
        return shape.of(document, caller);
    }

    /**
     * Writes a section: lays it down on a free address of a document that
     * stands, or writes it in place under its conflict token (REA-0001 S6, D7).
     * The document is resolved through the read first, so that an absent one
     * answers {@code NOT_FOUND} before the permission of the write.
     */
    public Written write(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        permitted(() -> documents.read(scope.slug(), scope.id(), address.folder(), address.slug()));
        SectionWritten written = permitted(() -> documents.write(scope.slug(), caller.subject(), address.folder(),
            address.slug(), arguments.section(), arguments.conflictToken(), arguments.written(),
            arguments.idempotencyKey()));
        PlatformLog.written(Verb.WRITE.name(false), PlatformLog.TechnicalAddress.of(written.section()),
            PlatformLog.ScopeId.of(scope));
        return new Written(shape.of(written.section(), caller, false), written.created());
    }

    /**
     * Removes a section from its document under the section's conflict token
     * (REA-0001 S12) and answers the document as it then stands. The section
     * is resolved through the read first, so that an absent one answers
     * {@code NOT_FOUND} before the permission of the remove.
     */
    public Answer remove(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        permitted(() -> documents.readSection(scope.slug(), scope.id(), address.folder(), address.slug(),
            arguments.section()));
        DocumentView document = permitted(() -> documents.remove(scope.slug(), caller.subject(), address.folder(),
            address.slug(), arguments.section(), arguments.conflictToken(), arguments.idempotencyKey()));
        PlatformLog.written(Verb.REMOVE.name(false), PlatformLog.TechnicalAddress.of(document),
            PlatformLog.ScopeId.of(scope));
        return shape.of(document, caller);
    }

    /**
     * One page of the document heads of a folder. A cursor handed out by
     * another listing -- another tenant, scope, folder, target, sort or
     * direction -- is refused before the scope is looked at; a scope the caller
     * does not see answers {@code NOT_FOUND}, never an empty page; a folder the
     * scope has not declared is refused as on a create.
     */
    public Listing query(Arguments arguments, Caller caller) {
        Arguments.Query listed = arguments.listed();
        PageRequest page = listed.page();
        boolean foreign = page.after().map(cursor -> !cursor.belongsTo(tenants.current(), arguments.scope(),
            listed.folder(), DocumentService.TARGET_DOCUMENT, page.sort(), page.descending())).orElse(false);
        if (foreign) {
            throw SurfaceException.offenders(RefusalCode.CURSOR_FOREIGN, List.of("after"));
        }
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        Folders.requireDeclared(listed.folder());
        Page<DocumentView> found = permitted(() -> documents.query(scope.slug(), scope.id(), listed.folder(), page));
        return new Listing(found.objects().stream().map(document -> shape.of(document, caller)).toList(),
            found.nextCursor());
    }

    private ScopeDirectory.VisibleScope visible(String slug, Caller caller) {
        return directory.visible(caller.subject(), caller.roles(), slug)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
    }

    /**
     * The call of a gate, where the security layer admits it; its refusal of
     * the permission is the permission refusal of the contract. The caller sees
     * the scope, so it holds the read permission there, and a refused call is
     * one its read permission does not admit (C8.7, {@code SCOPE_READ_ONLY}).
     */
    private static <T> T permitted(Supplier<T> call) {
        try {
            return call.get();
        } catch (ForbiddenException denied) {
            throw new DocumentsException(DocumentsException.Reason.SCOPE_READ_ONLY);
        }
    }
}
