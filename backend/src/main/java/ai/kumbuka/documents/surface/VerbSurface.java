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
import ai.kumbuka.documents.platform.ScopeDirectory;
import ai.kumbuka.documents.tenancy.TenantBound;
import io.quarkus.security.ForbiddenException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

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
 */
@ApplicationScoped
@Transactional
@TenantBound
public class VerbSurface {

    private final DocumentService documents;
    private final ScopeDirectory directory;
    private final AnswerShape shape;

    public VerbSurface(DocumentService documents, ScopeDirectory directory, AnswerShape shape) {
        this.documents = documents;
        this.directory = directory;
        this.shape = shape;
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
     * Reads a document. A folder the scope has not declared holds no document,
     * so an address in it answers {@code NOT_FOUND} as an absent document does;
     * a section address names nothing in this step and answers the same.
     */
    public Answer read(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        DocumentView document = permitted(() -> documents.read(scope.slug(), scope.id(), address.folder(),
            address.slug()));
        if (address.section().isPresent()) {
            throw new DocumentsException(DocumentsException.Reason.NOT_FOUND);
        }
        return shape.of(document, caller);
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
