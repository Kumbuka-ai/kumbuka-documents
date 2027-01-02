<!--
Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# The schema `documents`

The physical schema of the documents service as the migrations under
`backend/src/main/resources/db/migration/` lay it down: `V1__create_documents.sql`,
`V2__edit_and_query_documents.sql`, `V3__sections_folders_and_tags.sql`,
`V4__edges_references_redirects_and_exports.sql`, `V5__empty_the_trash.sql`,
whose grant gives the runtime role `DELETE` on `document` and whose policy
`document_scope_visible_delete` binds that `DELETE` to the scopes the subject
sees, `V6__machine_maintained_fields.sql`, which adds the relation of the
machine-maintained fields, `V7__creator_and_contributor.sql`, which adds the
columns `creator` and `contributor` to `document` and `section`, and
`V8__folder_administration.sql`, which adds the column `first_document_at` to
`folder`, the restrictive policy `folder_scope_visible_update` and gives the
runtime role `INSERT` on it and `UPDATE` on four of its columns, and
`V9__folder_declarations.sql`, which adds the five relations of the schema
versions of a folder (`schema_version`, `field_definition`,
`schema_version_field`, `schema_choice_value`, `schema_target_folder`), the
key `uq_folder_id_scope` on `folder`, the trigger
`field_definition_acyclic_once`, the two triggers that set the column `laid_in`
and the three that close a schema version once committed, and gives the runtime role `UPDATE` on three
more columns of `folder`, and `V10__document_field_values.sql`, which adds the column `schema_version_id`
to `document` with its foreign key, the check `ck_document_schema_version_not_default` and the trigger
`document_schema_version_held`, the two relations of the values of declared fields (`field_value`,
`field_value_item`) with the trigger `field_value_applicable`, and gives the runtime role `SELECT`
and `INSERT` on both, `DELETE` on `field_value` alone and the column grant `UPDATE (schema_version_id)`
on `document`, and `V11__reference_field_edges.sql`, which adds the composite foreign key
`fk_edge_field_definition_scope` of `edge` to `field_definition` and no grant. The
migrations are the source; this file describes them and names, for each
invariant the database holds, the test that proves it against PostgreSQL:
under the runtime role, except where the section "Invariants and the tests that
prove them" names another role for the test.

Migrations are additive and N-1 compatible: an applied migration is never
edited, and a change is a new migration.

## Roles and the platform's read contract

| Role | What it is |
|---|---|
| `documents_migrator` | Runs the migrations and owns the schema and every relation of the service in it. No superuser, no `BYPASSRLS`; V1 refuses to run otherwise. |
| `kumbuka_documents` | The runtime role the service's pool connects as. No superuser, no `BYPASSRLS`; V1 refuses to run otherwise. Holds `USAGE` on the schema and the table privileges listed per relation below, and nothing that creates. |

The scopes are the platform's. The service reads them from the view
`platform.scope_access`, which answers the scopes the tenant and subject bound
for the transaction (`app.tenant_id`, `app.subject`) see. The vocabulary of
tags is the platform's too: the service reads it from the view
`platform.tag_access` (`tag_id`, `scope_id`, `token`, `description`, `status`,
the status `declared` or `withdrawn`), which joins the platform's table
`platform.tag` with `platform.scope_access` and so answers the tags of exactly
the scopes that view answers. It reads it by the scope and the token together,
in the transaction that bound the tenant and the subject, and never writes it.
The runtime role holds `SELECT` on both views and nothing on their base tables.
The migrations create nothing in the schema `platform` and grant nothing on
it; the restrictive policies below name `platform.scope_access`.

## Common shape

The relations of the service are the seventeen below: `document`,
`idempotency_key`, `section`, `folder`, `tag_attachment`, `edge`,
`attachment_reference`, `redirect`, `export_job`, `machine_field`,
`schema_version`, `field_definition`, `schema_version_field`,
`schema_choice_value`, `schema_target_folder`, `field_value` and
`field_value_item`. The schema `documents`
holds one relation more, Flyway's migration history `flyway_schema_history`.
It is Flyway's table, which the service neither writes nor reads, so the
statements of this file about the relations of the service do not cover it,
and `SchemaCatalogueGuardIT` leaves it out of every reading for the same
reason.

Every relation of the service carries `tenant_id uuid NOT NULL` and
`scope_id uuid NOT NULL`, has row level security enabled and forced, and
carries a tenant policy of this exact form, named `<table>_tenant_isolation`:

```sql
USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
```

A session without `app.tenant_id` sees no row and writes none.

Every relation but `idempotency_key` (`document`, `section`, `folder`,
`tag_attachment`, `edge`, `attachment_reference`, `redirect`, `export_job`,
`machine_field`, `schema_version`, `field_definition`, `schema_version_field`,
`schema_choice_value`, `schema_target_folder`, `field_value`, `field_value_item`) also carries a
restrictive policy for INSERT, named `<table>_scope_visible`:

```sql
AS RESTRICTIVE FOR INSERT
WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))
```

It admits a new row only into a scope the bound tenant and subject see.
Restrictive, it narrows the tenant policy and never widens it.

`document` carries a second restrictive policy, for DELETE (V5); `machine_field`
(V6, below) and `field_value` (V10, below) carry one of the same form, and these
three are the relations with a policy `FOR DELETE`; `field_value_item` needs
none, since the runtime role holds no `DELETE` on it. The tenant policies of every relation apply to every
command:

```sql
CREATE POLICY document_scope_visible_delete ON document AS RESTRICTIVE FOR DELETE
USING (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))
```

A `DELETE` of the runtime role reaches a document only in a scope the bound
tenant and subject see; outside them, or without both bound, it matches no row.
The policy binds the owner too, as every forced policy does: the migrator holds
no read of `platform.scope_access`, so a `DELETE` on `document` as the migrator
is refused with `permission denied for view scope_access`.

`machine_field` carries a scope policy for UPDATE, because derive writes its
rows anew, and a scope policy for DELETE, because derive deletes them (V6);
`folder` carries one for UPDATE of the same form (V8, below), and
`field_definition` one for UPDATE of the same form, for the one setting of
`acyclic_from_version` (V9, below). All are restrictive:

```sql
CREATE POLICY machine_field_scope_visible_update ON machine_field AS RESTRICTIVE FOR UPDATE
USING (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))
WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))
CREATE POLICY machine_field_scope_visible_delete ON machine_field AS RESTRICTIVE FOR DELETE
USING (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))
```

An `UPDATE` of the runtime role reaches a field only in a scope the bound
tenant and subject see (`USING`), and moves none into a scope they do not see,
of their tenant or of another (`WITH CHECK`); a `DELETE` of the runtime role
reaches a field only in such a scope, as `document_scope_visible_delete` holds
it for a document. Without both bound, neither changes anything. The cascades
from a document and a section to their fields are referential actions of the
owner of `machine_field`, which these policies do not narrow.

Every time is an instant, `timestamptz`, written by the service from its
clock. No time column of a relation of the service has a default, so no such
column takes a time of the database. The one default among the relations of
the service is that of `idempotency_key.id`, a
`bigserial` (`V1__create_documents.sql`, line 88), which takes `nextval` of the
sequence `idempotency_key_id_seq`.

## Relations

### `document` (V1, V2, V5, V7, V10)

The head of a document.

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `folder` | `text` | not null |
| `slug` | `text` | not null |
| `title` | `text` | not null |
| `purpose` | `text` | not null |
| `language` | `text` | not null |
| `summary` | `text` | null |
| `existence` | `text` | not null |
| `trashed_by` | `text` | null |
| `trashed_at` | `timestamptz` | null |
| `version` | `bigint` | not null |
| `conflict_token` | `timestamptz` | not null |
| `created_at` | `timestamptz` | not null |
| `updated_at` | `timestamptz` | not null |
| `creator` | `text` | null |
| `contributor` | `text` | null |
| `schema_version_id` | `uuid` | null (V10), the schema version the document carries |

- Keys: `document_pkey` (`id`); `uq_document_address` (`tenant_id, scope_id, folder, slug`), one document
  per address; `uq_document_id_scope` (`id, scope_id`), the target of every relation that hangs on a document.
- Checks: `ck_document_existence`, `existence IN ('live', 'trashed', 'tombstone')`, the states of both
  editions; `ck_document_schema_version_not_default` (V10), `schema_version_id IS NULL OR folder <>
  'default'`, so a document of `default` carries no schema version, also where a row of the folder
  `default` exists.
- Schema version (V10): `fk_document_schema_version_scope` (`schema_version_id, scope_id`) to
  `schema_version (id, scope_id)`, so the database refuses a version of another scope; no index of its
  own, since a schema version is never deleted and its key never changed. The trigger
  `document_schema_version_held` (`AFTER INSERT OR UPDATE OF schema_version_id, folder, scope_id`)
  admits a schema version only where it is one of the folder row whose selector is the document's
  `folder`, of the same tenant and scope, and, on an update, only where every value of the document and
  of its sections stays one of a member of the version the document then carries ("Applicable schema",
  under the values below). create sets the column to the version in force of the folder, read under the
  lock of its row in the transaction of the create. raise alone changes it, to the version in force of
  the folder read under a shared lock of its row (`repository.FolderRepository.share`), by an `UPDATE`
  of that one column of its own (`repository.DocumentRepository.raise`), after it has written the
  version, the time and the token of the document; the entity maps the column `updatable = false`, so
  no other change of a document names it in an `UPDATE` and no other call fires the trigger by it. The
  comments of V10 that say no call changes the column, and that a section writes values with a later
  step, describe the state before raise and the values of sections; V10 stays as it was applied.
- Index: `idx_document_folder_created_at` (`tenant_id, scope_id, folder, created_at, slug`), the listing
  of a folder by creation time (V2).
- Deletion: nothing references out of it but its schema version. A document is deleted with its
  sections, its tag attachments, its edges, its machine fields and the values of its declared fields
  (cascades below).
- Policies: `document_tenant_isolation`, `document_scope_visible`, `document_scope_visible_delete` (V5).
- `folder` is text, not a reference to `folder`: the folder `default` is a constant of the service.
- `creator` and `contributor` (V7), without a default: see "Who laid an object down and who changed it last" below.

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | read, query, digest |
| `INSERT` | create |
| `UPDATE` (V2, on every column; V10 adds the column grant `UPDATE (schema_version_id)`, which changes no privilege the table grant gives and keeps the column granted where a later step narrows that grant to columns, and which carries the `UPDATE` of `schema_version_id` that raise makes also without the table grant: `schema/FieldValueGuardIT.the_update_of_the_schema_version_a_raise_makes_is_carried_by_the_column_grant_of_the_runtime_role`; the change of the version, the time and the token that raise makes beside it rests on the table grant of V2, as an edit does) | edit, trash and restore (the row lock and the change); raise (the row lock, the change of the version, the time and the token, and the `UPDATE` of `schema_version_id`); write that lays a section down and remove, which set `updated_at` and `contributor` of the document; the row lock (`FOR UPDATE`) that write, remove, curate, protect and unprotect take on the document before its section, that tag_attach, tag_detach and derive take on the document, on a section address before its section, without changing the row, and that empty takes on every document of its list before it deletes them |
| `DELETE` | empty, on the administration surface, the one call that deletes a document (V5), in a scope the subject sees (`document_scope_visible_delete`, V5); the cascades of V3, V4, V6 and V10 take its sections, tag attachments, edges, attachment references, machine fields and the values of its declared fields with their elements with it |

### `idempotency_key` (V1)

The idempotency ledger: a key per caller, held 24 hours.

| Column | Type | Null |
|---|---|---|
| `id` | `bigserial` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `caller` | `text` | not null |
| `key` | `text` | not null |
| `fingerprint` | `text` | not null |
| `object_id` | `uuid` | not null |
| `first_seen_at` | `timestamptz` | not null |

- Keys: primary key `id`; `uq_idempotency_key_caller` (`tenant_id, caller, key`).
- Deletion: no reference in or out.
- Policies: `idempotency_key_tenant_isolation`. No scope policy: the ledger records a call, not content.

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | create and edit, which look up a key |
| `INSERT` | create and edit, which record a key |
| `DELETE` | the removal of an expired key |
| `USAGE` on `idempotency_key_id_seq` | the insert, for the `bigserial` |

### `section` (V3, V7)

