/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.Choice;
import ai.kumbuka.documents.domain.Derivation;
import ai.kumbuka.documents.domain.DigestCursor;
import ai.kumbuka.documents.domain.DocumentDraft;
import ai.kumbuka.documents.domain.DocumentEdit;
import ai.kumbuka.documents.domain.EdgeCursor;
import ai.kumbuka.documents.domain.Expand;
import ai.kumbuka.documents.domain.Filter;
import ai.kumbuka.documents.domain.Folders;
import ai.kumbuka.documents.domain.OutlineCursor;
import ai.kumbuka.documents.domain.PageRequest;
import ai.kumbuka.documents.domain.QueryModel;
import ai.kumbuka.documents.domain.Projection;
import ai.kumbuka.documents.domain.SectionCuration;
import ai.kumbuka.documents.domain.SectionWrite;
import ai.kumbuka.documents.domain.SentValues;

import java.util.Optional;

/**
 * The arguments of a call, closed against the declaration and in their
 * declared form: what the adapters hand the verb surface once the form checks
 * have passed (C1.2).
 *
 * @param scope          the slug of the scope the call addresses
 * @param address        the address of the document or the section, for a read, an edit, a write and a remove
 * @param draft          what a create lays down
 * @param edit           what an edit changes; for a raise, the values it sends, held as an edit of them alone
 * @param write          what a write writes
 * @param withBody       whether a read of a section reads its body ({@code include=body})
 * @param conflictToken  the conflict token an edit, a write, a remove, a curate, a protect or a trash presents,
 *                       where it sends one (C10.3)
 * @param idempotencyKey the idempotency key, where a writing call sends one (C10.4)
 * @param listing        what a query lists
 * @param paged          the view of a whole document a read asks for ({@code include=outline} or
 *                       {@code fulldocument}), and its cursor
 * @param refs           the edges of a document or a section a read asks for ({@code include=refs}), and the
 *                       cursor sent with them
 * @param curation       what a curate sets
 * @param tag            the token a tag attach or a tag detach names, in its form (ADR-0054 C18)
 * @param catalogued     the page of the catalogue a digest reads, and its cursor
 * @param derivation     what a derive writes: the fields, their values and the provenance the caller states
 */
