-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The ninth migration of the documents service: the declaration of a folder
-- and its schema versions (REA-0002 S2, S7, D9, D10). folder_declare on the
-- administration surface takes the whole intended declaration of a folder --
-- its title, its purpose, optionally a new selector, and its fields --, checks
-- it, and lays down the next schema version of the folder where its fields
-- differ from the version in force, numbered 1, 2, 3 per folder. Additive and
-- N-1 compatible (C18.2): one new key on folder, five new tables with their
-- keys, checks, policies, six triggers of three functions and grants, and three
-- more columns in the column grant of UPDATE on folder; no table, column, constraint, index, policy
-- or grant of V1 to V8 is dropped or narrowed, so the image before it reads and
-- writes what it did and never reads these tables. A document carries no
-- schema version yet, and no value is checked against one: both come with a
-- later step, which reads these tables and changes none of them.
--
-- THE FORM (D10). A field is a stable field definition of its folder -- its
-- name, its type and its fixed modifiers, laid down with the first schema
-- version that declares the name and never changed but for the one-time setting
-- of acyclic_from_version -- with one membership per schema version that
-- declares it, which carries what changes freely between versions: required,
-- many, the description, maintained, the choice values, the target folders and
-- the resolution obligation. A field a declaration leaves out has no membership
-- in the new version; its definition and its earlier memberships stay. A
-- target folder is stored as the identity of its folder row, never as the text
-- of its selector, so that a rename of the target leaves every membership that
-- points to it valid; default, which has no row (REA-0001 D8), is a flag of its
-- own. No column takes a time of the database (C20.1): the one time,
-- schema_version.created_at, is written by the service from its clock.
--
-- WHAT THE DATABASE DELIBERATELY DOES NOT HOLD HERE, AND WHO DOES. The type
-- names, the modifiers admitted at a type and their compatibility are the
-- service's -- the catalogue of the build and the versioned meta-schema
-- (meta-schema.json) --, so no check pins a type or a rule; the one check on
-- the value of a modifier, ck_schema_version_field_maintained, holds the two
-- values of maintained the service writes. The freedom of the name
-- of an inverse and the invariants across the versions are decided by the
-- service under the lock of the folder row and the lock of the declarations of
-- the scope. The foreign key of edge.field_definition_id (V4) is left to the
-- step of the reference fields, which writes the first edge with origin field.

-- The key the relations of a folder reference, so that the database refuses
-- a field definition, a schema version or a target folder across scopes. id is
-- the primary key of folder, so every row satisfies it.
ALTER TABLE folder ADD CONSTRAINT uq_folder_id_scope UNIQUE (id, scope_id);

-- The schema version of a folder: one per accepted declaration that changed
-- the fields, and always one for the first declaration of the folder, numbered
-- from 1 per folder; never removed (REA-0002 S2, irreversible). It names the
-- version of the meta-schema it was checked against (D9).
CREATE TABLE schema_version (
    id                  uuid        NOT NULL,
    tenant_id           uuid        NOT NULL,
    scope_id            uuid        NOT NULL,
    folder_id           uuid        NOT NULL,
    number              bigint      NOT NULL,
    meta_schema_version integer     NOT NULL,
    created_at          timestamptz NOT NULL,
    -- The transaction that laid the version down, set by the trigger
    -- schema_version_laid_in below, whatever an INSERT sends.
    laid_in             xid8        NOT NULL,
    CONSTRAINT schema_version_pkey PRIMARY KEY (id),
    CONSTRAINT uq_schema_version_id_scope UNIQUE (id, scope_id),
    CONSTRAINT fk_schema_version_folder_scope FOREIGN KEY (folder_id, scope_id) REFERENCES folder (id, scope_id),
    -- One version per number and folder: of two declarations of one folder at
    -- the same moment, which the lock of the folder row serialises, this stays
    -- the last wall. Its index also serves the foreign key above on its leading
    -- column and the read of the version in force.
    CONSTRAINT uq_schema_version_folder_number UNIQUE (folder_id, number),
    CONSTRAINT ck_schema_version_number CHECK (number >= 1),
    CONSTRAINT ck_schema_version_meta_schema CHECK (meta_schema_version >= 1)
);