A section of a document, with its place in the order.

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `document_id` | `uuid` | not null |
| `slug` | `text` | not null |
| `ordinal` | `bigint` | not null |
| `title` | `text` | not null |
| `body` | `text` | not null |
| `language_effective` | `text` | not null |
| `availability` | `text` | not null |
| `valid_from` | `timestamptz` | null |
| `valid_until` | `timestamptz` | null |
| `protected` | `boolean` | not null |
| `existence` | `text` | not null |
| `version` | `bigint` | not null |
| `conflict_token` | `timestamptz` | not null |
| `created_at` | `timestamptz` | not null |
| `updated_at` | `timestamptz` | not null |
| `creator` | `text` | null |
| `contributor` | `text` | null |

- Keys: `section_pkey` (`id`); `uq_section_id_scope` (`id, scope_id`), the target of every relation that
  hangs on a section; `uq_section_document_slug` (`document_id, slug`); `uq_section_document_ordinal`
  (`document_id, ordinal`), `DEFERRABLE INITIALLY DEFERRED`, so that it is checked at the end of the
  transaction and a reorder that swaps ordinals succeeds.
- Foreign key: `fk_section_document_scope` (`document_id, scope_id`) references `document (id, scope_id)`
  `ON DELETE CASCADE`. A section under a document of another scope is refused, and a deleted document
  takes its sections with it.
- Checks: `ck_section_availability`, `availability IN ('active', 'inactive', 'archived')` (expired is
  computed on read and never stored); `ck_section_existence`, `existence IN ('live', 'removed', 'erased')`,
  the states of both editions; `ck_section_validity_window`, `valid_from < valid_until` where both are set
  (a half-open window).
- No check on the length of `title` or `body`, or on the grammar of `slug`: those bounds are the
  application's and provisional.
- Policies: `section_tenant_isolation`, `section_scope_visible`.
- `creator` and `contributor` (V7), without a default: see "Who laid an object down and who changed it last" below.

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | read of a section; write, remove, curate, protect, unprotect, tag_attach, tag_detach and derive on a section address, and the edit of the order, which read the section they lock |
| `INSERT` | write on a free section address |
| `UPDATE` | write, the edit of the order, curate, protect, unprotect; and the row lock (`FOR UPDATE`) that write, remove, curate, protect, unprotect and the edit of the order take on a section, and that tag_attach, tag_detach and derive on a section address take on it without changing the row |
| `DELETE` | remove, which deletes a section at once in this edition |

### `folder` (V3, V8, V9)

The row of a folder a scope declares (REA-0002 S1): its selector, its title and
its purpose, whether it is withdrawn, and when its first document was laid
down. `default` is a constant of the service and has no row; a row of the
selector `default`, which can carry its settings, makes it no second folder.
No call deletes a row: a folder is withdrawn and restored, never deleted.

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `selector` | `text` | not null |
| `title` | `text` | not null |
| `purpose` | `text` | not null |
| `withdrawn` | `boolean` | not null |
| `conflict_token` | `timestamptz` | not null |
| `created_at` | `timestamptz` | not null |
| `updated_at` | `timestamptz` | not null |
| `first_document_at` | `timestamptz` | null (V8) |

- Keys: `folder_pkey` (`id`); `uq_folder_selector` (`tenant_id, scope_id, selector`), one row per selector
  and scope; `uq_folder_id_scope` (`id, scope_id`, V9), the key the relations of the schema versions
  reference, so that the database refuses one across scopes.
- Checks: `ck_folder_selector_reserved`, `selector NOT IN ('admin', 'trash')`. `default` stays admissible
  as a row.
- Deletion: no reference out; the relations of the schema versions reference it (V9), and no row of
  either is deleted.
- Policies: `folder_tenant_isolation`, `folder_scope_visible` (V3, `INSERT`),
  `folder_scope_visible_update` (V8, restrictive, `FOR UPDATE`, `USING` and
  `WITH CHECK` on `scope_id IN (SELECT scope_id FROM platform.scope_access)`):
  an `UPDATE` of the runtime role, and the row lock of `SELECT ... FOR UPDATE`,
  which applies its `USING`, reaches a row only in a scope the bound subject
  sees, a row leaves an `UPDATE` only in such a scope, and without a bound
  subject an `UPDATE` changes no row.

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | digest, which reads on its first page the row of every folder of the scope, for its selector, title, purpose and `withdrawn`; folder_read; create and query, which decide whether their folder is declared and, for a create, withdrawn; the idempotency key of folder_create, which answers the folder of its first call |
| `INSERT` | folder_create, which lays the row of a folder down (V8) |
| `UPDATE` on `withdrawn`, `conflict_token`, `updated_at`, `first_document_at`, `selector`, `title` and `purpose` alone | folder_withdraw and folder_restore, which set `withdrawn`, `updated_at` and `conflict_token`; the create of a document in a folder other than `default`, which sets `first_document_at` where it is empty; and the row lock (`FOR UPDATE`) under which a create, a withdrawal and a declaration of one folder are serialised (V8); folder_declare, which sets `title`, `purpose` and, before the first document, `selector`, and moves `updated_at` and `conflict_token` (V9). No other column takes an `UPDATE`: `id`, `tenant_id`, `scope_id` and `created_at` are written once, by the insert (`schema/SchemaCatalogueGuardIT.the_runtime_role_updates_exactly_the_columns_of_a_folder_the_service_changes`) |

No `DELETE`: a folder is never deleted (V8;
`schema/FolderGuardIT.the_runtime_role_deletes_no_folder_row`). Who writes:
folder_create lays a row down; folder_withdraw and folder_restore change
`withdrawn` and move `updated_at` and `conflict_token`; folder_declare changes
the title and the purpose, and the selector while `first_document_at` is
empty, and moves `updated_at` and `conflict_token`; the create of the first
document of a folder sets `first_document_at`, in its own transaction, and no
call empties it -- an emptied trash deletes the documents, not the time, so a
folder that held a document is never renamed again. The scope and
`created_at` are written once, by the insert: the entity `domain.Folder` maps
them as not updatable, writes the columns an update changed and no other,
and the column grant of V8 and V9 holds it in the database. Every statement that finds
a row binds `scope_id`, not the policies alone -- the refresh under the lock
and the update address the row it found by its identity --: the policies
`folder_scope_visible` and `folder_scope_visible_update` hold for `INSERT` and
`UPDATE` alone, so without that binding a session of the tenant would read
the rows of every scope of the tenant
(`repository.FolderRepository`; guarded by
`architecture/DigestGuardIT.neither_the_documents_nor_the_rest_nor_the_folder_row_of_another_scope_come_into_the_catalogue`
and `architecture/FolderSeparationGuardIT.the_folder_of_a_scope_not_read_comes_into_no_call_on_the_scope_read`).
Two creations of one selector, and a rename by folder_declare onto it, are
serialised by a transaction-bound advisory lock over the scope and the
selector, taken before the selector is looked for; `uq_folder_selector` stays
the last wall.

### The schema versions of a folder (V9)

The declaration of a folder (REA-0002 S2, S7, D10) is held in five relations.
A field is a stable field definition of its folder, laid down with the first
schema version that declares its name, with one membership per schema version
that declares it; the membership carries what changes freely between
versions, the values of a choice and the target folders are rows of their own.
No row of the five is ever deleted -- a schema version is never removed, a
definition stays when its field is left out -- and none is updated but
`field_definition.acyclic_from_version`, once; and a version is closed once
the transaction that laid it down has committed: its memberships, values and
target folders are admitted only in that transaction. Every relation references its
owner by its identity and its scope, so the database refuses a row across
scopes. folder_declare writes all five, under the lock of the folder row and
the lock of the declarations of the scope, in one transaction; folder_read
and folder_declare read them, every statement binding `scope_id`
(`repository.SchemaRepository`). Each carries the tenant policy and the
restrictive policy for INSERT of the common shape.

#### `schema_version`

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `folder_id` | `uuid` | not null |
| `number` | `bigint` | not null |
| `meta_schema_version` | `integer` | not null |
| `created_at` | `timestamptz` | not null |
| `laid_in` | `xid8` | not null, the transaction that laid the version down, set by the database |

- Keys: `schema_version_pkey` (`id`); `uq_schema_version_id_scope` (`id, scope_id`);
  `uq_schema_version_folder_number` (`folder_id, number`), one version per number and folder, the last
  wall behind the lock of the folder row, and the read of the version in force; `fk_schema_version_folder_scope`
  (`folder_id, scope_id`) to `folder (id, scope_id)`.
- Checks: `ck_schema_version_number` (`number >= 1`), `ck_schema_version_meta_schema` (`meta_schema_version >= 1`).
- `meta_schema_version` is the version of `meta-schema.json` the declaration was checked against (D9).

#### `field_definition`

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `folder_id` | `uuid` | not null |
| `name` | `text` | not null |
| `type` | `text` | not null |
| `inverse` | `text` | null, the name of the paired inverse |
| `created_in` | `bigint` | not null, the number of the version it arose with |
| `acyclic_from_version` | `bigint` | null, the number of the version from which `acyclic` holds |

- Keys: `field_definition_pkey` (`id`); `uq_field_definition_id_scope` (`id, scope_id`);
  `uq_field_definition_folder_name` (`folder_id, name`), one definition per name and folder for ever;
  `fk_field_definition_folder_scope` to `folder (id, scope_id)`;
  `fk_field_definition_schema_version_created_in` and `fk_field_definition_schema_version_acyclic_from`
  (`folder_id`, the version) to `schema_version (folder_id, number)`.
- Checks: `ck_field_definition_name` and `ck_field_definition_inverse` (`^[a-z][a-z0-9_]{0,62}$`),
  `ck_field_definition_acyclic_from` (`acyclic_from_version` empty or not before `created_in`).
- Trigger: `field_definition_acyclic_once` (`BEFORE UPDATE`, the function of the same name) refuses an
  `UPDATE` that changes or empties `acyclic_from_version` once it is set, whoever makes it.
- Policy: `field_definition_scope_visible_update` (restrictive, `FOR UPDATE`, `USING` and `WITH CHECK`
  on the visible scopes), beside the two of the common shape.

#### `schema_version_field`

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `schema_version_id` | `uuid` | not null |
| `field_definition_id` | `uuid` | not null |
| `ordinal` | `integer` | not null, the place of the field in the declaration |
| `required` | `boolean` | not null |
| `many` | `boolean` | not null |
| `description` | `text` | null |
| `maintained` | `text` | not null |
| `resolution_obligation` | `boolean` | not null |
| `laid_in` | `xid8` | not null, the transaction that laid the membership down, set by the database |

- Keys: `schema_version_field_pkey` (`id`); `uq_schema_version_field_id_scope` (`id, scope_id`);
  `uq_schema_version_field_member` (`schema_version_id, field_definition_id`);
  `uq_schema_version_field_ordinal` (`schema_version_id, ordinal`);
  `fk_schema_version_field_schema_version_scope` to `schema_version (id, scope_id)`;
  `fk_schema_version_field_field_definition_scope` to `field_definition (id, scope_id)`.
- Check: `ck_schema_version_field_maintained` (`caller`, `machine`).
- Triggers: `schema_version_field_laid_in` (`BEFORE INSERT`, the function `schema_version_laid_in`)
  sets `laid_in` to `pg_current_xact_id()`, the full id of the top-level transaction, whatever the
  insert sends; `schema_version_laid_in` does the same on `schema_version`. The runtime role holds no
  `UPDATE` on either table. `schema_version_field_in_its_transaction` (`AFTER INSERT`, so after the
  policies of the relation have decided; the function `schema_version_child_in_its_transaction`)
  admits a membership only where its schema version is found, of the same tenant and scope, with
  `laid_in` equal to `pg_current_xact_id()`; the same function stands `AFTER INSERT` as
  `schema_choice_value_in_its_transaction` and `schema_target_folder_in_its_transaction`, against the
  membership of a value and of a target folder. A parent that does not exist is refused first by the
  composite foreign key of the relation (`foreign_key_violation`, `23503`), whose internal trigger
  (`RI_ConstraintTrigger_…`) fires before the closure, as triggers of one kind fire in the order of
  their names; the branch "not found" of the function is the second wall, which
  holds where that foreign key is missing. What reaches the function and fails it -- a parent of
  another tenant, a parent laid down by another transaction, and, without the foreign key, a parent
  not found or of another scope -- it refuses with `check_violation` (`23514`).
  Both functions read the tables qualified (`documents.…`) and run with
  `search_path = documents, pg_temp`, so no temporary table of the session stands in for a parent;
  `EXECUTE` on them and on `field_definition_acyclic_once` is revoked from `PUBLIC`.