public record Arguments(String scope, Optional<AddressParser.Address> address, Optional<DocumentDraft> draft,
                        Optional<DocumentEdit> edit, Optional<SectionWrite> write, boolean withBody,
                        Optional<String> conflictToken, Optional<String> idempotencyKey,
                        Optional<Query> listing, Optional<Paged> paged, Optional<Refs> refs,
                        Optional<SectionCuration> curation, Optional<String> tag, Optional<Catalogued> catalogued,
                        Optional<Derivation> derivation) {

    /**
     * The edges a read asks for ({@code include=refs}), and the cursor of the
     * page before where the call sends one.
     *
     * @param after the cursor, in the form it was read in
     */
    public record Refs(Optional<RefsAfter> after) {
    }

    /**
     * The cursor a read of the edges sends, as its form reads it: a cursor of
     * the edges, or a cursor another read, a query or a digest handed out,
     * which the verb surface refuses as {@code CURSOR_FOREIGN} (C1.3).
     */
    public sealed interface RefsAfter {
    }

    /** A cursor of the edges of a document or a section. */
    public record EdgesCursor(EdgeCursor cursor) implements RefsAfter {
    }

    /** A cursor of the outline, the full document, a query, a digest or the query of the unreferenced objects. */
    public record OtherCursor() implements RefsAfter {
    }

    /**
     * The view of a whole document a read asks for, and the cursor of the page
     * before where the call sends one.
     *
     * @param projection the view
     * @param after      the cursor, in the form it was read in
     */
    public record Paged(Projection projection, Optional<After> after) {
    }

    /**
     * The cursor a read of a view sends, as its form reads it: a cursor of a
     * view, or a cursor a query, a digest or a read of the edges handed out, which no
     * view takes and which the verb surface refuses as {@code CURSOR_FOREIGN}
     * where a query decides its own foreign cursor (C1.3).
     */
    public sealed interface After {
    }

    /** A cursor of a view of a document. */
    public record OwnCursor(OutlineCursor cursor) implements After {
    }

    /**
     * A cursor a query, a digest, a read of the edges or the query of the
     * unreferenced objects handed out, foreign to every view.
     */
    public record QueryCursor() implements After {
    }

    /**
     * What a query lists.
     *
     * @param folder the folder listed, or {@code *} for every folder of the scope
     * @param target the kind of object listed: documents, or the sections of the documents
     * @param page   the page asked for
     * @param filter the filter, as its form read it for the target; empty where the call sends none
     * @param count  whether the answer counts the objects of every page
     * @param select the selection, as its form read it; {@link Choice.Standard} where the call sends none
     * @param expand the expansion, as its form read it; {@link Expand#NONE} where the call sends none
     */
    public record Query(String folder, QueryModel.Target target, PageRequest page, Optional<Filter> filter,
                        boolean count, Choice select, Expand expand) {

        /** Whether the query lists every folder of the scope. */
        public boolean everyFolder() {
            return Folders.EVERY.equals(folder);
        }
    }

    /**
     * What a digest reads: the size of the page, and the cursor of the page
     * before where the call sends one.
     *
     * @param size  how many documents the page holds
     * @param after the cursor, in the form it was read in
     */
    public record Catalogued(int size, Optional<CatalogueAfter> after) {
    }

    /**
     * The cursor a digest sends, as its form reads it: a cursor of the
     * catalogue, or a cursor a query, a read of a view or a read of the edges
     * handed out, which the verb surface refuses as {@code CURSOR_FOREIGN}
     * before the scope is looked at (C1.3).
     */
    public sealed interface CatalogueAfter {
    }

    /** A cursor of the catalogue of a scope. */
    public record CatalogueCursor(DigestCursor cursor) implements CatalogueAfter {
    }

    /**
     * A cursor of a query, of a view, of the edges or of the query of the
     * unreferenced objects, foreign to the catalogue.
     */
    public record ForeignCursor() implements CatalogueAfter {
    }

    /** The arguments of a create. */
    public static Arguments create(String scope, DocumentDraft draft, Optional<String> idempotencyKey) {
        return new Arguments(scope, Optional.empty(), Optional.of(draft), Optional.empty(), Optional.empty(), false,
            Optional.empty(), idempotencyKey, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** The arguments of a read, of the body too where {@code withBody} asks for it. */
    public static Arguments read(AddressParser.Address address, boolean withBody) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.empty(),
            Optional.empty(), withBody, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** The arguments of a read of a view of a whole document. */
    public static Arguments readPaged(AddressParser.Address address, Paged paged) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.empty(),
            Optional.empty(), false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(paged),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** The arguments of a read of the edges of a document or a section. */
    public static Arguments readRefs(AddressParser.Address address, Refs refs) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.empty(),
            Optional.empty(), false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.of(refs), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** The arguments of an edit. */
    public static Arguments edit(AddressParser.Address address, Optional<String> conflictToken, DocumentEdit edit,
                                 Optional<String> idempotencyKey) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.of(edit),
            Optional.empty(), false, conflictToken, idempotencyKey, Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /**
     * The arguments of a raise: the address of a document, its conflict token
     * where the call sends one, the values it sends -- held as an edit that
     * changes nothing but them, which the domain service never reads as an
     * edit --, and the idempotency key.
     */
    public static Arguments raise(AddressParser.Address address, Optional<String> conflictToken, SentValues values,
                                  Optional<String> idempotencyKey) {
        return edit(address, conflictToken, new DocumentEdit(Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), values), idempotencyKey);
    }

    /** The arguments of a write. */
    public static Arguments write(AddressParser.Address address, Optional<String> conflictToken, SectionWrite write,
                                  Optional<String> idempotencyKey) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.empty(),
            Optional.of(write), false, conflictToken, idempotencyKey, Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /**
     * The arguments of a call that sends its address, its conflict token and
     * its idempotency key alone: a remove, a protect or a trash.
     */
    public static Arguments addressed(AddressParser.Address address, Optional<String> conflictToken,
                                      Optional<String> idempotencyKey) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.empty(),
            Optional.empty(), false, conflictToken, idempotencyKey, Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** The arguments of a curate. */
    public static Arguments curate(AddressParser.Address address, Optional<String> conflictToken,
                                   SectionCuration curation, Optional<String> idempotencyKey) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.empty(),
            Optional.empty(), false, conflictToken, idempotencyKey, Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.of(curation), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** The arguments of a tag attach or a tag detach: the address of a document or a section, and the token. */
    public static Arguments tagged(AddressParser.Address address, String tag) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.empty(),
            Optional.empty(), false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.of(tag), Optional.empty(), Optional.empty());
    }

    /** The arguments of a derive: the address of a document or a section, and what it writes. */
    public static Arguments derive(AddressParser.Address address, Derivation derivation) {
        return new Arguments(address.scope(), Optional.of(address), Optional.empty(), Optional.empty(),
            Optional.empty(), false, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.of(derivation));
    }

    /** The arguments of a query. */
    public static Arguments query(String scope, Query query) {
        return new Arguments(scope, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), false,
            Optional.empty(), Optional.empty(), Optional.of(query), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** The arguments of a digest of {@code scope}. */
    public static Arguments digest(String scope, Catalogued catalogued) {
        return new Arguments(scope, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), false,
            Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.of(catalogued), Optional.empty());
    }

    /** The address a read, an edit, a write or a remove names. */
    public AddressParser.Address target() {
        return address.orElseThrow(() -> new IllegalStateException("the call addresses no document"));
    }

    /**
     * The slug of the section a write, a remove, a curate or a protect names,
     * which the form check has found present.
     */
    public String section() {
        return target().section().orElseThrow(() -> new IllegalStateException("the call addresses no section"));
    }

    /** What a write writes. */
    public SectionWrite written() {
        return write.orElseThrow(() -> new IllegalStateException("the call writes no section"));
    }

    /** What a create lays down. */
    public DocumentDraft laid() {
        return draft.orElseThrow(() -> new IllegalStateException("the call lays down no document"));
    }

    /** What an edit changes. */
    public DocumentEdit changed() {
        return edit.orElseThrow(() -> new IllegalStateException("the call changes no document"));
    }

    /** The values a raise sends with it; {@link SentValues#NONE} where it sends none. */
    public SentValues raised() {
        return changed().values();
    }

    /** What a curate sets. */
    public SectionCuration curated() {
        return curation.orElseThrow(() -> new IllegalStateException("the call curates no section"));
    }

    /** The token a tag attach or a tag detach names. */
    public String token() {
        return tag.orElseThrow(() -> new IllegalStateException("the call names no tag"));
    }

    /** What a derive writes. */
    public Derivation derived() {
        return derivation.orElseThrow(() -> new IllegalStateException("the call derives nothing"));
    }

    /** What a digest reads. */
    public Catalogued digested() {
        return catalogued.orElseThrow(() -> new IllegalStateException("the call reads no catalogue"));
    }

    /** What a query lists. */
    public Query listed() {
        return listing.orElseThrow(() -> new IllegalStateException("the call lists nothing"));
    }
}
