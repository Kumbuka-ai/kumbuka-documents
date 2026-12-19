-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The third migration of the documents service: the first relations after the
-- head of a document -- the section with its order, the folder row and the tag
-- attachment (the data model of both editions, section 1). Additive and N-1
-- compatible (C18.2): three new tables with their keys, checks, policies and
-- grants; no table, column, constraint, policy or grant of V1 and V2 is
-- touched, so the image before it reads and writes what it did.
--
-- Every invariant the data model asks of these relations is held by the
-- database itself, not only by the application: one owner of an attachment, no
-- reference across scopes, one lifecycle state on the object, a half-open
-- validity window, the uniqueness of section slug, section ordinal and folder
-- selector, and the reserved selectors. No column takes a time of the database
-- (C20.1): every time is written by the service from its clock.
--
-- WHAT LATER STEPS ADD, AND WHY NOTHING HERE STANDS IN THEIR WAY. Edges,
-- attachment references, redirects and export jobs hang on a document or a
-- section through the keys uq_document_id_scope and uq_section_id_scope, as the
-- tag attachment does here. Folder declarations add fields, schema versions and
-- number circles as relations of their own; the folder row keeps its selector
-- and gains nothing that a check here would refuse, and document.folder stays
-- text (REA-0001 D8). The enterprise line adds its revisions, pointers, journal
-- and holds in tables of its own and changes none of these: the one value list
-- a check holds on a section, existence, already admits the states of both
-- editions. The bounds of title, purpose, slug and body are the application's
-- (provisional until measured, REA-0001 D13), so no check here pins them.

-- The section, the unit of content of a document (the data model, class
-- Section). It hangs on its document through the composite key of identity and
-- scope, so that the database refuses a section under a document of another
-- scope (REA-0001 S3), and it is deleted with its document (REA-0001 S12).
CREATE TABLE section (
    id                 uuid        NOT NULL,
    tenant_id          uuid        NOT NULL,
    scope_id           uuid        NOT NULL,
    document_id        uuid        NOT NULL,
    slug               text        NOT NULL,
    ordinal            bigint      NOT NULL,
    title              text        NOT NULL,
    body               text        NOT NULL,
    language_effective text        NOT NULL,
    availability       text        NOT NULL,
    valid_from         timestamptz,
    valid_until        timestamptz,
    protected          boolean     NOT NULL,
    existence          text        NOT NULL,
    version            bigint      NOT NULL,
    conflict_token     timestamptz NOT NULL,
    created_at         timestamptz NOT NULL,
    updated_at         timestamptz NOT NULL,
    CONSTRAINT section_pkey PRIMARY KEY (id),
    -- The key a relation hanging on a section references, so that the database
    -- refuses a reference across scopes (REA-0001 S3).
    CONSTRAINT uq_section_id_scope UNIQUE (id, scope_id),
    CONSTRAINT fk_section_document_scope FOREIGN KEY (document_id, scope_id)
        REFERENCES document (id, scope_id) ON DELETE CASCADE,
    -- The slug is unique per document; its index also serves the foreign key
    -- above on its leading column document_id, for the cascade from a document.
    CONSTRAINT uq_section_document_slug UNIQUE (document_id, slug),
    -- The ordinal is unique per document, checked at the end of the transaction,
    -- so that a reorder that swaps two ordinals succeeds in one transaction.
    CONSTRAINT uq_section_document_ordinal UNIQUE (document_id, ordinal) DEFERRABLE INITIALLY DEFERRED,
    -- Expired is computed on read and never stored (REA-0001 A5).
    CONSTRAINT ck_section_availability CHECK (availability IN ('active', 'inactive', 'archived')),
    -- The states of both editions: the enterprise line changes no community table.
    CONSTRAINT ck_section_existence CHECK (existence IN ('live', 'removed', 'erased')),
    -- A validity window is half open: valid_from before valid_until, where both are set.
    CONSTRAINT ck_section_validity_window CHECK (valid_from IS NULL OR valid_until IS NULL
        OR valid_from < valid_until)
);

-- The folder row of a scope: the settings of a folder (the data model, class
-- Folder). The row for default arises with the first setting a tenant writes
-- for it (REA-0001 D8); default is a constant of the service and stays
-- admissible as a row, while trash and admin are reserved (REA-0001 S4).
CREATE TABLE folder (
    id             uuid        NOT NULL,
    tenant_id      uuid        NOT NULL,
    scope_id       uuid        NOT NULL,
    selector       text        NOT NULL,
    title          text        NOT NULL,
    purpose        text        NOT NULL,
    withdrawn      boolean     NOT NULL,
    conflict_token timestamptz NOT NULL,
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    CONSTRAINT folder_pkey PRIMARY KEY (id),
    -- One row per selector and scope.
    CONSTRAINT uq_folder_selector UNIQUE (tenant_id, scope_id, selector),
    CONSTRAINT ck_folder_selector_reserved CHECK (selector NOT IN ('admin', 'trash'))
);