- Index: `idx_schema_version_field_definition` (`field_definition_id`), for the foreign key to the
  definition and the read of the memberships of the paired definitions of a scope.

#### `schema_choice_value`

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `schema_version_field_id` | `uuid` | not null |
| `name` | `text` | not null |
| `description` | `text` | null |
| `ordinal` | `integer` | not null |

- Keys: `schema_choice_value_pkey` (`id`); `uq_schema_choice_value_name` (`schema_version_field_id, name`);
  `uq_schema_choice_value_ordinal` (`schema_version_field_id, ordinal`);
  `fk_schema_choice_value_schema_version_field_scope` to `schema_version_field (id, scope_id)`.

#### `schema_target_folder`

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `schema_version_field_id` | `uuid` | not null |
| `folder_id` | `uuid` | null, the folder row of the target |
| `target_default` | `boolean` | not null, the target `default`, which has no row |
| `ordinal` | `integer` | not null |

- Keys: `schema_target_folder_pkey` (`id`); `uq_schema_target_folder_folder` (`schema_version_field_id,
  folder_id`); `uq_schema_target_folder_ordinal` (`schema_version_field_id, ordinal`); the partial unique
  index `uq_schema_target_folder_default` (`schema_version_field_id`, where `target_default`);
  `fk_schema_target_folder_schema_version_field_scope` to `schema_version_field (id, scope_id)`;
  `fk_schema_target_folder_folder_scope` (`folder_id, scope_id`) to `folder (id, scope_id)`, so a target
  is a folder of the scope of its membership.
- Check: `ck_schema_target_folder_one_target`, exactly one of a folder row and `default`.
- Index: `idx_schema_target_folder_folder` (`folder_id`), for the foreign key to the folder.
- A target is stored as the identity of its folder, never as the text of its selector: a rename of the
  target leaves every membership that points to it valid, and a read names the selector the folder
  carries then.

| Relation | Privilege | Call that needs it |
|---|---|---|
| all five | `SELECT` | folder_read, which shows the version in force with its fields; folder_declare, which compares the declaration with the version in force, holds the names a folder ever declared, the inverses of the scope and their target folders, and numbers the next version; query, whose filter names a field under `values/` in a declared folder, reads three of them, `field_definition`, `schema_version_field` and `schema_version`, beside the `folder` row: one statement reads every `field_definition` of the folder with `many` from the latest `schema_version` whose `schema_version_field` declares it, the scope bound in it and in its subquery (`repository.SchemaRepository#queryFields`) |
| all five | `INSERT` | folder_declare, which lays down a new version with a membership per field, its values and its target folders, and a definition for a name declared for the first time |
| `field_definition` | `UPDATE` on `acyclic_from_version` alone | folder_declare, which adds `acyclic` to a field in a later version |

No `DELETE` on any of them, and no other `UPDATE`
(`schema/SchemaCatalogueGuardIT.the_runtime_role_updates_of_the_schema_versions_the_one_column_acyclic_from_version`,
`schema/SchemaVersionGuardIT`).

### `tag_attachment` (V3)

A token of the scope's tag vocabulary attached to exactly one owner, a document
or a section. The platform declares the vocabulary; this service attaches. So
`token` is text and references no foreign schema: a token is declared once in a
scope and never renamed, so within the scope it is the identity of the tag, and
`tag_attach` holds it against `platform.tag_access` before it lays a row down.
Who attached a token is not stored.

`tag_attach` inserts one row per owner and token, under the lock of the owner
(the document, and the section after it), and writes nothing where the row
stands; `tag_detach` deletes it, and writes nothing where none stands. Neither
changes a row of `document` or `section`, so neither moves a version, an
`updated_at` or a conflict token. Every answer that shows a document or a
section reads the tokens its owners carry with a fixed number of statements,
whatever the number of its rows: one per kind of owner it reads, by
`document_id IN (...)` for the documents and by `section_id IN (...)` for the
sections -- an outline or a full document thus one for its document and one for
the sections of its page --, served by the leading column of
`uq_tag_attachment_document_token` and `uq_tag_attachment_section_token`. The
cascades take the rows with their owner on a remove and on the emptying of the
trash.

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `document_id` | `uuid` | null |
| `section_id` | `uuid` | null |
| `token` | `text` | not null |
| `created_at` | `timestamptz` | not null |

- Form: one table with an exclusive check rather than one table per owner. The two owners share every
  other rule (the token, uniqueness per owner and token, the policies, the grants, the deletion with the
  owner), so one table states each once, and the check states the one rule that differs.
- Keys: `tag_attachment_pkey` (`id`); `uq_tag_attachment_document_token` (`document_id, token`) and
  `uq_tag_attachment_section_token` (`section_id, token`), a token once per owner (a null owner column
  never collides).
- Foreign keys: `fk_tag_attachment_document_scope` (`document_id, scope_id`) references
  `document (id, scope_id)` and `fk_tag_attachment_section_scope` (`section_id, scope_id`) references
  `section (id, scope_id)`, both `ON DELETE CASCADE`. A null owner column is not checked by its key, so
  only the owner that is set is checked.
- Checks: `ck_tag_attachment_one_owner`, `num_nonnulls(document_id, section_id) = 1`.
- Policies: `tag_attachment_tenant_isolation`, `tag_attachment_scope_visible`.

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | every answer that shows a document or a section, for its `tags`; tag_attach and tag_detach, for the row of the owner and token |
| `INSERT` | tag_attach |
| `DELETE` | tag_detach |

### `edge` (V4, V11)

A reference from a source in this service to a target address: a prose
reference in a text or an element of a value of a declared reference field
(a field of type `ref`). The table holds outgoing
edges only. The source is exactly one document or section, and the scope of an
edge is the scope of its source. The target is the address as written, never
stored resolved, and is referenced by no key: a target may vanish, and the
edge is then read as unresolved.

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `document_id` | `uuid` | null |
| `section_id` | `uuid` | null |
| `origin` | `text` | not null |
| `field_definition_id` | `uuid` | null |
| `target_address` | `text` | not null |
| `target_scope` | `text` | not null |
| `state` | `text` | not null |
| `created_at` | `timestamptz` | not null |

- Form: one table with an exclusive check for the source, as `tag_attachment`, and the origin as a
  field of the edge.
- Keys: `edge_pkey` (`id`). No uniqueness: the edges of the prose of a section are replaced as a set by
  every write that lays the section down or changes its body, and a write that changes nothing of the
  body leaves them; the edges of a field of type `ref` of a document or a section are replaced as a set,
  field by field, by every create, edit, write and raise that writes the value of that field (`null` and
  the empty list included), and a value written as it stands leaves them. Neither replacement deletes a
  row of the other origin.
- Foreign keys: `fk_edge_document_scope` (`document_id, scope_id`) references `document (id, scope_id)`
  and `fk_edge_section_scope` (`section_id, scope_id`) references `section (id, scope_id)`, both
  `ON DELETE CASCADE`. A null source column is not checked by its key, so only the source that is set is
  checked. `fk_edge_field_definition_scope` (`field_definition_id, scope_id`) references
  `field_definition (id, scope_id)` (V11), no action on delete, since a field definition is never
  deleted: the database refuses an edge whose field definition belongs to another scope than its source.
  A null `field_definition_id`, the edge of the prose, is not checked by it. No key on `target_address`.
- Checks: `ck_edge_one_source`, `num_nonnulls(document_id, section_id) = 1`; `ck_edge_origin`,
  `origin IN ('prose', 'field')`; `ck_edge_one_origin`, `(origin = 'field') = (field_definition_id IS NOT
  NULL)`; `ck_edge_state`, `state IN ('resolved', 'unresolved', 'cross-service-unchecked')`. A prose
  reference into another scope of this service is stored `cross-service-unchecked`, as one into another
  service is; an element of a field of type `ref` into another scope of this service is refused before
  it is written (`REFERENCE_UNRESOLVED`), and one into another service is stored
  `cross-service-unchecked` only where the field takes it: where the schema version of the owner names
  no target folder and no resolution obligation for the field and its definition holds no pairing and,
  from the version it records it for, no `acyclic`; else it is refused before it is written
  (`REFERENCE_UNRESOLVED`).
- No check on the grammar or length of `target_address` or `target_scope`.
- Indexes: `idx_edge_document`, `idx_edge_section`, `idx_edge_scope_target` (see Indexes). V11 adds
  none: `fk_edge_field_definition_scope` needs no index for a delete, and the statements that replace
  the edges of a field find them by their source, through `idx_edge_document` and `idx_edge_section`.
  The cycle check of a field with `acyclic` reads the edges of that field in the scope by the scope
  and the field definition, with no index of its own.
- Policies: `edge_tenant_isolation`, `edge_scope_visible`.

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | read with `include=refs` and query with `expand`, which read the outgoing edges of a document or a section and the incoming ones of its scope, each edge of a field with the name of its field and of its inverse from `field_definition`; write, create, edit and raise, whose `DELETE` names the owner in its condition; create, edit, write and raise, where they write an element of a field with `acyclic` whose target stands: the cycle check reads the edges of that field in the scope of the owner, of every source, live or in the trash, with the path of its source, in one recursive statement |
| `INSERT` | write, where it lays a section down or changes its body: it lays down the edges the body names; create, edit, write and raise, where they write the value of a field of type `ref`: one edge per element; each in JDBC batches of at most 500 rows, none where there is no edge, in the transaction of the owner |
| `DELETE` | write, where it lays a section down or changes its body: it deletes the old edges of the prose of the section first (`origin = 'prose'`); create, edit, write and raise, where they write the value of a field of type `ref`: they delete the edges of exactly that field of exactly that owner first; a remove deletes the edges of its section by the cascade of `fk_edge_section_scope`, the emptying of the trash those of a document and its sections by the cascades |

No `UPDATE`: the state of an edge whose target changes is computed on read.

### `attachment_reference` (V4)

An entry of the reference index: a section that names an object of the
attachment store by its kind and its SHA-256 digest. Derived by every write
that lays the section down or changes its body -- a write that changes nothing
of the body leaves them -- and deleted with the section.

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `section_id` | `uuid` | not null |
| `kind` | `text` | not null |
| `sha256` | `text` | not null |
| `created_at` | `timestamptz` | not null |

- Keys: `attachment_reference_pkey` (`id`); `uq_attachment_reference_section_object`
  (`section_id, kind, sha256`), a section names an object once.
- Foreign key: `fk_attachment_reference_section_scope` (`section_id, scope_id`) references
  `section (id, scope_id)` `ON DELETE CASCADE`.
- Checks: `ck_attachment_reference_kind`, `kind IN ('image', 'file')` (the kind `export` never lies in
  this index); `ck_attachment_reference_sha256`, `sha256 ~ '^[0-9a-f]{64}$'` (the form is fixed by
  SHA-256, not a provisional bound).
- Index: `idx_attachment_reference_object` (see Indexes).
- Policies: `attachment_reference_tenant_isolation`, `attachment_reference_scope_visible`.

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | write, whose `DELETE` names the section in its condition; the query of unreferenced objects (`unreferenced`) and the check `ATTACHMENT_REFERENCED` before an object is erased (`erase`) |
| `INSERT` | write, where it lays a section down or changes its body: it lays down one reference per object of the attachment store the body names, in the same batch and transaction as the edges |
| `DELETE` | write, where it lays a section down or changes its body: it deletes the old references of the section first; a remove deletes the references of its section by the cascade of `fk_attachment_reference_section_scope` |

### `redirect` (V4)

The redirect a move leaves behind. `former_address` and `current_address` are
addresses within the scope, `<folder>/<document>` or
`<folder>/<document>/<section>`, without scheme and without scope segment; the
scope is `scope_id`.

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `former_address` | `text` | not null |
| `current_address` | `text` | not null |
| `created_at` | `timestamptz` | not null |
| `updated_at` | `timestamptz` | not null |

- Keys: `redirect_pkey` (`id`); `uq_redirect_former_address` (`tenant_id, scope_id, former_address`), a
  former address is held once per scope.
- Checks: `ck_redirect_moves`, `former_address <> current_address`.
- No foreign key: a redirect references no document or section, so it stays when its target is emptied
  and is deleted with no document.
- No check on the grammar or length of either address: those bounds are the application's and
  provisional, as the bound of a slug is.
