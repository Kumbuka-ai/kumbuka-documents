-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The fourth migration of the documents service: the remaining relations of
-- the community core (REA-0001 S3) -- the edge, the attachment reference, the
-- redirect and the export job (the data model of both editions, section 1).
-- Additive and N-1 compatible (C18.2): four new tables with their keys,
-- checks, indexes, policies and grants; no table, column, constraint, policy
-- or grant of V1 to V3 is touched, so the image before it reads and writes
-- what it did.
--
-- Every invariant the data model and REA-0001 ask of these relations that a
-- rule of the database can hold is held by the database itself: one source and
-- one origin of an edge, no reference across scopes, the value lists of edge
-- state, origin, attachment kind and export state, the form of a SHA-256
-- digest, one reference per section, kind and object, one redirect per former
-- address and scope, the state of an export job on its row, and one waiting or
-- running export job per scope. No column takes a time of the database
-- (C20.1): every time is written by the service from its clock.
--
-- WHAT THE DATABASE DELIBERATELY DOES NOT HOLD HERE, AND WHO DOES. That the
-- current address of a redirect is no former address itself (one hop), and
-- that a former address is never given to a new object (REA-0001 S4), are held
-- by the verbs move and create, not by a trigger or a function here. An edge
-- references its target by the address as written and by no foreign key,
-- since a target may vanish and the edge is then read as unresolved (REA-0001
-- S8). A redirect references no document or section, since it stays when its
-- target is emptied. The bounds of addresses, target addresses and the
-- selection of an export are the application's, as the bound of a slug is
-- (REA-0001 D13), so no check here pins their grammar or length.

-- The edge, the reference from a source to a target (the data model, class
-- Edge; the concept of sections, declarations and edges, section 5). Prose
-- references and declared reference fields lie in this one table, and the
-- origin is a field of the edge. The table holds outgoing edges only: the
-- source is exactly one document or section of this service, referenced with
-- the composite key of identity and scope, so the scope of an edge is the
-- scope of its source; the target is the address as written and is never
-- stored resolved. No uniqueness: the edges of a source are replaced as a set
-- by every write.
--
-- THE FORM: one table with document_id and section_id and an exclusive check,
-- as tag_attachment of V3, for the same reason: the two sources share every
-- other rule. A null source column is not checked by its key (MATCH SIMPLE),
-- which is what the check makes of the other one.
--
-- field_definition_id references no relation yet: the field definitions arise
-- with the folder declarations, and the composite foreign key with them is
-- added additively then. Until it stands, no verb writes an edge with origin
-- 'field'.
CREATE TABLE edge (
    id                  uuid        NOT NULL,
    tenant_id           uuid        NOT NULL,
    scope_id            uuid        NOT NULL,
    document_id         uuid,
    section_id          uuid,
    origin              text        NOT NULL,
    field_definition_id uuid,
    target_address      text        NOT NULL,
    target_scope        text        NOT NULL,
    state               text        NOT NULL,
    created_at          timestamptz NOT NULL,
    CONSTRAINT edge_pkey PRIMARY KEY (id),
    CONSTRAINT ck_edge_one_source CHECK (num_nonnulls(document_id, section_id) = 1),
    CONSTRAINT fk_edge_document_scope FOREIGN KEY (document_id, scope_id)
        REFERENCES document (id, scope_id) ON DELETE CASCADE,
    CONSTRAINT fk_edge_section_scope FOREIGN KEY (section_id, scope_id)
        REFERENCES section (id, scope_id) ON DELETE CASCADE,
    CONSTRAINT ck_edge_origin CHECK (origin IN ('prose', 'field')),
    -- Exactly one origin: a declared field names its definition, a prose
    -- reference names none.
    CONSTRAINT ck_edge_one_origin CHECK ((origin = 'field') = (field_definition_id IS NOT NULL)),
    -- A prose reference into another scope of this service is treated as one
    -- across services and is stored cross-service-unchecked.
    CONSTRAINT ck_edge_state CHECK (state IN ('resolved', 'unresolved', 'cross-service-unchecked'))
);

