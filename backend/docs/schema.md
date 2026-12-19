<!--
Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
# The schema `documents`

The physical schema of the documents service as the migrations under
`backend/src/main/resources/db/migration/` lay it down: `V1__create_documents.sql`,
`V2__edit_and_query_documents.sql` and `V3__sections_folders_and_tags.sql`. The
migrations are the source; this file describes them and names, for each
invariant the database holds, the test that proves it against PostgreSQL:
under the runtime role, except where the section "Invariants and the tests that
prove them" names another role for the test.

Migrations are additive and N-1 compatible: an applied migration is never
edited, and a change is a new migration.

## Roles and the platform's read contract

| Role | What it is |
|---|---|
| `documents_migrator` | Runs the migrations and owns the schema and every relation in it. No superuser, no `BYPASSRLS`; V1 refuses to run otherwise. |
| `kumbuka_documents` | The runtime role the service's pool connects as. No superuser, no `BYPASSRLS`; V1 refuses to run otherwise. Holds `USAGE` on the schema and the table privileges listed per relation below, and nothing that creates. |

The scopes are the platform's. The service reads them from the view
`platform.scope_access`, which answers the scopes the tenant and subject bound
for the transaction (`app.tenant_id`, `app.subject`) see. The migrations
create nothing in the schema `platform`; the restrictive policies below name
the view.

## Common shape

Every relation of the schema carries `tenant_id uuid NOT NULL` and
`scope_id uuid NOT NULL`, has row level security enabled and forced, and
carries a tenant policy of this exact form, named `<table>_tenant_isolation`:

```sql
USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
```

A session without `app.tenant_id` sees no row and writes none.

Every relation that holds content (`document`, `section`, `folder`,
`tag_attachment`) also carries a restrictive policy for INSERT, named
`<table>_scope_visible`:

```sql
AS RESTRICTIVE FOR INSERT
WITH CHECK (scope_id IN (SELECT visible.scope_id FROM platform.scope_access visible))
```

It admits a new row only into a scope the bound tenant and subject see.
Restrictive, it narrows the tenant policy and never widens it.

Every time is an instant, `timestamptz`, written by the service from its
clock. No time column has a default, so no column takes a time of the
database. The one default in the schema is that of `idempotency_key.id`, a
`bigserial` (`V1__create_documents.sql`, line 88), which takes `nextval` of the
sequence `idempotency_key_id_seq`.

## Relations

### `document` (V1, V2)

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

- Keys: `document_pkey` (`id`); `uq_document_address` (`tenant_id, scope_id, folder, slug`), one document
  per address; `uq_document_id_scope` (`id, scope_id`), the target of every relation that hangs on a document.
- Checks: `ck_document_existence`, `existence IN ('live', 'trashed', 'tombstone')`, the states of both
  editions.
- Index: `idx_document_folder_created_at` (`tenant_id, scope_id, folder, created_at, slug`), the listing
  of a folder by creation time (V2).
- Deletion: nothing references out of it. A document is deleted with its sections and tag attachments
  (cascades below).
- Policies: `document_tenant_isolation`, `document_scope_visible`.
- `folder` is text, not a reference to `folder`: the folder `default` is a constant of the service.

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | read, query |
| `INSERT` | create |
| `UPDATE` | edit (the row lock and the change) |

No `DELETE`: it comes with the verb that empties the trash.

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

### `section` (V3)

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

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | read, query |
| `INSERT` | write on a free section address |
| `UPDATE` | write, the edit of the order, curate, protect |
| `DELETE` | remove, which deletes a section at once in this edition |

### `folder` (V3)

The settings row of a folder of a scope. The row for `default` arises with the
first setting written for it.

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

- Keys: `folder_pkey` (`id`); `uq_folder_selector` (`tenant_id, scope_id, selector`), one row per selector
  and scope.
- Checks: `ck_folder_selector_reserved`, `selector NOT IN ('admin', 'trash')`. `default` stays admissible
  as a row.
