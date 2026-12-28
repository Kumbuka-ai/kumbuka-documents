-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The tenth migration of the documents service: the values of the declared
-- fields on a document (REA-0002 S3, S4; DEC-0060 C2 to C4; the data model of
-- both editions, section 4). A document laid down in a folder with a schema
-- version carries the version in force at its creation; create and edit write
-- the values of the fields that version declares, each field as a whole, after
-- the service has checked them against it. Additive and N-1 compatible
-- (C18.2): one new nullable column on document without a default, with one
-- foreign key, one check and one trigger that every existing row satisfies
-- (the column is empty in every row), two new tables with their keys, checks,
-- policies and grants, two trigger functions, and one column grant; no table,
-- column, constraint, index, policy or grant of V1 to V9 is dropped or
-- narrowed, so the image before it reads and writes what it did, never names
-- the column and never reads the new tables. A document the image before it
-- lays down carries no schema version, which is what a document of default or
-- of a folder without a schema version carries anyway.
--
-- WHAT THE DATABASE DELIBERATELY DOES NOT HOLD HERE, AND WHO DOES. The form of
-- a value -- its type, the bounds of DEC-0060 C7, the values of a choice, the
-- number of elements a field that is not many holds (one), the repetition of a
-- choice or a reference --, the required fields and the field maintained by
-- machine are the service's: the type check of the build decides them before
-- anything is written, as the type catalogue and the meta-schema decide the
-- declaration (V9). The database holds the places of a value: one owner, a
-- field definition of the folder of that owner that is a member of the schema
-- version the owner carries, one row per element and position, and the
-- tenant and the scope.

-- THE SCHEMA VERSION OF A DOCUMENT (REA-0002 S4). Empty for a document of
-- default, of a folder without a schema version, and for every document laid
-- down before this migration; else the schema version in force of its folder
-- at its creation. No call of this step changes it: the runtime role holds the
-- column in its grant of UPDATE (below and V2), and the service maps it as not
-- updatable; the act that raises a document to a later version comes with a
-- later step. The foreign key is composite with the scope, so that the database
-- refuses a schema version of another scope; it needs no index of its own,
-- since a schema version is never deleted and its key never changed (V9).
ALTER TABLE document ADD COLUMN schema_version_id uuid NULL;
ALTER TABLE document ADD CONSTRAINT fk_document_schema_version_scope FOREIGN KEY (schema_version_id, scope_id)
    REFERENCES schema_version (id, scope_id);
-- default takes no declaration (REA-0002 S1), so a document of default carries
-- no schema version, also where a row of the folder default exists.
ALTER TABLE document ADD CONSTRAINT ck_document_schema_version_not_default CHECK (schema_version_id IS NULL
    OR folder <> 'default');

-- The value of a declared field (the data model, class FieldValue): one field
-- of one owner, a document or a section, the field definition of the folder of
-- the owner it is a value of. Its elements are rows of field_value_item: a
-- field that is not many holds one, a field that is many holds its list in
-- order, and the empty list of a field that is many is a row here without an
-- element, distinct from a field never written, which has no row (DEC-0060 C4).
--
-- THE FORM: one table with document_id and section_id and an exclusive check,
-- as machine_field of V6, for the same reason: both owners share every other
-- rule. In this step only a document writes values; a section follows with a
-- later step. Each owner reference is composite with scope_id and cascades, as
-- every relation on a document and a section does (section and tag_attachment
-- of V3, edge of V4, machine_field of V6), so that emptying the trash (V5) and
-- removing a section take the values with their owner and leave none behind;
-- a null owner column is not checked by its key (MATCH SIMPLE), which is what
-- the check makes of the other one. The reference to the field definition is
-- composite with scope_id as well; it needs no index of its own, since a field
-- definition is never deleted and its key never changed (V9).
CREATE TABLE field_value (
    id                  uuid NOT NULL,
    tenant_id           uuid NOT NULL,
    scope_id            uuid NOT NULL,
    document_id         uuid,
    section_id          uuid,
    field_definition_id uuid NOT NULL,
    CONSTRAINT field_value_pkey PRIMARY KEY (id),
    -- The key the elements reference, so that the database refuses an element
    -- across scopes.
    CONSTRAINT uq_field_value_id_scope UNIQUE (id, scope_id),
    CONSTRAINT ck_field_value_one_owner CHECK (num_nonnulls(document_id, section_id) = 1),
    CONSTRAINT fk_field_value_document_scope FOREIGN KEY (document_id, scope_id)
        REFERENCES document (id, scope_id) ON DELETE CASCADE,
    CONSTRAINT fk_field_value_section_scope FOREIGN KEY (section_id, scope_id)
        REFERENCES section (id, scope_id) ON DELETE CASCADE,
    CONSTRAINT fk_field_value_field_definition_scope FOREIGN KEY (field_definition_id, scope_id)
        REFERENCES field_definition (id, scope_id),
    -- A field holds one value per owner. Each index also serves the foreign key
    -- of its owner on the leading column, for the cascade from the owner, and
    -- the read of the values of one owner.
    CONSTRAINT uq_field_value_document_field UNIQUE (document_id, field_definition_id),
    CONSTRAINT uq_field_value_section_field UNIQUE (section_id, field_definition_id)
);