- Policies: `redirect_tenant_isolation`, `redirect_scope_visible`.

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | read, on every `include`, which answers a former address with its redirect, and with `include=refs`, which resolves the targets of a page of edges onto the redirect marker; edit, write and remove, which refuse a former address with `ADDRESS_MOVED`; create, which refuses a slug a redirect holds with `ADDRESS_OCCUPIED`. Each reads by scope and former address, a lookup `uq_redirect_former_address` can serve |
| `INSERT` | no verb yet: move, which leaves a redirect |
| `UPDATE` | no verb yet: move, which collapses a chain onto the new current address |
| `DELETE` | no verb yet: the move back onto a former address, which replaces the redirect by the object |

### `export_job` (V4)

The export of a scope or of a filtered selection of it. `selection` is the
filter in the form of the query filter, exactly as the start was sent it,
`NULL` for the whole scope. `requested_by` is the subject, as
`idempotency_key.caller` is. The entity `domain.ExportJob` maps the table;
the start lays a job down `queued`, every later change of its state is
a conditional `UPDATE` on the state it expects (`repository.ExportJobRepository`),
and export_delete deletes the row by a conditional `DELETE` on a job that is
`done` or `failed`, once every object of its archive is deleted.
`error` holds `DEADLINE_EXCEEDED`, `UNEXPECTED_FAILURE`, `UNIT_OVERSIZE` or `ARCHIVE_OVERSIZE` alone --
the column has no list of values, so the third and the fourth need no migration --, and
`archive_digest` the SHA-256 of the manifest of the archive.

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `state` | `text` | not null |
| `selection` | `text` | null |
| `requested_by` | `text` | not null |
| `created_at` | `timestamptz` | not null |
| `started_at` | `timestamptz` | null |
| `finished_at` | `timestamptz` | null |
| `error` | `text` | null |
| `archive_digest` | `text` | null |

- Keys: `export_job_pkey` (`id`); the partial unique index `uq_export_job_one_running`
  (`tenant_id, scope_id`) `WHERE state IN ('queued', 'running')`, one waiting or running job per scope.
  Of two starts at the same time the index refuses the second: its insert waits for the first
  transaction and is refused once that commits. The start does not rely on it: it takes a
  transaction-bound advisory lock over the scope before it looks for the waiting or running job, so
  the second start finds the job of the first and is refused with `EXPORT_RUNNING`; the index stays
  the last wall.
- Checks: `ck_export_job_state`, `state IN ('queued', 'running', 'done', 'failed')`;
  `ck_export_job_started`, `(started_at IS NULL) = (state = 'queued')`; `ck_export_job_finished`,
  `(finished_at IS NOT NULL) = (state IN ('done', 'failed'))`; `ck_export_job_error`,
  `(error IS NOT NULL) = (state = 'failed')`; `ck_export_job_archive`,
  `(archive_digest IS NOT NULL) = (state = 'done')`; `ck_export_job_time_order`, `created_at <=
  started_at` and `started_at <= finished_at` where set.
- No foreign key: the job references no document. Deleting it deletes its archive and destroys no
  content.
- No check on the grammar or length of `selection`.
- Policies: `export_job_tenant_isolation`, `export_job_scope_visible`.

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | export, which looks for the waiting or running job of the scope; export_read, export_fetch and export_delete, which read the job; export_list, which looks for the waiting or running job of the scope and reads a page of its jobs by keyset over `created_at` and `id` (served by the table alone: a scope holds few jobs, and an index would need a migration); the run of a job, which reads its row first |
| `INSERT` | export, which lays the job down `queued` |
| `UPDATE` | the run of a job, which moves it from `queued` to `running` and to `done` or `failed`; export, export_read, export_list, export_fetch and export_delete, which fail an overdue job with `DEADLINE_EXCEEDED` before anything else; export, which fails a job the instance did not take for its run with `UNEXPECTED_FAILURE` |
| `DELETE` | export_delete, which deletes the row of a `done` or `failed` job once every object of its archive is deleted, by a statement bound to the scope, the identity and those two states |

### `machine_field` (V6)

A machine-maintained field (the data model, class MachineField; the concept of
the documents, section 4): metadata whose value a model writes, on exactly one
owner, a document or a section, with its provenance. It is no content of its
owner and carries no conflict token of its own. The names are the service's:
the built-in `summary` and `tag_suggestions` of this step, and the machine
fields a folder declares later, which arrive without a check having to fall;
so no check lists them, and the form of a value per name -- a text of 1 to
1500 characters, a list of 1 to 20 tag tokens -- is held by the form check of
derive, not by the database.

derive inserts one row per owner and name, under the lock of the owner (the
document, and the section after it), writes it anew where the value, the
model, the node or the input version differ, writes nothing where all four are
the same, and deletes it where the call sends `null`. It changes no row of
`document` or `section`, so it moves no version, `updated_at` or conflict
token. A read with `include=meta` or `body` reads the fields of its object with
one statement, whatever their number, by `document_id` or `section_id`, served
by the leading column of `uq_machine_field_document_name` and
`uq_machine_field_section_name`. A field is shown as stale where the version of
its owner differs from `input_version`; nothing stored says so. The cascades
take the rows with their owner on a remove and on the emptying of the trash.

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `document_id` | `uuid` | null |
| `section_id` | `uuid` | null |
| `name` | `text` | not null |
| `value` | `jsonb` | not null |
| `written_by` | `text` | not null |
| `model` | `text` | not null |
| `node` | `text` | null |
| `witnessed` | `boolean` | not null |
| `input_version` | `bigint` | not null |
| `written_at` | `timestamptz` | not null |

- Form: one table with an exclusive check rather than one table per owner, as `tag_attachment`, for the
  same reason. The value is JSON: a string for a summary, an array of strings for the tag suggestions.
- Provenance: `written_by` is the subject of the caller, as `trashed_by` names it; `model` and `node` are
  what the caller states; `witnessed` is always `false` in this edition, since the platform sees no call
  of a model; `input_version` is the version of the owner whose text the caller read; `written_at` is
  the service's clock.
- Keys: `machine_field_pkey` (`id`); `uq_machine_field_document_name` (`document_id, name`) and
  `uq_machine_field_section_name` (`section_id, name`), one value per owner and name (a null owner column
  never collides).
- Foreign keys: `fk_machine_field_document_scope` (`document_id, scope_id`) references
  `document (id, scope_id)` and `fk_machine_field_section_scope` (`section_id, scope_id`) references
  `section (id, scope_id)`, both `ON DELETE CASCADE`. A null owner column is not checked by its key, so
  only the owner that is set is checked.
- Checks: `ck_machine_field_one_owner`, `num_nonnulls(document_id, section_id) = 1`.
- Policies: `machine_field_tenant_isolation`, `machine_field_scope_visible` (INSERT),
  `machine_field_scope_visible_update` (UPDATE), `machine_field_scope_visible_delete` (DELETE).

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | read with `include=meta` or `body`, for `derived`; derive, for the fields of the owner under its lock |
| `INSERT` | derive, a name the owner does not carry yet |
| `UPDATE` | derive, a name the owner carries, written anew |
| `DELETE` | derive, a name sent as `null`, in a scope the subject sees (`machine_field_scope_visible_delete`) |

### The values of declared fields (V10)

The values of the fields a folder declares (REA-0002 S3, S4; DEC-0060 C2 to
C4; the data model, class FieldValue), held in two relations. A value is one
field of one owner, a document or a section, and references the field
definition it is a value of; its elements are rows of their own, one per
element at its position from 0: a field that is not many holds one, a field
that is many holds its list in order, and the empty list of a field that is
many is a value without an element, distinct from a field never written,
which has no value. A document writes its values through create, edit and
raise, a section its own through write (REA-0002 S3), the section owning
them by `section_id`. A field is written as a whole: edit, raise and write
delete the value that stands of a field they write anew or send as `null`,
its elements going with it by the cascade, and lay the new one down; no row
is updated. A raise deletes what it replaces or removes before it updates
the schema version of the document, and lays down what it sends after, so
that `document_schema_version_held` checks the values that stay against the
new version and `field_value_applicable` checks each new value against it
(`domain.FieldValues.raise`). The form of a value -- its type, the bounds of
DEC-0060 C7, the values of a choice, one element for a field that is not
many, no repetition in the list of a choice or a reference -- and the
required fields are the service's: the type check of the build decides them
before anything is written (`domain.TypeCheck`, `domain.FieldValues`). The
database holds the places of a value. Every statement binds `scope_id`
(`repository.FieldValueRepository`), and a deletion of a value it read in its
transaction that deletes another number of rows than one fails and rolls the
transaction back, values the same call wrote before it included
(`contract/ValueDeletionGuardIT`). Each relation carries the tenant policy and the restrictive
policy for INSERT of the common shape; `field_value` carries a restrictive
policy for DELETE (`field_value_scope_visible_delete`) of the form of
`machine_field` besides. The runtime role holds no `DELETE` on
`field_value_item`: an element goes only with its value, by the cascade of
`fk_field_value_item_field_value_scope`, a referential action that runs as the
owner of the table.

#### `field_value`

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `document_id` | `uuid` | null |
| `section_id` | `uuid` | null |
| `field_definition_id` | `uuid` | not null |

- Keys: `field_value_pkey` (`id`); `uq_field_value_id_scope` (`id, scope_id`), the target of the elements;
  `uq_field_value_document_field` (`document_id, field_definition_id`) and `uq_field_value_section_field`
  (`section_id, field_definition_id`), one value per owner and field (a null owner column never
  collides).
- Foreign keys: `fk_field_value_document_scope` (`document_id, scope_id`) to `document (id, scope_id)` and
  `fk_field_value_section_scope` (`section_id, scope_id`) to `section (id, scope_id)`, both
  `ON DELETE CASCADE`, as every relation on a document and a section; `fk_field_value_field_definition_scope`
  (`field_definition_id, scope_id`) to `field_definition (id, scope_id)`, without an index of its own,
  since a definition is never deleted and its key never changed.
- Check: `ck_field_value_one_owner`, `num_nonnulls(document_id, section_id) = 1`.
- Trigger: `field_value_applicable` (`AFTER INSERT`, function `field_value_applicable`): the owner of the
  value -- for a section, its document -- must be found, of the same tenant and scope, carrying a schema
  version, and the field definition must be a member of that version and a definition of the folder of
  that version (`field_definition.folder_id` equal to `schema_version.folder_id`; `check_violation`,
  `23514`). The membership alone does not hold the second: the foreign keys of `schema_version_field`
  bind its version and its definition to the same scope, not to the same folder, so a membership
  planted past the service could pair them across two folders. The owner is read with `FOR SHARE` --
  the document, for a section the section and its document --, so that the insert of a value and a
  concurrent update of the schema version, the folder or the scope of its document wait for each
  other; `FOR KEY SHARE` would not, since `schema_version_id` is no key column. An owner or a definition that does not exist in the scope is refused first by the composite
  foreign key (`23503`), whose internal trigger fires before, as triggers of one kind fire in the order
  of their names. The function reads the tables qualified and runs with `search_path = documents,
  pg_temp`, as the functions of V9 do; `EXECUTE` on it and on `document_schema_version_held` is revoked
  from `PUBLIC`.

#### `field_value_item`

| Column | Type | Null |
|---|---|---|
| `id` | `uuid` | not null |
| `tenant_id` | `uuid` | not null |
| `scope_id` | `uuid` | not null |
| `field_value_id` | `uuid` | not null |
| `position` | `integer` | not null |
| `value` | `text` | not null, the element in the form the service stores |

- Keys: `field_value_item_pkey` (`id`); `uq_field_value_item_position` (`field_value_id, position`), which
  also serves the foreign key and the read of the elements in their order;
  `fk_field_value_item_field_value_scope` (`field_value_id, scope_id`) to `field_value (id, scope_id)`,
  `ON DELETE CASCADE`.
- Check: `ck_field_value_item_position`, `position >= 0`.
- The stored form: a number as a decimal in plain notation with the scale it was sent with; a datetime
  in UTC with three digits of the fraction (`YYYY-MM-DDTHH:MM:SS.sssZ`); a time as `HH:MM:SS.sss`; a
  duration as its whole number of milliseconds; a text as sent; a date, a choice, a reference and a
  secret_ref as their text; a boolean as `true` or `false`.

