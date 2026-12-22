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
-- tenants, so that the database probes tell a policy apart from an empty table,
-- and the vocabulary declares the token the seeded tag attachments carry.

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

-- The vocabulary of tags (platform.tag, the base table of platform.tag_access):
-- the token the seeded tag attachments below carry, declared in the scope of
-- each seeded document, as the platform declares a tag before any service
-- attaches it.
INSERT INTO platform.tag (tenant_id, scope_id, token, created_by) VALUES
    ('{tenant.b}', '6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f', 'seed', 'seed'),
    ('{tenant.a}', '1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b', 'seed', 'seed');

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

-- An edge, an attachment reference, a redirect and an export job per tenant
-- (V4): the edge from the seeded document, the reference from the seeded
-- section, the redirect and the export job in the scope of the seeded
-- document. The export job is finished, so that it holds no scope's one place
-- for a waiting or running job.
INSERT INTO documents.edge (id, tenant_id, scope_id, document_id, section_id, origin, field_definition_id,
                            target_address, target_scope, state, created_at) VALUES
    ('c8e0a2b4-9d1f-4a3c-8e5b-6f7d9c1e3a5b', '{tenant.b}', '6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f',
     'a0c2e4f6-1b3d-4f5a-8c7e-9d0b2a4c6e8f', NULL, 'prose', NULL, 'documents://other-documents/default/absent',
     'other-documents', 'unresolved', '2026-01-01T00:00:00Z'),
    ('d9f1b3c5-0e2a-4b4d-9f6c-7a8e0d2f4b6c', '{tenant.a}', '1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b',
     'b1d3f5a7-2c4e-4a6b-9d8f-0e1c3b5d7f9a', NULL, 'prose', NULL, 'documents://seed-documents/default/absent',
     'seed-documents', 'unresolved', '2026-01-01T00:00:00Z');

INSERT INTO documents.attachment_reference (id, tenant_id, scope_id, section_id, kind, sha256, created_at) VALUES
    ('e0a2c4d6-1f3b-4c5e-8a7d-8b9f1e3a5c7d', '{tenant.b}', '6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f',
     'c2e4a6b8-3d5f-4a7c-9e1b-0f2d4c6e8a1b', 'image',
     'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855', '2026-01-01T00:00:00Z'),
    ('f1b3d5e7-2a4c-4d6f-9b8e-9c0a2f4b6d8e', '{tenant.a}', '1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b',
     'd3f5b7c9-4e6a-4b8d-8f2c-1a3e5d7f9b2c', 'image',
     'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855', '2026-01-01T00:00:00Z');

INSERT INTO documents.redirect (id, tenant_id, scope_id, former_address, current_address, created_at, updated_at) VALUES
    ('a2c4e6f8-3b5d-4e7a-8c9f-0d1b3a5c7e9f', '{tenant.b}', '6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f',
     'default/former-other-document', 'default/other-document', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
    ('b3d5f7a9-4c6e-4f8b-9d0a-1e2c4b6d8f0a', '{tenant.a}', '1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b',
     'default/former-seed-document', 'default/seed-document', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z');

INSERT INTO documents.export_job (id, tenant_id, scope_id, state, selection, requested_by, created_at, started_at,
                                  finished_at, error, archive_digest) VALUES
    ('c4e6a8b0-5d7f-4a9c-8e1b-2f3d5c7e9a1b', '{tenant.b}', '6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f', 'done', NULL,
     '{subject.other}', '2026-01-01T00:00:00Z', '2026-01-01T00:00:01Z', '2026-01-01T00:00:02Z', NULL,
     'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'),
    ('d5f7b9c1-6e8a-4bad-9f2c-3a4e6d8f0b2c', '{tenant.a}', '1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b', 'done', NULL,
     '{subject.writer}', '2026-01-01T00:00:00Z', '2026-01-01T00:00:01Z', '2026-01-01T00:00:02Z', NULL,
     'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855');

-- A machine-maintained field per tenant (V6): a derived summary on the
-- document of the other tenant and on the section of the bound tenant, each in
-- the scope of its owner, written by a model the seed names.
INSERT INTO documents.machine_field (id, tenant_id, scope_id, document_id, section_id, name, value, written_by,
                                     model, node, witnessed, input_version, written_at) VALUES
    ('6f662b09-d307-4999-b856-95baa38ec12d', '{tenant.b}', '6b8d0f2a-4c6e-4b8a-9d1f-3a5c7e9b1d2f',
     'a0c2e4f6-1b3d-4f5a-8c7e-9d0b2a4c6e8f', NULL, 'summary', '"Seeded by the probe fixture."', 'seed',
     'seed-model', NULL, false, 1, '2026-01-01T00:00:00Z'),
    ('aadc5275-21dc-47b4-9a33-71b6d2dcb70f', '{tenant.a}', '1b3d5f7a-2c4e-4a6c-8e0b-9d1f3a5c7e2b', NULL,
     'd3f5b7c9-4e6a-4b8d-8f2c-1a3e5d7f9b2c', 'summary', '"Seeded by the probe fixture."', 'seed',
     'seed-model', NULL, false, 1, '2026-01-01T00:00:00Z');
