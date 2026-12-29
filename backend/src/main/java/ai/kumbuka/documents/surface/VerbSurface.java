/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.AttachmentKind;
import ai.kumbuka.documents.domain.AttachmentService;
import ai.kumbuka.documents.domain.AttachmentView;
import ai.kumbuka.documents.domain.DeclaredTag;
import ai.kumbuka.documents.domain.Derived;
import ai.kumbuka.documents.domain.Digest;
import ai.kumbuka.documents.domain.DigestCursor;
import ai.kumbuka.documents.domain.DigestRequest;
import ai.kumbuka.documents.domain.DocumentDraft;
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.domain.DocumentHit;
import ai.kumbuka.documents.domain.DocumentRaised;
import ai.kumbuka.documents.domain.DocumentView;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.EdgeCursor;
import ai.kumbuka.documents.domain.EdgePage;
import ai.kumbuka.documents.domain.EdgeRequest;
import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.Folders;
import ai.kumbuka.documents.domain.Moved;
import ai.kumbuka.documents.domain.Outline;
import ai.kumbuka.documents.domain.OutlineCursor;
import ai.kumbuka.documents.domain.OutlineRequest;
import ai.kumbuka.documents.domain.PageCursor;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.SectionView;
import ai.kumbuka.documents.domain.QueryModel;
import ai.kumbuka.documents.domain.SectionHit;
import ai.kumbuka.documents.domain.Selection;
import ai.kumbuka.documents.domain.SectionWritten;
import ai.kumbuka.documents.domain.Tagged;
import ai.kumbuka.documents.platform.ScopeDirectory;
import ai.kumbuka.documents.tenancy.TenantBound;
import ai.kumbuka.documents.tenancy.TenantContext;
import io.quarkus.security.ForbiddenException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;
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
 * <p>An edit, a raise, a write and a trash resolve their document, a remove, a
 * curate and a protect their section, and a tag attach, a tag detach and a derive their
 * document or section, under the read permission before their own
 * permission is checked ({@code DocumentService.resolve}, which reads the
 * row of the object alone, no value and no schema version), so that an absent
 * document or section answers {@code NOT_FOUND} to every caller who sees the
 * scope, and a reader is refused {@code SCOPE_READ_ONLY} only for an object
 * that stands (C8.7, status class 403). A query decides a foreign cursor
 * before the scope, as every refusal of a paging argument is decided without
 * knowing the scope (C1.3); a read of the outline or the full document does
 * the same for every binding of its cursor but the identity of the document,
 * which only the resolution of the document shows, and a digest for every
 * binding of its cursor.
 *
 * <p>A read on a former address -- no object stands there and a redirect of
 * the scope holds it -- answers the redirect, whatever the read asks for,
 * where the read of the object would answer {@code NOT_FOUND}, after the
 * scope's visibility and the form of every argument (REA-0001 A1). An edit, a
 * raise, a write, a remove, a curate, a protect, a trash, a tag attach, a tag
 * detach and a derive on a former address pass
 * the resolution under the read permission, and the domain service refuses them with
 * {@code ADDRESS_MOVED} where it would refuse an absent object, after the
 * permission and the lock of the scope.
 *
 * <p>A tag attach and a tag detach decide the vocabulary of the scope between
 * the scope's visibility and the resolution of the object (C1.3): a token the
 * scope does not declare is {@code VALUE_UNDECLARED}, and a withdrawn one on an
 * attach {@code VALUE_WITHDRAWN}, whether the object stands or not, and before
 * the permission of the call. Then the object is resolved under the read permission,
 * as for a protect or a trash, and the domain service decides the permission,
 * the lock of the scope, the object under its lock and its state.
 *
 * <p>A derive takes the check order of a tag attach without its vocabulary
 * (C1.3): the scope's visibility; the object resolved under the read permission, a
 * former address passing through; then the domain service, which decides the
 * permission, the lock of the scope, the object under its lock and its state,
 * and the input version against the version of the object.
 */
@ApplicationScoped
@Transactional
@TenantBound
public class VerbSurface {

    private final DocumentService documents;
    private final ScopeDirectory directory;
    private final AnswerShape shape;
    private final TenantContext tenants;
    private final AttachmentService attachments;
    private final Transactions transactions = new Transactions();