| Relation | Privilege | Call that needs it |
|---|---|---|
| both | `SELECT` | every answer that shows a document as a read with `include=meta` does, the read itself, its outline and its full document, the answers of create, edit, raise, remove, trash, restore, tag_attach, tag_detach and derive on a document, a repeated idempotency key and the document a `CONFLICT_TOKEN_STALE` carries; every answer that shows a section, the rows of an outline and a full document among them; edit, raise and write, which compare the values that stand with those they write, and raise, which checks the values of the document and of its sections against the version in force; the export, which writes them; query, whose filter on `values/<field>` or `document/values/<field>` reads both in an `EXISTS` or a `NOT EXISTS` of the statement of the page and of `count`, bound to the scope, the owner and the field definition, the element compared by its type (`backend/src/main/java/ai/kumbuka/documents/repository/FilterClause.java`); the runtime role holds the privilege since V10, so the filter needs no new grant |
| both | `INSERT` | create, edit, raise and write, which lay a value and its elements down |
| `field_value` | `DELETE` | edit, raise and write, which delete the value that stands of a field they write anew or send as `null`, in a scope the subject sees; the elements go with their value by the cascade |

No `DELETE` on `field_value_item`
(`schema/FieldValueGuardIT.the_runtime_role_deletes_no_element_itself_and_the_elements_go_with_their_value_and_their_document`),
and no `UPDATE` on either (`schema/SchemaCatalogueGuardIT.the_runtime_role_updates_no_column_of_a_value_and_the_schema_version_of_a_document_by_its_grants`,
`schema/FieldValueGuardIT.the_runtime_role_updates_no_value_and_no_element_so_a_field_is_written_as_a_whole`).

**Applicable schema.** A value belongs to a field definition that is a member
of the schema version its owner carries, and a document carries only a schema
version of its own folder: held by the triggers `field_value_applicable` on
every value laid down and `document_schema_version_held` on every document laid
down and on every update of its schema version, its folder or its scope, not by
the service alone. Both compare the folder of the definition with the folder of
the version, beside the membership. The selector of a folder changes only before its first
document (V8, V9), so the folder of a document keeps naming the folder row of
its schema version. raise, the act that moves a document to the version in
force of its folder, meets the second trigger on its `UPDATE` of
`schema_version_id` and the first on every value it lays down after it.

## Indexes

Besides `idx_document_folder_created_at`, V3 adds no index beyond its keys. Each
foreign key on the child side is served by a unique index with the same
leading column: `uq_section_document_slug` for `fk_section_document_scope`,
`uq_tag_attachment_document_token` and `uq_tag_attachment_section_token` for
the two keys of `tag_attachment`. The outline of a document is served by
`uq_section_document_ordinal`, and the folder row of a scope by
`uq_folder_selector`. The catalogue of a scope (digest) -- its live documents
by folder and slug, the keyset after the last one and the count of the rest --
brings no index of its own: `uq_document_address` (`tenant_id, scope_id,
folder, slug`) leads with its scope and holds its order, so it can serve it.

V4 adds four indexes beyond its keys, each where a foreign key on the child
side or a known read path needs one and no unique index covers it:

| Index | Columns | Why |
|---|---|---|
| `idx_edge_document` | `document_id` | the cascade from a document to its edges, and the outgoing edges of a document for `include=refs` |
| `idx_edge_section` | `section_id` | the cascade from a section to its edges, and the outgoing edges of a section for `include=refs` |
| `idx_edge_scope_target` | `scope_id, target_address` | the incoming edges for `include=refs`, looked up by the target address as written within the scope |
| `idx_attachment_reference_object` | `scope_id, kind, sha256` | where an object of the attachment store is used: the check before its deletion and the query of unreferenced objects |

`fk_attachment_reference_section_scope` is served by
`uq_attachment_reference_section_object`, which leads with `section_id`. The
read of a former address is served by `uq_redirect_former_address`, and the one
waiting or running job of a scope by `uq_export_job_one_running`. `redirect` and
`export_job` have no foreign key. V6 adds no index beyond its keys: its two
foreign keys and the read of the fields of one owner are served by
`uq_machine_field_document_name` and `uq_machine_field_section_name`, which
lead with the owner. V10 adds no index beyond its keys either: the foreign
keys of a value to its owners and the read of the values of one document are
served by `uq_field_value_document_field` and `uq_field_value_section_field`,
the foreign key of an element and the read of the elements of a value by
`uq_field_value_item_position`; the foreign keys to a field definition and to
a schema version need none, since neither is ever deleted. V7 adds no index: a filter on `creator` or `contributor`
reads within one scope, as the other fields of the filter do. A later read path
brings its own index with the verb that reads it.

## Who laid an object down and who changed it last (V7)

`document.creator` and `section.creator` name the subject of the call that laid
the row down, the identity `trashed_by` names as well, never an argument of the
call; the service sets it on the insert and never changes it (the entities map
it `updatable = false`). `contributor` names the subject of the call that set
`updated_at` of the same row last: the service sets the two at the same place,
so on the insert `contributor` is the `creator`, and a call that moves no
`updated_at` moves no `contributor`. Both columns are nullable and have no
default: a row laid down before V7, or by the image before it, has no known
identity, and nothing is filled in. The next change the service makes to such
a row sets `contributor` and leaves `creator` empty. A write of the image
before V7 moves `updated_at` and leaves `contributor` as it stands. V7 changes
no policy and no grant; the privileges of the runtime role hold per table.

## Deletion

| Deleted | Takes with it |
|---|---|
| `document` | its `section` rows, the `tag_attachment`, `machine_field` and `field_value` rows it owns and the `edge` rows whose source it is; through its sections, theirs |
| `section` | the `tag_attachment`, `machine_field` and `field_value` rows it owns, the `edge` rows whose source it is and its `attachment_reference` rows |
| `field_value` | its `field_value_item` rows |

The cascades run as part of the referential actions of the foreign keys. A
removed section and an emptied document leave none of these rows behind in this
edition. A `redirect` is deleted with no document or section: it references
none, and one whose current address names an emptied document stays. An
`export_job` references no document either.

## Invariants and the tests that prove them

Every test below runs against PostgreSQL 16, with the platform's read
contracts, the scopes and the vocabulary of tags, staged beside the schema
(`DatabaseResource`). The tests are in
`backend/src/test/java/ai/kumbuka/documents/`.

The common form: the test lays down the rows it needs as the superuser, past
every policy, runs the statement it judges under the runtime role, observes
the database refuse the forbidden state (or, for a read across tenants, show no
row of the other tenant), takes the one guard away as the migrator, observes
the same statement succeed (the assertion marked `RED STATE`), puts the guard
back in a `finally`, and observes it in force again. A test that first
observes sound rows admitted, as a control, before it observes the forbidden
state refused keeps to that form. The tests below depart from it as stated:

- `SectionGuardIT.a_second_section_on_the_same_ordinal_is_refused_at_the_end_of_the_transaction`
  observes the refusal at the commit, not at the statement. Its red state
  commits the second section; the row is removed as the superuser in the
  `finally`, before the constraint is put back.
- `SectionGuardIT.two_sections_swap_their_ordinals_in_one_transaction` begins
  with no refusal: it observes the swap succeed. Its red state replaces the
  deferred constraint by one checked at once, under which the swap is refused.
- `SectionGuardIT.an_unknown_existence_state_is_refused_on_section_and_document`
  takes two guards away, one after the other. It first observes both
  refusals, `ck_section_existence` on a section and `ck_document_existence` on
  a document. It then takes `ck_section_existence` away, observes the section
  laid down, puts the check back in a `finally` and observes it in force again;
  then it does the same with `ck_document_existence` and the document.
- `SectionGuardIT.a_removed_section_takes_its_tag_attachments_with_it` and
  `SectionGuardIT.an_emptied_document_takes_its_sections_and_attachments_with_it`
  begin with no refusal: they observe the deletion take the dependent rows with
  it. Their red state replaces the foreign key by one without
  `ON DELETE CASCADE`, under which the deletion is refused. The emptied document
  is deleted under the runtime role, which holds `DELETE` on a document for
  the emptying of the trash (V5).
- `TagAttachmentGuardIT.a_token_is_attached_once_per_owner` takes two guards
  away together, the uniqueness on the document and on the section, and
  observes each red and each back in force.
- `FolderGuardIT.a_second_row_for_a_selector_in_a_scope_is_refused` and
  `FolderGuardIT.the_reserved_selectors_take_no_row` follow the common form
  under the runtime role, which holds `INSERT` on `folder` since V8.
  `FolderGuardIT.the_runtime_role_deletes_no_folder_row` begins with the
  refusal of a `DELETE` by the missing privilege; its red state grants `DELETE`
  for one assertion, observes the row deleted in the transaction that is rolled
  back, and revokes the grant in a `finally`.
  `FolderGuardIT.a_row_is_laid_down_only_in_a_scope_the_subject_sees_and_no_tenant_reaches_a_row_of_another`
  takes two guards away, one after the other: it drops `folder_scope_visible`
  and observes a row laid down in a scope the subject does not see, and it
  disables the row level security of `folder` and observes the row of the
  other tenant read and changed; each is put back in a `finally` and observed
  in force again. `RelationTenancyGuardIT.a_folder_row_in_a_scope_the_subject_does_not_see_is_refused`
  follows the common form under the runtime role's own `INSERT`.
- `FolderGuardIT.an_update_of_a_row_of_a_scope_the_subject_does_not_see_changes_nothing`,
  `FolderGuardIT.an_update_that_moves_a_row_into_a_scope_the_subject_does_not_see_is_refused`
  and `FolderGuardIT.an_update_without_a_bound_subject_changes_nothing` each
  observe the policy `folder_scope_visible_update` in force -- no row changed,
  the move refused with its `WITH CHECK` (the column `scope_id`, which the
  runtime role holds no `UPDATE` on, granted for that test alone and revoked
  in a `finally`), no row changed without a bound subject --, then drop the
  policy as the migrator, observe the change in the transaction that is
  rolled back, and create the policy again in a `finally`.
- `SchemaCatalogueGuardIT.the_runtime_role_updates_exactly_the_columns_of_a_folder_the_service_changes`
  reads with `has_column_privilege` the columns of `folder` the runtime role
  may update; its red state grants `UPDATE` on `title` and observes it read,
  and revokes the grant in a `finally`.
- `RelationTenancyGuardIT.a_session_of_one_tenant_reads_no_section_folder_or_attachment_of_another`
  and
  `RelationTenancyGuardIT.a_session_of_one_tenant_reads_no_edge_reference_redirect_or_export_job_of_another`
  take one guard away per relation, one after the other: the row level
  security of `section`, `folder` and `tag_attachment`, and of `edge`,
  `attachment_reference`, `redirect` and `export_job`, in that order. For each
  relation the test observes the row of the other tenant in a session of that
  tenant, observes no row of it in a session of the bound tenant, disables the
  row level security of that relation as the migrator, observes the row read,
  enables it again in a `finally` and observes no row again, before it turns to
  the next relation.
- `SchemaCatalogueGuardIT.every_time_column_holds_an_instant_in_utc` and
  `SchemaCatalogueGuardIT.the_existence_state_is_held_on_the_document_and_the_section_alone`
  begin with no refusal: they read `information_schema.columns` as the migrator,
  the owner of every relation of the service. Their red state is a table planted in a
  transaction of the migrator and read in it before the transaction is rolled
  back. Both readings leave out `flyway_schema_history`, Flyway's own table,
  which the service neither reads nor writes.
- `SchemaCatalogueGuardIT.the_runtime_role_holds_exactly_what_the_calls_need`
  begins with no refusal: it reads the privileges of the runtime role from
  `pg_catalog` with `has_table_privilege`, in a session of the runtime role.
  Its red state is a change of the grants by the migrator, once extra
  privileges and once withdrawn ones, each put back in a `finally`.
- `RelationTenancyGuardIT.a_session_of_one_tenant_reads_no_machine_field_of_another`
  and `RelationTenancyGuardIT.a_machine_field_in_a_scope_the_subject_does_not_see_is_refused`
  follow the common form of the two tests above them for `machine_field`.
- `MachineFieldGuardIT.the_fields_go_with_the_document_and_with_the_section_they_hang_on`
  begins with no refusal: it observes, in a transaction it rolls back, the
  deletion of a document and of a section under the runtime role take their
  fields with them. Its red state replaces each of the two foreign keys, one
  after the other, by one without `ON DELETE CASCADE`, under which the
  deletion is refused, as `DeletionGuardIT` does.
