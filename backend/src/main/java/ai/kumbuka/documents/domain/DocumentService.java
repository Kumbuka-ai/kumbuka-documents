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
import ai.kumbuka.documents.tenancy.TenantContext;
import io.quarkus.security.PermissionsAllowed;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The domain service of the documents, the gate of every call on them.
 *
 * <p>Each public method declares the one permission the platform's permission
 * catalogue gives its call (REA-0001 A2), over the scope it addresses, and the
 * security layer checks it before the body runs (ADR-0053, DEC-0054). The
 * object rules -- the lock and the retirement of the scope, the idempotency
 * key, the occupied address, the conflict token -- are decided in the body,
 * after the permission and never instead of it (C8.7, "permission before object
 * rules"). The time comes from the injected clock (C20.1).
 */
@ApplicationScoped
public class DocumentService {

    /** The permission to read the content of a scope, as the permission catalogue names it. */
    public static final String PERMISSION_READ = "documents.content.read";

    /** The permission to lay down a document in a scope. */
    public static final String PERMISSION_CREATE = "documents.document.create";

    /** The permission to change the head of a document: its title, its purpose and its summary. */
    public static final String PERMISSION_EDIT = "documents.document.edit";

    /** The one kind of object a listing of this step lists; sections come with the sections (REA-0001 S8). */
    public static final String TARGET_DOCUMENT = "document";

    private final DocumentRepository documents;
    private final IdempotencyRepository keys;
    private final ScopeAccessRepository scopes;
    private final TenantContext tenants;
    private final Clock clock;

    public DocumentService(DocumentRepository documents, IdempotencyRepository keys, ScopeAccessRepository scopes,
                           TenantContext tenants, Clock clock) {
        this.documents = documents;
        this.keys = keys;
        this.scopes = scopes;
        this.tenants = tenants;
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
        Instant now = now();
        String fingerprint = draft.fingerprint(scope);
        if (idempotencyKey.isPresent()) {
            Optional<DocumentView> repeated = repeated(scope, caller, idempotencyKey.get(), fingerprint, now);
            if (repeated.isPresent()) {
                return repeated.get();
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
     * Changes the head of the document at {@code folder}/{@code slug} of
     * {@code scope} under its conflict token (REA-0001 S6, ADR-0017). The lock
     * and the retirement of the scope are read now, as for a create. The
     * document is locked and read again under the lock before its token is
     * compared (C10.2, C11.1), so that of two writers with one token exactly one
     * changes it and the other is answered {@code CONFLICT_TOKEN_STALE} with the
     * document as it then stands. An edit whose every field equals what stands
     * moves nothing, neither the version nor the time nor the token; an
     * effective one raises the version and sets the time and the token to
     * {@code max(now, token + 1 µs)} (C10.1).
     *
     * <p>A repeated idempotency key with the same arguments answers the
     * document its first call changed, as it now stands, and changes nothing a
     * second time, whatever token it presents; with other arguments, or where
     * the document is gone, it is refused with {@code IDEMPOTENCY_KEY_REUSED}
     * (C10.4).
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
        Document document = documents.lock(target.id(), folder, slug)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        DocumentView standing = DocumentView.of(scope, document);
        if (!standing.token().equals(token)) {
            throw DocumentsException.stale(standing);
        }
        Instant next = standing.conflictToken().plus(1, ChronoUnit.MICROS);
        if (document.change(edit, now.isAfter(next) ? now : next)) {
            documents.save(document);
        }
        idempotencyKey.ifPresent(key -> keys.spend(new IdempotencyKey(target.id(), caller, key, fingerprint,
            document.id(), now)));
        return DocumentView.of(scope, document);
    }

    /**
     * One page of the documents of {@code folder} of {@code scope}, by keyset
     * on the sort asked for (ADR-0049): at most {@code request.size()} heads,
     * and the cursor of the next page where one more stands, bound to this
     * listing (C9.1).
     *
     * @param scope   the slug of the scope, as the call addresses it
     * @param scopeId the technical identity of that scope, as the directory resolved it
     * @param folder  the folder listed
     * @param request the page asked for
     */
    @PermissionsAllowed(value = PERMISSION_READ, permission = ScopePermission.class, params = "scope")
    public Page<DocumentView> query(String scope, UUID scopeId, String folder, PageRequest request) {
        List<Document> found = documents.page(scopeId, folder, request);
        List<DocumentView> page = found.stream().limit(request.size()).map(document -> DocumentView.of(scope,
            document)).toList();
        Optional<String> next = Optional.empty();
        if (found.size() > request.size()) {
            DocumentView last = page.get(page.size() - 1);
            next = Optional.of(new PageCursor(tenants.current(), scope, folder, TARGET_DOCUMENT, request.sort(),
                request.descending(), last.createdAt(), last.slug()).write());
        }
        return new Page<>(page, next);
    }

    /**
     * The answer of a repeated idempotency key, read under the key's lock: the
     * document its first call laid down or changed, as it stands; empty where
     * the key is fresh. Other arguments under the key, or a document that
     * is gone, are refused (C10.4).
     */
    private Optional<DocumentView> repeated(String scope, String caller, String key, String fingerprint,
                                            Instant now) {
        keys.lockKeyUse(caller, key);
        keys.removeExpired(caller, now.minus(IdempotencyKey.HELD));
        Optional<IdempotencyKey> spent = keys.spent(caller, key);
        if (spent.isEmpty()) {
            return Optional.empty();
        }
        if (!spent.get().fingerprint().equals(fingerprint)) {
            throw new DocumentsException(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED);
        }
        return Optional.of(documents.find(spent.get().scopeId(), spent.get().objectId())
            .map(first -> DocumentView.of(scope, first))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.IDEMPOTENCY_KEY_REUSED)));
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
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