    public VerbSurface(DocumentService documents, ScopeDirectory directory, AnswerShape shape,
                       TenantContext tenants, AttachmentService attachments) {
        this.documents = documents;
        this.directory = directory;
        this.shape = shape;
        this.tenants = tenants;
        this.attachments = attachments;
    }

    /**
     * The object of {@code kind} and digest {@code sha256} in the attachment
     * store of the scope named {@code scope}, for its delivery (REA-0001 S11,
     * D10): no verb, never declared and never a tool, reached by the REST
     * adapter's route outside {@code /api} alone. A scope the caller does not
     * see, a caller without {@code documents.content.read} there, an absent
     * bucket and an absent object all answer {@code NOT_FOUND}, so that the
     * route tells nothing of a scope it does not admit. The permission is
     * checked by the security layer on the attachment store's gate, the
     * existence by one metadata request to the store. It opens no
     * transaction; the scope is read in a transaction of its own.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public AttachmentView deliver(String scope, AttachmentKind kind, String sha256, Caller caller) {
        ScopeDirectory.VisibleScope target = visible(scope, caller);
        try {
            return attachments.locate(target.slug(), target.id(), kind, sha256)
                .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        } catch (ForbiddenException denied) {
            throw new DocumentsException(DocumentsException.Reason.NOT_FOUND);
        }
    }

    /**
     * Lays down a document, in the check order of C1.3: the scope's
     * visibility; the folder against the vocabulary of the scope, a folder it
     * has not declared {@code SELECTOR_UNDECLARED} and a withdrawn one
     * {@code SELECTOR_WITHDRAWN} (REA-0002 S1), both before the permission, so
     * that a reader learns them too; then the domain service, which decides
     * the permission, the lock of the scope, the idempotency key, the folder
     * again under the lock of its row, the address, and the values of the
     * declared fields against the schema version in force of the folder.
     * The form of {@code values} -- an object of at most 200 fields, a list
     * of at most 1000 elements -- has been decided by the adapter before the
     * scope's visibility.
     */
    public Answer create(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        DocumentDraft draft = arguments.laid();
        permitted(() -> documents.selector(scope.slug(), scope.id(), draft.folder(), Folders.Use.CREATE));
        DocumentView document = permitted(() -> documents.create(scope.slug(), caller.subject(), draft,
            arguments.idempotencyKey()));
        PlatformLog.written(Verb.CREATE.name(false), PlatformLog.TechnicalAddress.of(document),
            PlatformLog.ScopeId.of(scope));
        return shape.of(document, caller);
    }

    /**
     * Reads a document, or a section where the address names one, its body
     * where the call asks for it, or a page of the outline or the full
     * document of a document where the call asks for one of the two. A
     * folder the scope has not declared holds no document, so an address in it
     * answers {@code NOT_FOUND} as an absent document does; an absent section
     * answers the same. The edges of a document or a section are read where
     * the call asks for them.
     */
    public Answer read(Arguments arguments, Caller caller) {
        if (arguments.paged().isPresent()) {
            return view(arguments, arguments.paged().get(), caller);
        }
        if (arguments.refs().isPresent()) {
            return refs(arguments, arguments.refs().get(), caller);
        }
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        Optional<Moved> moved = moved(scope, address);
        if (moved.isPresent()) {
            return shape.of(moved.get(), caller);
        }
        if (address.section().isPresent()) {
            SectionView section = permitted(() -> documents.readSection(scope.slug(), scope.id(), address.folder(),
                address.slug(), address.section().get()));
            return shape.of(section, caller, arguments.withBody());
        }
        DocumentView document = permitted(() -> documents.read(scope.slug(), scope.id(), address.folder(),
            address.slug()));
        return shape.of(document, caller);
    }

    /**
     * Reads one page of the outline or of the full document of a document
     * (REA-0001 S8). A cursor a query, a digest or a read of the edges handed
     * out, or one handed out for another tenant, scope, folder, document
     * address or view, is refused with
     * {@code CURSOR_FOREIGN} before the scope is looked at, where a query
     * decides its own (C1.3); one handed out for another document at the same
     * address, and one whose conflict token is stale, are decided by the
     * domain service once the document is resolved.
     */
    private Answer view(Arguments arguments, Arguments.Paged view, Caller caller) {
        AddressParser.Address address = arguments.target();
        Optional<OutlineCursor> cursor = view.after().map(after -> switch (after) {
            case Arguments.OwnCursor(OutlineCursor own) -> own;
            case Arguments.QueryCursor() -> throw foreignCursor();
        });
        if (cursor.isPresent() && !cursor.get().belongsTo(tenants.current(), arguments.scope(), address.folder(),
                address.slug(), view.projection())) {
            throw foreignCursor();
        }
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        Optional<Moved> moved = moved(scope, address);
        if (moved.isPresent()) {
            return shape.of(moved.get(), caller);
        }
        Outline outline = permitted(() -> documents.outline(scope.slug(), scope.id(), address.folder(),
            address.slug(), new OutlineRequest(view.projection(), cursor)));
        return shape.of(outline, caller);
    }

