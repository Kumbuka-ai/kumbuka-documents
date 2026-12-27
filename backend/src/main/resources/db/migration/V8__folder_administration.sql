-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The eighth migration of the documents service: the administration of the
-- folders of a scope (REA-0002 S1, S14). A folder other than default is a row
-- of folder, laid down by folder_create on the administration surface,
-- withdrawn by folder_withdraw and restored by folder_restore; no call deletes
-- one. Additive and N-1 compatible (C18.2): one new column, nullable and
-- without a default, and two new grants; no table, column, constraint, index
-- or policy of V1 to V7 is touched, so the image before it reads what it read
-- and never names the column.
--
-- WHAT THE COLUMN CARRIES. first_document_at is the time the first document
-- was laid down under the folder, set by the create of that document in its
-- own transaction where it is empty and never emptied again: an emptied trash
-- deletes the rows of documents, so the time could not be found afterwards.
-- The rename of a selector, which a later step admits only before the first
-- document, reads it; this step writes it and reads it for nothing. The row of
-- default, which no call of this step lays down, carries none.
ALTER TABLE folder ADD COLUMN first_document_at timestamptz NULL;

-- The policies of V3 stay as they are: folder_tenant_isolation binds every
-- statement to the tenant of the transaction, and folder_scope_visible keeps
-- an INSERT inside a scope the bound tenant and subject see.
--
-- folder: INSERT for folder_create, which lays down the row of a folder;
-- UPDATE for folder_withdraw and folder_restore, which set withdrawn, the
-- time and the conflict token, for the create of a document, which sets
-- first_document_at, and for the row lock (SELECT ... FOR UPDATE) under which
-- the create of a document and a withdrawal of its folder are serialised. No
-- DELETE: a folder is never deleted (REA-0002 S1).
GRANT INSERT, UPDATE ON folder TO kumbuka_documents;
