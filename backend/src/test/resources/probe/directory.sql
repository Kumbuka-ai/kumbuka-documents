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

-- A section under each of the two seeded documents, a folder row and a tag
-- attachment per tenant (V3), each in the scope of its document.
INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, title, body, language_effective,
                               availability, valid_from, valid_until, protected, existence, version, conflict_token,
                               created_at, updated_at) VALUES
    ('c2e4a6b8-3d5f-4a7c-9e1b-0f2d4c6e8a1b', '{tenant.b}', '6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f',
     'a0c2e4f6-1b3d-4f5a-8c7e-9d0b2a4c6e8f', 'other-section', 1, 'A section of the other tenant',
     'Seeded by the probe fixture.', 'en', 'active', NULL, NULL, false, 'live', 1, '2026-01-01T00:00:00Z',
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('d3f5b7c9-4e6a-4b8d-8f2c-1a3e5d7f9b2c', '{tenant.a}', '1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b',
     'b1d3f5a7-2c4e-4a6b-9d8f-0e1c3b5d7f9a', 'seed-section', 1, 'A seeded section of the bound tenant',
     'Seeded by the probe fixture.', 'en', 'active', NULL, NULL, false, 'live', 1, '2026-01-01T00:00:00Z',
     '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z');

INSERT INTO documents.folder (id, tenant_id, scope_id, selector, title, purpose, withdrawn, conflict_token,
                              created_at, updated_at) VALUES
    ('e4a6c8d0-5f7b-4c9e-9a3d-2b4f6e8a0c3d', '{tenant.b}', '6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f', 'default',
     'Default', 'Seeded by the probe fixture.', false, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z',
     '2026-01-01T00:00:00Z'),
    ('f5b7d9e1-6a8c-4dae-8b4e-3c5a7f9b1d4e', '{tenant.a}', '1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b', 'default',
     'Default', 'Seeded by the probe fixture.', false, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z',
     '2026-01-01T00:00:00Z');

INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, document_id, section_id, token, created_at) VALUES
    ('a6c8e0f2-7b9d-4ebf-9c5f-4d6b8a0c2e5f', '{tenant.b}', '6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f',
     'a0c2e4f6-1b3d-4f5a-8c7e-9d0b2a4c6e8f', NULL, 'seed', '2026-01-01T00:00:00Z'),
    ('b7d9f1a3-8cae-4fc0-8d6a-5e7c9b1d3f6a', '{tenant.a}', '1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b', NULL,
     'd3f5b7c9-4e6a-4b8d-8f2c-1a3e5d7f9b2c', 'seed', '2026-01-01T00:00:00Z');