- `MachineFieldGuardIT.an_update_reaches_no_field_of_a_scope_the_subject_does_not_see`
  observes the `UPDATE` of a field in the private scope of another member
  change no row, not a refusal: `USING` hides the row. Its red state drops
  `machine_field_scope_visible_update`, under which the same `UPDATE` changes
  the row.
- `MachineFieldGuardIT.an_update_moves_no_field_into_an_unseen_scope_or_a_scope_of_another_tenant`
  observes both `UPDATE`s refused by `WITH CHECK`; its red state drops the
  same policy, under which the move into the private scope succeeds in the
  transaction of the runtime role, which is rolled back; the statement of the
  superuser in the `finally` that moves the row back is a safeguard and finds
  it in place.
- `MachineFieldGuardIT.a_delete_reaches_no_field_of_a_scope_the_subject_does_not_see`
  observes the `DELETE` of a field in the private scope of another member
  delete no row, not a refusal: `USING` hides the row; the same `DELETE` on a
  field of the visible scope deletes one. Its red state drops
  `machine_field_scope_visible_delete`, under which the `DELETE` in the private
  scope deletes the row. Each `DELETE` runs in a transaction of the runtime
  role that is rolled back, as every statement of `asRuntime` does.
- `MachineFieldGuardIT.a_field_has_exactly_one_owner`,
  `..._on_a_document_or_a_section_of_another_scope_is_refused` and
  `a_name_holds_one_value_per_owner` lay their red-state rows down in
  transactions of the runtime role that are rolled back; the deletion as the
  superuser in their `finally` is a safeguard before the guard is put back.
  The second takes the two composite keys away one after the other.
- `ExportJobGuardIT.two_starts_at_the_same_time_leave_one_waiting_job` commits
  both starts under the runtime role, each in a transaction of its own, the
  second while the first is still open, and observes the second wait and be
  refused once the first commits. Its red state drops the index, under which
  both commit without waiting; the rows are removed before the index is put
  back.
- `ExportJobGuardIT.a_done_job_is_admitted_beside_a_running_one` begins with
  no refusal: it observes, under the runtime role, a done job admitted beside a
  running one that is committed in the same tenant and scope. Its red state
  replaces `uq_export_job_one_running` by a unique index of the same name on
  `(tenant_id, scope_id)` without the condition on the state, under which the
  done job is refused; the partial index is then put back with the name,
  columns and condition of V4, and the admission observed again. The running
  job is laid down as the superuser and is the one committed row of its scope,
  so that the replacement index can be built.
- `ExportJobGuardIT.every_state_of_a_job_is_admitted_with_its_columns` guards
  nothing: it observes under the runtime role that a row of each state with
  its columns is admitted, so that the checks of the other tests refuse no
  sound row. It has no red state.
- `ExportJobGuardIT.a_job_has_started_exactly_when_it_no_longer_waits`,
  `ExportJobGuardIT.a_job_carries_an_error_exactly_when_it_failed` and
  `ExportJobGuardIT.the_times_of_a_job_follow_its_lifecycle` each take their
  one check away twice, one after the other, once for each of two forbidden
  rows: `ck_export_job_started` for a waiting job that has started, then for a
  running job that has not; `ck_export_job_error` for a failed job without its
  error, then for a waiting job with one; `ck_export_job_time_order` for a job
  started before it was created, then for a job finished before it started.
  Each time the row is refused, laid down with the check gone, and refused
  again once the check is put back in a `finally`.
- `DeletionGuardIT.a_removed_section_takes_its_edges_and_references_with_it`
  and `DeletionGuardIT.an_emptied_document_takes_its_edges_with_it` begin with
  no refusal: they observe the deletion take the dependent rows with it, in a
  transaction they roll back. Their red state replaces a foreign key by one
  without `ON DELETE CASCADE`, under which the deletion is refused; the first
  does so for `fk_edge_section_scope` and for
  `fk_attachment_reference_section_scope`, one after the other. The section is
  removed and the document deleted under the runtime role, which holds
  `DELETE` on both (V3, V5).
- `DeletionGuardIT.a_redirect_stays_when_its_document_is_emptied` begins with
  no refusal: it observes, under the runtime role, that the redirect whose
  current address names the deleted document stays. The protection is that
  the redirect references no document; its red state plants, as the migrator,
  a column and a foreign key `ON DELETE CASCADE` from the redirect to the
  document, under which the redirect goes with the document deleted under the
  runtime role; the plant is dropped in a `finally`.
- `FieldValueGuardIT.a_session_of_one_tenant_reads_no_value_and_no_element_of_another` and
  `FieldValueGuardIT.a_value_and_an_element_in_a_scope_the_subject_does_not_see_are_refused` follow the
  form of `RelationTenancyGuardIT`, one relation after the other: `field_value`, then `field_value_item`.
- `FieldValueGuardIT.a_delete_reaches_no_value_of_a_scope_the_subject_does_not_see` follows the form of
  `MachineFieldGuardIT` for `field_value`: its red state drops `field_value_scope_visible_delete`.
- `FieldValueGuardIT.the_runtime_role_updates_no_value_and_no_element_so_a_field_is_written_as_a_whole`
  begins with the refusal of an `UPDATE` by the missing privilege (`42501`); its red state grants
  `UPDATE` on one relation at a time, observes the row changed in the transaction that is rolled back,
  and revokes the grant in a `finally`.
- `FieldValueGuardIT.the_runtime_role_deletes_no_element_itself_and_the_elements_go_with_their_value_and_their_document`
  begins with the refusal of a `DELETE` on `field_value_item` by the missing privilege (`42501`); its
  red state grants `DELETE` on the relation, observes the element deleted, and revokes the grant in a
  `finally`. It then observes, under the runtime role, a deleted value and a deleted document each take
  the element with them, in transactions that are rolled back.
- `FieldValueGuardIT.a_membership_pairing_a_version_with_a_definition_of_another_folder_carries_no_value`
  plants, as the superuser in one transaction, a second version of a folder whose membership names a
  definition of another folder, and observes a value on it refused, by `field_value_applicable` on its
  insert and by `document_schema_version_held` on an update of the version of a document that holds
  one planted past every trigger. Its red states replace each function, as the migrator, by its own
  definition read from `pg_get_functiondef` without the comparison of the folders, observe the value
  admitted, and put the definition back in a `finally`.
- `FieldValueGuardIT.a_value_waits_for_a_change_of_its_owner_since_its_check_reads_the_owner_under_a_share_lock`
  reads the source of `field_value_applicable` from `pg_proc` and finds both share locks in it; it then
  holds the row of a document as an `UPDATE` holds it (`FOR NO KEY UPDATE`) in a transaction of the
  superuser and observes the insert of a value on it, under the runtime role with a lock timeout of
  half a second, give up with `lock_not_available` (`55P03`), for a value of the document and for a
  value of one of its sections alike. Its red state replaces the function by its definition without
  either share lock, observes both values laid down without waiting, and puts the definition back in a
  `finally`.
- `FieldValueGuardIT.a_value_belongs_to_a_member_of_the_schema_version_its_owner_carries` observes four
  refusals of `field_value_applicable` and of `document_schema_version_held` -- a definition of the
  folder outside the version its document carries, a member of a version of another folder, a document
  without a schema version, and a document moved to another folder and its version while its value
  stays outside that version --, and takes the first trigger away for its red state.
  `FieldValueGuardIT.a_document_carries_only_a_schema_version_of_its_own_folder_and_none_in_default`
  takes two guards away, one after the other: the trigger `document_schema_version_held`, then the check
  `ck_document_schema_version_not_default`, the latter against a folder row named `default` that carries
  a schema version, so that the trigger admits the row and the check alone refuses it.
- `FieldValueGuardIT.a_value_has_exactly_one_owner_and_goes_with_it` takes `ck_field_value_one_owner`
  away for its red state; it then observes, without a red state, the deletion of the document as the
  superuser take its value and the element with it.
- `architecture/FieldValueSeparationGuardIT` runs the calls of two scopes with the same folder, field
  and document names and reads a third copy of the names in the other tenant. It takes three guards
  away, one after the other: the row level security of `field_value_item`; then
  `fk_field_value_document_scope`, under which the trigger `field_value_applicable` refuses the value of
  one scope on the document of the other, the second wall; then that trigger as well, under which the
  database lays the value down, and the read of the first scope, whose statement binds its scope, still
  shows its own value alone. Each is put back in a `finally`.
- `contract/ValueConformanceGuardIT` is the conformance probe of the service against the type catalogue
  (DEC-0060 C10). Its red states switch the check of one case off at a time through the test double of
  the type check, a part replaceable at build time (`WithTestParts`), observe the same create no longer
  refused with its code and its path, switch it on again and observe the refusal back.
- `contract/ValueDeletionGuardIT` plants, as the migrator, a restrictive policy that hides the value of
  one field from a `DELETE` of the runtime role, and observes an edit that writes the other field anew
  and removes the hidden one refused with `UNEXPECTED_FAILURE`, every value, the version, the token and
  the schema version of the document as before the call. Its red state switches the check of the count
  in `FieldValueRepository.delete` off through a test double of the repository (`WithTestParts`),
  observes the same edit succeed with the removed value still standing, switches it on again and
  observes the next such edit refused and rolled back; the policy is dropped in a `finally`.

