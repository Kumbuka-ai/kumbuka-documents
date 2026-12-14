-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The first migration of the documents service: the document, the head of the
-- first kind of object of the service, and the idempotency ledger (C10.4).
-- Additive as held by its author, as every migration after it is to be (C18.2).
-- Applied once, it is never edited again; a change is a new migration.
--
-- The scopes are not the service's. They are read from the platform's read
-- contract, the view platform.scope_access, on which the platform grants the
-- runtime role SELECT; this migration creates nothing in a foreign schema and
-- grants nothing there. It reads the view once, by name, in the policy that
-- keeps a document inside a scope the bound subject sees, so the platform's
-- schema and its view stand before this migration runs, and the migrating role
-- holds USAGE on the schema platform to name it.
--
-- WHAT LATER STEPS ADD, AND WHY NOTHING HERE STANDS IN THEIR WAY. Sections,
-- folder settings, edges, the trash and the enterprise line add relations and
-- columns; none needs a check of this file loosened. The folder carries no
-- check that pins it to default (further folders are additive), the bounds of
-- title, purpose and slug are the application's (provisional until measured),
-- and the one value list a check holds, existence, already admits the states
-- of both editions.

-- Neither the migrator, which owns every relation here, nor the runtime role may
-- be exempt from row level security: the chain refuses, it does not repair
-- (ADR-0005, C19.4).
DO $$
DECLARE
    is_super  boolean;
    is_bypass boolean;
BEGIN
    SELECT rolsuper, rolbypassrls INTO is_super, is_bypass FROM pg_catalog.pg_roles WHERE rolname = current_user;
    IF is_super OR is_bypass THEN
        RAISE EXCEPTION 'the migrating role % carries superuser=% bypassrls=%; migrate as a role that carries '
            'neither', current_user, is_super, is_bypass;
    END IF;
    SELECT rolsuper, rolbypassrls INTO is_super, is_bypass FROM pg_catalog.pg_roles
        WHERE rolname = 'kumbuka_documents';
    IF NOT FOUND THEN
        RAISE EXCEPTION 'the runtime role kumbuka_documents does not exist; the platform creates it before the '
            'first start';
    END IF;
    IF is_super OR is_bypass THEN
        RAISE EXCEPTION 'the runtime role kumbuka_documents carries superuser=% bypassrls=%; either makes every '
            'policy of this schema inert, so recreate the role without them', is_super, is_bypass;
    END IF;
END
$$;

-- The document, the head the community edition holds (the data model of both
-- editions). Its address is scope, folder and slug; the slug is frozen at
-- creation and unique per scope and folder. scope_id is the scope's technical
-- identity as platform.scope_access publishes it. Every time is written by the
-- service from its clock (C20.1); no column takes a time of the database.
CREATE TABLE document (
    id             uuid        NOT NULL,
    tenant_id      uuid        NOT NULL,
    scope_id       uuid        NOT NULL,
    folder         text        NOT NULL,
    slug           text        NOT NULL,
    title          text        NOT NULL,
    purpose        text        NOT NULL,
    language       text        NOT NULL,
    summary        text,
    existence      text        NOT NULL,
    trashed_by     text,
    trashed_at     timestamptz,
    version        bigint      NOT NULL,
    conflict_token timestamptz NOT NULL,
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    CONSTRAINT document_pkey PRIMARY KEY (id),
    -- One document per address; a second create on it is refused, never numbered (DEC-0013).
    CONSTRAINT uq_document_address UNIQUE (tenant_id, scope_id, folder, slug),
    -- The key a relation hanging on a document references, so that the database
    -- refuses a reference across scopes (REA-0001 S3).
    CONSTRAINT uq_document_id_scope UNIQUE (id, scope_id),
    -- The states of both editions: the enterprise line changes no community table.
    CONSTRAINT ck_document_existence CHECK (existence IN ('live', 'trashed', 'tombstone'))
);

-- The idempotency ledger: a key per caller, held 24 hours (C10.4).
CREATE TABLE idempotency_key (
    id            bigserial   PRIMARY KEY,
    tenant_id     uuid        NOT NULL,
    scope_id      uuid        NOT NULL,
    caller        text        NOT NULL,
    key           text        NOT NULL,
    fingerprint   text        NOT NULL,
    object_id     uuid        NOT NULL,
    first_seen_at timestamptz NOT NULL,
    CONSTRAINT uq_idempotency_key_caller UNIQUE (tenant_id, caller, key)
);

-- Every relation is bound to its tenant by a forced policy on the binding the
-- tenancy template sets per transaction (C19.4).
ALTER TABLE document ENABLE ROW LEVEL SECURITY;
ALTER TABLE document FORCE ROW LEVEL SECURITY;
CREATE POLICY document_tenant_isolation ON document
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

-- A document is written only into a scope the bound tenant and subject see:
-- the database refuses it, not only the application. Restrictive, so it holds
-- beside the tenant policy and never widens it. platform.scope_access answers
-- for app.tenant_id and app.subject alone, so a write without both bound
-- matches no scope and is refused.
CREATE POLICY document_scope_visible ON document AS RESTRICTIVE FOR INSERT
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

ALTER TABLE idempotency_key ENABLE ROW LEVEL SECURITY;
ALTER TABLE idempotency_key FORCE ROW LEVEL SECURITY;
CREATE POLICY idempotency_key_tenant_isolation ON idempotency_key
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);

-- The runtime role reaches the schema and holds what the two verbs do, table by
-- table: nothing on the migration history, nothing that lets it create, and no
-- UPDATE or DELETE on a document, which no verb of this step changes.
REVOKE ALL ON SCHEMA documents FROM PUBLIC;
GRANT USAGE ON SCHEMA documents TO kumbuka_documents;
GRANT SELECT, INSERT ON document TO kumbuka_documents;
GRANT SELECT, INSERT, DELETE ON idempotency_key TO kumbuka_documents;
GRANT USAGE ON SEQUENCE idempotency_key_id_seq TO kumbuka_documents;