- Deletion: no reference in or out.
- Policies: `folder_tenant_isolation`, `folder_scope_visible`.

| Privilege | Verb that needs it |
|---|---|
| `SELECT` | the read of the folder row |

No `INSERT` or `UPDATE`: writing the folder row is folder administration, which
brings its grant with it.

### `tag_attachment` (V3)

A token of the scope's tag vocabulary attached to exactly one owner, a document
or a section. The platform declares the vocabulary; this service attaches. So
`token` is text and references no foreign schema.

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
| `SELECT` | read |
| `INSERT` | tag_attach |
| `DELETE` | tag_detach |

## Indexes

Besides `idx_document_folder_created_at`, V3 adds no index beyond its keys. Each
foreign key on the child side is served by a unique index with the same
leading column: `uq_section_document_slug` for `fk_section_document_scope`,
`uq_tag_attachment_document_token` and `uq_tag_attachment_section_token` for
the two keys of `tag_attachment`. The outline of a document is served by
`uq_section_document_ordinal`, and the folder row of a scope by
`uq_folder_selector`. A later read path brings its own index with the verb that
reads it.

## Deletion

| Deleted | Takes with it |
|---|---|
| `document` | its `section` rows and the `tag_attachment` rows it owns |
| `section` | the `tag_attachment` rows it owns |

The cascades run as part of the referential actions of the foreign keys. A
removed section and an emptied document leave nothing behind in this edition.

## Invariants and the tests that prove them

Every test below runs against PostgreSQL 16, with the platform's read
contract staged beside the schema (`DatabaseResource`). The tests are in
`backend/src/test/java/ai/kumbuka/documents/`.

The common form: the test lays down the rows it needs as the superuser, past
every policy, runs the statement it judges under the runtime role, observes
the database refuse the forbidden state (or, for a read across tenants, show no
row of the other tenant), takes the one guard away as the migrator, observes
the same statement succeed (the assertion marked `RED STATE`), puts the guard
back in a `finally`, and observes it in force again. The tests below depart
from that form as stated:

- `SectionGuardIT.a_second_section_on_the_same_ordinal_is_refused_at_the_end_of_the_transaction`
  observes the refusal at the commit, not at the statement.
- `SectionGuardIT.two_sections_swap_their_ordinals_in_one_transaction` begins
  with no refusal: it observes the swap succeed. Its red state replaces the
  deferred constraint by one checked at once, under which the swap is refused.
- `SectionGuardIT.a_removed_section_takes_its_tag_attachments_with_it` and
  `SectionGuardIT.an_emptied_document_takes_its_sections_and_attachments_with_it`
  begin with no refusal: they observe the deletion take the dependent rows with
  it. Their red state replaces the foreign key by one without
  `ON DELETE CASCADE`, under which the deletion is refused. The emptied document
  is deleted as the migrator bound to the tenant, not as the runtime role,
  which holds no `DELETE` on a document.
- `TagAttachmentGuardIT.a_token_is_attached_once_per_owner` takes two guards
  away together, the uniqueness on the document and on the section, and
  observes each red and each back in force.
- `FolderGuardIT`, both tests: the first assertion observes the insert of the
  runtime role refused by the missing `INSERT` privilege. The test then grants
  `INSERT` for the test alone, so the checks are judged under the role that will
  write them, follows the common form, and revokes the grant in a `finally`.
  `RelationTenancyGuardIT.a_folder_row_in_a_scope_the_subject_does_not_see_is_refused`
  grants and revokes `INSERT` the same way, without the first assertion.
- `SchemaCatalogueGuardIT.every_time_column_holds_an_instant_in_utc` and
  `SchemaCatalogueGuardIT.the_existence_state_is_held_on_the_document_and_the_section_alone`
  begin with no refusal: they read `information_schema.columns` as the migrator,
  the owner of every relation. Their red state is a table planted in a
  transaction of the migrator and read in it before the transaction is rolled
  back. Both readings leave out `flyway_schema_history`, Flyway's own table,
  which the service neither reads nor writes.
