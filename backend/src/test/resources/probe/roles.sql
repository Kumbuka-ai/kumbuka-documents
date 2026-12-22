-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- What the platform lays down for the documents service before its first start,
-- as ci/start-probe.sh lays it down: the two roles of the service and the
-- platform's read contract the service resolves its scopes against (REA-0001 S2).
-- Run by the kit before the service starts, as the owner of the database.
--
-- THE ROLES. The migrator documents_migrator, which owns the schema documents
-- and everything in it, and the runtime role kumbuka_documents, which the
-- service's pool connects as (C19.4). Neither is a superuser or carries
-- BYPASSRLS. Roles belong to the database cluster, which the services of one
-- run share, so each is created only where it is missing. The passwords are
-- test credentials of this fixture, named again in the profile.
--
-- THE SUBSTRATE. The schema platform, owned by the platform's role kumbuka
-- (neither a superuser nor BYPASSRLS), its base tables of scopes and members
-- under forced row level security, the view platform.scope_access with its
-- own tenant and subject predicate, and the vocabulary of tags as the migration
-- V26__platform_tag_vocabulary.sql of kumbuka-server lays it down: the table
-- platform.tag under forced row level security and the view platform.tag_access
-- joined with platform.scope_access. The runtime role holds USAGE on the schema
-- and SELECT on the two views and nothing on the base tables; the migrator holds
-- USAGE on the schema, to name the view in the policy of V1. The service's
-- migrations create none of it. The schema is the database's, so it is laid down
-- for every database the kit creates.

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'documents_migrator') THEN
        CREATE ROLE documents_migrator LOGIN PASSWORD 'kit-test-only-migrator' CREATEROLE NOSUPERUSER NOBYPASSRLS;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'kumbuka_documents') THEN
        CREATE ROLE kumbuka_documents LOGIN PASSWORD 'kit-test-only-runtime' NOSUPERUSER NOBYPASSRLS;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'kumbuka') THEN
        CREATE ROLE kumbuka NOLOGIN NOSUPERUSER NOBYPASSRLS;
    END IF;
END
$$;

GRANT CREATE ON DATABASE {database.name} TO documents_migrator;

CREATE SCHEMA platform AUTHORIZATION kumbuka;
REVOKE ALL ON SCHEMA platform FROM PUBLIC;
CREATE TABLE platform.scope (id uuid PRIMARY KEY, tenant_id uuid NOT NULL, slug text NOT NULL, kind text NOT NULL,
    archived boolean NOT NULL DEFAULT false, locked boolean NOT NULL DEFAULT false, created_by text);
CREATE TABLE platform.user_account (id bigserial PRIMARY KEY, tenant_id uuid NOT NULL, subject text NOT NULL,
    status text NOT NULL DEFAULT 'active', muted boolean NOT NULL DEFAULT false);
ALTER TABLE platform.scope ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.scope FORCE ROW LEVEL SECURITY;
CREATE POLICY scope_tenant_isolation ON platform.scope
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
ALTER TABLE platform.user_account ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.user_account FORCE ROW LEVEL SECURITY;
CREATE POLICY user_account_tenant_isolation ON platform.user_account
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE VIEW platform.scope_access AS
    SELECT s.id AS scope_id, s.tenant_id AS tenant_id, s.slug AS slug, s.archived AS archived, s.kind AS kind,
           s.locked AS locked, (NOT s.locked AND (s.kind = 'private' OR NOT ua.muted)) AS can_write
    FROM platform.scope s
    JOIN platform.user_account ua ON ua.tenant_id = s.tenant_id
    WHERE s.tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
      AND ua.subject = NULLIF(current_setting('app.subject', true), '')
      AND ua.status = 'active'
      AND (s.kind <> 'private' OR s.created_by IS NULL
           OR s.created_by = NULLIF(current_setting('app.subject', true), ''));
ALTER TABLE platform.scope OWNER TO kumbuka;
ALTER TABLE platform.user_account OWNER TO kumbuka;
ALTER VIEW platform.scope_access OWNER TO kumbuka;
CREATE TABLE platform.tag (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id    uuid        NOT NULL,
    scope_id     uuid        NOT NULL REFERENCES platform.scope(id) ON DELETE CASCADE,
    token        text        NOT NULL
                 CONSTRAINT tag_token_format CHECK (token ~ '^[a-z0-9][a-z0-9:-]{0,62}$'),
    description  text        NULL
                 CONSTRAINT tag_description_length CHECK (char_length(description) <= 500),
    status       text        NOT NULL DEFAULT 'declared'
                 CONSTRAINT tag_status_values CHECK (status IN ('declared', 'withdrawn')),
    created_by   text        NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    withdrawn_at timestamptz NULL,
    CONSTRAINT uq_tag_scope_token UNIQUE (scope_id, token)
);
ALTER TABLE platform.tag ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.tag FORCE ROW LEVEL SECURITY;
CREATE POLICY tag_tenant_isolation ON platform.tag
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE VIEW platform.tag_access AS
    SELECT t.id AS tag_id, t.scope_id AS scope_id, t.token AS token, t.description AS description,
           t.status AS status
    FROM platform.tag t
    JOIN platform.scope_access sa ON sa.scope_id = t.scope_id;
ALTER TABLE platform.tag OWNER TO kumbuka;
ALTER VIEW platform.tag_access OWNER TO kumbuka;
GRANT USAGE ON SCHEMA platform TO kumbuka_documents;
GRANT SELECT ON platform.scope_access TO kumbuka_documents;
GRANT SELECT ON platform.tag_access TO kumbuka_documents;
GRANT USAGE ON SCHEMA platform TO documents_migrator;
