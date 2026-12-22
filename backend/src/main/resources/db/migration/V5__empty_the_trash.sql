-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The fifth migration of the documents service: what the emptying of the trash
-- needs, and nothing else. Additive and N-1 compatible (C18.2): one grant, no
-- table, column, constraint, index or policy changed; the image before it reads
-- and writes the same tables as before and never deletes a document.
--
-- empty, a call of the administration surface reserved for a person acting
-- directly, deletes the documents of an explicit list from the trash (REA-0001
-- S12). It deletes the document row alone; its sections, tag attachments,
-- edges and attachment references go with it by the cascades of V3 and V4, and
-- a redirect references no document and stays. The policy
-- document_tenant_isolation of V1 binds a DELETE to the tenant as it binds
-- every other command. No other call deletes a document.
GRANT DELETE ON document TO kumbuka_documents;
