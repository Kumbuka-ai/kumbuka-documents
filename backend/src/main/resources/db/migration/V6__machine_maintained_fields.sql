-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The sixth migration of the documents service: the place of the
-- machine-maintained fields (REA-0001 A2; the concept of the documents,
-- section 4; the data model of both editions, class MachineField). Additive
-- and N-1 compatible (C18.2): one new table with its keys, checks, policies
-- and grants; no table, column, constraint, policy or grant of V1 to V5 is
-- touched, so the image before it reads and writes what it did and never
-- reads this table.
--
-- A machine-maintained field is metadata whose value a model writes, with its
-- provenance: the identity that wrote it, the model and the node, whether the
-- platform witnessed the call or the caller states it, the time, and the
-- version of the text it was derived from. It is no content of its owner: it
-- carries no conflict token of its own (the data model), and writing it moves
-- neither the version, nor the time, nor the conflict token of the owner. The
-- time is written by the service from its clock (C20.1); no column takes a
-- time of the database.
--
-- WHAT THE DATABASE DELIBERATELY DOES NOT HOLD HERE, AND WHO DOES. The names a
-- field may take are the service's: the built-in ones of this step and the
-- declared machine fields of REA-0002 later, which arrive without a check
-- having to fall. The form of a value per name (a text of bounded length, a
-- list of tag tokens) is the service's as well, as the bound of a summary of
-- edit is (REA-0001 D13), so no check here pins it.

-- The machine-maintained field (the data model, class MachineField): one value
-- of one name on exactly one owner, a document or a section, with its
-- provenance.
--
-- THE FORM: one table with document_id and section_id and an exclusive check,
-- as tag_attachment of V3, for the same reason: the two owners share every
-- other rule -- the name, the uniqueness per owner and name, the policies, the
-- grants and the deletion with the owner. Each owner reference is composite
-- with scope_id and cascades, so that emptying the trash and removing a
-- section take the fields with them (REA-0001 S12); a null owner column is not
-- checked by its key (MATCH SIMPLE), which is what the check makes of the
-- other one.
CREATE TABLE machine_field (
    id            uuid        NOT NULL,
    tenant_id     uuid        NOT NULL,
    scope_id      uuid        NOT NULL,
    document_id   uuid,
    section_id    uuid,
    name          text        NOT NULL,
    value         jsonb       NOT NULL,
    -- The provenance. written_by is the subject of the caller, as trashed_by
    -- names it; node is free; witnessed says whether the platform saw the call
    -- of the model, which in the community edition it never does.
    written_by    text        NOT NULL,
    model         text        NOT NULL,
    node          text,
    witnessed     boolean     NOT NULL,
    input_version bigint      NOT NULL,
    written_at    timestamptz NOT NULL,
    CONSTRAINT machine_field_pkey PRIMARY KEY (id),
    CONSTRAINT ck_machine_field_one_owner CHECK (num_nonnulls(document_id, section_id) = 1),
    CONSTRAINT fk_machine_field_document_scope FOREIGN KEY (document_id, scope_id)
        REFERENCES document (id, scope_id) ON DELETE CASCADE,
    CONSTRAINT fk_machine_field_section_scope FOREIGN KEY (section_id, scope_id)
        REFERENCES section (id, scope_id) ON DELETE CASCADE,
    -- A name holds one value per owner. Each index also serves the foreign key
    -- of its owner on the leading column, for the cascade from the owner, and
    -- the read of the fields of one owner.
    CONSTRAINT uq_machine_field_document_name UNIQUE (document_id, name),
    CONSTRAINT uq_machine_field_section_name UNIQUE (section_id, name)
);

-- No index beyond the keys: the foreign keys on the child side and the read of
-- the fields of one owner are served by the unique indexes whose leading
-- column they share (uq_machine_field_document_name,
-- uq_machine_field_section_name).

-- The relation is bound to its tenant by a forced policy on the binding the
-- tenancy template sets per transaction (C19.4), and a row is written only
-- into a scope the bound tenant and subject see, as tag_attachment_scope_visible
-- of V3 holds it for a tag attachment: restrictive, so it holds beside the
-- tenant policy and never widens it.
--
-- derive writes the rows of this relation anew and deletes them, so an
-- UPDATE and a DELETE are narrowed to the visible scopes too, each by a
-- restrictive policy of its own. For an UPDATE on both sides: USING reaches no
-- row of a scope the subject does not see, and WITH CHECK refuses a row that
-- an UPDATE would move into one. For a DELETE, as document_scope_visible_delete
-- of V5 holds it for a document: USING reaches no row of a scope the subject
-- does not see. An UPDATE or a DELETE outside them, or without the tenant and
-- the subject both bound, changes nothing. The cascades of the two keys above
-- are referential actions of the owner of the table, which no forced policy of
-- the runtime role narrows: emptying the trash and removing a section still
-- take the fields with their owner.
ALTER TABLE machine_field ENABLE ROW LEVEL SECURITY;
ALTER TABLE machine_field FORCE ROW LEVEL SECURITY;
CREATE POLICY machine_field_tenant_isolation ON machine_field
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY machine_field_scope_visible ON machine_field AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));
CREATE POLICY machine_field_scope_visible_update ON machine_field AS RESTRICTIVE FOR UPDATE
    USING (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));
CREATE POLICY machine_field_scope_visible_delete ON machine_field AS RESTRICTIVE FOR DELETE
    USING (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

-- The runtime role holds what the verbs of REA-0001 need of the relation, and
-- nothing beyond. No grant of V1 to V5 changes.
-- machine_field: SELECT for read with include=meta, which shows the fields of
-- the object, and for derive, which reads them under the lock of the object
-- before it writes; INSERT for derive on a name the object does not carry yet;
-- UPDATE for derive on a name it carries, which writes value and provenance
-- anew; DELETE for derive with the value null, which deletes the field.
GRANT SELECT, INSERT, UPDATE, DELETE ON machine_field TO kumbuka_documents;