| Invariant | Database rule | Test |
|---|---|---|
| No section under a document of another scope | `fk_section_document_scope` | `schema/SectionGuardIT.a_section_under_a_document_of_another_scope_is_refused` |
| Exactly one owner of a tag attachment | `ck_tag_attachment_one_owner` | `schema/TagAttachmentGuardIT.an_attachment_has_exactly_one_owner` |
| No tag attachment on an owner of another scope | `fk_tag_attachment_document_scope`, `fk_tag_attachment_section_scope` | `schema/TagAttachmentGuardIT.an_attachment_on_a_document_of_another_scope_is_refused`, `..._on_a_section_of_another_scope_is_refused` |
| A token once per owner | `uq_tag_attachment_document_token`, `uq_tag_attachment_section_token` | `schema/TagAttachmentGuardIT.a_token_is_attached_once_per_owner` |
| A slug once per document | `uq_section_document_slug` | `schema/SectionGuardIT.a_second_section_with_the_same_slug_in_a_document_is_refused` |
| An ordinal once per document, at the end of the transaction | `uq_section_document_ordinal` (deferred) | `schema/SectionGuardIT.a_second_section_on_the_same_ordinal_is_refused_at_the_end_of_the_transaction`, `two_sections_swap_their_ordinals_in_one_transaction` |
| A selector once per scope | `uq_folder_selector` | `schema/FolderGuardIT.a_second_row_for_a_selector_in_a_scope_is_refused` |
| `admin` and `trash` take no folder row | `ck_folder_selector_reserved` | `schema/FolderGuardIT.the_reserved_selectors_take_no_row` |
| No folder row is deleted by the runtime role | no `DELETE` grant on `folder` (V8) | `schema/FolderGuardIT.the_runtime_role_deletes_no_folder_row` |
| An `UPDATE` of a folder row reaches and leaves it only in a scope the subject sees, and changes nothing without a bound subject | `folder_scope_visible_update` (V8) | `schema/FolderGuardIT.an_update_of_a_row_of_a_scope_the_subject_does_not_see_changes_nothing`, `schema/FolderGuardIT.an_update_that_moves_a_row_into_a_scope_the_subject_does_not_see_is_refused`, `schema/FolderGuardIT.an_update_without_a_bound_subject_changes_nothing` |
| The runtime role updates only `withdrawn`, `conflict_token`, `updated_at`, `first_document_at`, `selector`, `title` and `purpose` of a folder row | the column grants of V8 and V9 | `schema/SchemaCatalogueGuardIT.the_runtime_role_updates_exactly_the_columns_of_a_folder_the_service_changes` |
| A folder row only in a scope the subject sees, and no tenant reads or changes a row of another | `folder_scope_visible`, `folder_tenant_isolation` | `schema/FolderGuardIT.a_row_is_laid_down_only_in_a_scope_the_subject_sees_and_no_tenant_reaches_a_row_of_another` |
| A validity window is half open | `ck_section_validity_window` | `schema/SectionGuardIT.a_validity_window_that_does_not_open_before_it_closes_is_refused` |
| Every instant in UTC | every date or time column of a relation of the service is `timestamptz` | `schema/SchemaCatalogueGuardIT.every_time_column_holds_an_instant_in_utc` |
| Expired is never stored | `ck_section_availability` | `schema/SectionGuardIT.expired_is_never_stored_as_an_availability` |
| Existence holds the states of both editions | `ck_section_existence`, `ck_document_existence` | `schema/SectionGuardIT.an_unknown_existence_state_is_refused_on_section_and_document` |
| One lifecycle state, on the object | `existence` only on `document` and `section` | `schema/SchemaCatalogueGuardIT.the_existence_state_is_held_on_the_document_and_the_section_alone` |
| A tenant reads no row of another | the tenant policies, forced | `architecture/TenancyGuardIT.a_session_of_one_tenant_reads_no_row_of_another` (V1), `schema/RelationTenancyGuardIT.a_session_of_one_tenant_reads_no_section_folder_or_attachment_of_another` (V3), `schema/RelationTenancyGuardIT.a_session_of_one_tenant_reads_no_edge_reference_redirect_or_export_job_of_another` (V4), `schema/SchemaVersionGuardIT.a_session_of_one_tenant_reads_no_row_of_the_schema_versions_of_another` (V9), `schema/FieldValueGuardIT.a_session_of_one_tenant_reads_no_value_and_no_element_of_another` (V10) |
| No row in a scope the subject does not see | the `*_scope_visible` policies | `architecture/TenancyGuardIT.a_document_in_a_scope_the_subject_does_not_see_is_refused_by_the_database` (V1), `schema/RelationTenancyGuardIT.a_section_in_a_scope_the_subject_does_not_see_is_refused`, `schema/RelationTenancyGuardIT.an_attachment_in_a_scope_the_subject_does_not_see_is_refused`, `schema/RelationTenancyGuardIT.a_folder_row_in_a_scope_the_subject_does_not_see_is_refused`, `schema/RelationTenancyGuardIT.an_edge_in_a_scope_the_subject_does_not_see_is_refused`, `schema/RelationTenancyGuardIT.a_reference_in_a_scope_the_subject_does_not_see_is_refused`, `schema/RelationTenancyGuardIT.a_redirect_in_a_scope_the_subject_does_not_see_is_refused`, `schema/RelationTenancyGuardIT.an_export_job_in_a_scope_the_subject_does_not_see_is_refused`, `schema/RelationTenancyGuardIT.a_machine_field_in_a_scope_the_subject_does_not_see_is_refused`, `schema/SchemaVersionGuardIT.a_row_of_the_schema_versions_in_a_scope_the_subject_does_not_see_is_refused`, `schema/FieldValueGuardIT.a_value_and_an_element_in_a_scope_the_subject_does_not_see_are_refused` |
| No row of the schema versions is deleted, and none updated but `acyclic_from_version`, by the runtime role | no `DELETE` grant on the five relations, the column grant of `UPDATE (acyclic_from_version)` on `field_definition` (V9) | `schema/SchemaVersionGuardIT.the_runtime_role_deletes_no_row_of_the_schema_versions`, `schema/SchemaVersionGuardIT.the_runtime_role_updates_no_column_of_the_schema_versions_but_acyclic_from_version`, `schema/SchemaCatalogueGuardIT.the_runtime_role_updates_of_the_schema_versions_the_one_column_acyclic_from_version` |
| `acyclic_from_version`, once set, is neither changed nor emptied | the trigger `field_definition_acyclic_once` (V9) | `schema/SchemaVersionGuardIT.acyclic_from_version_once_set_is_neither_changed_nor_emptied` |
| A membership, a value and a target folder are laid down only in the transaction that lays down their schema version | first the composite foreign keys `fk_schema_version_field_schema_version_scope`, `fk_schema_choice_value_schema_version_field_scope` and `fk_schema_target_folder_schema_version_field_scope`, which refuse a parent that does not exist in the scope (`23503`); then the triggers `schema_version_field_in_its_transaction`, `schema_choice_value_in_its_transaction`, `schema_target_folder_in_its_transaction` and the column `laid_in` the triggers `schema_version_laid_in` and `schema_version_field_laid_in` set (V9) | `schema/SchemaVersionGuardIT.a_row_of_a_schema_version_is_laid_down_only_in_the_transaction_that_lays_down_the_version`, `…a_temporary_table_of_the_session_never_stands_in_for_the_parent_of_a_row_of_a_schema_version`, `…the_transaction_that_laid_a_parent_down_is_set_by_the_database_whatever_the_insert_sends`, `…a_parent_laid_down_under_a_savepoint_carries_the_transaction_that_holds_the_savepoint`, `…a_row_of_a_schema_version_outside_the_bound_tenant_or_the_visible_scopes_is_refused_by_the_policies`, `…a_row_of_a_schema_version_naming_an_absent_parent_is_refused_by_its_foreign_key` |
| The runtime role executes no function of V9 | `REVOKE EXECUTE … FROM PUBLIC` (V9) | `schema/SchemaVersionGuardIT.the_runtime_role_executes_none_of_the_functions_of_the_schema_versions` |
| An `UPDATE` of a field definition reaches a row only in a scope the subject sees | `field_definition_scope_visible_update` (V9) | `schema/SchemaVersionGuardIT.an_update_of_a_field_definition_of_a_scope_the_subject_does_not_see_changes_nothing` |
| No document deleted in a scope the subject does not see | `document_scope_visible_delete` | `architecture/TenancyGuardIT.a_document_in_a_scope_the_subject_does_not_see_is_not_deleted_by_the_database` (V5) |
| A removed section takes its attachments | `fk_tag_attachment_section_scope ... ON DELETE CASCADE` | `schema/SectionGuardIT.a_removed_section_takes_its_tag_attachments_with_it` |
| An emptied document takes its sections and attachments | `fk_section_document_scope ... ON DELETE CASCADE` | `schema/SectionGuardIT.an_emptied_document_takes_its_sections_and_attachments_with_it` |
| Exactly one source of an edge | `ck_edge_one_source` | `schema/EdgeGuardIT.an_edge_has_exactly_one_source` |
| No edge from a source of another scope | `fk_edge_document_scope`, `fk_edge_section_scope` | `schema/EdgeGuardIT.an_edge_from_a_document_of_another_scope_is_refused`, `..._from_a_section_of_another_scope_is_refused` |
| Exactly one origin of an edge | `ck_edge_one_origin` | `schema/EdgeGuardIT.an_edge_has_exactly_one_origin` |
| No edge of a field definition of another scope | `fk_edge_field_definition_scope` (V11) | `schema/EdgeGuardIT.an_edge_whose_field_definition_belongs_to_another_scope_is_refused`; through create, `include=refs` and `expand`, `architecture/ReferenceFieldSeparationGuardIT.an_edge_of_a_field_of_another_scope_or_tenant_never_comes_in_and_the_key_refuses_its_definition` |
| An element of a field with `acyclic` closes no ring over the edges of that field in the scope of its owner, at the write: a rule of the service, not of the database | create, edit, write and raise, through the cycle check of `domain.FieldReferences` before anything is written, with one recursive read of the edges of the field (`repository.EdgeRepository.reaching`); no trigger and no key holds it. Its bound: the check takes no lock, so two writes on one field at the same moment can close a ring neither sees; `expand` shows such a ring, each object once per relation, and ends | `contract/ReferenceFieldCycleIT`; the ring planted in the database and the read path, `contract/QueryExpandRingIT` |
| An edge originates in prose or a field | `ck_edge_origin` | `schema/EdgeGuardIT.an_unknown_origin_is_refused` |
| The three states of an edge | `ck_edge_state` | `schema/EdgeGuardIT.an_unknown_edge_state_is_refused` |
| No attachment reference from a section of another scope | `fk_attachment_reference_section_scope` | `schema/AttachmentReferenceGuardIT.a_reference_from_a_section_of_another_scope_is_refused` |
| The kind export never lies in the reference index | `ck_attachment_reference_kind` | `schema/AttachmentReferenceGuardIT.the_kind_export_never_lies_in_the_index` |
| A digest is 64 lower-case hexadecimal digits | `ck_attachment_reference_sha256` | `schema/AttachmentReferenceGuardIT.a_digest_is_64_lower_case_hexadecimal_digits` |
| A section names an object once | `uq_attachment_reference_section_object` | `schema/AttachmentReferenceGuardIT.a_section_names_an_object_once` |
| A former address once per scope | `uq_redirect_former_address` | `schema/RedirectGuardIT.a_former_address_is_held_once_per_scope` |
| A redirect leads elsewhere | `ck_redirect_moves` | `schema/RedirectGuardIT.a_redirect_onto_its_own_address_is_refused` |
| The four states of an export job | `ck_export_job_state` | `schema/ExportJobGuardIT.an_unknown_state_is_refused` |
| An export job has started exactly when it no longer waits | `ck_export_job_started` | `schema/ExportJobGuardIT.a_job_has_started_exactly_when_it_no_longer_waits` |
| An export job has finished exactly when it is done or failed | `ck_export_job_finished` | `schema/ExportJobGuardIT.a_job_has_finished_exactly_when_it_is_done_or_failed` |
| An export job carries an archive exactly when it is done | `ck_export_job_archive` | `schema/ExportJobGuardIT.a_done_job_carries_its_archive` |
| An export job carries an error exactly when it failed | `ck_export_job_error` | `schema/ExportJobGuardIT.a_job_carries_an_error_exactly_when_it_failed` |
| An export job is created, started and finished in this order | `ck_export_job_time_order` | `schema/ExportJobGuardIT.the_times_of_a_job_follow_its_lifecycle` |
| One waiting or running export job per scope | `uq_export_job_one_running` (partial) | `schema/ExportJobGuardIT.one_job_waits_or_runs_per_scope` |
| A done export job beside a running one is admitted | `uq_export_job_one_running` (partial, the condition on the state) | `schema/ExportJobGuardIT.a_done_job_is_admitted_beside_a_running_one` |
| One waiting job of two starts at the same time | `uq_export_job_one_running` (partial) | `schema/ExportJobGuardIT.two_starts_at_the_same_time_leave_one_waiting_job` |
| A removed section takes its edges and attachment references | `fk_edge_section_scope`, `fk_attachment_reference_section_scope ... ON DELETE CASCADE` | `schema/DeletionGuardIT.a_removed_section_takes_its_edges_and_references_with_it` |
| An emptied document takes its edges | `fk_edge_document_scope ... ON DELETE CASCADE` | `schema/DeletionGuardIT.an_emptied_document_takes_its_edges_with_it` |
| A redirect stays when its document is emptied | no foreign key on `redirect` | `schema/DeletionGuardIT.a_redirect_stays_when_its_document_is_emptied` |
| Exactly one owner of a machine field | `ck_machine_field_one_owner` | `schema/MachineFieldGuardIT.a_field_has_exactly_one_owner` |
| No machine field on an owner of another scope | `fk_machine_field_document_scope`, `fk_machine_field_section_scope` | `schema/MachineFieldGuardIT.a_field_on_a_document_or_a_section_of_another_scope_is_refused`; through derive and read, `architecture/DeriveIsolationGuardIT.derive_neither_writes_nor_shows_a_field_of_an_object_of_another_scope` |
| One value per owner and name | `uq_machine_field_document_name`, `uq_machine_field_section_name` | `schema/MachineFieldGuardIT.a_name_holds_one_value_per_owner` |
| A removed section and an emptied document take their machine fields | `fk_machine_field_section_scope`, `fk_machine_field_document_scope ... ON DELETE CASCADE` | `schema/MachineFieldGuardIT.the_fields_go_with_the_document_and_with_the_section_they_hang_on` |
| An UPDATE reaches no machine field of an unseen scope and moves none into an unseen scope or a scope of another tenant | `machine_field_scope_visible_update` | `schema/MachineFieldGuardIT.an_update_reaches_no_field_of_a_scope_the_subject_does_not_see`, `schema/MachineFieldGuardIT.an_update_moves_no_field_into_an_unseen_scope_or_a_scope_of_another_tenant` |
| A DELETE reaches no machine field of an unseen scope | `machine_field_scope_visible_delete` | `schema/MachineFieldGuardIT.a_delete_reaches_no_field_of_a_scope_the_subject_does_not_see` |
| A tenant reads no machine field of another, through derive and read too | `machine_field_tenant_isolation` (and the tenant filter of the ORM) | `schema/RelationTenancyGuardIT.a_session_of_one_tenant_reads_no_machine_field_of_another`, `architecture/DeriveIsolationGuardIT.derive_neither_writes_nor_shows_a_field_of_another_tenant` |
| The runtime role holds what the calls need, no more and no less | the `GRANT`s of V1 to V6 and V8 to V10; V7 grants nothing | `schema/SchemaCatalogueGuardIT.the_runtime_role_holds_exactly_what_the_calls_need` |
| `creator` and `contributor` of a document and a section are nullable text without a default, and a row inserted without them, as the image before V7 inserts it, is admitted | the columns of V7 | `schema/PlatformFieldGuardIT.the_columns_are_nullable_text_without_a_default`, `schema/PlatformFieldGuardIT.a_row_without_the_columns_is_admitted` |
| A filter on `creator` finds no object of another tenant or of a scope the caller does not see, though the same subject laid it down there | `document_tenant_isolation`, `section_tenant_isolation` (and the tenant filter of the ORM); the query reads within the one scope it addresses, which the caller must see (documents and sections, on `GET`) | `architecture/CreatorFilterGuardIT` |
| A value belongs to a field definition that is a member of the schema version its owner carries and a definition of the folder of that version ("Applicable schema") | the trigger `field_value_applicable` on every value laid down, the trigger `document_schema_version_held` on every update of the schema version of a document, each comparing the folders beside the membership (V10) | `schema/FieldValueGuardIT.a_value_belongs_to_a_member_of_the_schema_version_its_owner_carries`, `schema/FieldValueGuardIT.a_membership_pairing_a_version_with_a_definition_of_another_folder_carries_no_value` |
| The check of a value and a change of the schema version of its owner do not pass each other | `field_value_applicable` reads its owner `FOR SHARE` (V10) | `schema/FieldValueGuardIT.a_value_waits_for_a_change_of_its_owner_since_its_check_reads_the_owner_under_a_share_lock` |
| An element goes only with its value | no `DELETE` grant on `field_value_item`, `fk_field_value_item_field_value_scope ... ON DELETE CASCADE` (V10) | `schema/FieldValueGuardIT.the_runtime_role_deletes_no_element_itself_and_the_elements_go_with_their_value_and_their_document` |
| An edit whose deletion of a value it replaces or removes takes no row fails as a whole, the values it wrote before rolled back | `repository.FieldValueRepository.delete`, which counts the rows its statement deleted, no rule of the database | `contract/ValueDeletionGuardIT.a_deletion_that_takes_no_row_fails_the_edit_and_rolls_back_every_value_written_before_it` |
| A DELETE reaches no value of an unseen scope | `field_value_scope_visible_delete` (V10) | `schema/FieldValueGuardIT.a_delete_reaches_no_value_of_a_scope_the_subject_does_not_see` |
| A document carries only a schema version of its own folder, and none in `default` | `fk_document_schema_version_scope`, the trigger `document_schema_version_held`, `ck_document_schema_version_not_default` (V10) | `schema/FieldValueGuardIT.a_document_carries_only_a_schema_version_of_its_own_folder_and_none_in_default` |
| Exactly one owner of a value, and the value and its elements go with their owner | `ck_field_value_one_owner`, `fk_field_value_document_scope`, `fk_field_value_section_scope`, `fk_field_value_item_field_value_scope ... ON DELETE CASCADE` (V10) | `schema/FieldValueGuardIT.a_value_has_exactly_one_owner_and_goes_with_it`; through the emptying of the trash, `contract/DocumentValuesIT.an_emptied_document_leaves_no_row_of_its_values` |
| No value or element is updated by the runtime role: a field is written as a whole | no `UPDATE` grant on `field_value` and `field_value_item` (V10) | `schema/FieldValueGuardIT.the_runtime_role_updates_no_value_and_no_element_so_a_field_is_written_as_a_whole`, `schema/SchemaCatalogueGuardIT.the_runtime_role_updates_no_column_of_a_value_and_the_schema_version_of_a_document_by_its_grants` |
| The values of one scope and one tenant stay out of every other, and the check of a write sees the schema version of its own folder alone | `field_value_item_tenant_isolation`, `fk_field_value_document_scope`, `field_value_applicable`, and the statements of `repository.FieldValueRepository`, each bound to its scope | `architecture/FieldValueSeparationGuardIT.the_values_of_one_scope_and_one_tenant_stay_out_of_every_other` |
| The values of a section stay in its scope and tenant, the check of a write of a section sees the version of its own folder, and a raise reads the version in force of its own folder | `field_value_tenant_isolation`, `fk_field_value_section_scope`, `field_value_applicable`, and the statements of `repository.FieldValueRepository` and `repository.SchemaRepository`, each bound to its scope | `architecture/FieldValueSeparationGuardIT.the_values_of_a_section_stay_in_its_scope_and_tenant_and_a_raise_reads_the_version_of_its_own_folder` |
| A section writes values; a value of a section belongs to a member of the version its document carries | `field_value_applicable`, which reads the section and its document (V10) | `schema/FieldValueGuardIT.a_value_of_a_section_is_held_to_the_version_of_its_document_and_goes_with_the_section`; through write, `contract/SectionValuesIT`, and the conformance of every type through write, `contract/ValueConformanceGuardIT.every_type_takes_its_value_through_write_on_a_section_and_every_refusal_holds_there_with_its_red_state` |
| raise sets `schema_version_id`, carried by the column grant of the runtime role, and every value that stays holds under the new version | the column grant `UPDATE (schema_version_id)` on `document`, `document_schema_version_held` (V10) | `schema/FieldValueGuardIT.the_update_of_the_schema_version_a_raise_makes_is_carried_by_the_column_grant_of_the_runtime_role`; through raise, `contract/DocumentRaiseIT` |
| A write of the values of a section and a raise of its document leave every value of a section fitting the version its document carries | the row lock of the document, which write and raise take first, and under which write reads the version (`repository.DocumentRepository.lock`); the choice of a value is the service's, not the database's | `contract/ConcurrentRaiseIT` |
| Every refusal of the type check carries no value and names its path -- for a field the version does not declare, the paths it declares instead of the name that arrived --, and a type the build does not carry is refused on every write | the type check of the build (`domain.CommunityTypeCheck`), no rule of the database | `contract/ValueConformanceGuardIT` |