-- The attachment reference, an entry of the reference index (the data model,
-- class AttachmentReference; the concept, section 21): a section that names an
-- object of the attachment store by its kind and its SHA-256 digest. It is
-- derived by every write of the section and deleted with it. Kind export never
-- lies in this index, and the form of the digest is fixed by SHA-256, not a
-- provisional bound.
CREATE TABLE attachment_reference (
    id         uuid        NOT NULL,
    tenant_id  uuid        NOT NULL,
    scope_id   uuid        NOT NULL,
    section_id uuid        NOT NULL,
    kind       text        NOT NULL,
    sha256     text        NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT attachment_reference_pkey PRIMARY KEY (id),
    CONSTRAINT fk_attachment_reference_section_scope FOREIGN KEY (section_id, scope_id)
        REFERENCES section (id, scope_id) ON DELETE CASCADE,
    CONSTRAINT ck_attachment_reference_kind CHECK (kind IN ('image', 'file')),
    CONSTRAINT ck_attachment_reference_sha256 CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    -- A section names an object once. The index also serves the foreign key
    -- above on its leading column section_id, for the cascade from a section.
    CONSTRAINT uq_attachment_reference_section_object UNIQUE (section_id, kind, sha256)
);

-- The redirect a move leaves behind (the data model, class Redirect; the
-- concept, section 13): a former address within the scope, <folder>/<document>
-- or <folder>/<document>/<section>, without scheme and scope segment, and the
-- current address in the same form. A redirect is permanent: it references no
-- document or section, so it stays when its target is emptied and is deleted
-- with no document.
CREATE TABLE redirect (
    id              uuid        NOT NULL,
    tenant_id       uuid        NOT NULL,
    scope_id        uuid        NOT NULL,
    former_address  text        NOT NULL,
    current_address text        NOT NULL,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL,
    CONSTRAINT redirect_pkey PRIMARY KEY (id),
    -- A former address is held once per scope.
    CONSTRAINT uq_redirect_former_address UNIQUE (tenant_id, scope_id, former_address),
    -- A redirect leads somewhere else.
    CONSTRAINT ck_redirect_moves CHECK (former_address <> current_address)
);

-- The export job of a scope or of a filtered selection of it (REA-0001 S13;
-- the data model, class ExportJob; the concept, section 6). selection is the
-- filter in the form of the query filter, NULL for the whole scope; REA-0001
-- S13 asks for it and goes before the data model, which draws no column for
-- it. requested_by is the subject, as idempotency_key.caller is. The job
-- references no document: deleting it deletes its archive and destroys no
-- content.
CREATE TABLE export_job (
    id             uuid        NOT NULL,
    tenant_id      uuid        NOT NULL,
    scope_id       uuid        NOT NULL,
    state          text        NOT NULL,
    selection      text,
    requested_by   text        NOT NULL,
    created_at     timestamptz NOT NULL,
    started_at     timestamptz,
    finished_at    timestamptz,
    error          text,
    archive_digest text,
    CONSTRAINT export_job_pkey PRIMARY KEY (id),
    CONSTRAINT ck_export_job_state CHECK (state IN ('queued', 'running', 'done', 'failed')),
    -- The state is held on the row: a job has started unless it waits, has
    -- finished when it is done or failed, carries an error when it failed and
    -- an archive when it is done, and nothing of these otherwise.
    CONSTRAINT ck_export_job_started CHECK ((started_at IS NULL) = (state = 'queued')),
    CONSTRAINT ck_export_job_finished CHECK ((finished_at IS NOT NULL) = (state IN ('done', 'failed'))),
    CONSTRAINT ck_export_job_error CHECK ((error IS NOT NULL) = (state = 'failed')),
    CONSTRAINT ck_export_job_archive CHECK ((archive_digest IS NOT NULL) = (state = 'done')),
    -- Created, started and finished in this order, where set.
    CONSTRAINT ck_export_job_time_order CHECK ((started_at IS NULL OR created_at <= started_at)
        AND (finished_at IS NULL OR started_at IS NULL OR started_at <= finished_at))
);