-- One element of a value, at its position from 0: the value as text in the
-- form the service stores (a number as a decimal in plain notation with the
-- scale it was sent with, a datetime in UTC with three digits of the fraction
-- of a second, a time with three, a duration as its whole number of
-- milliseconds, a text as it was sent, the others as their text), so that an
-- element can be filtered later. It cascades with its value, so that a field
-- written anew, whose value the service deletes, and an owner deleted with its
-- values take their elements with them; the cascade is the only way an
-- element goes, since the runtime role holds no DELETE on it (below).
CREATE TABLE field_value_item (
    id             uuid    NOT NULL,
    tenant_id      uuid    NOT NULL,
    scope_id       uuid    NOT NULL,
    field_value_id uuid    NOT NULL,
    position       integer NOT NULL,
    value          text    NOT NULL,
    CONSTRAINT field_value_item_pkey PRIMARY KEY (id),
    CONSTRAINT fk_field_value_item_field_value_scope FOREIGN KEY (field_value_id, scope_id)
        REFERENCES field_value (id, scope_id) ON DELETE CASCADE,
    -- One element per position of a value; the index also serves the foreign
    -- key above on its leading column, for the cascade, and the read of the
    -- elements of a value in their order.
    CONSTRAINT uq_field_value_item_position UNIQUE (field_value_id, position),
    CONSTRAINT ck_field_value_item_position CHECK (position >= 0)
);