-- The stable field definition of a folder (D10): its name, unique per folder
-- whether or not the version in force declares it, its type, the name of its
-- paired inverse or none, the schema version it arose with, and the schema
-- version from which acyclic holds, or none.
CREATE TABLE field_definition (
    id                   uuid   NOT NULL,
    tenant_id            uuid   NOT NULL,
    scope_id             uuid   NOT NULL,
    folder_id            uuid   NOT NULL,
    name                 text   NOT NULL,
    type                 text   NOT NULL,
    inverse              text,
    created_in           bigint NOT NULL,
    acyclic_from_version bigint,
    CONSTRAINT field_definition_pkey PRIMARY KEY (id),
    CONSTRAINT uq_field_definition_id_scope UNIQUE (id, scope_id),
    CONSTRAINT fk_field_definition_folder_scope FOREIGN KEY (folder_id, scope_id) REFERENCES folder (id, scope_id),
    -- A name names one definition per folder, for ever: a name keeps its type
    -- and its pairing by construction. Its index also serves the foreign key
    -- above on its leading column and the read of the definitions of a folder.
    CONSTRAINT uq_field_definition_folder_name UNIQUE (folder_id, name),
    -- The versions a definition names are versions of its folder.
    CONSTRAINT fk_field_definition_schema_version_created_in FOREIGN KEY (folder_id, created_in)
        REFERENCES schema_version (folder_id, number),
    CONSTRAINT fk_field_definition_schema_version_acyclic_from FOREIGN KEY (folder_id, acyclic_from_version)
        REFERENCES schema_version (folder_id, number),
    CONSTRAINT ck_field_definition_name CHECK (name ~ '^[a-z][a-z0-9_]{0,62}$'),
    CONSTRAINT ck_field_definition_inverse CHECK (inverse IS NULL OR inverse ~ '^[a-z][a-z0-9_]{0,62}$'),
    CONSTRAINT ck_field_definition_acyclic_from CHECK (acyclic_from_version IS NULL
        OR acyclic_from_version >= created_in)
);

-- The membership of a field definition in a schema version: what the version
-- declares of the field and may change from version to version.
CREATE TABLE schema_version_field (
    id                    uuid    NOT NULL,
    tenant_id             uuid    NOT NULL,
    scope_id              uuid    NOT NULL,
    schema_version_id     uuid    NOT NULL,
    field_definition_id   uuid    NOT NULL,
    ordinal               integer NOT NULL,
    required              boolean NOT NULL,
    many                  boolean NOT NULL,
    description           text,
    maintained            text    NOT NULL,
    resolution_obligation boolean NOT NULL,
    -- The transaction that laid the membership down, set by the trigger
    -- schema_version_field_laid_in below, whatever an INSERT sends.
    laid_in               xid8    NOT NULL,
    CONSTRAINT schema_version_field_pkey PRIMARY KEY (id),
    CONSTRAINT uq_schema_version_field_id_scope UNIQUE (id, scope_id),
    CONSTRAINT fk_schema_version_field_schema_version_scope FOREIGN KEY (schema_version_id, scope_id)
        REFERENCES schema_version (id, scope_id),
    CONSTRAINT fk_schema_version_field_field_definition_scope FOREIGN KEY (field_definition_id, scope_id)
        REFERENCES field_definition (id, scope_id),
    -- A definition is a member of a version once; the index also serves the
    -- foreign key of the version on its leading column and the read of the
    -- members of a version.
    CONSTRAINT uq_schema_version_field_member UNIQUE (schema_version_id, field_definition_id),
    -- The place of the field in the declaration, which a read gives back.
    CONSTRAINT uq_schema_version_field_ordinal UNIQUE (schema_version_id, ordinal),
    CONSTRAINT ck_schema_version_field_maintained CHECK (maintained IN ('caller', 'machine'))
);

-- The foreign key from a membership to its definition is served by an index of
-- its own: no unique index leads with field_definition_id.
CREATE INDEX idx_schema_version_field_definition ON schema_version_field (field_definition_id);