    /**
     * Reads one page of the edges of a document or a section (REA-0001 S8).
     * A cursor of another view or of another call, and one handed out for another
     * tenant, scope, folder, document address or section, is refused with
     * {@code CURSOR_FOREIGN} before the scope is looked at (C1.3); one handed
     * out for another document at the same address is decided by the domain
     * service once the document is resolved.
     */
    private Answer refs(Arguments arguments, Arguments.Refs refs, Caller caller) {
        AddressParser.Address address = arguments.target();
        Optional<EdgeCursor> cursor = refs.after().map(after -> switch (after) {
            case Arguments.EdgesCursor(EdgeCursor own) -> own;
            case Arguments.OtherCursor() -> throw foreignCursor();
        });
        if (cursor.isPresent() && !cursor.get().belongsTo(tenants.current(), arguments.scope(), address.folder(),
                address.slug(), address.section())) {
            throw foreignCursor();
        }
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        Optional<Moved> moved = moved(scope, address);
        if (moved.isPresent()) {
            return shape.of(moved.get(), caller);
        }
        EdgePage page = permitted(() -> documents.refs(scope.slug(), scope.id(), new EdgeRequest(address.folder(),
            address.slug(), address.section(), address.toString(), cursor)));
        return shape.of(page, caller);
    }

    /**
     * Changes the head of a document, the order of its sections or the values
     * of its declared fields, under its conflict token; the values are
     * checked against the schema version the document carries, by the
     * domain service once the token is compared.
     */
    public Answer edit(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        if (moved(scope, address).isEmpty()) {
            resolved(scope, address, Optional.empty());
        }
        DocumentView document = permitted(() -> documents.edit(scope.slug(), caller.subject(), address.folder(),
            address.slug(), arguments.conflictToken(), arguments.changed(), arguments.idempotencyKey()));
        PlatformLog.written(Verb.EDIT.name(false), PlatformLog.TechnicalAddress.of(document),
            PlatformLog.ScopeId.of(scope));
        return shape.of(document, caller);
    }

    /**
     * Raises a document to the schema version in force of its folder under
     * its conflict token, with the values the call sends (REA-0002 S4, A3),
     * and answers it as it then stands. The document is resolved first, as
     * for an edit, so that an absent one answers {@code NOT_FOUND} before the
     * permission of the raise; the domain service decides the permission --
     * {@code documents.document.edit}, which the act implies --, the lock of
     * the scope, the token, the state of the document and of its folder, and
     * the values against the version in force.
     *
     * <p>The call runs in a transaction of its own, as the declaration of a
     * folder does: a raise changes the rules every later write of the
     * document is held to, so once that transaction has committed, and only
     * where the call raised the document, one attributable line is written
     * ({@link PlatformLog#raised}): the call, the technical address of the
     * document, the schema version it carried before and carries now, the
     * acting subject and the scope's id. A raise that is refused rolls back
     * and writes no line; the repetition of an idempotency key, which raises
     * nothing, writes none either.
     */
    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public Answer raise(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        DocumentRaised raised = transactions.inOne(() -> {
            if (moved(scope, address).isEmpty()) {
                resolved(scope, address, Optional.empty());
            }
            return permitted(() -> documents.raise(scope.slug(), caller.subject(), address.folder(), address.slug(),
                arguments.conflictToken(), arguments.raised(), arguments.idempotencyKey()));
        });
        raised.transition().ifPresent(transition -> PlatformLog.raised(Verb.RAISE.name(false),
            PlatformLog.TechnicalAddress.of(raised.document()),
            PlatformLog.TechnicalAddress.before(transition), PlatformLog.TechnicalAddress.after(transition),
            PlatformLog.TechnicalAddress.of(caller), PlatformLog.ScopeId.of(scope)));
        return shape.of(raised.document(), caller);
    }

