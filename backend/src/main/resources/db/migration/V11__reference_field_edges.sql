-- Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
-- SPDX-License-Identifier: AGPL-3.0-only
-- This file is part of Kumbuka and is licensed under the GNU Affero
-- General Public License v3.0 only. See the LICENSE file in the
-- repository root for the full licence text.

-- The eleventh migration of the documents service: the edges of the declared
-- reference fields. create, edit, write and raise lay down one edge with
-- origin 'field' per element of a value of a field of type ref they write,
-- naming the field definition of that field; the edge table of V4 holds them
-- beside the edges of the prose. Additive and N-1 compatible (C18.2): one
-- foreign key, which every existing row satisfies, since no image before this
-- one writes an edge with a field definition (V4: until the key stands, no
-- verb writes an edge with origin 'field'), so field_definition_id is empty
-- in every row; no table,
-- column, constraint, index, policy or grant of V1 to V10 is dropped, renamed
-- or narrowed, so the image before it reads and writes what it did.
--
-- WHAT THE DATABASE DELIBERATELY DOES NOT HOLD HERE, AND WHO DOES. Whether a
-- target is admitted -- the scope of the address, the target folders and the
-- resolution obligation of the schema version of the source, the pairing and
-- acyclic of the field definition, and the self-reference -- is decided by the
-- service before anything is written, as the form of a value is (V10): the
-- target is an address as written and references no row (V4). That the field
-- definition of an edge is a field of the folder of its source, and that its
-- type is ref, is the service's as well; the key below holds the scope.

-- The field definition of an edge of origin 'field' (V4 announces this key):
-- composite with scope_id, as every relation on a field definition is
-- (field_value of V10), so that the database refuses an edge whose field
-- definition belongs to another scope than its source. A null
-- field_definition_id, the edge of the prose, is not checked by the key (MATCH
-- SIMPLE); ck_edge_one_origin of V4 ties the column to the origin. It needs no
-- index of its own: a field definition is never deleted and its key never
-- changed (V9), and the statements of the service find the edges of a field by
-- their source, through idx_edge_document and idx_edge_section of V4.
ALTER TABLE edge ADD CONSTRAINT fk_edge_field_definition_scope FOREIGN KEY (field_definition_id, scope_id)
    REFERENCES field_definition (id, scope_id);