-- THE INVARIANT "APPLICABLE SCHEMA" (the data model, section 4): a value
-- belongs to a field definition that is a member of the schema version its
-- owner carries -- for a section, the version of its document -- and a
-- document carries only a schema version of its own folder. A check sees only
-- the new row, so triggers hold both, after the row is written, so that the
-- policies of the relation and its foreign keys have decided first: a row
-- outside the bound tenant or the visible scopes is refused by the policies,
-- an owner, a definition or a version that does not exist in the scope by the
-- composite foreign key, whose internal trigger (RI_ConstraintTrigger_...)
-- fires before these, as triggers of one kind fire in the order of their
-- names. What reaches a function and fails it is refused with check_violation.
--
-- field_value_applicable fires after a value is inserted: its owner must be
-- found, of the same tenant and scope, carrying a schema version, and the
-- field definition of the value must be a member of that version and a
-- definition of the folder of that version (field_definition.folder_id equal
-- to schema_version.folder_id). The membership alone does not hold the second:
-- the foreign keys of schema_version_field bind its version and its definition
-- to the same scope, not to the same folder, so a membership planted past the
-- service could pair a version of one folder with a definition of another. The
-- runtime role holds no UPDATE on field_value, so a value never changes its
-- definition or its owner.
--
-- THE LOCK OF THE OWNER. field_value_applicable reads the row of the owner
-- with FOR SHARE -- the document, and for a section the section and its
-- document --, so that an insert of a value and a concurrent change of the
-- schema version, the folder or the scope of the owning document wait for
-- each other: FOR SHARE conflicts with the row lock of every UPDATE of a
-- document (FOR NO KEY UPDATE, and FOR UPDATE where a key column changes),
-- which FOR KEY SHARE would not do for schema_version_id, a column of no key.
-- Without it, the check of the insert could read the version before the
-- update commits while the check of the update, in its own snapshot, does not
-- yet see the value, and both would commit a value outside the version its
-- owner then carries. The runtime role holds UPDATE on document (V2) and on
-- section (V3), which a row lock asks for.
--
-- document_schema_version_held fires after a document is inserted, and after
-- an update of its schema version, its folder or its scope: a schema version it
-- carries must be one of the folder the document lies in, of the same tenant
-- and scope; and on an update, every value of the document and of its
-- sections must still be one of a field definition that is a member of the
-- version it then carries and a definition of the folder of that version. No call of this step changes the schema version of
-- a document; the trigger holds the invariant against every UPDATE the grant
-- of the runtime role admits (V2 grants UPDATE on every column of document).
-- The folder of a schema version is found by its row: the selector of a folder
-- changes only before its first document (V8, V9), so the folder of a
-- document keeps naming the folder row of its schema version.
--
-- THE SEARCH PATH. Both functions read and name the tables of this schema
-- qualified, and run with search_path = documents, pg_temp, pg_temp last, so
-- that a temporary table of the session never stands in for a row they read.
-- EXECUTE on the functions is revoked from PUBLIC: a trigger fires them, no
-- role calls them.
CREATE FUNCTION field_value_applicable() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = documents, pg_temp
AS $$
DECLARE
    owner_version uuid;
    owner_tenant  uuid;
    owner_scope   uuid;
BEGIN
    IF NEW.document_id IS NOT NULL THEN
        SELECT d.schema_version_id, d.tenant_id, d.scope_id INTO owner_version, owner_tenant, owner_scope
            FROM documents.document d WHERE d.id = NEW.document_id FOR SHARE;
    ELSE
        SELECT d.schema_version_id, d.tenant_id, d.scope_id INTO owner_version, owner_tenant, owner_scope
            FROM documents.section s JOIN documents.document d ON d.id = s.document_id WHERE s.id = NEW.section_id
            FOR SHARE OF s, d;
    END IF;
    IF NOT FOUND OR owner_version IS NULL OR owner_tenant IS DISTINCT FROM NEW.tenant_id
            OR owner_scope IS DISTINCT FROM NEW.scope_id
            OR NOT EXISTS (SELECT 1 FROM documents.schema_version_field m
                JOIN documents.schema_version sv ON sv.id = m.schema_version_id
                JOIN documents.field_definition fd ON fd.id = m.field_definition_id
                WHERE m.schema_version_id = owner_version AND m.field_definition_id = NEW.field_definition_id
                    AND fd.folder_id = sv.folder_id) THEN
        RAISE EXCEPTION 'a field value belongs to a member of the schema version its owner carries'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER field_value_applicable AFTER INSERT ON field_value
    FOR EACH ROW EXECUTE FUNCTION field_value_applicable();

CREATE FUNCTION document_schema_version_held() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = documents, pg_temp
AS $$
DECLARE
    version_tenant   uuid;
    version_scope    uuid;
    version_selector text;