    /**
     * Writes a section: lays it down on a free address of a document that
     * stands, or writes it in place under its conflict token (REA-0001 S6, D7),
     * with the values of its declared fields where the call sends them,
     * checked by the domain service against the schema version the document
     * carries (REA-0002 S3). The document is resolved under the read permission first,
     * so that an absent one answers {@code NOT_FOUND} before the permission of
     * the write.
     */
    public Written write(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        if (moved(scope, new DocumentPath(address.folder(), address.slug(), Optional.of(arguments.section())))
                .isEmpty()) {
            resolved(scope, address, Optional.empty());
        }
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
     * is resolved under the read permission first, so that an absent one answers
     * {@code NOT_FOUND} before the permission of the remove.
     */
    public Answer remove(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        resolvedSection(scope, address, arguments.section());
        DocumentView document = permitted(() -> documents.remove(scope.slug(), caller.subject(), address.folder(),
            address.slug(), arguments.section(), arguments.conflictToken(), arguments.idempotencyKey()));
        PlatformLog.written(Verb.REMOVE.name(false), PlatformLog.TechnicalAddress.of(document),
            PlatformLog.ScopeId.of(scope));
        return shape.of(document, caller);
    }

    /**
     * Curates a section under its conflict token (REA-0001 S10) and answers it
     * as it then stands, its availability computed at the time of the call.
     * The section is resolved under the read permission first, so that an absent one
     * answers {@code NOT_FOUND} before the permission of the curate.
     */
    public Answer curate(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        resolvedSection(scope, address, arguments.section());
        SectionView section = permitted(() -> documents.curate(scope.slug(), caller.subject(), address.folder(),
            address.slug(), arguments.section(), arguments.conflictToken(), arguments.curated(),
            arguments.idempotencyKey()));
        PlatformLog.written(Verb.CURATE.name(false), PlatformLog.TechnicalAddress.of(section),
            PlatformLog.ScopeId.of(scope));
        return shape.of(section, caller, false);
    }

    /**
     * Protects a section under its conflict token (REA-0001 S10) and answers
     * it as it then stands. The section is resolved under the read permission first,
     * as for a curate.
     */
    public Answer protect(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        resolvedSection(scope, address, arguments.section());
        SectionView section = permitted(() -> documents.protect(scope.slug(), caller.subject(), address.folder(),
            address.slug(), arguments.section(), arguments.conflictToken(), arguments.idempotencyKey()));
        PlatformLog.written(Verb.PROTECT.name(false), PlatformLog.TechnicalAddress.of(section),
            PlatformLog.ScopeId.of(scope));
        return shape.of(section, caller, false);
    }

    /**
     * Moves a document into the trash under its conflict token (REA-0001 S10)
     * and answers it as it then stands. The document is resolved through the
     * read first, so that an absent one answers {@code NOT_FOUND} before the
     * permission of the trash.
     */
    public Answer trash(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        if (moved(scope, address).isEmpty()) {
            resolved(scope, address, Optional.empty());
        }
        DocumentView document = permitted(() -> documents.trash(scope.slug(), caller.subject(), address.folder(),
            address.slug(), arguments.conflictToken(), arguments.idempotencyKey()));
        PlatformLog.written(Verb.TRASH.name(false), PlatformLog.TechnicalAddress.of(document),
            PlatformLog.ScopeId.of(scope));
        return shape.of(document, caller);
    }

    /**
     * Attaches a tag of the scope's vocabulary to a document or a section
     * (ADR-0054) and answers the object as it then stands, as a read with
     * {@code include=meta} shows it but for its machine-maintained fields,
     * which the answer of a derive and a read alone carry.
     */
    public Answer tagAttach(Arguments arguments, Caller caller) {
        return tagged(Verb.TAG_ATTACH, DeclaredTag.Use.ATTACH, arguments, caller);
    }

    /**
     * Detaches a tag from a document or a section (ADR-0054) and answers the
     * object as it then stands, as a read with {@code include=meta} shows it
     * but for its machine-maintained fields.
     */
    public Answer tagDetach(Arguments arguments, Caller caller) {
        return tagged(Verb.TAG_DETACH, DeclaredTag.Use.DETACH, arguments, caller);
    }

    /**
     * A tag attach or a tag detach, in the check order of the two (C1.3): the
     * scope's visibility; the vocabulary of the scope; the object resolved
     * under the read permission, a former address passing through; then the domain
     * service, which checks the permission before anything else.
     */
    private Answer tagged(Verb verb, DeclaredTag.Use use, Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        DeclaredTag tag = permitted(() -> documents.vocabulary(scope.slug(), scope.id(), arguments.token(), use));
        AddressParser.Address address = arguments.target();
        if (address.section().isPresent()) {
            resolvedSection(scope, address, address.section().get());
        } else if (moved(scope, address).isEmpty()) {
            resolved(scope, address, Optional.empty());
        }
        Tagged tagged = permitted(() -> use == DeclaredTag.Use.ATTACH
            ? documents.tagAttach(scope.slug(), caller.subject(), address.folder(), address.slug(),
                address.section(), tag)
            : documents.tagDetach(scope.slug(), caller.subject(), address.folder(), address.slug(),
                address.section(), tag));
        return switch (tagged) {
            case DocumentView document -> {
                PlatformLog.written(verb.name(false), PlatformLog.TechnicalAddress.of(document),
                    PlatformLog.ScopeId.of(scope));
                yield shape.of(document, caller);
            }
            case SectionView section -> {
                PlatformLog.written(verb.name(false), PlatformLog.TechnicalAddress.of(section),
                    PlatformLog.ScopeId.of(scope));
                yield shape.of(section, caller, false);
            }
        };
    }

    /**
     * Writes the machine-maintained fields of a document or a section (REA-0001
     * A2) and answers the object as it then stands, as a read with
     * {@code include=meta} shows it, its machine fields among its fields.
     */
    public Answer derive(Arguments arguments, Caller caller) {
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        AddressParser.Address address = arguments.target();
        if (address.section().isPresent()) {
            resolvedSection(scope, address, address.section().get());
        } else if (moved(scope, address).isEmpty()) {
            resolved(scope, address, Optional.empty());
        }
        Derived derived = permitted(() -> documents.derive(scope.slug(), caller.subject(), address.folder(),
            address.slug(), address.section(), arguments.derived()));
        return switch (derived) {
            case DocumentView document -> {
                PlatformLog.written(Verb.DERIVE.name(false), PlatformLog.TechnicalAddress.of(document),
                    PlatformLog.ScopeId.of(scope));
                yield shape.of(document, caller);
            }
            case SectionView section -> {
                PlatformLog.written(Verb.DERIVE.name(false), PlatformLog.TechnicalAddress.of(section),
                    PlatformLog.ScopeId.of(scope));
                yield shape.of(section, caller, false);
            }
        };
    }

    /**
     * Resolves the section a call on a section names under the read permission, where
     * its address is no former address: an absent section answers
     * {@code NOT_FOUND} to every caller who sees the scope (C8.7).
     */
    private void resolvedSection(ScopeDirectory.VisibleScope scope, AddressParser.Address address, String section) {
        if (moved(scope, new DocumentPath(address.folder(), address.slug(), Optional.of(section))).isEmpty()) {
            resolved(scope, address, Optional.of(section));
        }
    }

    /**
     * Resolves the document of {@code address}, and with {@code section} its
     * section, through the read permission and nothing more
     * ({@link DocumentService#resolve}): an absent object answers
     * {@code NOT_FOUND} to every caller who sees the scope, before the
     * permission of the call (C8.7). It reads no value and no schema version;
     * the answer of the call shows what the call reads under its lock.
     */
    private void resolved(ScopeDirectory.VisibleScope scope, AddressParser.Address address,
                          Optional<String> section) {
        permitted(() -> {
            documents.resolve(scope.slug(), scope.id(), address.folder(), address.slug(), section);
            return Boolean.TRUE;
        });
    }

    /**
     * One page of the document heads of a folder, or of every folder of the
     * scope ({@code *}), that the filter takes, or, with the target
     * {@code section}, of the sections of their documents, in the check order
     * of C1.3: the form of the arguments -- the target, the grammar and the
     * bounds of the filter, the type of {@code count}, the form of
     * {@code select} and of {@code expand}, the form of the cursor -- is
     * closed by the adapter; a cursor handed out by another listing --
     * another tenant, scope, folder or {@code *}, target, sort, direction or
     * filter, never another selection or expansion --
     * is refused before the scope is looked at, as every refusal of a paging
     * argument is decided without knowing the scope; a scope the caller does
     * not see answers {@code NOT_FOUND}, never an empty page; a folder the
     * scope has not declared is refused as on a create, and a withdrawn one
     * is listed, since its documents stay readable; then the domain
     * service resolves the fields of the filter against the model of the
     * target ({@code PREDICATE_UNKNOWN}, the operators, the literal types),
     * holds {@code count} against the fields that name a person, asks the
     * read filter whether the caller may filter by each declared field the
     * filter names, resolves the
     * names of {@code select} against the members of the target and then the
     * names of {@code expand} against the relations, the names of the
     * selection of each relation against the members of both targets and the
     * expression of the filter of each relation against both types, and
     * reads. The fields, the members and the relations are resolved after
     * the scope's visibility because the declared fields of a filter under
     * {@code values/} depend on the folder (REA-0002): the domain service
     * reads them from the folder of the scope and reads such a filter again
     * against them. The cursor is checked before the scope with the
     * fingerprint the form of the arguments computed, which for such a filter
     * is that of a fixed prefix and its text as sent.
     */
    public Listing query(Arguments arguments, Caller caller) {
        Arguments.Query listed = arguments.listed();
        PageRequest page = listed.page();
        String fingerprint = listed.filter().map(Filter::fingerprint).orElse(PageCursor.UNFILTERED);
        boolean foreign = page.after().map(cursor -> !cursor.belongsTo(tenants.current(), arguments.scope(),
            listed.folder(), listed.target().value(), page.sort(), page.descending(), fingerprint))
            .orElse(false);
        if (foreign) {
            throw foreignCursor();
        }
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        Optional<String> folder = listed.everyFolder() ? Optional.empty()
            : Optional.of(permitted(() -> documents.selector(scope.slug(), scope.id(), listed.folder(),
                Folders.Use.LIST)));
        if (listed.target() == QueryModel.Target.SECTION) {
            Selection<SectionHit> found = permitted(() -> documents.querySections(scope.slug(), scope.id(), folder,
                page, listed.filter(), listed.count(), listed.select(), listed.expand(),
                AddressParser.prefix(scope.slug())));
            return new Listing(found.page().objects().stream().map(section -> shape.of(section, caller)).toList(),
                found.page().nextCursor(), found.count());
        }
        Selection<DocumentHit> found = permitted(() -> documents.query(scope.slug(), scope.id(), folder, page,
            listed.filter(), listed.count(), listed.select(), listed.expand(), AddressParser.prefix(scope.slug())));
        return new Listing(found.page().objects().stream().map(document -> shape.of(document, caller)).toList(),
            found.page().nextCursor(), found.count());
    }

    /**
     * One page of the catalogue of a scope (REA-0001 S8), in the check order
     * of C1.3: a cursor another call handed out, or
     * one handed out for another tenant or scope, is refused with
     * {@code CURSOR_FOREIGN} before the scope is looked at; a scope the caller
     * does not see answers {@code NOT_FOUND}; the domain service checks the
     * read permission before its body. A locked or a retired scope is read as
     * any other, as a query reads it.
     */
    public Catalogue digest(Arguments arguments, Caller caller) {
        Arguments.Catalogued catalogued = arguments.digested();
        Optional<DigestCursor> cursor = catalogued.after().map(after -> switch (after) {
            case Arguments.CatalogueCursor(DigestCursor own) -> own;
            case Arguments.ForeignCursor() -> throw foreignCursor();
        });
        if (cursor.isPresent() && !cursor.get().belongsTo(tenants.current(), arguments.scope())) {
            throw foreignCursor();
        }
        ScopeDirectory.VisibleScope scope = visible(arguments.scope(), caller);
        Digest digest = permitted(() -> documents.digest(scope.slug(), scope.id(),
            new DigestRequest(catalogued.size(), cursor)));
        return shape.of(digest, caller);
    }

    /** The redirect at the address of the call, where it is a former address of the scope. */
    private Optional<Moved> moved(ScopeDirectory.VisibleScope scope, AddressParser.Address address) {
        return moved(scope, new DocumentPath(address.folder(), address.slug(), address.section()));
    }

    private Optional<Moved> moved(ScopeDirectory.VisibleScope scope, DocumentPath path) {
        return permitted(() -> documents.moved(scope.slug(), scope.id(), path));
    }

    private static SurfaceException foreignCursor() {
        return SurfaceException.offenders(RefusalCode.CURSOR_FOREIGN, List.of("after"));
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