-- A value of a field of type choice in one membership, in its order.
CREATE TABLE schema_choice_value (
    id                      uuid    NOT NULL,
    tenant_id               uuid    NOT NULL,
    scope_id                uuid    NOT NULL,
    schema_version_field_id uuid    NOT NULL,
    name                    text    NOT NULL,
    description             text,
    ordinal                 integer NOT NULL,
    CONSTRAINT schema_choice_value_pkey PRIMARY KEY (id),
    CONSTRAINT fk_schema_choice_value_schema_version_field_scope FOREIGN KEY (schema_version_field_id, scope_id)
        REFERENCES schema_version_field (id, scope_id),
    -- A name once per membership; the index also serves the foreign key above
    -- on its leading column.
    CONSTRAINT uq_schema_choice_value_name UNIQUE (schema_version_field_id, name),
    CONSTRAINT uq_schema_choice_value_ordinal UNIQUE (schema_version_field_id, ordinal)
);

-- A target folder of a membership of a field of type ref, in its order: the
-- identity of a folder row of the same scope, or default, which has no row.
CREATE TABLE schema_target_folder (
    id                      uuid    NOT NULL,
    tenant_id               uuid    NOT NULL,
    scope_id                uuid    NOT NULL,
    schema_version_field_id uuid    NOT NULL,
    folder_id               uuid,
    target_default          boolean NOT NULL,
    ordinal                 integer NOT NULL,
    CONSTRAINT schema_target_folder_pkey PRIMARY KEY (id),
    CONSTRAINT fk_schema_target_folder_schema_version_field_scope FOREIGN KEY (schema_version_field_id, scope_id)
        REFERENCES schema_version_field (id, scope_id),
    -- A target folder is a folder of the scope of the membership.
    CONSTRAINT fk_schema_target_folder_folder_scope FOREIGN KEY (folder_id, scope_id) REFERENCES folder (id, scope_id),
    -- Exactly one of the two: a folder row, or default.
    CONSTRAINT ck_schema_target_folder_one_target CHECK ((folder_id IS NULL) = target_default),
    -- A folder once per membership; the index also serves the foreign key of
    -- the membership on its leading column. default once per membership by the
    -- partial index below.
    CONSTRAINT uq_schema_target_folder_folder UNIQUE (schema_version_field_id, folder_id),
    CONSTRAINT uq_schema_target_folder_ordinal UNIQUE (schema_version_field_id, ordinal)
);

CREATE UNIQUE INDEX uq_schema_target_folder_default ON schema_target_folder (schema_version_field_id)
    WHERE target_default;

-- The foreign key from a target to its folder row is served by an index of its
-- own: no unique index leads with folder_id.
CREATE INDEX idx_schema_target_folder_folder ON schema_target_folder (folder_id);

-- acyclic_from_version is set once, from empty to the schema version from which
-- acyclic holds, and never changed or emptied again (REA-0002 S7: acyclic is
-- added, never removed). A check sees only the new row, so a trigger holds it:
-- an UPDATE that changes a value once set is refused, whoever makes it.
CREATE FUNCTION field_definition_acyclic_once() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = documents, pg_temp
AS $$
BEGIN
    IF OLD.acyclic_from_version IS NOT NULL
            AND NEW.acyclic_from_version IS DISTINCT FROM OLD.acyclic_from_version THEN
        RAISE EXCEPTION 'acyclic_from_version of a field definition is set once and never changed'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER field_definition_acyclic_once BEFORE UPDATE ON field_definition
    FOR EACH ROW EXECUTE FUNCTION field_definition_acyclic_once();