-- The tag attachment: a token of the scope's vocabulary (ADR-0054) attached to
-- exactly one owner, a document or a section (the data model, section 4,
-- "Exactly one owner"). The platform declares the vocabulary and this service
-- attaches, so token is text and references no foreign schema.
--
-- THE FORM: one table with document_id and section_id and an exclusive check,
-- not two tables. The two owners share every rule -- the token, the uniqueness
-- per owner and token, the policies, the grants and the deletion with the
-- owner -- so one table states each of them once, and the check names the one
-- rule that differs, the owner, in one place. Each owner reference is
-- composite with scope_id and cascades; a null owner column is not checked by
-- its key (MATCH SIMPLE), which is what the check makes of the other one.
CREATE TABLE tag_attachment (
    id          uuid        NOT NULL,
    tenant_id   uuid        NOT NULL,
    scope_id    uuid        NOT NULL,
    document_id uuid,
    section_id  uuid,
    token       text        NOT NULL,
    created_at  timestamptz NOT NULL,
    CONSTRAINT tag_attachment_pkey PRIMARY KEY (id),
    CONSTRAINT ck_tag_attachment_one_owner CHECK (num_nonnulls(document_id, section_id) = 1),
    CONSTRAINT fk_tag_attachment_document_scope FOREIGN KEY (document_id, scope_id)
        REFERENCES document (id, scope_id) ON DELETE CASCADE,
    CONSTRAINT fk_tag_attachment_section_scope FOREIGN KEY (section_id, scope_id)
        REFERENCES section (id, scope_id) ON DELETE CASCADE,
    -- A token is attached once per owner. Each index also serves the foreign key
    -- of its owner on the leading column, for the cascade from the owner.
    CONSTRAINT uq_tag_attachment_document_token UNIQUE (document_id, token),
    CONSTRAINT uq_tag_attachment_section_token UNIQUE (section_id, token)
);

-- No index beyond the keys: the foreign keys on the child side are served by
-- the unique indexes whose leading column they share (uq_section_document_slug,
-- uq_tag_attachment_document_token, uq_tag_attachment_section_token), the
-- outline of a document by uq_section_document_ordinal, and the folder row of a
-- scope by uq_folder_selector. A read path that needs more brings its index
-- with the verb that reads it.

-- Every relation is bound to its tenant by a forced policy on the binding the
-- tenancy template sets per transaction (C19.4), and a row is written only
-- into a scope the bound tenant and subject see, as document_scope_visible of
-- V1 holds it for a document: restrictive, so it holds beside the tenant policy
-- and never widens it.
ALTER TABLE section ENABLE ROW LEVEL SECURITY;
ALTER TABLE section FORCE ROW LEVEL SECURITY;
CREATE POLICY section_tenant_isolation ON section
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY section_scope_visible ON section AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

ALTER TABLE folder ENABLE ROW LEVEL SECURITY;
ALTER TABLE folder FORCE ROW LEVEL SECURITY;
CREATE POLICY folder_tenant_isolation ON folder
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY folder_scope_visible ON folder AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

ALTER TABLE tag_attachment ENABLE ROW LEVEL SECURITY;
ALTER TABLE tag_attachment FORCE ROW LEVEL SECURITY;
CREATE POLICY tag_attachment_tenant_isolation ON tag_attachment
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY tag_attachment_scope_visible ON tag_attachment AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

-- The runtime role holds what the verbs of REA-0001 will need of each relation,
-- and nothing beyond. No grant on document changes: its DELETE comes with the
-- verb empty.
-- section: SELECT for read and query; INSERT for write on a free section
-- address; UPDATE for write, the edit of the order, curate and protect; DELETE
-- for remove, which deletes a section at once in this edition (REA-0001 S12).
GRANT SELECT, INSERT, UPDATE, DELETE ON section TO kumbuka_documents;
-- folder: SELECT for the read of the folder row. Writing it is folder
-- administration (REA-0002), which brings its grant with it.
GRANT SELECT ON folder TO kumbuka_documents;
-- tag_attachment: SELECT for read; INSERT for tag_attach; DELETE for tag_detach.
GRANT SELECT, INSERT, DELETE ON tag_attachment TO kumbuka_documents;