The conformance kit checks the relations of the service from outside on every
build: forced row level security and policies on each of them, failing closed
without a binding, and the runtime role's table privileges in both directions
against `database.grants` of `backend/src/test/resources/kumbuka-guards-probe.yaml`.
A privilege granted on columns alone is no table privilege and is not part of
that check: the column grant of `UPDATE` on `folder` (V8) is checked by
`schema/SchemaCatalogueGuardIT.the_runtime_role_updates_exactly_the_columns_of_a_folder_the_service_changes`,
and the column grant of `UPDATE (schema_version_id)` on `document` (V10), which the table grant of V2
covers as well and which the test reads in the access list of the column itself, by
`schema/SchemaCatalogueGuardIT.the_runtime_role_updates_no_column_of_a_value_and_the_schema_version_of_a_document_by_its_grants`.
The seed `probe/directory.sql` puts rows of both tenants into each of the
seventeen relations of the service.

## What the database deliberately does not hold

| Rule | Who holds it |
|---|---|
| The current address of a redirect is no former address itself: a redirect needs one hop | the verb move, which is to collapse a chain onto the new current address; it is not built yet |
| A former address is never given to a new object | the verbs create and move, which are to refuse an address held as a former address; move is not built yet |
| `edge.field_definition_id` names a field definition of the folder of the source, of type `ref` | create, edit, write and raise (`domain.FieldValues`, `domain.FieldReferences`), which name the definition of the field whose value they write; the database holds the scope of the definition alone (`fk_edge_field_definition_scope`, V11) |
| A target of a field of type `ref` is one its field takes -- the scope of the source, this service where the field binds it, the target folders, the resolution obligation, never the owner itself, and under `acyclic` no object that leads back to the owner over the edges of the field | create, edit, write and raise, through `domain.FieldReferences` before anything is written; the target is an address as written and references no row |
| The name of an inverse is free in its target folders, and a field name keeps its type, its pairing and `acyclic` once added | folder_declare (`domain.FolderSchemas`), under the lock of the folder row and the lock of the declarations of the scope; `uq_field_definition_folder_name` makes the type and the pairing a property of the one definition of a name |
| The type of a field is one the build carries, and its modifiers are compatible | folder_declare, against the type catalogue of the build and `meta-schema.json`; no check names a type or a compatibility rule, and the one check on the value of a modifier, `ck_schema_version_field_maintained`, holds the two values of `maintained`. Stage (f) maps the invariant properties of the meta-schema (`type`, `inverse`, `acyclic`) to the columns of a field definition in code, so an invariant on another property needs a change of the service |
| The target of an edge exists | nobody: a target may vanish, and the edge is then read as unresolved |
| The form of a value of a declared field -- its type, its bounds, one element for a field that is not many, the values of a choice, no repetition in the list of a choice or a reference -- and the required fields | create, edit, write and raise, through the type check of the build (`domain.TypeCheck`, the community default `domain.CommunityTypeCheck`) before anything is written; no check of V10 names a type |
| A `ref` value names a target that exists | create, edit, write and raise where the schema version of the owner carries the resolution obligation for the field, at the moment of the write; nobody afterwards: a target may vanish, and the edge is then read as unresolved |
| The edges of a field with `acyclic` hold no ring | nobody holds it under concurrency: create, edit, write and raise refuse a ring a write would close (`domain.FieldReferences`), without a lock, so two writes on one field at the same moment can close one; a restore from the trash writes no value and is not checked, which the check answers by counting the edges of a source in the trash; `expand` shows a ring in the stock and ends |
| The row of an export job goes only after every object of its archive | export_delete, which deletes every object under `export/<job>/` first and the row last, and leaves the row where the store fails: the order of the steps is held by `surface.AdministrationSurface.delete`, which runs `domain.ExportService.forget` only once `purge` answered that every object is deleted |
| A waiting or running export job is never deleted | export_delete, whose `DELETE` is conditional on a state of `done` or `failed` (`repository.ExportJobRepository.delete`) |

No trigger and no function holds any of them; the redirect table and the edge
table carry no rule for them. The triggers of V10 hold none of them either:
`field_value_applicable` and `document_schema_version_held` hold the
applicable schema. The triggers of V9 hold none of them either:
`field_definition_acyclic_once` holds that `acyclic_from_version` is set
once, and the three triggers of the function
`schema_version_child_in_its_transaction` that a schema version is closed
once committed ([The schema versions of a
folder](#the-schema-versions-of-a-folder-v9)).

## What later steps add, and why V4 and V6 are not in their way

- **What the folder declarations still leave open.** The declaration, its schema versions, the
  rename of a selector before the first document and the change of the title and the purpose stand
  since V9, the schema version a document carries and the values of its declared fields since V10.
  raise and the values of sections stand since the step after V10 and need no migration of their own:
  `field_value` admitted a section as an owner, and `document_schema_version_held` and the column grant
  of V10 hold the `UPDATE` of raise. The edges of the reference fields stand since V11, which adds the
  composite foreign key of `edge.field_definition_id`; the inverse is a read of the edge table and
  needs no column. The cycle check of a field with `acyclic` needs no migration either: it reads the
  edge table. Open, each in a later step: the sort by values; the number circle, added as
  a new nullable column or a new relation; the digest extended by the schema; the settings of a scope;
  moving and copying. `document.folder` stays text, and the folder row keeps its checks.
- **The verbs on sections, tags, edges, redirects and exports.** Write with the derivation of edges and
  attachment references, tag_attach and tag_detach, move, the start and the read of an export, the run
  of an export job and the upload use the grants V3 and V4 already give; the deletion of an export job
  with its archive will use the `DELETE` on `export_job` V4 gives. Emptying the trash has its `DELETE` on `document` from V5, bound to the scopes the subject sees by
  `document_scope_visible_delete`; the cascades of V3 and V4 take sections,
  tag attachments, edges and attachment references with the document.
- **Declared machine fields and embeddings.** The machine fields a folder declares are rows of
  `machine_field` under names the service admits then; no check of V6 names a field, so none has to
  fall. Embeddings and a vector search need an extension of the database and come with a later stage;
  they are no row here.
- **The attachment store.** The store itself lies outside this schema; `attachment_reference` names its
  objects by kind and digest and references nothing there.
- **The enterprise line.** Revisions, pointers, journal, legal holds and the outbox are tables of their
  own, created by a migration line of their own, and change no table here. The `existence` checks of
  `document` and `section` already admit the states of both editions (`tombstone`, `removed`, `erased`).
  The section and document tables stay the read copies the read path uses.
