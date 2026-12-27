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
-- without a default, one new policy and two new grants; no table, column,
-- constraint, index or policy of V1 to V7 is touched, so the image before it
-- reads what it read and never names the column.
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
-- an INSERT inside a scope the bound tenant and subject see. A restrictive
-- policy for UPDATE adds the same bound to the change of a row, as
-- machine_field_scope_visible_update of V6 does for a machine field: its USING
-- lets an UPDATE (and the row lock of SELECT ... FOR UPDATE, which applies it)
-- reach only a row of a scope the bound subject sees, and its WITH CHECK lets
-- the row leave the UPDATE only in such a scope. Without a bound subject
-- platform.scope_access answers no scope, so an UPDATE changes no row.
CREATE POLICY folder_scope_visible_update ON folder AS RESTRICTIVE FOR UPDATE
    USING (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))
    WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible));

-- folder: INSERT for folder_create, which lays the row of a folder down.
GRANT INSERT ON folder TO kumbuka_documents;
-- UPDATE on the four columns the service changes, and on no other: withdrawn,
-- conflict_token and updated_at for folder_withdraw and folder_restore,
-- first_document_at for the create of the first document of a folder. The
-- column grant also admits the row lock (SELECT ... FOR UPDATE) under which a
-- create and a withdrawal of one folder are serialised. The selector, the
-- title, the purpose, the scope, the tenant, the identity and created_at take
-- no UPDATE: a later step that changes one of them widens the grant
-- additively. No DELETE: a folder is never deleted (REA-0002 S1).
GRANT UPDATE (withdrawn, conflict_token, updated_at, first_document_at) ON folder TO kumbuka_documents;