- `SchemaCatalogueGuardIT.the_runtime_role_holds_exactly_what_the_verbs_need`
  begins with no refusal: it reads the privileges of the runtime role from
  `pg_catalog` with `has_table_privilege`, in a session of the runtime role.
  Its red state is a change of the grants by the migrator, once an extra
  privilege and once a withdrawn one, each put back in a `finally`.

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
| A validity window is half open | `ck_section_validity_window` | `schema/SectionGuardIT.a_validity_window_that_does_not_open_before_it_closes_is_refused` |
| Every instant in UTC | every date or time column is `timestamptz` | `schema/SchemaCatalogueGuardIT.every_time_column_holds_an_instant_in_utc` |
| Expired is never stored | `ck_section_availability` | `schema/SectionGuardIT.expired_is_never_stored_as_an_availability` |
| Existence holds the states of both editions | `ck_section_existence`, `ck_document_existence` | `schema/SectionGuardIT.an_unknown_existence_state_is_refused_on_section_and_document` |
| One lifecycle state, on the object | `existence` only on `document` and `section` | `schema/SchemaCatalogueGuardIT.the_existence_state_is_held_on_the_document_and_the_section_alone` |
| A tenant reads no row of another | the tenant policies, forced | `architecture/TenancyGuardIT.a_session_of_one_tenant_reads_no_row_of_another` (V1), `schema/RelationTenancyGuardIT.a_session_of_one_tenant_reads_no_section_folder_or_attachment_of_another` |
| No row in a scope the subject does not see | the `*_scope_visible` policies | `architecture/TenancyGuardIT.a_document_in_a_scope_the_subject_does_not_see_is_refused_by_the_database` (V1), `schema/RelationTenancyGuardIT.a_section_in_a_scope_the_subject_does_not_see_is_refused`, `schema/RelationTenancyGuardIT.an_attachment_in_a_scope_the_subject_does_not_see_is_refused`, `schema/RelationTenancyGuardIT.a_folder_row_in_a_scope_the_subject_does_not_see_is_refused` |
| A removed section takes its attachments | `fk_tag_attachment_section_scope ... ON DELETE CASCADE` | `schema/SectionGuardIT.a_removed_section_takes_its_tag_attachments_with_it` |
| An emptied document takes its sections and attachments | `fk_section_document_scope ... ON DELETE CASCADE` | `schema/SectionGuardIT.an_emptied_document_takes_its_sections_and_attachments_with_it` |
| The runtime role holds what the verbs need, no more and no less | the `GRANT`s of V1 to V3 | `schema/SchemaCatalogueGuardIT.the_runtime_role_holds_exactly_what_the_verbs_need` |

The conformance kit checks the same schema from outside on every build:
forced row level security and policies on every relation, failing closed
without a binding, and the runtime role's grants in both directions against
`database.grants` of `backend/src/test/resources/kumbuka-guards-probe.yaml`.
The seed `probe/directory.sql` puts rows of both tenants into every relation.

## What later steps add, and why V3 is not in their way

- **Edges, attachment references, redirects, export jobs.** New relations. Those that hang on a document
  or a section reference `uq_document_id_scope` or `uq_section_id_scope` with a composite key and cascade
  as `tag_attachment` does. Nothing in V3 needs to change for them.
- **Folder declarations, fields, schema versions, number circles.** New relations keyed on the folder
  row, plus a document number added as a new nullable column or a new relation. `document.folder` stays
  text, and the folder row keeps its selector and its checks. Folder administration adds its `INSERT` and
  `UPDATE` grants on `folder`.
- **The verbs on sections and tags.** They use the grants V3 already gives. Emptying the trash adds
  `DELETE` on `document`.
- **The enterprise line.** Revisions, pointers, journal, legal holds and the outbox are tables of their
  own, created by a migration line of their own, and change no table here. The `existence` checks of
  `document` and `section` already admit the states of both editions (`tombstone`, `removed`, `erased`).
  The section and document tables stay the read copies the read path uses.
