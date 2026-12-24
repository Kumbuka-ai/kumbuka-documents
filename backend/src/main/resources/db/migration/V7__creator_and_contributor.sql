-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The seventh migration of the documents service: who laid a document or a
-- section down and who changed it last (the concept of the documents, section
-- 4, "Platform fields", named after Dublin Core). Additive and N-1 compatible
-- (C18.2): four new columns, each nullable and without a default; no table,
-- column, constraint, index, policy or grant of V1 to V6 is touched, so the
-- image before it reads and writes what it did and never names these columns.
--
-- WHAT THE COLUMNS CARRY. creator is the subject of the call that laid the
-- object down, as trashed_by names the subject of a trash: the identity of the
-- call, never an argument of it. The service sets it once, on the insert, and
-- never changes it. contributor is the subject of the call that set updated_at
-- of the same object last; the service sets the two at the same place, so that
-- on the insert contributor is the creator. It is one identity, that of the
-- last change, not a list of everyone who took part.
--
-- WHY THEY MAY BE EMPTY. For a row laid down before this migration, or by the
-- image before it, no identity is known, and a guessed one would be more wrong
-- than a missing one: nothing is filled in, and neither column is NOT NULL or
-- has a default. The next change the service makes to such a row sets
-- contributor and leaves creator empty. A write of the image before this
-- migration moves updated_at and leaves contributor as it stands, so during a
-- rollback to that image contributor may name an earlier change than
-- updated_at does.
--
-- No index: a filter on either column reads within one scope, as the other
-- fields of the filter do without an index of their own. No policy and no
-- grant: the policies and the privileges of the runtime role hold per table,
-- and so for the new columns as they stand.
ALTER TABLE document ADD COLUMN creator text;
ALTER TABLE document ADD COLUMN contributor text;
ALTER TABLE section ADD COLUMN creator text;
ALTER TABLE section ADD COLUMN contributor text;
