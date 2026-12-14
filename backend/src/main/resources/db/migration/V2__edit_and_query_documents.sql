-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The second migration of the documents service: what edit and query need,
-- and nothing else. Additive and N-1 compatible (C18.2): a grant and an index,
-- no column, no constraint, no policy changed; the image before it reads and
-- writes the same table as before.
--
-- edit changes the head of a document under its conflict token and locks the
-- row before it compares the token (C10.2, C11.1); both the row lock
-- (SELECT ... FOR UPDATE) and the change need UPDATE. The runtime role keeps
-- no DELETE on a document: no verb of this step removes one. The policy of
-- V1 binds an UPDATE to the tenant as it binds every other command; the
-- columns that place a document -- tenant, scope, folder, slug -- are never
-- written by the service after the insert.
GRANT UPDATE ON document TO kumbuka_documents;

-- query pages the documents of one folder by keyset (ADR-0049, C9.3). The sort
-- by slug is served by uq_document_address (tenant_id, scope_id, folder, slug);
-- the sort by created_at, with the slug as its last key, by this index.
CREATE INDEX idx_document_folder_created_at ON document (tenant_id, scope_id, folder, created_at, slug);