-- A schema version is closed once the transaction that laid it down has
-- committed: its memberships, the values of a choice and the target folders
-- are laid down in that transaction and in no later one, so that nothing a
-- later INSERT adds is read as part of a version long fixed (REA-0002 S2,
-- irreversible). A check sees only the new row, so triggers hold it.
--
-- THE PROOF. schema_version and schema_version_field carry laid_in, the
-- full transaction id (xid8, with its epoch, so that no transaction after a
-- wraparound takes the id of an old one) of the transaction that inserted the
-- row. A BEFORE INSERT trigger sets it to pg_current_xact_id() whatever the
-- INSERT sends, so no caller sets it, and the runtime role holds no UPDATE on
-- either table. pg_current_xact_id() answers the id of the top-level
-- transaction, also inside a subtransaction, so a parent laid down under a
-- savepoint carries the id of the transaction that holds the savepoint.
--
-- THE CLOSURE. After a membership is inserted, its schema version, and after a
-- value or a target folder, its membership, must be found, of the same tenant
-- and scope, and laid down by the current transaction. A parent that does not
-- exist, or one of another scope, is refused first by the composite foreign key
-- of the relation (foreign_key_violation): its internal trigger (named
-- RI_ConstraintTrigger_...) fires before the closure, as triggers of one kind
-- fire in the order of their names. The branch NOT FOUND of the function is the
-- second wall, which holds where that foreign key is missing. What reaches the
-- function and fails it -- a parent of another tenant, a parent laid down by
-- another transaction, and, without the foreign key, a parent not found or of
-- another scope -- the function refuses (check_violation). Every row of the
-- three is a child of a row so held, so the rule closes the whole version. The
-- triggers fire after the row is inserted, so the policies of the relation have
-- decided first: a row outside the bound tenant or the visible scopes is
-- refused by them.
--
-- THE SEARCH PATH. Both functions read and name the tables of this schema
-- qualified, and run with search_path = documents, pg_temp, pg_temp last, so
-- that a temporary table of the session never stands in for a parent.
-- EXECUTE on the functions is revoked from PUBLIC: a trigger fires them, no
-- role calls them.
CREATE FUNCTION schema_version_laid_in() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = documents, pg_temp
AS $$
BEGIN
    NEW.laid_in := pg_current_xact_id();
    RETURN NEW;
END
$$;

CREATE TRIGGER schema_version_laid_in BEFORE INSERT ON schema_version
    FOR EACH ROW EXECUTE FUNCTION schema_version_laid_in();
CREATE TRIGGER schema_version_field_laid_in BEFORE INSERT ON schema_version_field
    FOR EACH ROW EXECUTE FUNCTION schema_version_laid_in();

CREATE FUNCTION schema_version_child_in_its_transaction() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = documents, pg_temp
AS $$
DECLARE
    parent_laid_in xid8;
    parent_tenant  uuid;
    parent_scope   uuid;
BEGIN
    IF TG_TABLE_NAME = 'schema_version_field' THEN
        SELECT v.laid_in, v.tenant_id, v.scope_id INTO parent_laid_in, parent_tenant, parent_scope
            FROM documents.schema_version v WHERE v.id = NEW.schema_version_id;
    ELSE
        SELECT m.laid_in, m.tenant_id, m.scope_id INTO parent_laid_in, parent_tenant, parent_scope
            FROM documents.schema_version_field m WHERE m.id = NEW.schema_version_field_id;
    END IF;
    IF NOT FOUND OR parent_tenant IS DISTINCT FROM NEW.tenant_id OR parent_scope IS DISTINCT FROM NEW.scope_id
            OR parent_laid_in IS DISTINCT FROM pg_current_xact_id() THEN
        RAISE EXCEPTION '% is laid down only in the transaction that lays down its schema version', TG_TABLE_NAME
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER schema_version_field_in_its_transaction AFTER INSERT ON schema_version_field
    FOR EACH ROW EXECUTE FUNCTION schema_version_child_in_its_transaction();
CREATE TRIGGER schema_choice_value_in_its_transaction AFTER INSERT ON schema_choice_value
    FOR EACH ROW EXECUTE FUNCTION schema_version_child_in_its_transaction();
CREATE TRIGGER schema_target_folder_in_its_transaction AFTER INSERT ON schema_target_folder
    FOR EACH ROW EXECUTE FUNCTION schema_version_child_in_its_transaction();

REVOKE EXECUTE ON FUNCTION field_definition_acyclic_once() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION schema_version_laid_in() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION schema_version_child_in_its_transaction() FROM PUBLIC;

