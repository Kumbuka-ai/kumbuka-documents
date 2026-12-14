/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.IdempotencyRepository;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import io.quarkus.security.PermissionsAllowed;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

/**
 * The domain service of the documents, the gate of every call on them.
 *
 * <p>Each public method declares the one permission the platform's permission
 * catalogue gives its call (REA-0001 A2), over the scope it addresses, and the
 * security layer checks it before the body runs (ADR-0053, DEC-0054). The
 * object rules -- the lock and the retirement of the scope, the idempotency
 * key, the occupied address -- are decided in the body, after the permission
 * and never instead of it (C8.7, "permission before object rules"). The time
 * comes from the injected clock (C20.1).
 */
@ApplicationScoped
public class DocumentService {

    /** The permission to read the content of a scope, as the permission catalogue names it. */
    public static final String PERMISSION_READ = "documents.content.read";

    /** The permission to lay down a document in a scope. */
    public static final String PERMISSION_CREATE = "documents.document.create";

    private final DocumentRepository documents;
    private final IdempotencyRepository keys;
    private final ScopeAccessRepository scopes;
    private final Clock clock;

    public DocumentService(DocumentRepository documents, IdempotencyRepository keys, ScopeAccessRepository scopes,
                           Clock clock) {
        this.documents = documents;
        this.keys = keys;
        this.scopes = scopes;
        this.clock = clock;
    }

    /**
     * Lays down a document in {@code scope}. The lock and the retirement of the
     * scope are read now, from the platform's read contract; either refuses the
     * write. A repeated idempotency key answers the document its first call laid
     * down while that document stands (C10.4); an occupied address is refused
     * and never numbered, and keeps answering its first document (DEC-0013).
     *
     * <p>Two creates at the same moment are serialised, not raced: the key is
     * read under its lock and the address under its own, always in this order,
     * so the second call reads what the first committed and is answered as a
     * repeat, as {@code IDEMPOTENCY_KEY_REUSED} or as {@code ADDRESS_OCCUPIED},
     * never with a broken constraint.
     *
     * @param scope          the slug of the scope, as the call addresses it
     * @param caller         the acting subject, to whom an idempotency key belongs
     * @param draft          what the call lays down
     * @param idempotencyKey the idempotency key, where the call sends one
     */
    @PermissionsAllowed(value = PERMISSION_CREATE, permission = ScopePermission.class, params = "scope")
    public DocumentView create(String scope, String caller, DocumentDraft draft, Optional<String> idempotencyKey) {
        Scope target = writable(scope, caller);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String fingerprint = draft.fingerprint(scope);
        if (idempotencyKey.isPresent()) {
            keys.lockKeyUse(caller, idempotencyKey.get());
            keys.removeExpired(caller, now.minus(IdempotencyKey.HELD));
            Optional<IdempotencyKey> spent = keys.spent(caller, idempotencyKey.get());
            if (spent.isPresent()) {
                if (!spent.get().fingerprint().equals(fingerprint)) {
                    throw new DocumentsException(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED);
                }
                return documents.find(spent.get().scopeId(), spent.get().objectId())
                    .map(first -> DocumentView.of(scope, first))
                    .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED));
            }
        }
        documents.lockAddress(target.id(), draft.folder(), draft.slug());
        Optional<Document> occupant = documents.find(target.id(), draft.folder(), draft.slug());
        if (occupant.isPresent()) {
            throw DocumentsException.occupied(DocumentView.of(scope, occupant.get()));
        }
        Document document = documents.insert(new Document(UUID.randomUUID(), target.id(), draft, now));
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            document.id(), now)));
        return DocumentView.of(scope, document);
    }

    /**
     * The document at {@code folder}/{@code slug} of {@code scope}.
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param folder  the folder
     * @param slug    the slug
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public DocumentView read(String scope, UUID scopeId, String folder, String slug) {
        return documents.find(scopeId, folder, slug).map(document -> DocumentView.of(scope, document))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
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