-- One waiting or running export job per scope (REA-0001 S13, EXPORT_RUNNING).
-- A unique index, so that the database refuses a second one of the same scope
-- also when two starts run at the same time: the second insert waits for the
-- first transaction and is refused once it commits.
CREATE UNIQUE INDEX uq_export_job_one_running ON export_job (tenant_id, scope_id)
    WHERE state IN ('queued', 'running');

-- The cascade from a document to its edges, and the outgoing edges of a
-- document for include=refs. No unique index leads with document_id.
CREATE INDEX idx_edge_document ON edge (document_id);
-- The cascade from a section to its edges, and the outgoing edges of a
-- section for include=refs. No unique index leads with section_id.
CREATE INDEX idx_edge_section ON edge (section_id);
-- The incoming edges of include=refs: the edges of a scope looked up by the
-- target address as written. No other index leads with scope_id, so without
-- it that read scans the table.
CREATE INDEX idx_edge_scope_target ON edge (scope_id, target_address);
-- Where an object of the attachment store is used: the check before its
-- deletion (ATTACHMENT_REFERENCED) and the query of unreferenced objects look
-- an object up by scope, kind and digest. uq_attachment_reference_section_object
-- leads with section_id and does not serve it.
CREATE INDEX idx_attachment_reference_object ON attachment_reference (scope_id, kind, sha256);

-- Every relation is bound to its tenant by a forced policy on the binding the
-- tenancy template sets per transaction (C19.4), and a row is written only
-- into a scope the bound tenant and subject see, as section_scope_visible of
-- V3 holds it for a section: restrictive, so it holds beside the tenant policy
-- and never widens it.
ALTER TABLE edge ENABLE ROW LEVEL SECURITY;
ALTER TABLE edge FORCE ROW LEVEL SECURITY;
CREATE POLICY edge_tenant_isolation ON edge
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY edge_scope_visible ON edge AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

ALTER TABLE attachment_reference ENABLE ROW LEVEL SECURITY;
ALTER TABLE attachment_reference FORCE ROW LEVEL SECURITY;
CREATE POLICY attachment_reference_tenant_isolation ON attachment_reference
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY attachment_reference_scope_visible ON attachment_reference AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

ALTER TABLE redirect ENABLE ROW LEVEL SECURITY;
ALTER TABLE redirect FORCE ROW LEVEL SECURITY;
CREATE POLICY redirect_tenant_isolation ON redirect
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY redirect_scope_visible ON redirect AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

ALTER TABLE export_job ENABLE ROW LEVEL SECURITY;
ALTER TABLE export_job FORCE ROW LEVEL SECURITY;
CREATE POLICY export_job_tenant_isolation ON export_job
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY export_job_scope_visible ON export_job AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

-- The runtime role holds what the verbs of REA-0001 will need of each relation,
-- and nothing beyond. No grant of V1 to V3 changes: no DELETE on document.
-- edge: SELECT for include=refs; INSERT and DELETE for write, which derives
-- the edges of a source anew from its text, deleting the old and laying down
-- the new (REA-0001 S7). No UPDATE: the state of an edge whose target changes
-- is computed on read (REA-0001 S8).
GRANT SELECT, INSERT, DELETE ON edge TO kumbuka_documents;
-- attachment_reference: INSERT and DELETE for write, which derives the
-- references of a section anew in the same pass (REA-0001 S7); SELECT for the
-- query of unreferenced objects and the check ATTACHMENT_REFERENCED before an
-- object is deleted.
GRANT SELECT, INSERT, DELETE ON attachment_reference TO kumbuka_documents;
-- redirect: SELECT for the read of a former address; INSERT for move, which
-- leaves a redirect; UPDATE for move, which collapses a chain onto the new
-- current address; DELETE for the move back onto a former address, which
-- replaces the redirect by the object.
GRANT SELECT, INSERT, UPDATE, DELETE ON redirect TO kumbuka_documents;
-- export_job: INSERT for the start of an export; SELECT for its read; UPDATE
-- for the progress of the job; DELETE for the deletion of the job with its
-- archive (REA-0001 S13).
GRANT SELECT, INSERT, UPDATE, DELETE ON export_job TO kumbuka_documents;