BEGIN
    IF NEW.schema_version_id IS NOT NULL THEN
        SELECT v.tenant_id, v.scope_id, f.selector INTO version_tenant, version_scope, version_selector
            FROM documents.schema_version v JOIN documents.folder f ON f.id = v.folder_id
            WHERE v.id = NEW.schema_version_id;
        IF NOT FOUND OR version_tenant IS DISTINCT FROM NEW.tenant_id OR version_scope IS DISTINCT FROM NEW.scope_id
                OR version_selector IS DISTINCT FROM NEW.folder THEN
            RAISE EXCEPTION 'a document carries only a schema version of its own folder'
                USING ERRCODE = 'check_violation';
        END IF;
    END IF;
    IF TG_OP = 'UPDATE' AND EXISTS (SELECT 1 FROM documents.field_value v
            LEFT JOIN documents.section s ON s.id = v.section_id
            WHERE (v.document_id = NEW.id OR s.document_id = NEW.id)
                AND NOT EXISTS (SELECT 1 FROM documents.schema_version_field m
                    JOIN documents.schema_version sv ON sv.id = m.schema_version_id
                    JOIN documents.field_definition fd ON fd.id = m.field_definition_id
                    WHERE m.schema_version_id = NEW.schema_version_id
                        AND m.field_definition_id = v.field_definition_id
                        AND fd.folder_id = sv.folder_id)) THEN
        RAISE EXCEPTION 'a field value belongs to a member of the schema version its owner carries'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER document_schema_version_held AFTER INSERT OR UPDATE OF schema_version_id, folder, scope_id
    ON document FOR EACH ROW EXECUTE FUNCTION document_schema_version_held();

REVOKE EXECUTE ON FUNCTION field_value_applicable() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION document_schema_version_held() FROM PUBLIC;

-- Both relations are bound to their tenant by a forced policy on the binding
-- the tenancy template sets per transaction (C19.4), and a row is written only
-- into a scope the bound tenant and subject see, as machine_field_scope_visible
-- of V6 holds it: restrictive, so it holds beside the tenant policy and never
-- widens it. A field written anew and a field sent as null delete its value,
-- so a DELETE of field_value is narrowed to the visible scopes too, by a
-- restrictive policy of its own, as machine_field_scope_visible_delete of V6:
-- its USING reaches no row of a scope the subject does not see. The elements
-- go with their value by the cascade alone; the runtime role deletes none of
-- them directly, so field_value_item carries no policy for DELETE. Neither
-- relation takes an UPDATE. The cascades from the owner are referential actions of the owner
-- of the table, which no forced policy of the runtime role narrows: emptying
-- the trash and removing a section still take the values with their owner.
ALTER TABLE field_value ENABLE ROW LEVEL SECURITY;
ALTER TABLE field_value FORCE ROW LEVEL SECURITY;
CREATE POLICY field_value_tenant_isolation ON field_value
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY field_value_scope_visible ON field_value AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));
CREATE POLICY field_value_scope_visible_delete ON field_value AS RESTRICTIVE FOR DELETE
    USING (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

ALTER TABLE field_value_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE field_value_item FORCE ROW LEVEL SECURITY;
CREATE POLICY field_value_item_tenant_isolation ON field_value_item
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY field_value_item_scope_visible ON field_value_item AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

-- The runtime role holds what create, edit and read need of the two relations,
-- and nothing beyond. No grant of V1 to V9 is withdrawn.
-- field_value, field_value_item: SELECT for read and the answers of create and
-- edit, which show the values of a document, for edit, which compares the
-- values that stand with those it writes, and for the export, which writes
-- them; INSERT for create and edit, which lay a value and its elements down;
-- DELETE on field_value alone, for edit, which writes a field as a whole by
-- deleting the value that stands before it lays the new one down, and deletes
-- the value of a field sent as null; its elements go with it by the cascade,
-- a referential action of the owner of the table, as they go with an owner
-- the emptying of the trash deletes. No DELETE on field_value_item: no call
-- deletes an element by itself. No UPDATE on either: a value is never changed
-- in place, so neither its owner nor its field definition nor an element
-- changes after the insert.
GRANT SELECT, INSERT, DELETE ON field_value TO kumbuka_documents;
GRANT SELECT, INSERT ON field_value_item TO kumbuka_documents;
-- document: UPDATE on schema_version_id, for the act that raises a document to
-- a later schema version, which a later step brings; no call of this step
-- writes it. Today the grant of UPDATE on every column of V2 covers the column
-- already, so this grant changes no privilege the runtime role holds; it is
-- stated so that the column keeps its grant where a later step narrows the
-- grant of V2 to columns. The trigger document_schema_version_held holds an
-- UPDATE of it either way.
GRANT UPDATE (schema_version_id) ON document TO kumbuka_documents;
