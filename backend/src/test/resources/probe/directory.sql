-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The scopes and members the platform keeps for the documents service, and the
-- seed of the database probes. Run by the kit once the service has migrated its
-- schema, as the owner of the database, past every policy.
--
-- THE SCOPES. In the tenant the service is bound to: the visible scope, a locked
-- one, and a scope that holds a seeded document. In the other tenant: a scope
-- with one document. The read contract answers a scope to every active member
-- of its tenant (platform.scope_access); which permissions of the service a
-- member holds there comes from the system roles of its token
-- (platform.SystemRoles), the realm roles the profile names under
-- settings.Identity.
--
-- THE MEMBERS. The two writers (realm role owner) and the reader (realm role
-- documents-reader) are members of the tenant the service is bound to, so they
-- see its three scopes, the locked one included; the member of the other tenant
-- is a member of that tenant alone. The identity without a role is no member:
-- the fixture grants it nothing, so it sees no scope, which it would not either
-- as a member, because its token carries no role that grants a permission of
-- the service.
--
-- THE SEED. Every tenant-bound table of the schema documents holds rows of both
-- tenants, so that the database probes tell a policy apart from an empty table.

INSERT INTO platform.scope (id, tenant_id, slug, kind, locked) VALUES
    ('3d1f5b7a-9c2e-4a6b-8d0f-2e4c6a8b0d1f', '{tenant.a}', 'probe-documents', 'project', false),
    ('8e0a2c4f-6b1d-4e3a-9c5f-7d2b4a6e8c0b', '{tenant.a}', 'locked-documents', 'project', true),
    ('1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b', '{tenant.a}', 'seed-documents', 'project', false),
    ('6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f', '{tenant.b}', 'other-documents', 'project', false);

INSERT INTO platform.user_account (tenant_id, subject) VALUES
    ('{tenant.a}', '{subject.writer}'),
    ('{tenant.a}', '{subject.second}'),
    ('{tenant.a}', '{subject.reader}'),
    ('{tenant.b}', '{subject.other}');

INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, purpose, language, existence, version,
                                conflict_token, created_at, updated_at) VALUES
    ('a0c2e4f6-1b3d-4f5a-8c7e-9d0b2a4c6e8f', '{tenant.b}', '6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f', 'default',
     'other-document', 'A document of the other tenant', 'Seeded by the probe fixture.', 'en', 'live', 1,
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('b1d3f5a7-2c4e-4a6b-9d8f-0e1c3b5d7f9a', '{tenant.a}', '1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b', 'default',
     'seed-document', 'A seeded document of the bound tenant', 'Seeded by the probe fixture.', 'en', 'live', 1,
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z');

INSERT INTO documents.idempotency_key (tenant_id, scope_id, caller, key, fingerprint, object_id, first_seen_at) VALUES
    ('{tenant.a}', '1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b', 'seed', 'seed-a', 'seed',
     'b1d3f5a7-2c4e-4a6b-9d8f-0e1c3b5d7f9a', '2026-01-01T00:00:00Z'),
    ('{tenant.b}', '6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f', 'seed', 'seed-b', 'seed',
     'a0c2e4f6-1b3d-4f5a-8c7e-9d0b2a4c6e8f', '2026-01-01T00:00:00Z');