-- Every relation is bound to its tenant by a forced policy on the binding the
-- tenancy template sets per transaction (C19.4), and a row is written only
-- into a scope the bound tenant and subject see, as machine_field_scope_visible
-- of V6 holds it: restrictive, so it holds beside the tenant policy and never
-- widens it. field_definition takes the one UPDATE of acyclic_from_version, so
-- an UPDATE of it is narrowed to the visible scopes too, as
-- folder_scope_visible_update of V8 narrows the update of a folder row: its
-- USING reaches no row of a scope the subject does not see, and its WITH CHECK
-- refuses a row that an UPDATE would move into one. The other four take no
-- UPDATE and no DELETE.
ALTER TABLE schema_version ENABLE ROW LEVEL SECURITY;
ALTER TABLE schema_version FORCE ROW LEVEL SECURITY;
CREATE POLICY schema_version_tenant_isolation ON schema_version
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY schema_version_scope_visible ON schema_version AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

ALTER TABLE field_definition ENABLE ROW LEVEL SECURITY;
ALTER TABLE field_definition FORCE ROW LEVEL SECURITY;
CREATE POLICY field_definition_tenant_isolation ON field_definition
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY field_definition_scope_visible ON field_definition AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));
CREATE POLICY field_definition_scope_visible_update ON field_definition AS RESTRICTIVE FOR UPDATE
    USING (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

ALTER TABLE schema_version_field ENABLE ROW LEVEL SECURITY;
ALTER TABLE schema_version_field FORCE ROW LEVEL SECURITY;
CREATE POLICY schema_version_field_tenant_isolation ON schema_version_field
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY schema_version_field_scope_visible ON schema_version_field AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

ALTER TABLE schema_choice_value ENABLE ROW LEVEL SECURITY;
ALTER TABLE schema_choice_value FORCE ROW LEVEL SECURITY;
CREATE POLICY schema_choice_value_tenant_isolation ON schema_choice_value
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY schema_choice_value_scope_visible ON schema_choice_value AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

ALTER TABLE schema_target_folder ENABLE ROW LEVEL SECURITY;
ALTER TABLE schema_target_folder FORCE ROW LEVEL SECURITY;
CREATE POLICY schema_target_folder_tenant_isolation ON schema_target_folder
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE POLICY schema_target_folder_scope_visible ON schema_target_folder AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

-- The runtime role holds what folder_declare and folder_read need of each
-- relation, and nothing beyond. No grant of V1 to V8 is withdrawn.
-- schema_version: SELECT for folder_read, which shows the version in force,
-- and for folder_declare, which reads it to compare and numbers the next;
-- INSERT for folder_declare, which lays the next version down. No UPDATE and
-- no DELETE: a schema version is never changed or removed (REA-0002 S2).
GRANT SELECT, INSERT ON schema_version TO kumbuka_documents;
-- field_definition: SELECT for folder_read and for folder_declare, which holds
-- every name a folder ever declared, the inverses of the scope and the fixed
-- properties against the declaration; INSERT for folder_declare on a name the
-- folder declares for the first time. No DELETE: a definition stays.
GRANT SELECT, INSERT ON field_definition TO kumbuka_documents;
-- UPDATE on acyclic_from_version alone, for folder_declare, which adds acyclic
-- to a field in a later version; the trigger above refuses a second change.
-- The name, the type, the inverse and the version of origin take no UPDATE:
-- a definition is never changed (D10).
GRANT UPDATE (acyclic_from_version) ON field_definition TO kumbuka_documents;
-- schema_version_field, schema_choice_value, schema_target_folder: SELECT for
-- folder_read and for folder_declare, which compares the fields of the version
-- in force with the declaration; INSERT for folder_declare, which lays down the
-- members of a new version with their values and target folders. No UPDATE
-- and no DELETE: what a version declared stays as it was declared.
GRANT SELECT, INSERT ON schema_version_field TO kumbuka_documents;
GRANT SELECT, INSERT ON schema_choice_value TO kumbuka_documents;
GRANT SELECT, INSERT ON schema_target_folder TO kumbuka_documents;
-- folder: UPDATE on the selector, the title and the purpose besides the four
-- columns of V8, for folder_declare, which changes the title and the purpose of
-- a folder and renames its selector while no document was laid down under it
-- (REA-0002 S1); the check ck_folder_selector_reserved and uq_folder_selector
-- of V3 hold a renamed row as they hold an inserted one. The scope, the tenant,
-- the identity and created_at still take no UPDATE, and the table no DELETE.
GRANT UPDATE (selector, title, purpose) ON folder TO kumbuka_documents;
