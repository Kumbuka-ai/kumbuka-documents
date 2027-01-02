<!--
Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
SPDX-License-Identifier: AGPL-3.0-only
This file is part of Kumbuka and is licensed under the GNU Affero
General Public License v3.0 only. See the LICENSE file in the
repository root for the full licence text.
-->
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://raw.githubusercontent.com/Kumbuka-ai/kumbuka-designsystem/main/assets/brand/kumbuka-logo-white.svg">
    <img src="https://raw.githubusercontent.com/Kumbuka-ai/kumbuka-designsystem/main/assets/brand/kumbuka-logo-navy.svg" alt="kumbuka.ai" width="200">
  </picture>
</p>

<h1 align="center">kumbuka-documents</h1>

<p align="center">
  <b>Governed documents, on infrastructure you control.</b><br>
  The documents service of Kumbuka: documents filed in the folders of a scope, reachable over REST and MCP, isolated per tenant in the database.
</p>

<p align="center">
  <a href="https://github.com/Kumbuka-ai/kumbuka-documents/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/Kumbuka-ai/kumbuka-documents/ci.yml?branch=main&style=flat-square&label=CI&color=FF5B1F" alt="CI"></a>
  <a href="https://github.com/Kumbuka-ai/kumbuka-documents/releases"><img src="https://img.shields.io/github/v/release/Kumbuka-ai/kumbuka-documents?style=flat-square&color=15233F&label=release" alt="Release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-AGPL--3.0--only-FF5B1F?style=flat-square" alt="License: AGPL-3.0-only"></a>
  <a href="backend/pom.xml"><img src="https://img.shields.io/badge/Java-21-15233F?style=flat-square&logo=openjdk&logoColor=white" alt="Java 21"></a>
  <a href="backend/pom.xml"><img src="https://img.shields.io/badge/Quarkus-3.33-15233F?style=flat-square&logo=quarkus&logoColor=white" alt="Quarkus 3.33"></a>
  <a href="https://sonarcloud.io/summary/new_code?id=Kumbuka-ai_kumbuka-documents"><img src="https://sonarcloud.io/api/project_badges/measure?project=Kumbuka-ai_kumbuka-documents&metric=alert_status" alt="Quality gate"></a>
  <a href="#tenant-isolation"><img src="https://img.shields.io/badge/tenant%20isolation-row--level%20security-15233F?style=flat-square&labelColor=FF5B1F" alt="Tenant isolation: row-level security"></a>
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> ·
  <a href="#the-calls">The calls</a> ·
  <a href="#configuration">Configuration</a> ·
  <a href="#development">Development</a> ·
  <a href="#license">License</a>
</p>

---

> [!NOTE]
> This service is young (latest release `v0.0.1`). This README describes what
> is on `main` today: documents and their sections, in the folders a scope
> declares beside `default`, with fourteen calls, an administration surface of
> sixteen calls (fourteen of them reserved for a person acting directly, among
> them the calls of the export and the creation, the withdrawal, the restore
> and the declaration of a folder; the upload of attachments and the read of a
> folder admit a delegated call), and the delivery of attachments. A folder
> declares its fields as schema versions; a document laid down in such a folder
> carries the version in force then and takes values of its fields through
> create and edit, each checked against its type; its sections take values of
> the same fields through write, and `raise` moves a document to the schema
> version in force of its folder. The filter of `query` finds documents and
> sections by these values (`values/<field>`, on a section also
> `document/values/<field>`); a sort of `query` by values does not exist yet.

## What it is

`kumbuka-documents` holds documents for a team and its assistants. A document
lies in a folder of a scope, at the address
`documents://<scope>/<folder>/<document>`, and carries its metadata: a
`title`, a `purpose`, a `language` and an optional `summary`, with a version,
a conflict token, its creation and change times, and who laid it down and who
last changed it through the service (`creator` and `contributor`, where known). Every scope has the folder
`default`; every further folder is a selector the scope declares, with a title
and a purpose, on the administration surface, and it is withdrawn and
restored there, never deleted ([Folders](#folders)).

A document laid down in a folder that declares fields carries the schema
version of the folder in force at that moment and the values of the fields
it declares, under `values`: truth values, exact decimal numbers, dates,
instants, times of day, durations, texts, names of a choice, platform
addresses and names of secrets, each a single value or a list
([Values of declared fields](#values-of-declared-fields)).

The content of a document lies in its sections. A section has an address of
its own, `documents://<scope>/<folder>/<document>/<section>`, a `title`, a
`body` in Markdown, its own version and conflict token, and its own
`creator` and `contributor`, where known; its place in the
order of the document is data of the document.

A document and a section carry tags, each for itself: a tag is a token of
the vocabulary its scope declares on the platform (`status:open`,
`component:api`), and a section takes none from its document. The service
attaches and detaches them and reads the vocabulary from the platform; it
declares, withdraws and keeps no tag of its own.

A document and a section also carry machine-maintained fields, each for
itself: a summary and tag suggestions that a model derived from the text and
a caller -- a model, an agent -- stores with `derive`, together with their
provenance: who wrote them, the model and the node, and the version of the
text they were derived from. A read shows each with that provenance and says
whether it is stale, that is whether the text has changed since. The service
derives nothing itself; the authored `summary` of a document stays a field of
its own beside the derived one.

The same fourteen calls are reachable on a REST surface under `/api` and on an
MCP surface at `/mcp`, so a person, a router or an assistant can use them.
Three more calls -- restoring a document from the trash, lifting the
protection of a section and emptying the trash -- stand on an administration
surface under `/api/{scope}/admin`, on REST alone, and admit only a person
acting directly from the console
([The administration surface](#the-administration-surface)). Images and files
a section shows are objects of an S3-compatible attachment store: they are
uploaded on the administration surface and delivered through the proxy on
`/attachments/...` ([Attachments](#attachments)).
Every call is decided against the caller's bearer token, and every row is
held inside its tenant by PostgreSQL row-level security.

The service is built from the service skeleton of the conformance kit
[kumbuka-guards](https://github.com/Kumbuka-ai/kumbuka-guards) and is checked
by it on every build.

## Highlights

| | |
|---|---|
| **Fourteen calls, two surfaces** | `create`, `read`, `edit`, `query`, `write`, `remove`, `curate`, `protect`, `trash`, `tag_attach`, `tag_detach`, `digest`, `derive`, `raise`, over REST (`/api`) and MCP (`/mcp`, tools `documents_*`). |
| **A catalogue of each scope** | `digest` answers what there is in a scope -- its folders, and its live documents with their title, purpose and tags, a page at a time, with the number that follows -- so that an assistant can look before it loads a text. |
| **An administration surface for people** | `restore`, `unprotect` and `empty`, the calls of the attachments, of the export and of the folders under `/api/{scope}/admin`, on REST alone, no tool and no verb; restore, unprotect, empty, the query and the erasure of unreferenced attachments, the calls of the export, and the creation, the withdrawal, the restore and the declaration of a folder admit a call from the console without a delegated identity, and refuse every other. |
| **Typed values of declared fields** | `create` and `edit` take `values`, the values of the fields the schema version of the document declares, and `write` the values of the same fields on a section, each checked against the type catalogue of the build before anything is written -- type, list or single value, required fields (on a document alone), the values of a choice, the bounds of times, durations and texts, the form of an address and of the name of a secret --; a number is read and answered as an exact decimal, never through a binary floating point value; `read` shows them with the number of the `schema_version`, on the document and on every section, and the export writes them; the filter of `query` finds documents and sections by them (`values/<field>`), each compared by its type in the statement of the page. |
| **Raising a document to the version in force** | `raise` moves a document to the schema version in force of its folder under its conflict token, an explicit act under `documents.document.edit`: every value of the document and of its sections is checked against that version first, and the same call sets a field it newly requires and removes, with `null`, a field it withdrew; nothing is dropped unasked. A document of an earlier version keeps reading and writing its own version until then, a field a later version withdrew among its values. |
| **Declared folders** | `POST /api/{scope}/admin/folders` creates a folder of a scope with its title and its purpose, `GET /api/{scope}/admin/folders/{folder}` reads it, `POST /api/{scope}/admin/{folder}:withdraw` and `:restore` withdraw and restore it, and `POST /api/{scope}/admin/{folder}:declare` declares its fields, its title, its purpose and, before its first document, its selector, each under its conflict token; the fields of a folder are schema versions numbered 1, 2, 3 per folder, checked against the type catalogue of the build and a versioned meta-schema, and never removed; a folder is never deleted, and a withdrawn one takes no new document while its documents stay readable and writable. |
| **Attachments, delivered without bytes through the service** | An upload under `/api/{scope}/admin/attachments` puts an image or a file into the bucket of its scope, one object per kind and content; a delivery on `/attachments/...` answers without a body and hands the proxy an internal redirect to the store, with the cache and security headers. |
| **Export of a scope** | `POST /api/{scope}/admin/exports`, from the console alone, writes every stored field of the documents of a scope, or of what a `query` filter selects, as canonical JSON into ZIP parts with a manifest in the bucket of the scope, in the background; `GET /api/{scope}/admin/exports/{job}` reads the state of the job, `GET /api/{scope}/admin/exports` lists the jobs of the scope, `GET /api/{scope}/admin/exports/{job}/{file}` streams an object of the archive through the service, and `DELETE /api/{scope}/admin/exports/{job}` deletes the job with its archive. |
| **Tenant isolation in the database** | Row-level security, `FORCE`d, on every table; neither the migrator nor the runtime role may carry superuser or `BYPASSRLS`. |
| **Scopes and tags from the platform** | Scopes are read from the platform's view `platform.scope_access`, the tag vocabulary of a scope from `platform.tag_access`; the service keeps no scope table and no copy of the vocabulary. |
| **Machine-maintained fields with provenance** | `derive` stores a summary and tag suggestions a model derived from a document or a section, with who wrote them, the model, the node and the version of the text read; `read` with `include=meta` shows them under `derived` and marks each `stale` once its object has moved on. |
| **Tags on documents and sections** | `tag_attach` and `tag_detach` attach a tag the scope declares to a document or a section and detach it, without moving its version or its conflict token; `read` and the answers of the writing calls always carry the `tags` of the document or section they show, and an object of `query` carries them where its selection names `tags` (else `tags` stands in the `omitted` of the object). |
| **Optimistic concurrency** | `edit`, `raise`, a `write` in place, `remove`, `curate`, `protect`, `trash`, `restore`, `unprotect`, `folder_withdraw` and `folder_restore` require the current conflict token of their object; a stale one is refused with the object as it stands. `tag_attach`, `tag_detach` and `derive` take none: they move no token, and two of them on one object decide one after the other. |
| **Markdown, checked** | A section body is CommonMark with GFM tables; raw HTML and every control character (U+0000 to U+001F and U+007F) other than tab, line feed and carriage return are refused, never removed, and a body over 64 KiB is refused, never cut. |
| **Idempotent writes** | `create`, `edit`, `raise`, `write`, `remove`, `curate`, `protect`, `trash`, `restore`, `unprotect` and `folder_create` accept an idempotency key; a reused key with a different request is refused. `tag_attach`, `tag_detach` and `derive` take none: a repeat writes nothing. |
| **One declaration** | Tools, schemas and refusal reasons are served from one declaration at `GET /api/declaration`. |
| **Checked by the conformance kit** | Static, packaged-program, declaration and black-box probes run in every `mvn verify`. |

## How it works

```mermaid
flowchart LR
    A["Assistant (MCP client)"] -->|"POST /mcp · JSON-RPC 2.0"| M[MCP adapter]
    R["Router or HTTP client"] -->|"/api/..."| E[REST adapter]
    M --> V["Verb surface · one declaration"]
    E --> V
    E -->|"/api/{scope}/admin/..."| AS["Administration surface · console only"]
    V --> P["Permission check · token roles"]
    AS --> P
    P --> S[Document service]
    S --> DB[("PostgreSQL · schema documents · row-level security")]
    S -.->|reads| SA[("platform.scope_access")]
    S -.->|reads| TA[("platform.tag_access")]
```

<a id="tenant-isolation"></a>
**Tenant isolation.** Each deployment serves one tenant, named by
`DOCUMENTS_TENANT_ID`. Hibernate filters every statement on the tenant column,
and the policies of `V1__create_documents.sql` bind every role to the tenant
bound for the transaction. A restrictive policy additionally admits a new
document only into a scope the bound caller sees in `platform.scope_access`.
The first migration refuses to run when the migrating role or the runtime role
`kumbuka_documents` carries superuser or `BYPASSRLS`.
The schema `documents`, every relation with its keys, policies and grants and
each invariant the database holds with the test that proves it, is described
in [backend/docs/schema.md](backend/docs/schema.md).

**Permissions.** They come from the realm roles of the token:

| Role | Grants | Effect |
|---|---|---|
| `owner` | `documents.content.read`, `documents.document.create`, `documents.document.edit`, `documents.section.write`, `documents.section.curate`, `documents.section.protect`, `documents.document.trash`, `documents.content.tag`, `documents.derived.write`, `documents.document.restore`, `documents.section.unprotect`, `documents.trash.empty`, `documents.attachment.upload`, `documents.attachment.erase`, `documents.scope.export`, `documents.folder.create`, `documents.folder.withdraw`, `documents.folder.restore`, `documents.folder.declare` | Reads, lists and reads the catalogue of a scope; creates, edits and raises documents and moves them into the trash; writes, removes, curates and protects sections; attaches tags to documents and sections and detaches them; writes the machine-maintained fields of documents and sections (`derive`); on the administration surface, from the console alone, restores documents, lifts protections, empties the trash, lists the attachments no section names and erases one of them, starts the export of a scope, lists and reads its export jobs, fetches the objects of their archives and deletes them with their archives, creates, withdraws, restores and declares folders, and, from any client, uploads attachments and reads folders. |
| `documents-reader` | `documents.content.read` | Reads, lists and reads the catalogue of a scope, the machine-maintained fields of an object and their provenance among what it reads; a create, edit, raise, write, remove, curate, protect, trash, tag_attach, tag_detach, derive, restore, unprotect, empty, upload, unreferenced, erase, export, export_list, export_read, export_fetch, export_delete, folder_create, folder_withdraw, folder_restore or folder_declare in a scope it sees is refused with `SCOPE_READ_ONLY`, except where its target is absent (and, for an upload, where the scope is locked or archived: `SCOPE_LOCKED`): an edit, raise, write or trash of an absent document, a remove, curate or protect of an absent section and a tag_attach, tag_detach or derive of either answer `NOT_FOUND`. On a former address it is refused with `SCOPE_READ_ONLY`. A tag_attach or tag_detach of a token the scope does not declare answers `VALUE_UNDECLARED` to it as to every caller, before its target is resolved, and a create in a folder the scope has not declared or has withdrawn answers `SELECTOR_UNDECLARED` or `SELECTOR_WITHDRAWN`, before the permission. A folder_withdraw, folder_restore or folder_declare of a folder the scope has not declared answers `NOT_FOUND`; folder_read reads. |

A caller without either role sees no scope of this service. A write to a
locked or archived scope by a caller who may write is refused with
`SCOPE_LOCKED`. The target of a call is resolved before the permission: an
absent document (on a read, an edit, a raise, a write, a trash, a tag_attach,
a tag_detach or a derive) and an absent section (on a read, a remove, a curate,
a protect, a tag_attach, a tag_detach or a derive) answer `NOT_FOUND` to every
caller who sees the
scope, a reader included. The vocabulary of the scope is decided before
that: a tag_attach or a tag_detach of a token the scope does not declare
answers `VALUE_UNDECLARED`, and a tag_attach of a withdrawn one
`VALUE_WITHDRAWN`, whether the object stands or not; so is the folder of a
create: one the scope has not declared answers `SELECTOR_UNDECLARED`, one it
has withdrawn `SELECTOR_WITHDRAWN`. A former address -- one a redirect holds where no object
stands -- passes that resolution. The permission is decided before the rules
of the object -- the lock of the scope, the former address, the trash, the
archive and the protection, the conflict token: a reader is refused with
`SCOPE_READ_ONLY` also where the scope is locked, the address is a former
one or the document lies in the trash. The upload of an attachment is the
exception: it decides the lock of the scope before the permission, as the
service contract orders it for a write (`SCOPE_LOCKED` before the permission
refusal), so that a reader's upload into a locked or archived scope is refused
with `SCOPE_LOCKED`; the other writes of this service decide the permission
first, as described above.

## The calls

| Call | REST | MCP tool | Permission |
|---|---|---|---|
| create | `POST /api/{scope}/{folder}` | `documents_create` | `documents.document.create` |
| read | `GET /api/{scope}/{folder}/{document}?include=meta` | `documents_read` | `documents.content.read` |
| read the outline or the full document | `GET /api/{scope}/{folder}/{document}?include=outline` or `include=fulldocument`, the next page with `&after={next_cursor}` | `documents_read` | `documents.content.read` |
| read the edges of a document or a section | `GET /api/{scope}/{folder}/{document}?include=refs` or `GET /api/{scope}/{folder}/{document}/{section}?include=refs`, the next page with `&after={next_cursor}` | `documents_read` | `documents.content.read` |
| read a section | `GET /api/{scope}/{folder}/{document}/{section}?include=meta` or `include=body` | `documents_read` | `documents.content.read` |
| read a former address | any read above on the former path, answered `308` with `Location` | `documents_read`, answered with `current_address` | `documents.content.read` |
| edit | `PATCH /api/{scope}/{folder}/{document}` | `documents_edit` | `documents.document.edit` |
| query | `GET /api/{scope}/{folder}?target=document` or `?target=section`, every folder with `GET /api/{scope}/*?target=document` or `?target=section`, the arguments in the body with `POST /api/{scope}/{folder}/$query` | `documents_query` | `documents.content.read` |
| write | `PUT /api/{scope}/{folder}/{document}/{section}` | `documents_write` | `documents.section.write` |
| remove | `POST /api/{scope}/{folder}/{document}/{section}:remove` | `documents_remove` | `documents.document.edit` |
| curate | `POST /api/{scope}/{folder}/{document}/{section}:curate` | `documents_curate` | `documents.section.curate` |
| protect | `POST /api/{scope}/{folder}/{document}/{section}:protect` | `documents_protect` | `documents.section.protect` |
| trash | `POST /api/{scope}/{folder}/{document}:trash` | `documents_trash` | `documents.document.trash` |
| tag_attach | `POST /api/{scope}/{folder}/{document}:tag_attach` or `POST /api/{scope}/{folder}/{document}/{section}:tag_attach` | `documents_tag_attach` | `documents.content.tag` |
| tag_detach | `POST /api/{scope}/{folder}/{document}:tag_detach` or `POST /api/{scope}/{folder}/{document}/{section}:tag_detach` | `documents_tag_detach` | `documents.content.tag` |
| digest | `POST /api/{scope}:digest`, the next page with `{"after": "{next_cursor}"}` in the body | `documents_digest` | `documents.content.read` |
| derive | `POST /api/{scope}/{folder}/{document}:derive` or `POST /api/{scope}/{folder}/{document}/{section}:derive` | `documents_derive` | `documents.derived.write` |
| raise | `POST /api/{scope}/{folder}/{document}:raise` | `documents_raise` | `documents.document.edit` |

The refusals each call declares are listed in the declaration
(`GET /api/declaration`). Beside the shared codes, the service declares ten
of its own: `BODY_OVERSIZE`, `BODY_MALFORMED` and `REFERENCE_MALFORMED` (400)
on a write, `ADDRESS_MOVED` (409) on an edit, a raise, a write, a remove, a
curate, a protect, a trash, a tag_attach, a tag_detach and a derive on a former
address,
`VALUE_WITHDRAWN` (422) on a tag_attach of a tag the platform has withdrawn,
`ATTACHMENT_REFERENCED` (409) on the erasure of an object of the attachment
store that sections still name, and `EXPORT_RUNNING` (409) on the start of an
export while a job of the scope waits or runs and on the fetch and the
deletion of a job that waits or runs, naming the read of that job, and
`DECLARATION_CONFLICT` (409) on a folder_declare that changes what an earlier
schema version fixed, names an inverse whose name is taken, or renames a
folder that has held a document ([Folders](#folders)), and the two refusals
of a target of a field of type `ref` on a create, an edit, a write and a
raise ([Values of declared fields](#values-of-declared-fields)):
`REFERENCE_UNRESOLVED` (422), a target the field does not take, and
`RELATION_CYCLE` (409), a target that is the document or the section that
carries the value itself, or, at a field with `acyclic`, a target whose
edges of that field lead back to it; each names the path of the element
under `offenders`, and the refusal of such a ring carries the complete
addresses of its objects under `addresses`, the self-reference no other
member but `attempted`.
`VALUE_UNDECLARED` (422), a token the scope does not declare or a value
outside the choices of a declared field,
`PREDICATE_UNKNOWN` (422), a filter of query on a field it does not take,
and `SELECTOR_UNDECLARED` and `SELECTOR_WITHDRAWN` (422), a folder the scope
has not declared or has withdrawn, are shared codes.

| Call | Refusals besides the shared form and lookup codes |
|---|---|
| create | `SELECTOR_UNDECLARED` (a folder the scope has not declared), `SELECTOR_WITHDRAWN` (a folder the scope has withdrawn), `SCOPE_READ_ONLY`, `SCOPE_LOCKED`, `ADDRESS_OCCUPIED`, `IDEMPOTENCY_KEY_REUSED`, `VALUE_UNDECLARED` (a value outside the choices of a declared field), `REFERENCE_UNRESOLVED` (a target the field of type `ref` does not take), `RELATION_CYCLE` (a target that is the owner of the value itself, or at a field with `acyclic` leads back to it over the edges of that field; only such a longer ring is named under `addresses`, the self-reference carries none) |
| edit | `ADDRESS_TRUNCATED` (a scope or folder address), `VERB_NOT_CARRIED` (a section address), `SCOPE_READ_ONLY`, `SCOPE_LOCKED`, `TRANSITION_REFUSED` (a document in the trash), `ADDRESS_MOVED`, `CONFLICT_TOKEN_MISSING`, `CONFLICT_TOKEN_STALE`, `IDEMPOTENCY_KEY_REUSED`, `VALUE_UNDECLARED` (a value outside the choices of a declared field), `REFERENCE_UNRESOLVED` (a target the field of type `ref` does not take), `RELATION_CYCLE` (a target that is the owner of the value itself, or at a field with `acyclic` leads back to it over the edges of that field; only such a longer ring is named under `addresses`, the self-reference carries none) |
| raise | `ADDRESS_TRUNCATED` (a scope or folder address), `VERB_NOT_CARRIED` (a section address), `SCOPE_READ_ONLY`, `SCOPE_LOCKED`, `TRANSITION_REFUSED` (a document in the trash, in `default`, in a folder without a schema version, or carrying the version in force already), `ADDRESS_MOVED`, `CONFLICT_TOKEN_MISSING`, `CONFLICT_TOKEN_STALE`, `IDEMPOTENCY_KEY_REUSED`, `VALUE_UNDECLARED` (a value of the document or of a section outside the choices of the version in force), `REFERENCE_UNRESOLVED` and `RELATION_CYCLE` (a target of a field of type `ref`, sent or standing on the document or a section, that the version in force does not take, naming `values.<field>` or `sections.<section>.values.<field>`, a longer ring of a field with `acyclic` under `addresses` as well, the self-reference without); `ARGUMENT_UNKNOWN` (a stored value of a field the version in force withdrew, named under `offenders`), `ARGUMENT_MISSING` (a required field of that version without a value) and `ARGUMENT_INVALID` (every other value that does not hold under it) name `values.<field>` or `sections.<section>.values.<field>` |
| write | `ADDRESS_TRUNCATED` (a document, scope or folder address), `BODY_OVERSIZE`, `BODY_MALFORMED`, `REFERENCE_MALFORMED`, `SCOPE_READ_ONLY`, `SCOPE_LOCKED`, `TRANSITION_REFUSED` (a document in the trash, an archived or a protected section), `ADDRESS_MOVED`, `CONFLICT_TOKEN_MISSING`, `CONFLICT_TOKEN_STALE`, `IDEMPOTENCY_KEY_REUSED`, `VALUE_UNDECLARED` (a value outside the choices of a declared field), `REFERENCE_UNRESOLVED` (a target the field of type `ref` does not take), `RELATION_CYCLE` (a target that is the owner of the value itself, or at a field with `acyclic` leads back to it over the edges of that field; only such a longer ring is named under `addresses`, the self-reference carries none) |
| curate | `ADDRESS_TRUNCATED` (a document address), `SCOPE_READ_ONLY`, `SCOPE_LOCKED`, `TRANSITION_REFUSED` (a protected section, a section of a document in the trash), `ADDRESS_MOVED`, `CONFLICT_TOKEN_MISSING`, `CONFLICT_TOKEN_STALE`, `IDEMPOTENCY_KEY_REUSED` |
| protect | `ADDRESS_TRUNCATED` (a document address), `SCOPE_READ_ONLY`, `SCOPE_LOCKED`, `TRANSITION_REFUSED` (a section of a document in the trash), `ADDRESS_MOVED`, `CONFLICT_TOKEN_MISSING`, `CONFLICT_TOKEN_STALE`, `IDEMPOTENCY_KEY_REUSED` |
| trash | `ADDRESS_TRUNCATED` (a scope or folder address), `VERB_NOT_CARRIED` (a section address), `SCOPE_READ_ONLY`, `SCOPE_LOCKED`, `TRANSITION_REFUSED` (a document already in the trash), `ADDRESS_MOVED`, `CONFLICT_TOKEN_MISSING`, `CONFLICT_TOKEN_STALE`, `IDEMPOTENCY_KEY_REUSED` |
| tag_attach | `ADDRESS_TRUNCATED` (a scope or folder address), `VALUE_UNDECLARED`, `VALUE_WITHDRAWN`, `SCOPE_READ_ONLY`, `SCOPE_LOCKED`, `TRANSITION_REFUSED` (a document in the trash, any section of it, an archived or a protected section), `ADDRESS_MOVED` |
| tag_detach | `ADDRESS_TRUNCATED` (a scope or folder address), `VALUE_UNDECLARED`, `SCOPE_READ_ONLY`, `SCOPE_LOCKED`, `TRANSITION_REFUSED` (a document in the trash, any section of it, an archived or a protected section), `ADDRESS_MOVED` |
| query | `SELECTOR_UNDECLARED` (a folder the scope has not declared), `PREDICATE_UNKNOWN` (a field the filter names and the model of the target does not hold -- under `values/` a field the folder does not define, `filter.values.<name>` or `filter.document.values.<name>` -- or the filter of a relation of `expand` names and neither model holds), `PAGE_SIZE_REJECTED`, `CURSOR_FOREIGN`, `CURSOR_MALFORMED`, `SORT_UNDECLARED` (naming `sort`, or `sort.values.<name>` for a sort by a value); `ARGUMENT_INVALID` names `target`, `filter`, `filter.<field>`, `filter.document.<field>`, `filter.values.<field>`, `filter.document.values.<field>`, `select`, `select.<name>`, `expand`, `expand.<name>`, `expand.<name>.select.<member>`, `expand.<name>.filter`, `expand.<name>.filter.<field>`, `expand.<name>.filter.document.<field>` or `count` (see query) |
| digest | `PAGE_SIZE_REJECTED`, `CURSOR_FOREIGN`, `CURSOR_MALFORMED` |
| derive | `ADDRESS_TRUNCATED` (a scope or folder address), `SCOPE_READ_ONLY`, `SCOPE_LOCKED`, `TRANSITION_REFUSED` (a document in the trash, any section of it, an archived or a protected section), `ADDRESS_MOVED` |

The shared form and lookup codes of every call are `ARGUMENT_UNKNOWN`,
`ARGUMENT_MISSING`, `ARGUMENT_INVALID`, `ADDRESS_MALFORMED`, `NOT_FOUND` and
`UNEXPECTED_FAILURE`.

<details>
<summary><b>Arguments and behaviour</b></summary>

- **create** takes `slug` and `fields` (`title`, `purpose`, `language`) in the
  body, optionally `values`, the values of the declared fields
  ([Values of declared fields](#values-of-declared-fields)), and an optional
  `Idempotency-Key` header (`idempotency_key` on MCP); a repeated key with
  other `values` is `IDEMPOTENCY_KEY_REUSED` as with other fields.
  A slug is unique per scope and folder and fixed once the document stands; a
  create on an occupied address is refused with `ADDRESS_OCCUPIED`, naming
  the read of the address under `next`. An address is occupied by a document
  that stands there, live or in the trash, and by a redirect whose former
  address it is; its read leads on to the current address. A `title`,
  `purpose` or `language` that holds the character U+0000 anywhere, which the
  database cannot hold, is refused with `ARGUMENT_INVALID` naming
  `fields.<name>`, before the scope is looked at, its message naming no
  position; every other character is taken as before. The folder is
  `default` or one the scope declares ([Folders](#folders)): a folder it has
  not declared is refused with `SELECTOR_UNDECLARED`, one it has withdrawn
  with `SELECTOR_WITHDRAWN`, both after the scope's visibility and before the
  permission, so a reader learns them too; a folder is never laid down by a
  create. The create of the first document of a declared folder records its
  time in the row of the folder (`first_document_at`), which nothing changes
  afterwards. In a folder with a schema version the document carries the
  version in force, read under the lock of the folder row in the transaction
  of the create, and every required field of it is sent; in `default` and in
  a folder without a schema version it carries none and takes no value. The
  answer shows `schema_version`, where the document carries one, and `values`
  under `fields`.
- **read** takes `include`, which is required. On a document address it is
  `meta`, `outline`, `fulldocument` or `refs`; on a section address it is
  `meta`, `body` or `refs`. `meta` of a
  section answers `slug`, `title`, `ordinal` (its place in the order,
  ascending, with gaps where a section was removed), `size` (the body in bytes
  of UTF-8), `language_effective`, `availability`, `valid_from` and
  `valid_until` where set, `protected`, `existence`, `version`, `created_at`,
  `updated_at`, `creator` and `contributor` where set (see below), `tags` and
  `values`, the values of its declared fields (below), with the section's
  `conflict_token`; `body` adds
  the body. Its `availability` is computed on the read (see curate). A section
  of a document in the trash reports the state of its document: its
  `existence` reads `trashed`; the document reports `trashed` itself, and
  its `fields` carry `trashed_by` and `trashed_at`, which a live document
  lacks. A section that does not stand answers `NOT_FOUND`. `meta` and
  `body` add `derived` under `fields` where the object carries
  machine-maintained fields (see derive), and leave it out where it carries
  none.
- **`schema_version` and `values` under `fields`** are in every answer that
  shows a document as a read with `meta` does: the read itself, the document
  of `outline` and `fulldocument`, the answers of create, edit, remove, trash
  and restore, and of tag_attach, tag_detach and derive on a document, the
  answer of a repeated idempotency key, and the document a
  `CONFLICT_TOKEN_STALE` carries: `schema_version` the number of the schema
  version the document carries, absent where it carries none, `values` the
  values of its declared fields, the empty object where it holds none. An
  object of query, the documents of digest, the read of the edges, the
  answer of a former address and the answer of `empty` carry neither. The
  answer of raise shows both as they stand after the act.
- **`values` of a section under `fields`** is in every answer that shows a
  section: the read with `meta` or `body`, the answers of write, curate,
  protect, tag_attach, tag_detach and derive on a section and of unprotect,
  the answer of a repeated idempotency key, the section a
  `CONFLICT_TOKEN_STALE` carries, and every row of `outline` and
  `fulldocument`: the values of the declared fields of the section in their
  answer form, passed through the read filter as those of the document are,
  the empty object where it holds none, and the empty object on every section
  of a document without a schema version. A section has no `schema_version`
  of its own: its values belong to the version its document carries. The
  rows of a page read the values of their sections with a fixed number of
  statements, whatever the number of its rows. An object of query with the
  target `section` carries none, as an object of a document does.
- **`tags` under `fields`** is in every answer that shows a document or a
  section, but for an object of query whose selection leaves it out: a read
  with `meta` or `body`, the answers of create, edit, write,
  remove, curate, protect, trash, tag_attach, tag_detach and derive, and of restore
  and unprotect on the administration surface, the objects of query whose
  selection names `tags` (see query), the documents of digest, the object `CONFLICT_TOKEN_STALE` carries, and the
  document and every row of `outline` and `fulldocument`. It is the list of the tokens attached to the
  object itself, sorted by their bytes, and `[]` where there are none; a tag
  the platform has withdrawn is read like any other. A section's `tags` are
  its own and a document's are its own. The read of the edges, the answer of
  a former address and the answer of `empty` carry no `tags`, and neither
  does an object of query whose selection leaves them out, which names
  `tags` under its `omitted` instead. The tags of a
  page are read with a fixed number of statements, whatever the number of
  its rows.
- **`creator` and `contributor` under `fields`** name who laid a document or
  a section down and who last changed it through the service (named after
  Dublin Core). The value
  is the subject of the call, the identity `trashed_by` names as well, never
  an argument: neither is a member the declaration of any call names under
  `fields`, so create, edit and write refuse `fields.creator` and
  `fields.contributor` with `ARGUMENT_UNKNOWN`, as they refuse every member
  their declaration does not name. `creator` is the subject of the
  call that laid the object down, set once and never changed. `contributor`
  is the subject of the call of this service that set `updated_at` of the
  same object last; the service sets the two at the same place, so a create,
  and a write that lays a section down, make `contributor` the `creator`, and
  wherever the service moves `updated_at`, `contributor` moves with it (a
  write of the image before migration V7 moves `updated_at` and leaves
  `contributor` as it stands): on a document an edit with effect, a
  write that lays a section down, a remove, a trash and a restore; on a
  section a write with effect, a curate, a protect and an unprotect with
  effect. Nothing moves either where `updated_at` stays: a call without
  effect, the repetition of an idempotency key, derive, tag_attach and
  tag_detach, and on a section a new order of the sections. `contributor` is
  one subject, that of the last change, not a list of everyone who took
  part. An object laid down before the service stored them (migration V7)
  carries neither, and the members are then absent; the next change of such
  an object sets `contributor` and leaves `creator` empty. Both are shown to
  everyone who may read the object, wherever its `fields` are shown: a read
  with `meta` or `body`, the document of `outline` and `fulldocument`, the
  answers of the writing calls, the object `CONFLICT_TOKEN_STALE` carries,
  and the objects of query and of its `expand` whose selection names them.
  The rows of
  `outline` and `fulldocument`, digest, the read of the edges, the answer of
  a former address and the answer of `empty` carry neither. Finding the
  objects of a person with a filter on `creator` or `contributor` is
  admitted; counting them is not (see query, `count` and `expand`).
- **read on a former address** -- an address a redirect holds, left by a move
  -- answers the redirect, for every `include` the address takes and with or
  without `after`: its `address` is the former address, `fields` holds
  `current_address`, the complete current address, and nothing else; it
  carries no `conflict_token`; and `next` names the read of the current
  address, as `read <address>` (`documents_read <address>` on MCP). On REST
  the status is `308` and `Location` the path of the current address with the
  query of the call unchanged, so a client that follows it reads the same
  view there. The redirect is answered whatever stands at the current
  address now; its read says that. An object goes before a redirect: where a
  document stands, live or in the trash, or a live section, its address is
  read as the object's. A section address under a document that stands
  follows a redirect of that section address only; under no document it
  follows a redirect of the section address, else the redirect of its
  document with the section's slug appended. A redirect is followed one hop,
  and only within the scope read. The checks before it are those of every
  read: the form of the arguments, then the scope's visibility, so an
  invisible scope answers `NOT_FOUND`. No call of this service lays down a
  redirect yet; the move that does comes later.
- **read with `outline` or `fulldocument`** answers the document, its
  `address` and `conflict_token`, with `fields` holding the fields `meta`
  reads and, besides them, one page: `sections`, one row per section in the
  order of the outline with `slug`, `title`, `size` (the body in bytes of
  UTF-8), `availability` (computed on the read, as for `meta`), `version`,
  `tags` and `values`, and with `body` for
  `fulldocument`; `totals` over every section of the document,
  `section_count`, `size` (bytes of UTF-8) and `tokens_estimated`, an
  estimate: `size` divided by 4, rounded up; `remaining`, the number of
  sections after this page; and `next_cursor` where `remaining` is above 0.
  The full document is computed on every read, never stored. A page holds at
  most 100 sections, and a page of `fulldocument` at most 262144 bytes of body
  besides; it always holds at least one section, and a section is never split
  or cut. The caller chooses no page size. The next page is read with
  `after` set to `next_cursor`, with the same `include` on the same document;
  `after` with `meta` or `body`, or with `outline` or `fulldocument` on a
  section address, is refused with `ARGUMENT_INVALID`. The cursor is opaque
  and not signed: a text that is not of its form is refused with
  `CURSOR_MALFORMED` naming `after`, never the cursor; so is a text one of
  whose parts holds U+0000, or whose token lies outside the years 1 to 9999
  in UTC, the same range as for the times of query; and a cursor of its form that is bound to another
  tenant, scope, folder or document, to the other `include`, or a cursor of a
  query, of a digest or of the edges, with `CURSOR_FOREIGN`. The cursor binds the document's conflict token of the
  first page: a section laid down or removed, a new order or an edit that
  changes the document between two pages moves that token, and the next page
  is refused with `CONFLICT_TOKEN_STALE`, carrying the document as it stands,
  so that no section drops out of a walk unseen and none comes twice; the walk
  starts again from the first page. A write in place of
  a section does not move the document's token: the cursor stays valid, and
  the section's row shows its new version. Neither does a tag_attach, a
  tag_detach or a derive, on the document or on a section.
- **read with `refs`** answers the document or the section, its `address`
  and `conflict_token`, with `fields` holding one page of its edges: `edges`,
  each with `direction` (`outgoing` or `incoming`), `source` (the complete
  address of the section, or the document, it goes out from), `target` (the
  address as the body wrote it, or as the value of a field sent it),
  `origin` (`prose` for an address the body of a section names, `field` for
  an element of a value of a field of type `ref` of the document or the
  section), `field` on an edge of origin `field` alone (the name of its
  field), `inverse` on an incoming edge of a paired field alone (the name of
  the inverse its field definition declares; nothing is stored at the
  target, whose version, `updated_at` and conflict token the write of the
  source does not move) and `state`;
  `remaining`, the number of edges after this page; and `next_cursor` where
  `remaining` is above 0. A section reads the edges that go out from it and
  those whose target is its address. A document reads the edges that go out
  from it and from every one of its sections, and those whose target is its
  address or the address of one of its sections -- the address and a slash
  before the section's slug, compared character by character, so a document
  whose slug merely begins with this one's is not among them. Incoming edges
  come from the scope of the object alone: an edge from another scope is
  stored there as one across services, whose back reference is the caller's
  to join. An edge whose source -- a document, or a section of one -- lies
  in the trash is not among the incoming edges of its target; it stays
  stored and stays among the outgoing edges of its source, which the
  document in the trash still reads in its own `refs`. Edges equal in
  direction, source, target, origin and field are one line: two fields of one
  source with the same target are two lines, and so are a reference of the
  prose and a field with the same target.
  The lines run with every outgoing edge before every incoming one, each by
  source, target, origin and field in the order of their bytes (collation C):
  the field is the last part of the key, so of one source and one target the
  lines of the fields (origin `field`) go before the line of the prose
  (origin `prose`), and among lines of one origin a line without a field
  goes before every line with one. The
  state is computed on the read, for the whole page at once: an address of
  this scope is `resolved` where a live document, or a live section of a
  live document, stands at it now; `trashed`, the marker of the trash, where
  a document in the trash or a live section of one stands there; `moved`,
  the marker of a redirect, where the address is a former address (by the
  rule of the read above) and a live object stands at its current address,
  and `trashed` where one in the trash stands there, both with `current`, the
  complete current address; and `unresolved` otherwise -- a removed section,
  a section of a document in the trash that does not stand, an address never
  laid down, or a redirect to an address where nothing stands. `current` is
  absent on every other line. An address of another service, or an address
  the prose names of another scope of this one, is
  `cross-service-unchecked`, never resolved; a field takes no address of
  another scope. The state the write stored is not changed by a read, and
  neither the state, nor `current`, nor `inverse` is part of the order or of
  the cursor. A page
  holds at most 200 edges, and the caller chooses no page size. The next page
  is read with `after` set to `next_cursor`, with `include=refs` on the same
  address. That cursor is a keyset over the direction, source, target,
  origin and field of the last edge handed out; it is bound to the tenant, the scope,
  the folder, the document and its identity, and the section or its absence,
  and not to a conflict token: incoming edges change with writes on other
  objects. So no edge comes twice and none that stands throughout the walk is
  missed. A text that is not of its form, or one of whose parts holds
  U+0000, is refused with `CURSOR_MALFORMED` naming `after`; a cursor of
  another object, of the outline, the full document, a query or a
  digest, with `CURSOR_FOREIGN`. A cursor handed out before the field
  joined the key, which carries no field, is read on as the key of a line
  without a field -- the line of the prose it named, since no edge of a
  field stood then -- and the walk goes on after that line in the order of
  today.
- **edit** takes `fields` (`title`, `purpose`, `summary`, `order`) and
  `values` in the body, at least one field or `values`, and the conflict
  token in `If-Match` (`conflict_token` on MCP), with an optional idempotency
  key. `values` writes each field it names as a whole and leaves the others
  as they are; a field sent as `null` there loses its value; they are checked
  against the schema version the document carries, before anything is
  written, the order of the sections included
  ([Values of declared fields](#values-of-declared-fields)). A value that
  changes is a change of the document under the rule below; values that
  stand change nothing. Without a token it is refused with
  `CONFLICT_TOKEN_MISSING`; with one that is no longer current with
  `CONFLICT_TOKEN_STALE`, which carries the document as it stands. A
  document in the trash takes no edit (`TRANSITION_REFUSED`). An edit
  that changes something raises the version and moves `updated_at` and the
  token; one that changes nothing moves none of them. The slug and the
  language are not changed by an edit, and `null` removes nothing. `order` is
  the list of the slugs of all sections of the document in their new order;
  a list that names a section twice, leaves one out or names an unknown one is
  refused with `ARGUMENT_INVALID`. A new order is a change of the document
  under the rule above; the order that stands is no change; and no section
  moves its version, its time or its token with its place. A `title`,
  `purpose` or `summary` that holds U+0000 anywhere is refused with
  `ARGUMENT_INVALID` naming `fields.<name>`, before the scope is looked at,
  and nothing is written.
- **write** takes `fields` (`title`, `body`) and `values` in the body, at
  least one field or `values`, the section's conflict token in `If-Match`
  (`conflict_token` on MCP) and an optional idempotency key. `values` holds
  the values of the declared fields of the section, in the form and with the
  rules of an edit, checked against the schema version the document carries
  ([Values of declared fields](#values-of-declared-fields)); a field it names
  is written as a whole, one it leaves out stays, and `null` removes the value
  of a section that stands. Once the document is locked, and a section that
  stands after it, the lock of the scope is read again (`SCOPE_LOCKED`),
  before the section is laid down or written in place, so that a scope locked
  while the call waited takes no write. Its address names a section; a document address is refused
  with `ADDRESS_TRUNCATED` on MCP and `VERB_NOT_CARRIED` on REST. On a free
  address -- no section of that slug in the document -- it lays the section
  down (201 with `Location` on REST): `title` and `body` are both required, the
  section is appended after the last one, active, unprotected, at version 1,
  in the language of the document, and the document moves `updated_at` and its
  token but not its version. A conflict token sent to a free address is
  refused with `CONFLICT_TOKEN_STALE` and nothing is laid down. On a section
  that stands it writes in place (200) under the section's conflict token:
  a write that changes nothing moves nothing; a changed body raises the
  version and moves `updated_at` and the token; a changed title alone moves
  `updated_at` and the token and not the version; a changed value of a
  declared field raises the version and moves `updated_at` and the token, as
  a changed body does. The document is not touched by a write in place, its
  values included. A write that lays a section down or changes its body
  derives the section's references from the body anew, in its own
  transaction (see the next item); a write that leaves the body as it stands
  leaves them as they are. A `title` that holds U+0000 anywhere is refused
  with `ARGUMENT_INVALID` naming `fields.title`, before the scope is looked
  at, and nothing is written; the body keeps its own rule (next item).
- **The body of a section** is held, in this order, against its bound: more
  than 65536 bytes in UTF-8 is refused with `BODY_OVERSIZE`, never cut and
  never split (32 KiB is guidance, which refuses nothing); and against its
  Markdown: CommonMark with the table extension of GFM, parsed by
  commonmark-java, where every block and every inline of raw HTML and every
  control character but tab, line feed and carriage return is refused with
  `BODY_MALFORMED`, whose message names the violation; and against the
  references it names. The body is read as plain text, in one pass, in time
  linear in its length, with no reading of Markdown, so an address in a code
  block counts like any other. An address of the known services documents,
  memory, worklist and dispatch begins with its scheme and `://`, in lower
  case, at the start of the body or after a character that is no letter,
  digit, `+`, `.` or `-`; it runs over `A-Z a-z 0-9 . _ ~ / -`, and
  `. , ; : ! ?` at its end are cut off. An address of this service must be a
  complete document or section address; one of the other three must be
  `<scope>/<selector>/<id>[/<id>...]` after the scheme. An attachment path begins with `/attachments/` at the
  start or after white space or one of `( < [ " ' =`, and must be
  `/attachments/<scope>/<image or file>/<sha256>[/<file-name>]` with the scope
  of the section; an upload answers the path of an object in this form
  ([Attachments](#attachments)). A run of more than 1024 characters is malformed. The first
  malformed reference refuses the write with `REFERENCE_MALFORMED`, whose
  message names its kind, line and column (from 1, the column in code points),
  never its text. A scheme outside that list, or in upper case, is no address.
  Each address becomes an edge of the section with origin `prose`, stored as
  written; each object of the attachment store it names becomes one
  attachment reference. An address whose target does not stand is no refusal:
  the write goes through, and the edge reads `unresolved`, or the marker
  where the address is a former one (see read with `refs`). A write that
  changes the body replaces the edges of the prose of the section alone;
  the edges of its fields of type `ref` stay as they stand, and a write of
  `values` replaces the edges of the fields it changes alone
  ([Values of declared fields](#values-of-declared-fields)).
- **remove** takes the section's conflict token, which is required, and an
  optional idempotency key. It deletes the section at once: in this edition
  its content is gone and cannot be brought back, and its tag attachments,
  edges and attachment references go with it. Its address is free afterwards,
  and the answer is the document, which moves `updated_at` and its token but
  not its version.
- **curate** takes `fields` (`availability`, `valid_from`, `valid_until`,
  at least one) in the body of `POST .../{section}:curate`, the section's
  conflict token in `If-Match` (`conflict_token` on MCP) and an optional
  idempotency key. `availability` is `active`, `inactive` or `archived`;
  archiving and unarchiving are curating. `valid_from` and `valid_until` are
  times in UTC as the service writes times (`2026-12-21T09:00:00Z`, at most
  to the microsecond); JSON `null` clears a limit, and a member left out
  stays as it is. The window is half open: where both limits are set after
  the call, `valid_from` lies before `valid_until`, else the curate is
  refused with `ARGUMENT_INVALID` naming both and nothing is written.
  `expired`, any other availability and a time outside that form are
  refused with `ARGUMENT_INVALID`, and so is a time outside the years 1 to
  9999 in UTC (`0001-01-01T00:00:00Z` up to before
  `+10000-01-01T00:00:00Z`), the same range as for the times of query, each
  naming `fields.valid_from` or `fields.valid_until`; a curate without a member, or with
  `availability: null` alone, with `ARGUMENT_MISSING`. A curate that changes
  something moves `updated_at` and the token of the section and not its
  version, which counts the content; one that changes nothing moves nothing.
  An archived section takes a curate; a protected section and a section of a
  document in the trash do not (`TRANSITION_REFUSED`). The answer is the
  section as `include=meta` reads it.
- **Expiry** is computed on every read and never stored: an `active` or
  `inactive` section reads as `expired` from its `valid_until` on, at the
  time of the service clock; an `archived` section stays `archived`; before
  `valid_from` the stored availability is read. The read of a section and the
  rows of `outline` and `fulldocument` show it; no scheduled run and no
  read writes it.
- **protect** takes the section's conflict token and an optional
  idempotency key, and no `fields`: `POST .../{section}:protect`. It sets
  `protected`, moves `updated_at` and the token and not the version; a
  section already protected stays as it stands and is answered so. An
  archived section takes a protect; a section of a document in the trash
  does not (`TRANSITION_REFUSED`). Lifting the protection is `unprotect`, on
  the administration surface.
- **trash** takes the document's conflict token and an optional
  idempotency key, and no `fields`: `POST /api/{scope}/{folder}/{document}:trash`.
  The document's `existence` becomes `trashed`, `trashed_by` the subject of
  the caller and `trashed_at` the time of the change; `updated_at` and the
  token move, the version does not. It keeps its folder, its slug and its
  address, which a create cannot take (`ADDRESS_OCCUPIED`); no redirect is
  written, and its sections, edges and attachment references stay as they
  are. A document already in the trash is refused with `TRANSITION_REFUSED`.
  It stays readable; query leaves it and its sections out unless its filter
  names an existence (the trash view, see query), and its edges leave the incoming
  edges of their targets. Restoring it is `restore`, and deleting it for good
  is `empty`, both on the administration surface.
- **raise** takes the document's conflict token in `If-Match`
  (`conflict_token` on MCP), required, an optional idempotency key, and
  optionally `values` in the body, and nothing else: no argument names a
  version and it takes no `fields`. `POST
  /api/{scope}/{folder}/{document}:raise` moves the document to the schema
  version in force of its folder, read in the transaction of the call
  ([Values of declared fields](#values-of-declared-fields)). The order of the
  checks: the form of the arguments; the scope's visibility (`NOT_FOUND`);
  the document, resolved as a read resolves it (`NOT_FOUND`; a former address
  passes); the permission (`SCOPE_READ_ONLY`); the lock of the scope
  (`SCOPE_LOCKED`); the token (`CONFLICT_TOKEN_MISSING`); the idempotency
  key; the document under its lock (`NOT_FOUND`, `ADDRESS_MOVED`, and
  `TRANSITION_REFUSED` for a document in the trash); the row of its folder
  under a shared lock; once both locks are held, the lock of the scope read
  again (`SCOPE_LOCKED`), so that a scope locked while the call waited takes
  no raise; the token compared (`CONFLICT_TOKEN_STALE`, carrying the
  document as it stands); the state
  (`TRANSITION_REFUSED` where the document lies in `default`, in a folder
  without a schema version, or carries the version in force already); then
  the values as a whole. A withdrawn folder refuses no raise, as it refuses
  no edit. The answer is the document as it then stands, its version raised
  by one, `updated_at` and the token moved, with `schema_version` and
  `values`. A section address carries no raise: `VERB_NOT_CARRIED`. Once
  the raise has committed, and only where it raised the document, one
  attributable log line names it: `write committed: raise document/<id>
  schema_version/<before> schema_version/<after> by subject/<sub> scope
  <id>`, `schema_version/none` for a document that carried none; a refused
  raise and the repetition of an idempotency key write none, and the line
  carries no request id a caller sent, no field name and no value.

  ```json
  POST /api/handbook/reports/q4:raise   (If-Match: the conflict token)
  {"values": {"owner": "finance", "token": null}}
  ```
- **tag_attach and tag_detach** take two arguments, both required and
  nothing else: the address of a document or a section and `tag`, the token.
  On REST the address is the path and the body is `{"tag": "<token>"}`; a
  conflict token in `If-Match` and an `Idempotency-Key` sent along are not
  read. On MCP every further argument is refused with `ARGUMENT_UNKNOWN`. A
  folder address is refused with `ADDRESS_TRUNCATED` on MCP and
  `VERB_NOT_CARRIED` on REST. The token is a text of the form
  `^[a-z0-9][a-z0-9:-]{0,62}$`; without it the call is refused with
  `ARGUMENT_MISSING`, in any other form -- an upper-case letter among them,
  which is never folded -- with `ARGUMENT_INVALID`, both naming `tag` and
  decided before the scope is looked at. The token is held against the
  vocabulary the scope declares on the platform, by the scope and the token
  together: a token this scope does not declare, also one only another scope
  declares, is refused with `VALUE_UNDECLARED`; a tag_attach of a tag the
  platform has withdrawn is refused with `VALUE_WITHDRAWN`, also where the
  object carries it already, and a tag_detach detaches it like any other.
  Neither refusal repeats the token. tag_attach lays down one attachment
  where the object lacks the token and writes nothing where it carries it;
  tag_detach deletes the one attachment where the object carries the token
  and writes nothing where it does not. Neither moves the version,
  `updated_at` or the conflict token of the document or the section, and
  neither spends an idempotency key. The object is read under the same lock
  as for protect and trash, the document first, so two calls with one token
  on one object decide one after the other. A document in the trash and
  every section of it, and an archived or a protected section, refuse both
  calls with `TRANSITION_REFUSED`; an inactive or an expired section takes
  them. The answer is the object as `include=meta` reads it, without its
  `derived`, with `ETag`.
  The order of the checks: the form of the arguments; the scope's
  visibility (`NOT_FOUND`); the vocabulary (`VALUE_UNDECLARED`, and
  `VALUE_WITHDRAWN` on tag_attach); the object, resolved as a read resolves
  it (`NOT_FOUND`; a former address passes); the permission
  (`SCOPE_READ_ONLY`); the lock of the scope (`SCOPE_LOCKED`); the object
  under its lock (`NOT_FOUND`, `ADDRESS_MOVED`); its state
  (`TRANSITION_REFUSED`).
- **edit, raise, write, remove, curate, protect, trash, tag_attach, tag_detach and derive on a former address**
  are refused with `ADDRESS_MOVED` (409), and nothing is changed: `data` carries `attempted`
  and, under `next`, the read of the current address, which the caller reads
  before it writes there; the message names no address. A write on a free
  section address a redirect holds is refused the same way and lays nothing
  down. The address is resolved as a read resolves it, and the refusal falls
  where an absent object would be refused, after the permission and the lock
  of the scope (`SCOPE_READ_ONLY`, `SCOPE_LOCKED`) and after the checks of
  the call that come before the object: an edit, a raise, a remove, a curate,
  a protect or a trash without a conflict token is refused with
  `CONFLICT_TOKEN_MISSING` first, and a tag_attach or a tag_detach of an
  undeclared token with `VALUE_UNDECLARED`.
- **write, remove, tag_attach, tag_detach and derive** are refused with
  `TRANSITION_REFUSED` where the document lies in the trash or the section
  is archived or protected; curate, protect and trash set these states.
- **query** lists the documents of a folder, or of every folder of the
  scope with the folder `*` (`GET /api/{scope}/*`, `folder` `*` on MCP; every
  other call takes no `*`), or, with the target `section`, the sections of
  those documents. It takes `target` (`document` or `section`, required, no
  default), `filter`, `select`, `expand`, `count`, `page_size` (1 to 200, default 50),
  `sort` (`slug`, the default, or `created_at`), `direction` (`asc`, the
  default, or `desc`) and `after`; both targets take every argument, on every
  route. No listing sorts by the value of a declared field: `sort` with
  `values/<name>`, where `<name>` is in the grammar of the name of a field
  (`[a-z][a-z0-9_]{0,62}`), is refused with `SORT_UNDECLARED` naming
  `sort.values.<name>`, whether or not the folder defines the field and
  whether or not it is `many` (DEC-0060 C9), and every other unknown value
  with `SORT_UNDECLARED` naming `sort`, both before the scope is looked at. It answers one page `{objects, next_cursor}`, with `count` beside
  them where the call asks for it; `next_cursor` is absent on the last page.
  The page has this form whatever the selection. Every object carries
  `address`, `conflict_token` and `next` (the read) whatever the selection;
  the selection decides the members under `fields`, and `omitted` beside
  them names the members it left out (see `select`). With `expand` every
  object of the page carries `expanded` beside them (see `expand`).
  - **The complete object of a document**, which `select=*` asks for, holds
    under `fields`, in this order: `title`, `purpose`, `language`, `summary`
    (the authored one, where the document has one), `existence`,
    `trashed_by` and `trashed_at` (where the document lies in the trash),
    `version`, `created_at`, `updated_at`, `creator` and `contributor`
    (where set), `tags`, `derived_summary_state` and `totals`. These are the members `read` with `include=meta` shows,
    with the same values, with three differences: no `derived`,
    `schema_version` and `values`, which a read alone shows; `derived_summary_state`; and `totals`, an object with
    `section_count`, `size` and `tokens_estimated`, the sums over every
    section of the document by the rule of `read` with `include=outline` --
    the same sections, archived, expired and removed ones among them, the
    same size in bytes counted by the database, and the same estimate, the
    size divided by 4 and rounded up. `tokens_estimated` is an estimate, not
    a count of tokens. A document without a section has the sums 0.
  - **The complete object of a section** holds under `fields`, in this
    order: `slug`, `title`, `ordinal`, `size`, `tokens_estimated`,
    `language_effective`, `availability`, `valid_from` and `valid_until`
    (where set), `protected`, `existence`, `version`, `created_at`,
    `updated_at`, `creator` and `contributor` (where set), `tags`,
    `derived_summary_state` and `document`. These are
    the members `read` with `include=meta` shows on the section, with the
    same values, with four differences: no `derived`; `tokens_estimated`, the
    size divided by 4 and rounded up, the estimate of the outline;
    `derived_summary_state`; and `document`, an object with the `title` and
    the `purpose` of its document. No body is loaded for it: `size` is counted
    by the database in bytes (`octet_length`), as the outline counts it, and
    `tokens_estimated` is computed from it.
    `availability` is computed as a read computes it (`expired` once an active
    or inactive section has reached its `valid_until`), and `existence` reads
    `trashed` where the document lies in the trash, both against one time of
    the service clock, taken once per call and used by the statement and by
    the answer alike.
  - **`derived_summary_state`** is the state of the machine-maintained
    summary of the object, the field `summary` that `derive` writes:
    `absent` where the object carries none, `stale` where the version it was
    derived from differs from the version of the object (the rule by which a
    read marks it `stale`), else `present`. The authored `summary` of a
    document is another field and changes nothing here: a document with an
    authored summary and no machine-maintained one is `absent`. It is a member
    of the complete object of query and of its standard selection, of both
    targets, and of no other answer. With a
    filter on the document, `derived_summary_state in ('absent', 'stale')`
    finds the sections of a document whose summary is missing or behind
    their text.
  - **`select`** chooses the members under `fields`, in the form of an
    OData 4.01 `$select`, the option without its `$`, restricted to two
    shapes: `*` alone, the complete object, or a list of member names of the
    target separated by commas (`title,tags,totals`), blanks around the
    commas allowed, a name named twice counted once. Each object carries
    exactly the members named, in the fixed order of the complete object
    whatever the order of the list; a member without a value stays absent,
    as everywhere. It is read by the service itself against the one table of
    the members of each target, not by the parser of the filter. Without
    `select` an object carries the cheap members, a standard selection that
    is provisional until a measurement confirms it: a document `title`,
    `purpose`, `summary` (where set), `version`, `derived_summary_state` and
    `totals`; a section `title`, `size`, `tokens_estimated`, `availability`,
    `version`, `derived_summary_state` and `document`. The folder of a
    document stands in its address. The text of the derived summary is read
    with `read` alone. `select` takes the same checks on `GET` (the parameter
    `select`), in the body of `$query` (the member `select`) and on MCP (the
    argument `select`, a text), and gives the same answer.
  - **`omitted`**: every object of a page whose selection leaves out a member
    of the complete object carries `omitted` beside `address`, `fields`,
    `conflict_token` and `next`: the names of the members left out, in the
    fixed order of the complete object (the concept of the documents,
    section 7: the answer names the fields it left out). It follows from the
    table of the target and the selection alone, so it is the same for every
    object of a page and says nothing about the values an object carries: a
    member the selection names and an object lacks a value for (`summary`,
    `trashed_by`, `creator`, `valid_until`) is absent from `fields` and not named, a
    member it leaves out is always named. With `*`, or a list that names
    every member, it is absent. It stands on the object, never under
    `fields` and never on the page, which stays `{objects, next_cursor}`
    (C9.2); an empty page names nothing. It is formed once per call from the
    one table, with no statement of its own. An object at the other end of
    an edge of `expand` carries it by the same rule, from the table of its
    kind and the selection of its relation (see `select` per relation). No
    other answer carries it: neither `read`, `digest`, the writing calls nor
    a refusal.
  - **Refusals of `select`**: an empty text, a text of blanks alone, a text
    that holds U+0000 or more than 2000 characters, more than 64 distinct
    names, an empty entry (`title,,purpose`, a comma at either end), a path
    (`document/title`), a nested option (`document($select=title)`), a name
    with a namespace (`ns.*`, `ns.title`), `*` beside another entry and an
    entry outside the grammar `[a-z_][a-z0-9_]{0,63}` are `ARGUMENT_INVALID`
    naming `select`, before the scope is looked at; a text that is no text
    (a number, a list) is refused the same way. A name in the grammar that
    is no member of the target -- `body`, `derived`, with the target
    `document` `tokens_estimated` or `document`, with the target `section`
    `totals` or `purpose` -- is `ARGUMENT_INVALID` naming `select.<name>`,
    every such name of the list, where the fields of the filter are
    resolved: after the scope's visibility, the folder and the cursor, so a
    scope the caller does not see answers `NOT_FOUND` first. No message of
    a refusal repeats a value the call sent; the offender `select.<name>`
    names the member path, as `filter.<name>` does for the filter.
    `as_of`, an argument of the enterprise edition, is refused with
    `ARGUMENT_UNKNOWN`.
  - **`expand`** follows the edges of the objects of the page in the same
    call (REA-0001 S8, A4; the concept of the documents, section 6), in the
    form of an OData 4.01 `$expand` restricted to a list of entries
    separated by the commas outside brackets, each a relation name, followed
    where the call wants by one bracket with one, two or three options
    separated by `;`, each at most once and in any order: `levels=n`, `n` a
    digit from 1 to 4, 2 where the option is left out, `select=<selection>`
    (see `select` per relation) and `filter=<expression>` (see `filter` per
    relation); `outgoing`, `outgoing(levels=3),incoming`,
    `outgoing(levels=3;select=title,tags)`,
    `incoming( select = * ; levels = 1 ),outgoing`,
    `outgoing(levels=3;filter=tags/any(t: t eq 'component:router');select=title)`.
    A comma inside a bracket separates the names of a selection, not
    entries. Blanks around the commas, `;`, `=` and the brackets are
    allowed. The options are `levels`, `select` and `filter` without `$`, as
    every argument of the service is spelled. The list is read by the
    service itself, the expression of `filter` by the parser of the filter,
    and takes the same checks on
    `GET` (the parameter `expand`), in the body of `$query` (the member
    `expand`) and on MCP (the argument `expand`, a text), with the same
    answer, on both targets. On `GET` the value is percent-encoded like
    every query parameter, `;` as `%3B`; sent raw, `;` separates the query
    parameters as `&` does, so `expand=outgoing(levels=1;select=title)` arrives
    as `expand=outgoing(levels=1` and `select=title)`, and that call is
    answered `400` with `ARGUMENT_INVALID` naming `select`, as measured
    (`QueryExpandFilterIT`). There are two relations, named as the
    directions of `read` with `include=refs`: `outgoing`, the edges that go
    out from the object, and `incoming`, the edges that come in to it; which
    edges belong to an object is the rule of that read -- of a document its
    own and those of every one of its sections, and those whose target is
    its address or begins with its address and a slash, the address of one
    of its sections; of a section its own
    and those whose target is its address; an incoming edge from the scope
    read alone and from a live source. Both kinds of edges belong to a
    relation alike: the references the prose of a section names and the
    elements of the values of the fields of type `ref` a folder declares,
    each edge of a field with its `field` and, coming in, the `inverse` of
    a paired field. `expand` is no part of the bindings of the cursor and
    changes neither the page, nor its order, nor `count`, nor the budget;
    the `select` of the call chooses the members of the objects of the page
    alone, and the selection of a relation those of the objects shown under
    that relation alone.
  - **`expanded`**: with `expand`, every object of the page carries
    `expanded` beside `fields`, an object with one member per relation asked
    for, `outgoing` before `incoming` whatever the order sent, each with both
    `edges` and `remaining`. `edges` is the list of the edges of the object
    in the relation, in the order of `include=refs`, each with exactly the
    members of an edge of that read (`direction`, `source`, `target`,
    `origin`, `field` and `inverse` where it has them, `state`, `current`
    where it has one) and, where there is one to
    show, `object`, the object at its other end: of an outgoing edge the
    live object at its `target`, or at its `current` address where it is
    `moved`; of an incoming edge its source. An outgoing edge `trashed`,
    `unresolved` or `cross-service-unchecked` carries no `object`, and under
    a filter of its relation it is not shown at all (see `filter` per
    relation).
    `object` has the form of an object of a page of query -- `address`,
    `fields`, `conflict_token`, `next` and `omitted` where it leaves out a
    member -- with the selection of its relation for its kind, document or
    section (see `select` per relation), the standard selection of its kind
    where the relation names none, whatever the target and the `select` of
    the call, computed at the one time of the call. Below the
    last level it carries `expanded` itself, with exactly the one relation it
    was reached by: `levels` repeats a relation, it does not mix them. On the
    last level it carries none. `remaining` is how many edges of the object
    in the relation the budget of the call no longer admitted, of those the
    filter of the relation lets through where it carries one, 0 where it
    admitted all; an incoming edge
    left out for a vanished source
    is not counted in it (see the next point). Without
    `expand` every answer is the one it was before, and the page stays
    `{objects, next_cursor}`, with `count` where asked.
  - **`select` per relation**: the option `select` of an entry of `expand`
    chooses the members of every `object` shown under that relation, on
    every level (`levels` repeats the relation with its selection), and of
    no object of the page. It has the form of the argument `select`: `*`
    alone, or a list of names in the grammar `[a-z_][a-z0-9_]{0,63}`
    separated by commas, a name named twice counted once, at most 64 names.
    A relation joins objects of both kinds -- an outgoing edge reaches a
    document or a section --, so a name is held against the members of a
    document and of a section together: a name that is a member of either is
    valid, and one that is a member of neither is `ARGUMENT_INVALID` naming
    `expand.<relation>.select.<name>`. For an object of a kind, a document
    or a section, the relation without `select` chooses the standard
    selection of that kind, as before; `select=*` every member of that
    kind; and a list the members of that kind it names, in the order of the
    complete object of that kind. A name only the other kind carries takes
    no effect on the object and stands neither in its `fields` nor in its
    `omitted`. A list that names no member of the kind of an object leaves
    it with empty `fields` -- the member stands, as an empty object -- and
    `omitted` naming every member of its kind; the object is still shown.
    `omitted` names, as on the page, the members of its kind the selection
    left out, in the order of the complete object, and is absent where
    nothing is left out. The edge, `address`, `conflict_token`, `next` and
    `expanded` do not depend on the selection, and neither do the budget,
    `remaining`, the order and the states of the edges. A call without the
    option answers as it did before it.
  - **`filter` per relation**: the option `filter` of an entry of `expand`
    decides which edges of that relation the call is shown, by the object at
    their other end, on every level (`levels` repeats the relation with its
    selection and its filter), and for no other relation and not for the
    page, whose objects follow the `filter` and the `select` of the call
    alone. Its value is an expression in the grammar of the argument
    `filter`: `outgoing(filter=title eq 'a;b')`,
    `outgoing(filter=contains(title,'x'))`,
    `incoming( filter = existence eq 'live' ),outgoing`. In the value, a
    literal in single quotes -- `''` inside it one quote -- is read over and
    the round brackets of the expression nest, so `;`, `,`, `(` and `)` inside
    a literal or a bracket of the expression separate neither options nor
    entries; outside the value of `filter` no bracket stands inside the
    bracket of an entry. A relation joins objects of both kinds, so the
    expression is read against both models, that of a document and that of a
    section with its `document/`, each under every bound of the argument
    `filter` (2000 characters, 32 comparisons, nesting 8, 50 values after
    `in`, 32 brackets open at once, 64 further operators). It is valid where
    it resolves against at least one of them; against a model it does not
    resolve against, it lets no object of that kind through, so
    `filter=purpose eq 'x'` shows documents alone and `filter=ordinal eq 1`
    sections alone. An edge is shown where the object it would show as
    `object` meets the filter of its kind: of an outgoing edge the live
    object at its `target`, or at its `current` address where it is `moved`;
    of an incoming edge its live source; always in the scope of the call.
    An edge without such an object -- outgoing `trashed`, `unresolved`,
    `cross-service-unchecked` -- is not shown under a filter, since there is
    nothing to hold the filter against. An edge whose object meets the filter
    and stands in the answer already stands, as without the filter, with its
    state and without `object`. The edges the filter does not let through do
    not exist for the call: they stand neither under `edges` nor in
    `remaining`, and they spend no budget. The objects at the other ends are
    live, so a predicate on `existence` or `document/existence` is held
    against live objects; an expansion has no view of the trash. A filter
    that touches a field naming a person in any branch, under `or` and
    `not` too (`trashed_by`, `creator`, `contributor`, each of them under
    `document/` as well), is refused, since
    `remaining` would then be a figure per person. The filter binds no cursor
    and changes neither the page, nor its order, nor `count`. A call without
    the option answers as it did before it.
  - **Each object once per relation**: within a relation the expansion goes
    level by level, every edge of the objects of one level before those of
    the next. An object that stands on the page, or that an earlier edge of
    the same relation showed already, is not shown again: its edge stands
    with its state and without `object`. So every cycle ends, and the rule
    shows a ring in the stock as well: a ring of a field with `acyclic`
    that two writes at the same moment closed, each unseen by the check of
    the other ([Values of declared fields](#values-of-declared-fields)),
    shows each of its objects once and the edge that closes it without
    `object`, and the expansion follows it no further; `expand` is the one
    read of an answer that follows edges over more than one level,
    `include=refs` reads one, and the cycle check of a write follows the
    edges of a field in a statement of its own. An
    outgoing edge `resolved` or `moved` without `object`, like an incoming
    edge without `object` in any state, always means: this object stands in
    this answer already. The two relations are not held against each other.
    Where an object vanishes between two statements of a call, an outgoing
    edge reads the state its missing `object` fits -- `trashed` or
    `unresolved`, never `resolved` without an object for that reason --, and
    an incoming edge whose source is gone or in the trash is no longer an
    incoming edge and is left out: it was read and spent from the budget,
    and is counted neither under `edges` nor under `remaining`. No call fails
    on it.
  - **The budget**: 200 edges per call, over every object of the page, both
    relations and every level together; an edge carries at most one object,
    so at most 200 objects besides those of the page, which do not count. It
    is a constant, not an argument. It is spent in a fixed order: level by
    level; on each level `outgoing` before `incoming`; within a relation the
    objects in the order they stand in the answer; within an object its
    edges in their order. Once it is spent, every further edge of every
    object shown that carries `expanded` -- under a filter of the relation,
    every further edge the filter lets through -- is counted in its
    `remaining`;
    `expanded` never lacks for the budget. What goes beyond the budget is not
    delivered but named as left out; there is no cursor into an expansion,
    and `read` with `include=refs` reads the rest a page at a time. The
    answer is the same for the same stock.
  - **Refusals of `expand`**: an empty text, a text of blanks alone, a text
    that holds U+0000 or more than 2000 characters, an empty entry, `*`, a
    path (`outgoing/incoming`), a name with a namespace, a relation named
    twice, an empty, another or a repeated option (`outgoing()`,
    `outgoing($select=title)`, `outgoing(SELECT=title)`,
    `outgoing(orderby=title)`, `outgoing($levels=2)`,
    `outgoing(levels=2;levels=3)`, `outgoing(select=title;select=tags)`,
    `outgoing(levels=2;)`, `outgoing(;levels=2)`, `outgoing($filter=x)`,
    `outgoing(FILTER=x)`, `outgoing(filter=a;filter=b)`), `levels` 0, 5,
    `max`, `+2` or `02`, a selection outside the form of `select`
    (`outgoing(select=)`, `outgoing(select=title,)`,
    `outgoing(select=*,title)`, `outgoing(select=a/b)`,
    `outgoing(select=ns.a)`, `outgoing(select=title(x))`, more than 64
    names), a value of `filter` empty or of blanks (`outgoing(filter=)`,
    `outgoing(filter= )`) or holding a literal or a bracket of the
    expression left open (`outgoing(filter=title eq 'x)`,
    `outgoing(filter=contains(title,'x')`), a bracket left open, closed
    without opening (`outgoing(filter=title eq 'x'))`) or opened inside
    another outside the value of `filter`, text after the closing bracket
    (`outgoing(filter=title eq 'x')y`), an entry outside the grammar
    `[a-z_][a-z0-9_]{0,63}` and more than 64 entries are
    `ARGUMENT_INVALID` naming `expand`, before the scope is looked at; a
    value that is no text is refused the same way. Whether the expression of
    `filter` is valid is no question of the form. A name in the grammar
    that is no relation (`document`, `tags`, `foo`) is `ARGUMENT_INVALID`
    naming `expand.<name>`, neither its selection nor its filter looked at;
    a name of the selection of a relation that is a member of neither kind
    `ARGUMENT_INVALID` naming `expand.<relation>.select.<name>`; and an
    expression of the filter of a relation that resolves against neither
    model is refused with the path the parser names for the argument
    `filter`, with `expand.<relation>.` before it --
    `expand.<relation>.filter`, `expand.<relation>.filter.<field>` or
    `expand.<relation>.filter.document.<field>` -- and with the code the same
    expression would have as the argument `filter`: `PREDICATE_UNKNOWN` for
    a field neither model knows, `ARGUMENT_INVALID` for a text the parser
    does not take, a literal of the wrong type, an operator or a function
    the service does not carry and a filter over a bound. Of the two
    refusals, against the model of a document and of a section, the one with
    `ARGUMENT_INVALID` holds, that against the model of a document where
    both have it, else the `PREDICATE_UNKNOWN` against the model of a
    document. A filter of a relation that touches a field naming a person is
    `ARGUMENT_INVALID` naming `expand.<relation>.filter`. One refusal names
    every such defect of the list, in the order of the entries sent and,
    within an entry, first the names of its selection and then its filter;
    where the list holds defects of both codes, the refusal is
    `ARGUMENT_INVALID` with every offender of that code, and
    `PREDICATE_UNKNOWN` names all of its offenders only where no
    `ARGUMENT_INVALID` stands. The names and the expressions are resolved
    where the names of `select` are resolved and after them, so a scope the
    caller does not see answers `NOT_FOUND` first, and an unknown field of
    the `filter` and an unknown name of the `select` of the call come before.
    No message repeats a value the call sent.
  - **Statements of an expansion**: a relation reads level by level, never
    per object and never per edge; a level without objects reads nothing.
    A level reads, at most, for its documents and for its sections apart,
    the count of their edges -- counted by the database, grouped by object
    -- and, where the budget admits any, the edges, never more rows than the
    budget still admits: the database cuts each object in the order of the
    edges, the order of the bytes (`ucs_basic`), whatever the collation of
    the database; it reads the states of the edges by the one computation of
    `include=refs`, and the documents and the sections at the other ends,
    each kind by one statement; and, for each kind, one statement each for
    the tags, the states of the summaries and, of the documents, the sums of
    their sections, each only where the selection of the relation chooses
    that member for that kind. So the standard selection reads the states of
    both kinds and the sums of the documents, `select=*` the tags besides,
    as `*` does on a page of that kind, and `select=title` none of them. The
    filter of a relation is part of the statement that counts the edges and
    of the one that reads them, a condition over the object at the other end
    of each edge -- the edge joined to the documents and the sections by its
    target, and, for a `moved` edge, by its redirect, as the states of the
    edges are computed --, translated as on a page, a filter on `tags` or
    `derived_summary_state` an `EXISTS` or a `NOT EXISTS` in the same
    statement; it adds no statement, and the number of its predicates does
    not count. No edge is loaded to be filtered after the read. The
    number of statements is bounded by the relations, their levels, the
    kinds and their selections alone, never by the page size, the number of
    objects or edges, their states or the predicates of a filter; fewer
    run where a level has no objects or no edge needs a redirect looked up.
    A level whose budget is spent reads the counts alone.
    No statement reads a body. Every
    statement is bound to the scope, every join of an edge, a section and a
    document is by identity and scope, the tenant is bound by the ORM and the
    tenant policy, the subqueries of the filter of a relation and its join
    to the object at the other end included, and addresses and their
    prefixes are bound parameters, compared by equality and `substring`,
    never by `LIKE`; a `LIKE` stands only where a filter names `contains`,
    `startswith` or `endswith` on a text field.
  - **`filter`** is an OData 4.01 `$filter` expression, the option without
    its `$`, as every argument of the service is spelled. It is read by the
    URI and expression parser of [Apache Olingo](https://olingo.apache.org/)
    OData 4 (`odata-server-core`, Apache License 2.0) against a fixed model of
    the system fields of the target, with the declared fields of the folder
    queried under `values` (below), and only the parser is used: there is
    no OData endpoint, no OData answer and no `$metadata`. The Apache
    Olingo project has been retired to the Apache Attic since December 2025
    (<https://attic.apache.org/projects/olingo.html>), so 5.0.0 receives no
    further maintenance; the parser and its tree are therefore used in three
    classes alone -- `domain.QueryModel` (the model and the parse),
    `domain.Filter` (which carries the tree) and `repository.FilterClause`
    (the translation) --, and no other class imports Olingo. The model of a
    section carries the navigation property `document`, whose type is the
    model of the document itself. The tree the parser delivers is translated
    into the condition of the statement that reads the page; every value is
    a bound parameter, every field name comes from the fixed table of the
    model, and every declared field stands in the statement as the identity
    of its field definition, bound as a parameter, so no text of the caller
    becomes part of a statement. The filter is part of the statement, never a filtering after
    the read.
  - **Fields of the target `document`**, each named as the member a caller
    reads it under: `slug`, `title`, `purpose`, `language`, `summary` (the
    summary an edit writes), `existence`, `trashed_by`, `creator`,
    `contributor` and `folder`, texts; `trashed_at`, `created_at` and
    `updated_at`, times with their zone
    (`2026-12-22T10:00:00Z`); `version`, a whole number; `tags`, the
    collection of the tokens attached to the document; and
    `derived_summary_state`.
  - **Fields of the target `section`**: `slug`, `title`,
    `language_effective`, `availability` and `existence`, texts, the last two
    compared as the object shows them; `ordinal`, `size` and `version`, whole
    numbers; `valid_from` and `valid_until`, which a section may lack, and
    `created_at` and `updated_at`, times; `creator` and `contributor`, texts
    a section may lack, those of the section itself; `protected`, a truth
    value; `tags`, the tokens attached to the section itself, never those of
    its document;
    `derived_summary_state`; and every field of the target `document` under
    `document/<field>`, with the same operators and the same meaning
    (`document/slug eq 'handbuch'`, `document/folder in ('default')`,
    `document/tags/any(t: t eq 'component:router')`,
    `document/derived_summary_state eq 'stale'`). The folder of a section is
    `document/folder`.
  - **Values of declared fields** ([Values of declared fields](#values-of-declared-fields)):
    with the target `document`, `values/<field>` names the value of the
    declared field `<field>` on the document; with the target `section`,
    `values/<field>` names the value on the section itself and
    `document/values/<field>` that on its document -- a section inherits no
    value. `<field>` is the name of a field definition of the folder queried,
    of every definition it ever declared, a field the version in force
    withdrew among them, whatever schema version a document carries; its
    type is that of the definition, which never changes between versions, and
    it is `many` as the latest schema version of the folder that declares it
    has it. A document whose version does not hold the field, and an owner
    that never wrote the value or removed it with `null`, has no value. The
    folder `*` and `default` define no field for a query, so every name
    under `values/` is `PREDICATE_UNKNOWN` there. The fields of the folder
    are read from the scope after its visibility and the cursor, never from
    the text of the call. Before the scope is looked at, the parser reads
    the whole filter for its grammar alone: against the system fields and a
    member `values` that holds every name the text spells under `values/` of
    a type every comparison, function and list accepts, each a collection
    where the text follows it with a lambda or `$count`. So a defect of the
    grammar is refused there wherever it stands, and nothing a declaration of
    the folder would take. After the scope's visibility and the cursor, the
    domain service reads the text again against the fields of the folder.
    The types and
    their operators:

    | Type | Compared as | Operators on a field that is not `many` |
    |---|---|---|
    | boolean | `true`, `false` | `eq`, `ne` |
    | number | an exact decimal, numerically, the literal read exactly, never through a binary floating point value (`1.50 eq 1.5`, `10 gt 9`) | `eq`, `ne`, `gt`, `ge`, `lt`, `le`, `in` |
    | date | a day (`2026-12-28`), in the order of time for every stored year 0000 to 9999 | `eq`, `ne`, `gt`, `ge`, `lt`, `le`, `in` |
    | datetime | an instant, the offset taken into account (`2026-12-28T10:00:00+01:00` is `2026-12-28T09:00:00Z`), in the order of time for every stored year 0000 to 9999 | `eq`, `ne`, `gt`, `ge`, `lt`, `le`, `in` |
    | time | a time of day (`12:00:00`), a literal finer than a millisecond right after the millisecond it begins with | `eq`, `ne`, `gt`, `ge`, `lt`, `le`, `in` |
    | duration | its milliseconds, numerically (`duration'PT2H' gt duration'PT90M'`) | `eq`, `ne`, `gt`, `ge`, `lt`, `le`, `in` |
    | text | as stored, upper and lower case apart | `eq`, `ne`, `gt`, `ge`, `lt`, `le`, `in`, `contains`, `startswith`, `endswith` |
    | choice, ref, secret_ref | as stored | `eq`, `ne`, `in` |

    `eq null` and `ne null` hold on every type: `eq null` takes the objects
    without a value, `ne null` those with one. A comparison on a value an
    object lacks is false, and `ne` true. `contains`, `startswith` and
    `endswith` escape `%`, `_` and the escape character as on the system
    texts. A value of a choice is not held against the list of its choices,
    so a choice a later version removed still finds the documents of the
    earlier version that carry it; a literal at `ref` and `secret_ref` is
    not read as an address or a name. A field that is `many` is compared only
    through the lambdas `values/<field>/any(v: ...)` and
    `values/<field>/all(v: ...)`, with `eq` and `in` on the variable, joined
    by `and`, `or` and `not`, as on `tags` (DEC-0060 C9, containment):
    `any` is false and `all` true on an empty list and on a field never
    written. Such as `values/amount gt 1000 and values/status eq 'open'`,
    `values/labels/any(v: v in ('red', 'blue'))`, or on sections
    `document/values/due lt 2026-12-31 and values/reviewed eq true`.
  - **Operators**: `eq`, `ne`, `gt`, `ge`, `lt` and `le` on texts, numbers and
    times; `eq null` and `ne null` on the fields an object may lack
    (`summary`, `trashed_by`, `trashed_at`, `creator`, `contributor`,
    `valid_from`, `valid_until`);
    `and`, `or`, `not` and parentheses; `in` with a list of literals
    (`language in ('en', 'de')`); `contains`, `startswith` and `endswith` on
    a text, upper and lower case apart, with `%`, `_` and the escape
    character of the pattern escaped, so that a value is matched literally;
    on `protected` `eq` and `ne` with `true` or `false`, in either order;
    on `derived_summary_state` `eq`, `ne` and `in` with text literals, where
    a value that is none of `absent`, `present` and `stale` matches no object
    with `eq` and every object with `ne`; and on `tags` the lambdas `any` and
    `all`, each with a predicate of `eq` and `in` on its variable
    (`tags/any(t: t eq 'component:router')`); `tags/any()` without one is
    refused with `ARGUMENT_INVALID` naming `filter.tags`. `all` is true on an
    object without tags, as OData reads it, so it includes such an object.
    A comparison on a field an object lacks is false, and `ne` true, as OData
    reads it. A token the scope does not declare is never refused and matches
    no tag: `any` on it is empty, `all` on it names exactly the objects
    without tags. The vocabulary is not read.
  - **Bounds**, provisional until a measurement confirms them, the same for
    both targets: at most 2000 characters; at most 32 brackets open at once,
    round, square and curly together, whatever they open (a group, a
    function, the list after `in`, a lambda), outside text literals; 32
    comparisons (each comparison, `in` and text function, inside a lambda
    too, so at most 32 lambdas); a nesting of 8 (a chain of one logical
    operator is one level); at most 64 other operators (`and`, `or`, `not`,
    the sign, `add`, `sub`, `mul`, `div`, `mod` together; 32 comparisons need
    31 links and at most 32 `not`); and 50 values after `in`. The parser
    calls itself at most once per opening bracket, for the right operand of
    `eq` and `ne` and after `in` without a bracket; `and`, `or`, `gt`, `ge`,
    `lt`, `le` and the arithmetic operators it reads in loops, but each of
    them makes the tree one level deeper, and the service walks the tree
    recursively. So the length and the brackets are counted on the text
    before it runs, and the operators (the comparison operators against the
    32 comparisons, the others against the 64) by the tokenizer it reads
    with, while it reads, which ends the reading once a count is exceeded;
    the comparisons, the nesting and the list are measured on the tree after.
    A JSON literal (`[...]`, `{...}`) and a literal of geography or geometry
    are not read: the service carries neither, and such a text is refused as
    out of the grammar (`ARGUMENT_INVALID` with its position) or, where the
    parser reads a name in its place (`geography`), with `PREDICATE_UNKNOWN`.
  - **Refusals of the filter**, the same on both targets: a text the parser
    does not take is `ARGUMENT_INVALID` naming `filter`, its message naming
    the character at which the parser stopped; a filter over a bound is
    `ARGUMENT_INVALID` naming `filter`; a filter that holds the character
    U+0000 anywhere, which the database cannot hold, is `ARGUMENT_INVALID`
    naming `filter` before the parser runs and before the scope is looked
    at, its message naming no position; a time outside the years 1 to 9999
    in UTC (`0001-01-01T00:00:00Z` up to before `+10000-01-01T00:00:00Z`),
    the range of the service, narrower than that of the database, is
    `ARGUMENT_INVALID` naming `filter.<field>` or `filter.document.<field>`,
    after its offset is taken into account, in every comparison and every
    list after `in`; a field the model of the target does
    not know is `PREDICATE_UNKNOWN` (422) naming `filter.<name>`, and
    `filter.document.<name>` where it follows `document/` -- `body` and
    `author` among them, with the target `section` the
    fields only a document carries when written without `document/`, and
    with the target `document` the fields only a section carries; an
    operator or a function the service does not carry (`tolower`, `year`,
    `has`, arithmetic) and a literal of the wrong type are
    `ARGUMENT_INVALID` naming `filter.<field>` or `filter.document.<field>`,
    or `filter` where the parser finds the type before the field. The
    parser takes, and the service refuses with `ARGUMENT_INVALID`, the
    navigation compared on its own (`document eq null`), a count of a
    collection (`document/tags/$count gt 1`), a lambda without a predicate,
    a comparison of two fields, a path through `$it`, and `protected` or
    `not protected` without a comparison. On the values of declared fields:
    a name under `values/` the folder does not define -- every name with the
    folder `*` and with `default` -- is `PREDICATE_UNKNOWN` naming
    `filter.values.<name>`, or `filter.document.values.<name>` under
    `document/values/`; an operator the type does not take (`gt` at a
    choice or a truth value, `in` at a truth value, `contains` at anything
    but a text), a function, a comparison of a field that is `many` with a
    single value, `$count`, `any()` without a predicate, an operator in a
    lambda other than `eq` and `in`, a literal of the wrong type, and a
    datetime or a date outside the years 1 to 9999 (in UTC) are
    `ARGUMENT_INVALID` naming `filter.values.<field>` or
    `filter.document.values.<field>`, or `filter` where the parser finds the
    type before the field -- a text literal at a number, a number at a text,
    a whole field that is `many` compared with a value, `contains` at a
    number --, decided where the fields of the folder are read, after the
    scope's visibility and without a position; a defect of the grammar
    anywhere in the text, after a name under `values/` too
    (`values/a eq 1 and (`), is `ARGUMENT_INVALID` naming `filter` with its
    position before the scope is looked at, as for every filter.
    Before the statement, the read filter of the edition is asked, for every
    declared field the filter names, whether the caller may filter by it;
    the community edition admits every field; an edition that does not admit
    one refuses the call itself, and is to name the path of the field and no
    value -- the service hands it the field and the path alone. The member
    `values` compared on its own, which names no field (`values eq 1`), is
    `ARGUMENT_INVALID` naming `filter`, as `document` compared on its own is.
    No refusal repeats a value the call sent. The fields are resolved after
    the scope's visibility and the cursor, so a scope the caller does not see
    answers `NOT_FOUND` first.
  - **`count`**, a truth value, `false` by default: with `true` every page
    carries `count`, the number of objects of the target the folder and the
    filter select over all pages, counted by a statement of its own under
    the condition of the page. Where the filter touches a field that names a
    person -- `trashed_by`, `creator` and `contributor` of a document, with
    the target `section` `creator` and `contributor` of the section and
    `document/trashed_by`, `document/creator` and `document/contributor`, in
    any branch of `or` and under `not` too -- `count` `true` is refused with
    `ARGUMENT_INVALID` naming `count`: no figure per person. The filter
    itself is admitted: finding the objects of a person is allowed, counting
    them is not.
  - **The trash view**: without a predicate on `existence` a query of
    documents lists the live documents alone, and a query of sections, with
    no predicate on `existence` or `document/existence`, the live sections of
    live documents alone; where the filter names one of them anywhere, the
    filter alone decides. `existence eq 'trashed'` with the folder `*` is the
    trash of the scope, of its documents or of their sections. Another value
    gives an empty result.
  - **`POST /api/{scope}/{folder}/$query`** takes the same arguments as one
    JSON object in the body -- `target`, `filter`, `select`, `expand`, `count`,
    `page_size`, `sort`, `direction`, `after` -- with the same checks and the
    same answer
    as `GET`. A member it does not take and any query parameter beside the
    body are refused with `ARGUMENT_UNKNOWN`, an empty body lacks `target`
    (`ARGUMENT_MISSING`), and every other method on the path answers
    `VERB_NOT_CARRIED` with `Allow: POST`. It is REST alone; the tool takes
    its arguments in the call anyway.
  - **Order and cursor**: documents are ordered by the sort key and then the
    slug, and with `*` by the sort key, then the folder, then the slug.
    Sections are ordered by the sort key -- the slug of the section, or the
    time it was laid down --, then, with `*`, the folder of the document,
    then the slug of the document, then the slug of the section where it is
    not the sort key already; the order of the outline is read with
    `include=outline`. The cursor is opaque but neither signed nor
    encrypted: whoever decodes it can read it, and a text of its form is a
    cursor whoever wrote it. A cursor of documents is of the form `d2`; a
    cursor of sections is of the form `d3`, which carries the slug of the
    last document beside the parts of `d2`. What binds a cursor to the
    listing that handed it out are its bindings -- the tenant, the scope,
    the folder or `*`, the target, the sort, the direction and a SHA-256
    fingerprint of the filter as the parser read it, so that whitespace does
    not count; for a filter that names a field under `values/`, whose fields
    the folder defines and which the parser so reads only after the scope is
    looked at, the SHA-256 of a fixed prefix (`sent<`) and the text as sent, where whitespace counts, so
    that two such filters on other fields or with other literals have two,
    and none equals the fingerprint of a filter the parser read --, checked
    on every page before the scope is looked at: a
    cursor bound to another listing, of the other target among them, is
    refused with `CURSOR_FOREIGN`, and a text that is not of its form, the
    cursor of a read or of a digest among them, with `CURSOR_MALFORMED`; so
    is a text one of whose parts holds U+0000, which the store cannot hold
    in a text, or whose last time lies outside the years 1 to 9999 in UTC,
    the range of the service, since the parts of a cursor are bound to the
    statement;
    and so is a text of the form `d1` or `d2` that names the target `section`,
    and one of the form `d3` that names the target `document`. It binds
    neither the page size nor `count` nor `select` nor `expand`: a cursor goes
    on with another selection and another expansion. A cursor of the form `d1`, from before
    the filter, is read as the cursor of a listing of documents of its folder
    without a filter, so a walk begun before goes on.
  - **Statements**: without `expand`, a page is read with a fixed number of
    statements for each target and selection, whatever its size, the number of documents
    on it or its sections belong to and the number of predicates in the
    filter: the page; the tags of its objects, where the selection names
    `tags`; the states of the machine-maintained summaries of its objects,
    where it names `derived_summary_state`; the sums of the sections of its
    documents, one aggregate for the page grouped by document, where it
    names `totals`; and with `count` the count. `tokens_estimated` of a
    section is computed from the size the page statement counts, and
    `document` is read by the page statement. So a page of documents takes
    the page statement alone with `select=title`, two statements more with
    the standard selection (the states and the sums) and three more with
    `*`; a page of sections the page statement alone with `select=title`,
    one more with the standard selection (the states) and two more with
    `*`. A page without an object reads neither tags, summaries nor sums. A
    filter on `tags` or `derived_summary_state` is part of the page
    statement, whether or not the selection names the member. `tags/any` and
    `tags/all` are an `EXISTS` and a `NOT EXISTS` on the tag attachments, and
    `derived_summary_state` an `EXISTS` or a `NOT EXISTS` on the machine
    fields, in the same statement; so is every predicate on the value of a
    declared field, an `EXISTS` or a `NOT EXISTS` on `field_value` and
    `field_value_item`, bound to the scope, to its owner -- the document,
    the section, or under `document/values/` the document of the section --
    and to the identity of the field definition the service resolved, a
    value that is not `many` read at position 0, the stored form compared by
    its type (a number and a duration as `numeric`, through a cast that
    stands under the field definition of the value; a date, a datetime and a
    time of day never cast but compared in their stored form, which is of
    fixed width -- with a four-digit year, in UTC for a datetime, and
    `HH:MM:SS.sss` for a time --, in the collation `C`, so that the order of
    the text is the order in time, for every year from 0000 to 9999 -- a
    stored date of the year 0000, which the type check takes, or a datetime
    of that year compares before every value of the year 1 and breaks no
    statement --; a literal is written in the same form, a datetime and a
    time with every digit of its fraction, so that one finer than the
    millisecond the service stores orders right after the millisecond it
    begins with and never equals it: `values/clock eq 12:00:00.000000001`
    takes no stored `12:00:00.000`, `gt` takes it neither, and `lt` does), every
    literal a bound parameter, in the page statement and in the statement of
    `count`. A filter that names a value in a declared folder reads the
    fields of that folder with one statement more, whatever the number of
    its predicates and the size of the page. Every statement and every
    subquery is bound to the scope, the aggregate of the sums among them, a
    section is joined to its document by the identity and the scope of the
    document, and the tenant is bound by the ORM and the tenant policy.
  - **What this step leaves out**: a filter by the edges or by
    the inverse of a paired field; the search and every filter on the text
    of a section, so that
    `body` is no field of the filter; the date functions and the further text
    functions of the standard, which are refused; a filter on the state of
    the tag suggestions; a sort by values; and a filter by values in the
    filter of a relation of `expand` and of the export, which read objects of
    every folder, where a declared field holds in one folder alone: there a
    name under `values/` is a field the model does not know
    (`PREDICATE_UNKNOWN` naming `filter.values`), as before. `select` names
    no `values`; a read shows them.
- **digest** is the catalogue of a scope: what there is in it, read before a
  text is loaded, and no search with an empty query. On REST it is
  `POST /api/{scope}:digest` with `{"page_size": <n>, "after": "<cursor>"}` in
  the body, both optional; an absent or empty body asks for the first page of
  50. On MCP the tool `documents_digest` takes `scope`, `page_size` and `after`.
  It takes nothing else: `sort`, `direction`, `folder`, any other member of
  the body and any query parameter are refused with `ARGUMENT_UNKNOWN`, and
  `If-Match` and `Idempotency-Key` are not read. `page_size` is 1 to 200,
  default 50, by the rule of query (`PAGE_SIZE_REJECTED`). It answers `200`
  with exactly `scope`, the name of the scope (no address: read takes none of
  a scope); `folders`, on the first page alone, the folders of the scope by
  their selector, ascending -- `default`, also in a scope without a document,
  and every folder the scope declares, withdrawn ones among them, since their
  documents stay readable --, each as `folder` with `title` and `purpose`
  where the scope carries a row for it, without both where it carries none,
  and `withdrawn`, `true` or `false` (`false` for `default`); no conflict
  token, no time and no count of a folder, which the administration surface
  answers ([Folders](#folders));
  `documents`, the live documents of the page, of every folder of the scope, each in the form of an entry
  of query -- `address`, `fields`, `conflict_token` and `next` (the read),
  without `omitted` -- with `fields` holding exactly `title`, `purpose` and `tags`; `remaining`,
  the number of live documents after this page, 0 on the last; and
  `next_cursor`, present exactly where `remaining` is above 0. What it leaves
  out: documents in the trash, which neither come into a page nor count in
  `remaining`; every other field of a document (`language`, `summary`, the
  version, the times, the existence, `creator` and `contributor`)
  and its sections, which a read shows;
  and any summary, language, time or count per folder, per tag or per
  person. The order is fixed, by folder and then by slug, ascending; whoever
  wants another order uses query. The next page is read with `after` set to
  `next_cursor`, with any page size. The cursor is opaque, versioned and not
  signed, a form of its own beside those of query, the outline and the
  edges: it carries the folder and the slug of the last document handed out
  and is bound to the tenant and the scope, and to neither the page size nor
  a conflict token. So a document laid down during a walk comes where it lies
  after the cursor, and no document comes twice. A text that is not of a
  cursor's form, or one of whose parts holds U+0000, is refused with
  `CURSOR_MALFORMED` naming `after`; a cursor of another
  scope or tenant, or of query, the outline, the full document or the edges,
  with `CURSOR_FOREIGN`, before the scope is looked at. The rest is counted
  in the database under the condition the page is read with, and never
  contradicts the cursor; a page is read with a fixed number of statements,
  whatever the number of its documents. A locked or archived scope is read
  as any other; a scope the caller does not see answers `NOT_FOUND`. Every
  other method on `/api/{scope}`, and every other colon verb there, answers
  `VERB_NOT_CARRIED` with `Allow: POST`; `/api/declaration:digest` and
  `/api/whoami:digest` answer `ADDRESS_MALFORMED`, since both names are
  reserved.
- **derive** stores machine-maintained fields of a document or a section:
  metadata a model derived from the text of the object. On REST it is
  `POST .../{document}:derive` or `POST .../{section}:derive` with
  `{"fields": {...}, "model": "...", "node": "...", "input_version": <n>}`
  in the body; on MCP the tool `documents_derive` takes `address` and the
  same members. `fields`, `model` and `input_version` are required, `node`
  is free; a conflict token and an idempotency key are no arguments of it
  (`ARGUMENT_UNKNOWN` on MCP and as a member of the body), and `If-Match` and
  `Idempotency-Key` are not read. The fields of this step are built in, on a
  document and a section alike: `summary`, a text of 1 to 1500 characters,
  the bound of the summary an edit writes; and `tag_suggestions`, a list of 1
  to 20 tokens in the form of a tag, kept once each and sorted by their
  bytes. A suggestion is a finding, not an attachment: the vocabulary of the
  scope is not read, a suggestion may name a token the scope does not
  declare (yet), and it takes effect only once a caller attaches it with
  `tag_attach`. A call sets one field or both; `null` deletes a field, and
  deleting one the object lacks writes nothing. An empty `fields`, any other
  member (`embedding` among them), a value of another type, an empty list or
  a token outside the form is refused with `ARGUMENT_MISSING`,
  `ARGUMENT_UNKNOWN` or `ARGUMENT_INVALID` naming `fields` or
  `fields.<name>`; `model` and `node` are texts of 1 to 200 characters, and
  `input_version` a whole number from 1, each else `ARGUMENT_INVALID`. A
  `summary`, `model` or `node` that holds U+0000 anywhere is refused with
  `ARGUMENT_INVALID` naming `fields.summary`, `model` or `node`, its message
  naming no position. All
  of this is decided before the scope is looked at.
  **Provenance.** Each field written records `written_by`, the subject of the
  caller, as `trashed_by` names it; `model` and `node` as sent; `witnessed`,
  always `false` in this edition -- the platform sees no call of a model and
  the caller states it --; `input_version` as sent; and `written_at`, the
  service's clock. `input_version` is the version of the object whose text
  the caller read: of the section for a section, of the document for a
  document. One above the version the object has now is refused with
  `ARGUMENT_INVALID` naming `input_version`; one below it is taken, and the
  field is stale at once.
  **Effect.** derive moves neither the version, nor `updated_at`, nor the
  conflict token of the object, and spends no idempotency key. A call that
  finds, for each field it names, the same value, model, node and
  input version writes nothing, `written_at` included; a new value, model,
  node or input version writes the field anew. The answer is `200` with the
  object as `include=meta` reads it, `derived` among its fields, with `ETag`.
  **Reading and staleness.** A read with `meta` or `body` shows `derived`, an
  object with one member per field the object carries, `summary` and
  `tag_suggestions`, each with `value`, `stale` and `provenance`
  (`written_by`, `model`, `node` where one was sent, `witnessed`,
  `written_at`, `input_version`); without a field there is no `derived`. A
  field is stale exactly where the version of its object differs from its
  `input_version`: a write of a section makes the fields of the section
  stale, an edit of a document those of the document. A changed section
  leaves the fields of its document as they are, since the input of a field
  of a document is the version of the document. The fields are read with
  `documents.content.read` and with a fixed number of statements, whatever
  their number. The authored `summary` of a document and its derived summary
  are two fields: neither writes the other. A read with `meta` or `body` and
  the answer of derive alone carry `derived`; every other answer -- those of
  the other writing calls, the outline, the full document, query, digest,
  the edges and the administration surface -- carries none. An object of
  query carries `derived_summary_state` instead where its selection names
  it, the state of the derived summary, which a filter of query takes too
  (see query).
  **Checks**, in the order of tag_attach: the form of the arguments; the
  scope's visibility (`NOT_FOUND`); the object, resolved as a read resolves
  it (`NOT_FOUND`; a former address passes); the permission
  (`SCOPE_READ_ONLY`); the lock of the scope (`SCOPE_LOCKED`); the object
  under its lock (`NOT_FOUND`, `ADDRESS_MOVED`); its state
  (`TRANSITION_REFUSED`: a document in the trash and every section of it, an
  archived or a protected section); then the input version
  (`ARGUMENT_INVALID`). An inactive or an expired section takes it. The
  emptying of the trash and the remove of a section take the fields with
  their object.
  **What this step leaves out:** the values of the machine-maintained fields
  a folder declares, which come with the check of the values of a document
  against its schema version, a later step; embeddings and a vector search; any
  generation by the service itself, which derives nothing on its own (the
  witnessed write is the generation adapter of the enterprise edition); a
  filter of query by the state of the tag suggestions, where query filters
  by the state of the summary alone; and the move of a suggestion into an
  attachment, which is `tag_attach`.

</details>

<details>
<summary><b>Other routes and the MCP protocol</b></summary>

- `GET /api/declaration` serves the declaration of the service.
- `GET /api/whoami` answers the caller's own view.
- `/q/health/live` and `/q/health/ready` serve health for the orchestrator.
- The MCP surface is JSON-RPC 2.0 at `POST /mcp`, protocol version
  `2025-06-18`, with the methods `initialize`, `ping`, `tools/list` and
  `tools/call`. A refused call is a tool result with `isError` carrying
  `{ reason, message, data }`. The `id` of a request is a string of at most
  255 characters or an integer within the range of a 64-bit signed integer;
  a request with any other `id` is answered with the JSON-RPC error
  `-32600` (invalid request) and the `id` `null`.

</details>

## Values of declared fields

A folder declares its fields as schema versions ([Folders](#folders)). A
document laid down in a folder with a schema version carries the version in
force at its creation (`schema_version` under `fields`) until a `raise` moves
it to a later one, and `create` and `edit` write the values of the fields
that version declares through the argument `values`, beside `fields`, and
`write` the values of the same fields on a section of the document: a JSON object from the name of a field to
its value, the value of a field marked `many` a JSON array. A document of
`default` or of a folder without a schema version carries no version and
takes no value: `values` there is the empty object or left out, and every
field it names is `ARGUMENT_UNKNOWN`.

```json
POST /api/handbook/reports
{
  "slug": "q4",
  "fields": {"title": "Q4", "purpose": "The report of the fourth quarter.", "language": "en"},
  "values": {
    "approved": true,
    "amount": 1250.50,
    "shares": [0.1, 0.2],
    "due": "2026-12-31",
    "reviewed_at": "2026-12-20T10:18:00+01:00",
    "standup": "09:30:00",
    "effort": "PT90M",
    "summary": "Revenue grew.",
    "labels": ["finance", "quarterly"],
    "status": "open",
    "predecessor": "documents://handbook/reports/q3",
    "token": "vault:prod/reporting.key"
  }
}
```

The answer, the read with `include=meta` and every later answer that shows
values carry them in their answer form under `fields.values`:
`"amount": 1250.50`, `"reviewed_at": "2026-12-20T09:18:00.000Z"`,
`"standup": "09:30:00.000"`, `"effort": "PT1H30M"`, the others as sent.

```json
PATCH /api/handbook/reports/q4   (If-Match: the conflict token)
{"values": {"labels": ["finance"], "token": null}}
```

writes `labels` as a whole, removes the value of `token` and leaves every
other field as it stands.

**The types**, from the wire, and as an answer carries them (DEC-0060 C1,
C7, C12, C13):

| Type | On the wire | In an answer |
|---|---|---|
| `boolean` | a JSON boolean | the same |
| `number` | a JSON number, read from its literal as an exact decimal, never through a binary floating point value, on REST and MCP alike; a number sent as a text is refused; its plain notation holds at most 4096 characters | a JSON number in plain notation with the scale it was sent with, never an exponent: `1.50` as `1.50`, `1e3` as `1000`, `2.5E-3` as `0.0025` |
| `date` | `YYYY-MM-DD`, a day of the calendar | the same |
| `datetime` | the date-time of RFC 3339, `T` and `Z` also in lower case, at most three digits of the fraction of a second, any offset; a second of 60 is refused; from `0001-01-01T00:00:00.000Z` to `9999-12-31T23:59:59.999Z` once converted to UTC | in UTC with three digits of the fraction: `2026-12-20T10:18:00+01:00` as `2026-12-20T09:18:00.000Z` |
| `time` | `HH:MM:SS` with at most three digits of the fraction, no offset, `00:00:00` to `23:59:59.999` | `HH:MM:SS.sss`: `12:00:00.5` as `12:00:00.500` |
| `duration` | `P[nD][T[nH][nM][n[.f]S]]`, at least one component, whole days, hours and minutes, at most three digits of a fraction on the seconds alone, no sign, no year, month or week; a day is 24 hours; each component at most 19 digits once its leading zeros are left out; at most 9223372036854775807 milliseconds | its normal form: days, then hours below 24, minutes below 60 and seconds below 60, a fraction only where it is not zero and without trailing zeros, every component of zero left out, `PT0S` for zero: `PT90M` as `PT1H30M`, `PT0.500S` as `PT0.5S` |
| `text` | a JSON string of at most 4096 characters, without U+0000 | as sent, never normalised |
| `choice` | a JSON string, a name of the values of the choice the schema version declares | the same |
| `ref` | a JSON string in the form of a platform address, the form a reference in a section body is held to; each element is an edge (origin `field`, see below) and is checked against the targets its field takes, and under `acyclic` against a ring over the edges of its field | the same, the address as sent |
| `secret_ref` | the name of a secret, 1 to 255 ASCII letters, digits and `. _ / : -`, never resolved | the same |

A field marked `many` takes a JSON array of values of its type and answers
it in its order; the empty array is a value of its own, answered as `[]`,
and a field never written is absent from `values`. The list of a `choice` or
a `ref` holds no value twice. The type catalogue of the build is the
community one; a field of another type, `record` and `versioned_ref` among
them, is refused on every write.

**Create and edit.** `create` sends every field the schema version declares
as `required`; a `required` field marked `many` holds at least one element.
`edit` writes each field it names as a whole and leaves the others as they
stand; a field it names with `null` loses its value; `required` is judged by
the state after the call. A field maintained by machine (`maintained:
machine`) is written by neither call. An edit is checked against the schema
version the document carries, never against the version in force of its
folder: a value the later version no longer allows is still taken, a field
only the later version declares is `ARGUMENT_UNKNOWN`. A value that changes
moves the version, `updated_at` and the conflict token of the document as a
change of its title does; values that stand move nothing. The value of a
field is a scalar or an array of scalars; at most 200 fields a call and 1000
elements a list. More fields are refused with `ARGUMENT_INVALID` naming
`values`; a longer list, an object, or an array holding an array or an object
with `ARGUMENT_INVALID` naming `values.<field>`, before the scope is looked
at, and before the tree under `values` is copied element by element or
written into the fingerprint of an idempotency key; the MCP adapter has by
then copied the outer object of the arguments flat, which takes the member
`values` over by reference and walks nothing below it. A body nested deeper than the
JSON reader of the service admits (1000 levels) is refused by the reader
itself as malformed: `PAYLOAD_MALFORMED` on REST, the JSON-RPC parse error
on MCP.

**The refusals.** The values of a call are checked as a whole before
anything is written, and a refusal refuses the whole call. It names the path
under `offenders` -- `values.<field>`, or `values.<field>.<position>` for one
element of a list, from 0 -- and carries no value, in the answer as in a log
line; a field the schema version does not declare is answered with the paths
it declares under `accepts` instead, the empty list for a document without a
schema version, and this refusal repeats the name that arrived nowhere. A
value refused for its shape, before the schema version is looked at (above),
is named by `values.<field>` with the name as it was sent, declared or not.
No new code: the shared table holds them.

| Case | Code |
|---|---|
| a field the schema version of the document does not declare, and every field on a document without a schema version; `accepts` names the fields it declares | `ARGUMENT_UNKNOWN` (400) |
| a `required` field without a value after the call, and a `required` field marked `many` sent as `[]` | `ARGUMENT_MISSING` (400) |
| a name outside the values of a `choice` | `VALUE_UNDECLARED` (422) |
| everything else: a value of another JSON type, a single value at a field marked `many` or an array at one that is not, a value outside its form or its bounds, a repeated value in the list of a `choice` or a `ref`, a field of a type the build does not carry, a field maintained by machine | `ARGUMENT_INVALID` (400) |

Where a call meets several, the first of `ARGUMENT_UNKNOWN`,
`ARGUMENT_MISSING`, `ARGUMENT_INVALID` and `VALUE_UNDECLARED` decides it, and
names every path refused with it, but for `ARGUMENT_UNKNOWN`, which names
what the version declares.

**Sections.** A section carries the fields of the schema version its
document carries, read under the lock of the document that a write takes
first, in its transaction: `write` takes `values` with the form, the rules,
the refusals, the codes, the paths and the bounds of an edit, on a section it
lays down as on one that stands. `required` binds the document alone: a
section is laid down and written without the required fields of its
document, a required field marked `many` takes `[]` on a section, and `null`
removes the value of any field of a section that stands. A field maintained
by machine is written by no call. A section of a document without a schema
version takes no field. A value that changes moves the version, `updated_at`
and the conflict token of the section as a changed body does, and leaves the
document untouched; values that stand move nothing; an idempotency key held
against a write holds its values, so the same key with other `values` is
`IDEMPOTENCY_KEY_REUSED`. A removed section and a document deleted by the
emptying of the trash take the values of their sections with them.

```json
PUT /api/handbook/reports/q4/risks   (If-Match: the conflict token of the section)
{"values": {"labels": ["finance", "risk"], "status": "open"}}
```

**Raise.** `raise` moves a document to the schema version in force of its
folder, as an explicit act: no other call changes the schema version of a
document, so a document laid down under version 1 keeps it while versions 2
and 3 are declared, its values are checked against version 1 on every edit
and every write of its sections, and a field a later version withdrew, or a
value of a choice it withdrew, stays readable on the document and on its
sections, in every read and in the export. A document laid down without a
schema version, in a folder that declares one since, is raised as any other.
The raise checks the whole stock of values after the act against the version
in force before anything is written: the values of the document -- those
that stand where the call does not name them, those it sends, `null`
removing one --, with its required fields, and the values that stand on
each of its sections, without them. A value that stands is checked in the
form an answer carries it; a field that becomes `many` keeps its value as a
list of one, and a list of one element stays where a field is no longer
`many`, while a list of any other length there is refused. Nothing is dropped
unasked: a value that stands of a field the version in force does not
declare refuses the raise, on the document until the call removes it with
`null` in `values`, on a section until a write removes it there.

| Case | Code | Path under `offenders` |
|---|---|---|
| a value that stands of a field the version in force withdrew | `ARGUMENT_UNKNOWN` (400), `accepts` naming what the version declares | `values.<field>`, `sections.<section>.values.<field>` |
| a required field of the version in force without a value after the act, and a required field marked `many` holding `[]` on the document | `ARGUMENT_MISSING` (400) | `values.<field>` |
| a value of a choice the version in force withdrew | `VALUE_UNDECLARED` (422) | `values.<field>`, `sections.<section>.values.<field>`, with `.<position>` for an element of a list |
| every other value that does not hold, a list of two at a field no longer `many` among them | `ARGUMENT_INVALID` (400) | as above |

A member of `values` the call sends that no version declares is answered as
on an edit, with `accepts` alone; the bounds of 200 fields and 1000 elements
hold for what the call sends. The act deletes the values it replaces or
removes, sets the schema version of the document, raises its version by one,
moves `updated_at` and the token, and lays down the values it sends, in this
order, in one transaction under the lock of the document; the database holds
every value to the version its owner carries at the insert and every value
that stands to the new version at the update (`backend/docs/schema.md`).

**Stored, and the canonical form.** Each element is stored as text in the
form the service stores it (`backend/docs/schema.md`), the values of a
document in two relations, and the database itself holds that a value
belongs to a field the schema version of its document declares, for a
section the version of its document. The service
holds the canonical form of a value (DEC-0060 C6, RFC 8785) as a function for
the checksum of a later audit line; no answer and no export carries it, and
`backend/src/test/resources/contract/canonical-forms.md` proves it byte for
byte. The type check, a read filter every read of the values of a document
with a schema version and of its sections passes, and an additional storage
every create, edit, raise or write that changes a value reaches, the section
named where a section owns the values, are parts an edition replaces at
build time; the community edition checks its catalogue, passes every value
and stores nothing beside the two relations.

**Filtered by.** The filter of `query` takes the values of declared fields
as `values/<field>` and, on a section, `document/values/<field>`, each by its
type (see query); `expand` and the export do not filter by them.

**The edges of `ref` fields.** Every element of a value of a field of type
`ref` -- of a field marked `many`, every element of the list -- is an edge
of the edge table, beside the edges of the prose: origin `field`, the field
definition of its field, source the document or the section that carries the
value, the scope of the source, the target as sent, and the state computed
as for an edge of the prose -- `resolved` where a live object stands at the
address now, `unresolved` where none does, `cross-service-unchecked` for an
address of another service, which is never resolved. A create, an edit, a
write and a raise that write the value of a field of type `ref`, `null` and
the empty list included, replace the edges of exactly that field of exactly
that owner as a set, in the transaction of the value; a value written as it
stands changes no edge. A write of the body of a section replaces the edges
of its prose alone, and a write of a value the edges of its field alone. A
raise lays no edge down for a value that stands. The trash, its emptying and
the removal of a section take the edges of the fields as they take those of
the prose. `include=refs` and `expand` read them with `field` and, on an
incoming edge of a paired field, `inverse` (see read with `refs`); the
inverse is a name of the read, nothing is written at the target, and no
member of the inverse stands under the `values` of the target.

Before anything is written, and after the type check, each element is
checked in this order, the first breach in the order of the elements and
fields deciding the call:

1. **Scope**: an address of another scope of this service is
   `REFERENCE_UNRESOLVED`, decided from the address alone, whether or not
   something stands there and whether or not the caller sees that scope;
   the other scope is never read.
2. **Another service**: an address of another service is admitted only at a
   field whose schema version names no target folder and no resolution
   obligation and whose definition holds neither a pairing nor `acyclic`
   (`acyclic` from the schema version its definition records it for: an
   owner that carries an earlier version is not bound by it); at any other
   it is `REFERENCE_UNRESOLVED`.
3. **Target folders**: where the schema version of the owner names target
   folders for the field, the folder of the target must be one of them,
   compared by the identity of the folders with the selectors they carry
   now; where a redirect at the address leads to an object, the folder of
   its current address counts. Else `REFERENCE_UNRESOLVED`.
4. **Self-reference**: an address that names the owner itself, directly or
   through a redirect (one hop), is `RELATION_CYCLE` (409), at every field
   of type `ref`, with `acyclic` or without; on a create, the address of the
   new document is the owner's; this refusal carries no `addresses`. A
   document that names one of its sections,
   and a section that names its document or another section of it, is no
   self-reference.
5. **Resolution obligation**: where the schema version of the owner carries
   it for the field, a live document, or a live section of a live document,
   must stand at the address or at the current address of its redirect,
   else `REFERENCE_UNRESOLVED`; without it, a target where nothing stands is
   taken and stored `unresolved`.
6. **Cycle**: where `acyclic` binds the owner, an element whose target is an
   address of the scope at which an object stands, directly or at the
   current address of its redirect, live or in the trash, is
   `RELATION_CYCLE` (409) where that object leads back to the owner over
   the edges of the same field: the element would close a ring.

The cycle check follows one graph: the edges of origin `field` of one field
definition in the scope of the owner, forward only (the inverse is a query,
not an edge); the edges of the prose, of other fields and of other scopes
never belong to it. It holds the edges of every source of the field, under
whatever schema version its document stands and in the trash as well, since
a restore from the trash writes no value and is not checked; only the
emptying of the trash and the removal of a section take edges away. The
target of an edge is resolved at the check, not from its stored state: the
object that stands at its address now, or at the current address of its
redirect (one hop), live or in the trash; an edge at whose address nothing
stands leads nowhere, and on a create every edge to the new address leads
to the new document. The edges a call lays down for an owner take the place
of the edges of that field that stand on it, for every owner the call
writes, so that a ring between a document and its section -- two objects, a
ring of two -- is found on a raise too. A raise applies the check to the
values that stand on the document and on its sections against the version
in force: where that version adds `acyclic`, a ring among the values of this
one document is refused; no other document is read as a starting point. The
refusal names the path of the element under `offenders` and, under
`addresses`, the complete addresses of the objects of the ring in the order
of the way: the owner, the target of the element, then each object the next
edge leads to, up to the last, whose edge leads to the owner, each once and
with its address now. Of several rings it names one with the fewest steps,
and of those the first a search in breadth meets, which takes the edges of
each object in the order of the paths they lead to. The message names no
address. Whether an element closes a ring is decided for all elements of a
call from the strongly connected components of the graph of each field,
computed once in time linear in the objects and edges read; the shortest
ring is searched for the first element in breach alone. Objects are found by
the hash of their path: the work is linear where a lookup costs a constant,
and at most a factor logarithmic in the number of objects higher where the
hashes of many paths collide. The search marks
each object it meets once, so that it ends on every stock, and a ring that
does not lead to the owner refuses nothing.
The service checks at the write and refuses a ring a write would close; it
does not guarantee that the edges of a field hold no ring: the check takes no lock and serialises
nothing, so two writes on the same field at the same moment can close a
ring that neither sees, which the read path then shows (see query,
`expand`, each object once per relation).

The refusal names the path of the element under `offenders`,
`values.<field>`, or `values.<field>.<position>` for an element of a list
(on a raise also `sections.<section>.values.<field>...`), as the type check
names it, and never the address sent, in a log line, nor, but for the
objects of a ring under `addresses`, in the answer; nothing is written. A
value of the wrong form stays `ARGUMENT_INVALID`. The checks read objects of
the scope of the owner alone, every statement bound to the tenant and the
scope, with statements whose number depends on what the elements name and
not on how many they are, how many owners the call writes or how long a way
of the cycle check runs, never one per element or per step, and none where
the call writes no element of a field of type `ref`; each statement binds
its sets of addresses as array parameters, so that a call within the bounds
of the service never names more parameters than PostgreSQL binds in one
statement. The rows of the values, of their elements and of the edges are
written in JDBC batches of at most 500 rows each, so that up to 500 rows of
a table take one batch and more rows more than one; a value of ten elements
takes the statements a value of one does, as measured. A field
written as `null` lays down no value row, no
element row and no edge; a field written as the empty list lays down one
value row without element rows, the empty list being a value of its own,
and no edge. A raise applies them to every value
of the document
and of its sections after the act, against the version in force. Target
folders and the resolution obligation hold by the schema version of the
owner, the pairing and `acyclic` by the field definition, `acyclic` from the
version it records: on an owner of that version or a later one.

**Not yet.** A sort of `query` by values and a way to write a field
maintained by machine come with later steps.

## The administration surface

Three calls change the lifecycle the other way round, a fourth uploads an
attachment, two more list the attachments no section names and erase one of
them, and the last five start the export of a scope, list its export jobs,
read one, fetch an object of its archive and delete it with its archive;
five more create, read, withdraw, restore and declare the folders of a scope
([Folders](#folders)). None of them is a verb: they are not in the declaration and not in
`tools/list`, and no answer or refusal names one under `next` but one,
`export_read`: the refusal `EXPORT_RUNNING` of a start, a fetch and a
deletion names the read of the job that waits or runs ([Export](#export)). They stand under `/api/{scope}/admin`, on REST
alone; the MCP surface never reaches them.

| Call | REST | Permission |
|---|---|---|
| restore | `POST /api/{scope}/admin/{folder}/{document}:restore` | `documents.document.restore` |
| unprotect | `POST /api/{scope}/admin/{folder}/{document}/{section}:unprotect` | `documents.section.unprotect` |
| empty | `POST /api/{scope}/admin/trash:empty` | `documents.trash.empty` |
| upload | `POST /api/{scope}/admin/attachments` | `documents.attachment.upload` |
| unreferenced | `GET /api/{scope}/admin/attachments:unreferenced` | `documents.attachment.erase` |
| erase | `POST /api/{scope}/admin/attachments/{kind}/{sha256}:erase` | `documents.attachment.erase` |
| export | `POST /api/{scope}/admin/exports` | `documents.scope.export` |
| export_list | `GET /api/{scope}/admin/exports` | `documents.scope.export` |
| export_read | `GET /api/{scope}/admin/exports/{job}` | `documents.scope.export` |
| export_fetch | `GET /api/{scope}/admin/exports/{job}/{file}` | `documents.scope.export` |
| export_delete | `DELETE /api/{scope}/admin/exports/{job}` | `documents.scope.export` |
| folder_create | `POST /api/{scope}/admin/folders` | `documents.folder.create` |
| folder_read | `GET /api/{scope}/admin/folders/{folder}` | `documents.content.read` |
| folder_withdraw | `POST /api/{scope}/admin/{folder}:withdraw` | `documents.folder.withdraw` |
| folder_restore | `POST /api/{scope}/admin/{folder}:restore` | `documents.folder.restore` |
| folder_declare | `POST /api/{scope}/admin/{folder}:declare` | `documents.folder.declare` |

**Who may call restore, unprotect, empty, unreferenced, erase, export, export_list, export_read, export_fetch, export_delete, folder_create, folder_withdraw, folder_restore and folder_declare.** A person acting directly, and nobody else: the call
must come from the console's client, without a delegated identity. The
service reads both facts from the verified token: the claim `azp` must equal
`DOCUMENTS_CONSOLE_CLIENT_ID`, and the name `act` must be absent from the
claims of the token, whatever value it would hold, `null` included; the
content of `act` is never read, used, stored or logged. Every other call -- a token
with `act`, a token of another client, a token without `azp` -- is refused
with `ACTOR_DELEGATED` (403), whatever roles it carries, and nothing is
written. The permission is decided first: a reader is refused with
`SCOPE_READ_ONLY` before the reserved path is looked at. The verbs of the
content surface do not read either claim and work for every client as before.
The console asks for a fresh authentication with the person present before
it makes one of these calls; this service does not check the freshness of the
authentication.

The upload is no call of this reserved path: it is a write like the verbs of
the content surface, and a delegated call is admitted
([Attachments](#attachments)). The query of the unreferenced attachments and
the erasure are of the class destroy, under `documents.attachment.erase`, and
both take the reserved path, the query too, though it only reads
([Unreferenced objects](#unreferenced-objects), [Erasure](#erasure)). The
start of an export, the listing of the export jobs, the read of one, the
fetch of an object of its archive and its deletion are of the class export,
under `documents.scope.export`, and all five take the reserved path, the
listing, the read and the fetch too ([Export](#export)). The creation, the
withdrawal, the restore and the declaration of a folder are of the classes
administer and restore and take the reserved path; the read of a folder is a read under
`documents.content.read` and, like the upload, admits every client
([Folders](#folders)).

**The order of the checks of restore, unprotect and empty.** The challenge to a call without a token, the
header `Kumbuka-Surface`, the route, the form of the arguments; a scope the
caller does not see (`NOT_FOUND`); for restore and unprotect the object,
resolved as a read resolves it (an absent one is `NOT_FOUND`); the
permission (`SCOPE_READ_ONLY`); the reserved path (`ACTOR_DELEGATED`); the
lock of the scope (`SCOPE_LOCKED`); the conflict token (`CONFLICT_TOKEN_MISSING`)
and the idempotency key; the object under its lock (`NOT_FOUND`,
`ADDRESS_MOVED`); its state (`TRANSITION_REFUSED`); the token
(`CONFLICT_TOKEN_STALE`). Every other method or colon verb on the path of one
of the calls a colon segment carries, `GET`, `PUT`, `PATCH` and `DELETE`
on the path of the upload, `PUT`, `PATCH` and `DELETE` on `exports`, `POST`,
`PUT` and `PATCH` on `exports/{job}`, and `POST`, `PUT`, `PATCH` and `DELETE`
on `exports/{job}/{file}`, are refused with `VERB_NOT_CARRIED` and `Allow`
naming the methods the path carries -- `GET` on `attachments:...`,
`GET, POST` on `exports`, `GET, DELETE` on `exports/{job}`, `GET` on
`exports/{job}/{file}`, `POST` on every other --; every other path under
`/api/{scope}/admin` is `NOT_FOUND`. `HEAD` and `OPTIONS` are carried by no
path under `/api/{scope}/admin` and are answered the same way, on a path of
the export `VERB_NOT_CARRIED` with the `Allow` of the path: a `HEAD` never
reaches the `GET` of a path, so a `HEAD` on the path of a fetch opens no
object in the store (a `HEAD` answer carries no body, so its code is the
same as that of the `OPTIONS`). A
query parameter, and a member of the body a call does not take, is refused
with `ARGUMENT_UNKNOWN`. The segment `attachments` is no reserved folder: a
document of a folder of that name is restored at
`attachments/{document}:restore` and its sections unprotected at
`attachments/{document}/{section}:unprotect`; on a path of three segments
the colon segment alone decides, and only `:erase` makes it an erasure. The
segment `exports` is no reserved folder either: `exports/{document}:restore`
and `exports/{document}/{section}:unprotect` are a restore and an unprotect,
only a path of two segments without a colon, `exports/{job}`, is the path of
an export job, and only a path of three segments without a colon,
`exports/{job}/{file}`, the path of an object of its archive. Nor is the
segment `folders`: only the path `folders` itself is the creation of a
folder and only a path of two segments without a colon, `folders/{folder}`,
the read of one, and `folders/{document}:restore` and
`folders/{document}/{section}:unprotect` are a restore and an unprotect. A
path of one segment with a colon is a folder and its colon segment:
`{folder}:withdraw`, `{folder}:restore` and `{folder}:declare` for every folder, `attachments`,
`exports` and `folders` among them; another colon segment on it is refused
with `VERB_NOT_CARRIED` and `Allow: POST`, but for `trash:...` (the
emptying) and another colon segment on `attachments` (the query of the
unreferenced attachments). `GET`, `PUT`, `PATCH`, `DELETE`, `HEAD` and
`OPTIONS` on `folders` answer `Allow: POST`, every method but `GET` on
`folders/{folder}` `Allow: GET`, and every method but `POST` on
`{folder}:withdraw`, `{folder}:restore` and `{folder}:declare` `Allow: POST`.

- **restore** takes the document's conflict token in `If-Match`, an optional
  `Idempotency-Key`, and no member in the body. The document's `existence`
  becomes `live`, and `trashed_by` and `trashed_at` are gone; `updated_at`
  and the token move, the version does not. Its folder, its slug and its
  address stay, and no row of its sections, edges, attachment references or
  of the redirects changes. Query lists it again, and its edges are among the
  incoming edges of their targets again. A live document is refused with
  `TRANSITION_REFUSED`. Whether its folder is still declared is not asked. A
  repeated key answers the document as it stands. The answer is the document
  as `include=meta` reads it, with `ETag`.
- **unprotect** takes the section's conflict token in `If-Match`, an optional
  `Idempotency-Key`, and no member in the body. It lifts `protected`, moves
  `updated_at` and the token and not the version; a section that is not
  protected stays as it is and is answered so. An archived section is
  admitted; a section of a document in the trash is refused with
  `TRANSITION_REFUSED`. The answer is the section as `include=meta` reads it,
  with `ETag`.
- **empty** takes `{"addresses": [...]}`: 1 to 200 complete addresses of
  documents of the scope in the path, each once, and nothing else. Missing
  or empty, it is refused with `ARGUMENT_MISSING`; more than 200, an address
  twice, the address of a section, an address of another scope or a member
  that is no text with `ARGUMENT_INVALID`; an address outside the grammar
  with `ADDRESS_MALFORMED`; each names `addresses`, never the address. These
  are decided before the scope is looked at. A conflict token in `If-Match`
  and an `Idempotency-Key` sent along are not read; there is no reason to
  give and no emptying without a list. The call is atomic: all documents of
  the list are locked in one fixed order and checked before any is deleted;
  where one does not stand (`NOT_FOUND`), is a former address
  (`ADDRESS_MOVED`) or is live (`TRANSITION_REFUSED`), none is deleted, and
  the refusal names no address. Each document is deleted with its sections,
  tag attachments, machine-maintained fields, edges and attachment
  references; the redirects stay, the
  objects of the attachment store are not touched -- an object no section
  names any more is listed by unreferenced and erased by erase --, and no
  tombstone and no record is kept. Its address is free for a create afterwards, and an edge
  that names it reads `unresolved`. A document moved into the trash after the
  list was drawn up is deleted only where the list names it, and a repeated
  emptying is `NOT_FOUND`. The answer is `{"addresses": [...]}`, the deleted
  addresses in the order of the call. The database holds the same bounds:
  besides the tenant policy, a restrictive policy binds a `DELETE` of the
  runtime role to the scopes the bound subject sees, so not even a direct
  `DELETE` reaches a document of another tenant or of a scope the caller
  does not see.

## Folders

A scope has the folder `default` as a constant of the service, without a row
of its own; every further folder is a selector the scope declares, with a
title and a purpose. A folder is never laid down by a create: a create in a
folder the scope has not declared is refused with `SELECTOR_UNDECLARED`. A
folder is withdrawn and restored, and never deleted; the runtime role holds no
`DELETE` on its table. `default`, `trash` and `admin` are reserved: `default`
is never created, withdrawn, restored or declared and takes no schema, and
`trash` and `admin` are never a folder.

A folder declares its fields with `folder_declare`: each accepted declaration
whose fields differ from the schema version in force, and always the first,
lays down the next schema version of the folder, numbered 1, 2, 3 per folder,
and no schema version is ever removed. A field is a stable field definition
of its folder -- its name, its type and its fixed modifiers -- with one
membership per schema version that declares it. What a name keeps for good:
its type, its pairing (the name of its inverse, or none, fixed when the name
is declared for the first time, never added, changed or removed later), and
`acyclic` once it is added (it may be added in a later version and holds from
that version, with no look at the documents; it is never removed, also not by
leaving the field out and declaring it again under its name). What changes
freely from version to version: `required`, `many`, the description,
`maintained`, the values of a choice, the target folders and the resolution
obligation. What the modifiers do when a value is written: each element of
a `ref` field is an edge; the target folders and the resolution obligation
of the schema version the document carries decide which targets the field
takes, a pairing or `acyclic` binds its targets to this service, a pairing
names the inverse that `include=refs` and `expand` show on the incoming
edge, no target may be the owner of the value itself, and under `acyclic`
no target may lead back to the owner over the edges of the field, which the
service checks at the write ([Values of declared
fields](#values-of-declared-fields), "The edges of `ref` fields"). A field
the declaration leaves out is withdrawn in the new
version; its definition and earlier memberships stay, and declaring its name
again with its type takes the same definition again. To change what a name
keeps, leave the field out and declare a successor under another name, in
one call. The title, the purpose and the selector are properties of the
folder, not of a schema version: changing them lays down no version. A
document laid down in a folder with a schema version carries the version in
force then, and its values are checked against that version for as long as
it stands; a later declaration changes the version of no document. `raise`
moves a document to the version in force of its folder, as an explicit act
under its conflict token, once every value of the document and of its
sections holds under that version
([Values of declared fields](#values-of-declared-fields)).

What a withdrawn folder still takes: everything but a new document. A create
in it is refused with `SELECTOR_WITHDRAWN` (422), before the permission; read,
query, edit, raise, write, remove, curate, protect, trash, tag_attach,
tag_detach, derive, restore, unprotect and export work on its documents and
their sections as they do in `default` -- raise moves a document of it to the
version in force of the folder, deliberately, since a withdrawn folder keeps
its documents readable and writable --, and digest names it with
`withdrawn: true`. Once it is
restored it takes new documents again. A create and a withdrawal of one folder
wait for each other on the row of the folder: once a withdrawal has
committed, no document arises in that folder any more.

The five calls are those of the administration surface
([The administration surface](#the-administration-surface)): on REST alone,
in no declaration and no tool list, never named under `next`. The creation,
the withdrawal, the restore and the declaration take the reserved path (a
call from the console without a delegated identity, else `ACTOR_DELEGATED`);
the read admits every client. The order of their checks is that of a
restore: the challenge to a call without a token, the header
`Kumbuka-Surface`, the route, the form of the path, the body and the headers
(for a declaration with its types and its modifiers); a scope the caller
does not see (`NOT_FOUND`); for a withdrawal, a restore and a declaration the
folder, a folder the scope has not declared being `NOT_FOUND`; the
permission (`SCOPE_READ_ONLY`); the reserved path (`ACTOR_DELEGATED`); a
locked or archived scope (`SCOPE_LOCKED`; a read reads there); then the rules
of the folder. Each answer is the folder: `folder`, `title`, `purpose`,
`withdrawn`, `created_at` and `updated_at`, and, where the folder has a schema
version, `schema_version` (the number in force), `meta_schema_version` (the
version of the meta-schema it was checked against) and `fields` (its fields
in the form of the body of folder_declare, the target folders by the
selectors they carry when read, and `acyclic_from` where `acyclic` holds),
its conflict token in `ETag`; `default` answers `folder` and `withdrawn`
alone, without `ETag`. Each creation that lays a folder down, each
withdrawal, each restore and each declaration that changes something runs in
a transaction of its own and, only once that has committed, writes one
attributable log line: the call, the technical address of the folder
(`folder/<id>`), for a declaration the number of the schema version in force
(`schema_version/<n>`), the acting subject of the verified token, the
scope's id and `committed`, the time from the log format; never the
selector, title, purpose, a field name, a description, a value of a choice,
idempotency key, conflict token or a request id the caller sent. A change
that rolled back writes none.

In the database, the runtime role inserts a folder row, updates only its
`withdrawn`, `conflict_token`, `updated_at`, `first_document_at`, `selector`,
`title` and `purpose`, and deletes none; a restrictive policy keeps every
update to rows of scopes the bound subject sees. Of the five relations of the
schema versions -- `schema_version`, `field_definition`,
`schema_version_field`, `schema_choice_value`, `schema_target_folder` -- it
reads and inserts, deletes nothing, and updates only
`field_definition.acyclic_from_version`, which a trigger lets be set once and
never changed or emptied; another trigger admits a membership, a value and a
target folder only in the transaction that lays down their schema version, so
a version is closed once it has committed
([backend/docs/schema.md](backend/docs/schema.md)).

- **folder_create** creates a folder without a schema version. It takes
  `{"selector", "title", "purpose"}`, all three; a
  further member with a value is `ARGUMENT_UNKNOWN` (one of `null` is an
  absent member and is not read), an absent member or one of `null`
  `ARGUMENT_MISSING`. The selector follows the grammar of a folder -- a
  lower-case letter, then lower-case letters, digits, hyphens and
  underscores, at most 63 characters -- and is neither `admin` nor `trash`,
  else `ARGUMENT_INVALID` naming `selector`; the title holds 1 to 200
  characters and the purpose 1 to 1500, as a document's, neither of them
  blank nor holding U+0000, else `ARGUMENT_INVALID` naming the member. `default`, and a selector the scope
  already declares, withdrawn or not, are refused with `ADDRESS_OCCUPIED`,
  without `next`: a collision is refused, never resolved. Of two
  creations of one selector at the same moment one lays the folder down
  and the other is `ADDRESS_OCCUPIED`. An optional `Idempotency-Key` answers
  a repeat with the folder its first call created, as it now stands, and
  lays nothing down; the same key with other arguments is
  `IDEMPOTENCY_KEY_REUSED`. It answers `201` with
  `Location` on the read of the folder.

  ```bash
  curl -X POST https://documents.example/api/handbook/admin/folders \
    -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
    -d '{"selector":"reports","title":"Reports","purpose":"The monthly reports of the team."}'
  ```
- **folder_read** takes no argument (`ARGUMENT_UNKNOWN`) and answers `200`
  with the folder as it stands, withdrawn or not. A folder the scope has not
  declared is `NOT_FOUND`.

  ```bash
  curl https://documents.example/api/handbook/admin/folders/reports -H "Authorization: Bearer $TOKEN"
  ```
- **folder_withdraw** and **folder_restore** take the folder's conflict token
  in `If-Match` and an empty body (a member with a value is
  `ARGUMENT_UNKNOWN`); an `Idempotency-Key` sent along is not read. A missing
  token is `CONFLICT_TOKEN_MISSING`, a stale one `CONFLICT_TOKEN_STALE` with
  the folder as it stands (`address`, `conflict_token`, `fields`, `service`);
  the token is compared and the row written under the lock of the row.
  `default` is `TRANSITION_REFUSED`, as are the withdrawal of a withdrawn
  folder and the restore of an open one. Each moves `updated_at` and the
  token; the selector, the title, the purpose, the time of the first
  document and the schema versions stay. Each answers `200` with the folder
  and its new `ETag`.

  ```bash
  curl -X POST https://documents.example/api/handbook/admin/reports:withdraw \
    -H "Authorization: Bearer $TOKEN" -H 'If-Match: "2026-12-27T08:00:00.123456Z"'
  curl -X POST https://documents.example/api/handbook/admin/reports:restore \
    -H "Authorization: Bearer $TOKEN" -H 'If-Match: "2026-12-27T08:05:00.654321Z"'
  ```
- **folder_declare** takes the folder's conflict token in `If-Match` and the
  whole intended declaration of the folder as its body: `{"title",
  "purpose", "fields"}`, all three, and `"selector"`, optional, a new
  selector; a further member with a value is `ARGUMENT_UNKNOWN`, an absent
  required member `ARGUMENT_MISSING`; an `Idempotency-Key` sent along is not
  read. `fields` is an object from the field name (`[a-z][a-z0-9_]{0,62}`) to
  the field, at most 200 fields. A field takes `type`, required; `many` and
  `required`, booleans, false where absent; `description`, 1 to 1500
  characters, not blank; `maintained`, `caller` (the default) or `machine`; at a
  `choice`, `choices`, required: 1 to 200 values `{"name", "description"?}`,
  each name 1 to 200 characters without a control character and without a
  leading or trailing blank, once per field; at a `ref`, `target`, up to 50
  selectors of declared folders of the scope, `default` among them, each
  once, empty or absent for no target restriction, `inverse`, the field name
  of the paired inverse, `acyclic` and `resolution` (the resolution
  obligation), booleans. A member at a type that does not take it is
  `ARGUMENT_UNKNOWN`, naming under `accepts` the paths of the members the
  type takes. The title and the purpose take the bounds of folder_create.
  The refusals that name a path never name a value the caller sent:
  `ARGUMENT_MISSING`, `ARGUMENT_INVALID`, `VALUE_UNDECLARED`, `VALUE_WITHDRAWN`
  and `DECLARATION_CONFLICT` name the path of what they refuse under `offenders`
  (`fields.status.choices`, `fields.status.choices[1].name`; a field name
  outside its form as `fields`); `ARGUMENT_UNKNOWN` names under `accepts`
  what the place takes -- the members of the body, or the paths of the
  members the field or the choice value takes. The other refusals of the call
  name no path (`CONFLICT_TOKEN_STALE` names the folder as it stands).

  The checks run in this order, each complete before the next: (a) the form
  above; (b) the types against the catalogue of the build -- in this edition
  `boolean`, `number`, `date`, `datetime`, `time`, `duration`, `text`,
  `choice`, `ref` and `secret_ref`; every other name, `record`,
  `versioned_ref` and `integer` among them, is `ARGUMENT_INVALID` naming
  `fields.<name>.type`; (c) the modifiers against the compatibility rules of
  the meta-schema, `backend/src/main/resources/meta-schema.json` (version 1):
  `versioned_ref` and a pairing exclude each other, a pairing needs a target
  restriction, `versioned_ref` needs the resolution obligation, `acyclic`, a
  pairing and the resolution obligation need targets within this service (a
  target restriction names folders of the own scope alone and satisfies it;
  `acyclic` and the resolution obligation without one are admitted, and
  whether a target lies outside this service is decided when a value is
  written),
  `maintained: machine` is excluded at `ref` and `versioned_ref` and excludes
  `required`, and no field takes the name of a field the service sets
  (`title`, `purpose`, `language`, `summary`, `order`, `existence`,
  `trashed_by`, `trashed_at`, `version`, `created_at`, `updated_at`,
  `creator`, `contributor`, `tags`, `derived`, `derived_summary_state`,
  `folder`, `slug`), each `ARGUMENT_INVALID` naming both sides of the
  conflict, a reserved name by the path of its field; these three
  are decided before the scope is looked at. Then the scope, the folder, the
  permission, the reserved path and the lock of the scope as above;
  `default` and a withdrawn folder are `TRANSITION_REFUSED` (restore it
  first); a missing token is `CONFLICT_TOKEN_MISSING`, a stale one
  `CONFLICT_TOKEN_STALE` with the folder as it stands, the number of its
  schema version in force among its `fields`; the token is compared and the
  folder written under the lock of its row, and the declarations of one
  scope wait for each other; once both locks are held, the declaration reads
  the state of the scope again (`SCOPE_LOCKED` where it was locked or
  archived while the call waited) and resolves its target folders by their
  selectors as they stand then. The checks of the target folders, the
  inverses and the invariants read only what the names and the target
  folders of the declaration concern, never the whole history of the scope;
  the comparison with the version in force reads that one version. Then a new selector: the same as the folder's
  changes nothing; another one only while no document was ever laid down
  under the folder, else `DECLARATION_CONFLICT` naming `selector`, even where
  the folder is empty again; `default` and a selector the scope carries,
  withdrawn or not, are `ADDRESS_OCCUPIED`, and of two renames onto one
  selector at the same moment one succeeds. Then (d) each target folder,
  named by the selectors as they stand after the rename, is a declared folder
  of the scope (`VALUE_UNDECLARED`, also for a folder of another scope) and
  not withdrawn (`VALUE_WITHDRAWN`), each naming `fields.<name>.target[<i>]`;
  (e) the name of each inverse is free in each target folder: no name of a
  field the folder ever declared there, no inverse another field of the scope
  pointed into that folder in any schema version or points into it in this
  declaration, no field the service sets, and, for a target that is the
  folder itself, no field name of this declaration; and a name the folder
  declares for the first time is no inverse another field pointed into it;
  (f) a name keeps its type, its pairing and `acyclic` once added. A breach
  of (e) or (f) is `DECLARATION_CONFLICT` (409) naming the paths; it does not
  yet name the folder and the version that fixed the property, since the
  shared list of the members of `data` carries no member for it.

  A declaration that changes nothing writes nothing and keeps the token; one
  that changes something moves `updated_at` and the token, and lays down the
  next schema version where the fields differ. Two declarations under one
  token at the same moment: one succeeds, the other is
  `CONFLICT_TOKEN_STALE` with the version in force. A target folder is stored
  as the identity of its folder, so a declaration that points to a folder
  renamed later names its new selector. It answers `200` with the folder as
  folder_read answers it, and its new `ETag`.

  ```bash
  curl -X POST https://documents.example/api/handbook/admin/reports:declare \
    -H "Authorization: Bearer $TOKEN" -H 'If-Match: "2026-12-27T08:10:00.123456Z"' \
    -H "Content-Type: application/json" \
    -d '{"title":"Reports","purpose":"The monthly reports of the team.",
         "fields":{"status":{"type":"choice","required":true,
                             "choices":[{"name":"draft"},{"name":"final"}]},
                   "owner":{"type":"ref","target":["people"],"inverse":"reports_owned"}}}'
  ```

## Attachments

Images and files a section shows lie in an S3-compatible attachment store
(SeaweedFS), which the service reaches through the S3 API alone, path-style,
with the AWS SDK for Java v2 and one identity (`DOCUMENTS_STORE_*`, see
[Configuration](#configuration)). The store is a sink beside the documents,
not a second store of content: every scope has one bucket, named after the
internal identity of the scope and never after its name, `scope-<uuid>`, and
an object lies there under its kind and its SHA-256, `image/<sha256>` or
`file/<sha256>`. The metadata of an object stand on the object alone -- its
`Content-Type`, and as user metadata `file-name` (the original file name,
percent-encoded UTF-8), `size`, `uploaded-by` (the subject of the uploading
call, percent-encoded) and `uploaded-at` (an ISO 8601 instant in UTC); the
service keeps no table of attachments. A section names an object by its path,
`/attachments/<scope>/<image or file>/<sha256>[/<file-name>]` (see write),
and the reference index `attachment_reference` holds which section names
which object. The store is no part of the readiness of the service:
`/q/health/ready` does not ask it, and a store that cannot be reached fails
the four routes below alone, with `UNEXPECTED_FAILURE` and its reference,
and the run of an export, whose job fails with `UNEXPECTED_FAILURE`
([Export](#export)); the answer names nothing of the object, the store or its
identity, and the service's log line of the failure names the classes of its
causes alone.

The service asks the store with `HEAD` whether the bucket of a scope stands
and lays it down only where it is absent. Where the bucket stands, the one
identity needs to read, write and list it and no administration right; that
is the target of operation (REA-0001 S11), and an integration test writes
through an identity without `Admin` into a bucket that stands. Only laying a
bucket down by the service needs more: SeaweedFS lays a bucket down only for
an identity that holds `Admin` over it, which the integration tests grant
limited to `scope-*` (measured against SeaweedFS 4.58, the version they pin).
Whether a deployment lays the buckets down beforehand or grants that limited
right is decided by the rollout, not by this repository. SeaweedFS keeps every bucket as a collection of
volumes of its own and grows several volumes for each new one, so the store
needs volume slots for the number of scopes that hold attachments; where none
is left, the first write into a new bucket fails (`UNEXPECTED_FAILURE`).

### Upload

`POST /api/{scope}/admin/attachments` on the administration surface, under
`documents.attachment.upload`, a write: a delegated call is admitted. The
body is the bytes of the object.

- **`Content-Type`** is required, once: a media type `type/subtype` of
  tokens, with parameters `name=value` of tokens or quoted strings, at most
  255 characters; type and subtype are kept in lower case, the parameters as
  sent. Anything else is `HEADER_INVALID`.
- **`Content-Disposition`** is optional: `attachment`, alone or with one
  parameter `filename` (RFC 6266), quoted or a token; in a quoted name a
  backslash followed by a tab, a space, a visible character or an octet
  beyond ASCII stands for that character (RFC 9110 section 5.6.4), and a
  backslash before anything else or at the end is `HEADER_INVALID`. The name,
  once decoded, is one segment of 1 to 255 characters, without `/`, `\` and
  any control character, U+0000 among them, so an escaped slash or backslash
  stays refused; a name sent as the bytes of UTF-8 is read as UTF-8. Another
  disposition, another parameter (`filename*` among them) or another name is
  `HEADER_INVALID`.
- **The bound** is 25 MiB, 26 214 400 bytes, per object (REA-0001 A4). A
  larger body is refused with `BODY_OVERSIZE`, whose message names the bound,
  before anything is stored; the HTTP layer refuses a body whose
  `Content-Length` exceeds 26 MiB (`quarkus.http.limits.max-body-size`)
  itself, with a bare `413`. An empty body is `ARGUMENT_INVALID`. Every other
  route of the service that reads a body, `/mcp` among them, takes one of at most 10 MiB,
  10 485 760 bytes, with `Content-Length` and without it (chunked): the HTTP
  layer refuses a larger one with a bare `413`, a call without a token too.
  Only a path that names the upload beyond doubt keeps 26 MiB: the scope
  segment the name of a scope, never a reserved literal path such as
  `declaration` or `whoami`, read on the path the HTTP layer normalised.
- **The bytes** pass through the service and never whole into its memory:
  they are spooled into a temporary file (`java.io.tmpdir`, which must be
  writable and hold 25 MiB per upload in flight), hashed with SHA-256 on the
  way, and the file is deleted in every exit. `Content-Type` is read as sent,
  before the framework parses it, so that a value outside the form of a media
  type is the service's `HEADER_INVALID` and no bare refusal.
- **The kind** is the service's, never the caller's: `image` for `image/png`,
  `image/jpeg`, `image/gif`, `image/webp` and `image/avif`, where the first
  bytes carry the signature of that format -- else `ARGUMENT_INVALID`, the
  signature not matching the declared type --, and `file` for every other
  type, PDF and SVG among them. Neither the file name nor an argument decides
  it.
- **One object per kind and content in a scope.** The key is the kind and
  the digest, and the kind follows the declared type: the same bytes uploaded
  once as `image/png` and once as `application/pdf` are two objects,
  `image/<sha256>` and `file/<sha256>`. Where the object stands already (one `HEAD`),
  nothing is written, its metadata stay those of the first upload, and the
  answer is `200`. Else the bucket is laid down where it is absent (a second
  upload laying it down at the same moment is no failure), and the bytes are
  written with their SHA-256 as S3 checksum (`x-amz-checksum-sha256`), which
  the store checks them against, and with `If-None-Match: *`, so that of two
  uploads of the same bytes at the same moment the first stands; the answer is
  `201`.

The answer, `201` or `200` with the same body, is
`{"path", "kind", "sha256", "size", "content_type"}`, those of the object as
it stands. `path` is `/attachments/<scope>/<kind>/<sha256>`, which a section of
the scope takes unchanged; it ends in `/<file-name>` only where the name holds
nothing but `A-Z a-z 0-9 . _ ~ -` and does not end in a dot, else the name
stays in the metadata alone and names the download.

The order of the checks: the challenge to a call without a token, the header
`Kumbuka-Surface` (`HEADER_INVALID`), the route, a query parameter
(`ARGUMENT_UNKNOWN`), the form of the scope (`ADDRESS_MALFORMED`),
`Content-Type` and `Content-Disposition` (`HEADER_INVALID`), the body
(`BODY_OVERSIZE`, `ARGUMENT_INVALID`); then a scope the caller does not see
(`NOT_FOUND`), a locked or archived scope (`SCOPE_LOCKED`), and the
permission (`SCOPE_READ_ONLY` for a caller who sees the scope and may not
upload). `GET`, `PUT`, `PATCH` and `DELETE` on the path are
`VERB_NOT_CARRIED` with `Allow: POST`. A new object is logged once, by its technical address
`attachment/<kind>/<sha256>` and the identity of the scope.

### Delivery

`GET /attachments/{scope}/{kind}/{sha256}[/{file-name}]`, host-relative and
outside `/api`, on REST alone, declared nowhere, under
`documents.content.read`. A call without a token gets the challenge.

- A kind other than `image` and `file` (`export` among them), a digest other
  than 64 lower-case hexadecimal digits, a scope outside its grammar and a
  file-name segment that is no valid percent-encoding of UTF-8 (unreserved
  characters and `%XX` alone) or decodes to a name an upload would refuse
  are `ADDRESS_MALFORMED`; any other name is taken, whether or not a section
  body could name it. A path of another depth is `NOT_FOUND`.
- A scope the caller does not see, a caller without `documents.content.read`
  there, an absent bucket and an absent object are all `NOT_FOUND`, so that
  the route tells nothing of a scope it does not admit. The existence is
  decided by one metadata request (`HEAD`) to the store.
- The file-name segment is no part of the lookup; it names the download. A
  query is not read, nor is `Kumbuka-Surface`.

A granted delivery answers `200` without a body; no byte of the object passes
the service. Its headers:

| Header | Value | Why |
|---|---|---|
| `Kumbuka-Attachment-Redirect` | `DOCUMENTS_STORE_READ_URL` + `/<bucket>/<key>` | The internal redirect: the proxy fetches the object from the read access of the store and serves it in place of the empty body. No signed S3 link reaches a browser. |
| `Content-Type` | the media type of the object's metadata | Never guessed from the bytes or the name; `application/octet-stream` where the store keeps none. |
| `Content-Disposition` | `inline` for the five raster formats and `application/pdf`, `attachment` for every other type, SVG among them; with the file name of the path, else that of the metadata, as `filename` in ASCII and `filename*` in UTF-8 (RFC 6266, RFC 8187) | An SVG or an HTML file can carry script; as a download it does not run in the origin of the platform. |
| `Repr-Digest` | `sha-256=:<Base64 of the SHA-256>:` (RFC 9530) | The client can check the bytes the proxy served. |
| `ETag` | the SHA-256 in quotes | An object never changes under its path. |
| `Cache-Control` | `private, no-cache` | The browser may keep the object and asks again before each use, so a withdrawn permission holds at the next view; no shared cache keeps it. |
| `Content-Security-Policy` | `default-src 'none'; sandbox` | An object opened as a page loads nothing and runs in a sandbox. |
| `X-Content-Type-Options` | `nosniff` | The browser takes the media type as given. |

An `If-None-Match` that matches the entity tag (or is `*`) is answered after
the same checks with `304`, with `ETag`, `Cache-Control` and the two security
headers, and without the redirect header. The redirect header stands on a
granted delivery and on no other answer of the service, a refusal of this
route included; a response filter removes it from every other answer, so a
request header of that name never reaches an answer.

**The proxy.** It evaluates `Kumbuka-Attachment-Redirect` on the route
`/attachments/...` of this service alone, never on the answer of another
service, and it alone reaches the read access of the store, which no browser
reaches. Both are set up by the delivery of this service together with its
deployment, not by this repository.

### Unreferenced objects

`GET /api/{scope}/admin/attachments:unreferenced` on the administration
surface, under `documents.attachment.erase`, on the reserved path
([The administration surface](#the-administration-surface)). It answers a
page of the objects of the bucket of the scope that no section of the scope
names, the reference index of the scope read, whatever the state of the
naming section's document: a section of a document in the trash names its
objects until the trash is emptied.

- **Arguments**, in the query alone: `page_size`, 1 to 200, 50 where absent
  (`PAGE_SIZE_REJECTED`), and `after`, the `next_cursor` of the page before;
  any other parameter is `ARGUMENT_UNKNOWN`. The cursor is a form of its
  own, bound to the tenant and the scope; a cursor of another call, scope or
  tenant is `CURSOR_FOREIGN`, any other text `CURSOR_MALFORMED`. The key it
  carries is always a key under `file/` or `image/`, of at most 1024 bytes in
  UTF-8 and without U+0000, so that no cursor points into `export/` or
  anywhere else in the bucket.
- **What is read.** The keys under `file/` and under `image/`, in this order
  and each in the order of the store, through `ListObjectsV2`, at most 1000
  keys a listing. A key under `export/`, and a key that is not exactly a kind
  and a digest, never appears. For each listing that holds an object the
  reference index is asked once, with the scope, the kinds and the digests of
  the listing -- one statement per listing, never one per object --, and no
  metadata request is made per object, so the page carries neither the media
  type nor the original file name of an object.
- **The bound of a call.** A call reads at most ten listings. Where it has
  read them and its page is not full, it answers the objects it found, none
  among them, and a `next_cursor`: a page may be shorter than `page_size`, or
  empty, and still carry a cursor. `next_cursor` is absent only where the
  call has read the bucket to its end. The cursor carries the last key the
  call considered, of any shape under `file/` or `image/` but without
  U+0000, and the next call lists strictly after it: every call that reads
  its ten listings moves on through the bucket, and following the cursors
  hands out every object once, as long as no key of the bucket holds U+0000,
  which no cursor carries. Where the last key a call considered, after which
  a cursor would be written, holds U+0000, the call fails with
  `UNEXPECTED_FAILURE`, and the objects after that key cannot be reached
  through this query; the service itself writes no such key. A scope without
  a bucket answers an empty last page; the query lays no bucket down.
- **The answer** is exactly `{"objects", "next_cursor"}`, each object
  `{"path", "kind", "sha256", "size", "last_modified"}`: the path a section
  names it by, `/attachments/<scope>/<kind>/<sha256>`, and the size and the
  time of the last write as the listing of the store names them,
  `last_modified` as an ISO 8601 instant in UTC.

The order of the checks: the challenge, `Kumbuka-Surface`, the route, the
arguments (`ARGUMENT_UNKNOWN`, `ADDRESS_MALFORMED` for the scope,
`PAGE_SIZE_REJECTED`, `CURSOR_MALFORMED`, `CURSOR_FOREIGN`), a scope the caller
does not see (`NOT_FOUND`), the permission (`SCOPE_READ_ONLY`), the reserved
path (`ACTOR_DELEGATED`). A locked or archived scope is answered: the query
only reads. No database connection is held while the store is asked.

### Erasure

`POST /api/{scope}/admin/attachments/{kind}/{sha256}:erase` on the
administration surface, under `documents.attachment.erase`, on the reserved
path, one object per call. It takes no argument, in the query or in the body
(`ARGUMENT_UNKNOWN`); a conflict token in `If-Match` and an `Idempotency-Key`
sent along are not read.

The order of the checks: the challenge, `Kumbuka-Surface`, the route, the
arguments, the form of the path (`ADDRESS_MALFORMED` for a scope outside its
grammar, a kind other than `image` and `file`, `export` among them, and a
digest other than 64 lower-case hexadecimal digits, each naming its part),
a scope the caller does not see (`NOT_FOUND`), the permission
(`SCOPE_READ_ONLY`), the reserved path (`ACTOR_DELEGATED`), a locked or
archived scope (`SCOPE_LOCKED`), an absent bucket or object (`NOT_FOUND`,
one `HEAD`), the references, then `DeleteObject`.

- **`ATTACHMENT_REFERENCED`** (409) refuses the erasure of an object that a
  section of the scope names, a section of a document in the trash among
  them. `data.addresses` lists the complete address of every such section,
  each once, in the order of their code points, without a cut; besides it
  only `RELATION_CYCLE` carries `addresses`, for the objects of a ring
  longer than the self-reference at a field with `acyclic` ([Values of declared
  fields](#values-of-declared-fields)). The message names no address and says that
  the references are removed first: remove them from the sections, then
  erase the object.
- **Concurrency.** The references are read right before the object is
  deleted, in a short transaction of their own that ends before the store is
  asked; no lock holds a write of a section back meanwhile. A reference that
  is committed when they are read refuses the erasure; a reference committed
  after that read names an absent object, as a reference written after the
  erasure would, which the sections concept admits.
- **The answer** is `200` with `{"path", "kind", "sha256"}` of the erased
  object. Afterwards its delivery is `NOT_FOUND`, and the same bytes upload
  anew with `201` and new metadata. The bucket stays, empty or not. Each
  erasure is logged once, by its technical address
  `attachment/<kind>/<sha256>` and the identity of the scope; the community
  edition keeps no record, no reason and no tombstone of it.

## Export

The export of a scope writes everything the service stores of its documents
into an archive in the bucket of the scope, in the background (REA-0001 S13).
Five calls of the administration surface carry it, all under
`documents.scope.export` (of the class export) and all on the reserved path
-- the listing, the read and the fetch too, since their class is export: a
call that is no console call without a delegated identity is refused with
`ACTOR_DELEGATED` ([The administration surface](#the-administration-surface)).
None is in the declaration or in `tools/list`, and the MCP surface never
reaches them. A locked or archived scope is exported, listed, fetched from
and deleted from as any other: the archive is a copy, no content.

| Call | REST | Answer |
|---|---|---|
| export | `POST /api/{scope}/admin/exports` | `202` and the job |
| export_list | `GET /api/{scope}/admin/exports` | `200` and a page of jobs |
| export_read | `GET /api/{scope}/admin/exports/{job}` | `200` and the job |
| export_fetch | `GET /api/{scope}/admin/exports/{job}/{file}` | `200` and the object |
| export_delete | `DELETE /api/{scope}/admin/exports/{job}` | `200` and the job as it stood |

### Start

The body is empty, `{}` or `{"filter": "<text>"}`. Any other member that
carries a value, and any parameter in the query, is refused with
`ARGUMENT_UNKNOWN`; `null` is an absent member. `If-Match` and
`Idempotency-Key` are not read: a repeated start is a start of its own, and
while the job of the first waits or runs it is refused with
`EXPORT_RUNNING`, which names that job.

- **The filter** is the filter of `query` for the target `document` over the
  folder `*`: the same parser, the same fields, bounds and refusals --
  `ARGUMENT_INVALID` naming `filter` for a text the parser does not take or
  that is no text, `PREDICATE_UNKNOWN` for a field it does not know --, and no
  second way. Over every folder no field is declared for all of them, so a
  name under `values/` is a field the filter does not know
  (`PREDICATE_UNKNOWN` naming `filter.values`), as before the filter of
  `query` took values. A field naming a person (`creator`, `contributor`,
  `trashed_by`) is admitted as `query` admits it without `count`. The filter
  is resolved completely before the job is laid down, so no job is laid down
  with a filter that cannot be read, and it is stored in `selection` exactly as
  sent; without a filter `selection` is `NULL`.
- **The order of the checks:** the challenge, `Kumbuka-Surface`, the route,
  the arguments and the form of the filter (`ARGUMENT_UNKNOWN`,
  `PAYLOAD_MALFORMED`, `ARGUMENT_INVALID`, `ADDRESS_MALFORMED` for the scope),
  a scope the caller does not see (`NOT_FOUND`), the permission
  (`SCOPE_READ_ONLY`), the reserved path (`ACTOR_DELEGATED`), the resolution
  of the filter (`PREDICATE_UNKNOWN`, and the other refusals `query` decides
  where it resolves the fields of a filter), the job that waits or runs in the
  scope (`EXPORT_RUNNING`). A locked or archived scope is exported: the export only
  reads.
- **One job at a time per scope.** A scope that holds a job in `queued` or
  `running` refuses a start with `EXPORT_RUNNING` (409), whose `data.next`
  carries one step, the read of that job, its path in the call:
  `{"call": "export_read /api/<scope>/admin/exports/<job>", "does": "..."}`.
  That refusal, of a start and of a fetch or a deletion of a job that waits
  or runs, is the one place where an answer names a call of the
  administration surface. Two starts at the same time are serialised by a transaction-bound
  lock over the scope, under which the second finds the job of the first; the
  partial unique index `uq_export_job_one_running` stands behind it as the
  last wall.
- **The answer** is `202` with the job as it stands. The job is handed to its
  run only once the transaction that laid it down has committed; where the
  instance does not take it, the job is failed with `UNEXPECTED_FAILURE` at
  once and answered so, not left `queued` -- unless failing it fails itself,
  which is logged, the start is answered with `UNEXPECTED_FAILURE` and the job
  stays `queued` until it is overdue. Each start that lays a job down
  writes one log line (a refused start writes none),
  with the technical address `export_job/<job>` and the identity of the scope.

### Read

`{job}` is a UUID in lower case with its hyphens, else `ADDRESS_MALFORMED`
naming `job`; a parameter in the query is `ARGUMENT_UNKNOWN`. The order of
the checks is that of the start without a filter, then the job: one this
scope of this tenant does not hold is `NOT_FOUND`.

### List

`GET /api/{scope}/admin/exports` answers a page of the export jobs of the
scope, the newest first, so that a job whose identity is lost is found
again.

- **Arguments**, in the query alone: `page_size`, 1 to 200, 50 where absent
  (`PAGE_SIZE_REJECTED`), and `after`, the `next_cursor` of the page before;
  any other parameter is `ARGUMENT_UNKNOWN`. The cursor is a form of its
  own, bound to the tenant and the scope; a cursor of another call, scope or
  tenant is `CURSOR_FOREIGN`, any other text `CURSOR_MALFORMED`.
- **The order** is `created_at` descending and, between two jobs of the same
  time, `id` descending, read by keyset over both, never by an offset and
  never as a list of all jobs.
- **The answer** is exactly `{"objects", "next_cursor"}`, each job in the form
  of [The job](#the-job); `next_cursor` is absent on the last page. Nothing
  is counted: there is no number and no total anywhere.
- **An overdue job.** Where the waiting or running job of the scope is
  overdue, the listing fails it first with `DEADLINE_EXCEEDED`, by the change
  a read makes, and lists it as it then stands; it changes no other row.

The order of the checks: the challenge, `Kumbuka-Surface`, the route, the
arguments (`ARGUMENT_UNKNOWN`, `ADDRESS_MALFORMED` for the scope,
`PAGE_SIZE_REJECTED`, `CURSOR_MALFORMED`, `CURSOR_FOREIGN`), a scope the caller
does not see (`NOT_FOUND`), the permission (`SCOPE_READ_ONLY`), the reserved
path (`ACTOR_DELEGATED`).

```bash
curl -H "Authorization: Bearer $TOKEN" \
  "https://documents.example/api/handbook/admin/exports?page_size=20"
```

### Fetch

`GET /api/{scope}/admin/exports/{job}/{file}` answers one object of the
archive of a done job: `{file}` is exactly `manifest.json` or `part-<n>.zip`,
`n` a decimal number without a leading zero from 1 to 2147483647, else
`ADDRESS_MALFORMED` naming `file`; `{job}` is read as for a read. It takes no
argument (`ARGUMENT_UNKNOWN`).

- **The job.** One this scope of this tenant does not hold is `NOT_FOUND`; an
  overdue one is failed first, as a read fails it; one that then waits or
  runs is `EXPORT_RUNNING` (409), with that job under `next`, as for a start;
  a failed one has nothing to fetch and is `NOT_FOUND`. Of a done job, a part
  whose number the archive does not have, and an object gone from the store,
  are `NOT_FOUND`: the answer of the store decides, and the manifest is
  neither read nor parsed for it.
- **Through the service.** The object is streamed from the store through the
  service, not handed to the proxy by the internal redirect of a delivery,
  which the proxy evaluates on `/attachments/...` alone: the service reads it
  with one `GetObject` and copies it into the answer through one buffer of
  64 KiB, so that the copy holds no more of it than that buffer at a time.
  The stream of the store is released once in every exit from its opening:
  at its end by the copy, dropped and closed where the copy ends before --
  the store breaks off, or the client goes away --, and, where the copy never
  runs, by the end of the request (also where the connection closes before
  the answer is written) or where the answer cannot be built. The job is read
  and checked in a transaction of its own that has ended before the store is
  asked: no database connection is held while the bytes travel. The request that opens the object is bounded by 30 seconds
  until the store answers; each read of its bytes by the socket timeout of
  the store's client (60 seconds); a stream as a whole has no deadline, and
  there is no bound of fetches at the same time, both provisional until a
  measurement sets them. The first block of the object is read before the
  answer is begun: a store out of reach for the `GetObject`, or one that
  fails that first read, is answered with `UNEXPECTED_FAILURE` in the
  envelope, with its reference, logged once, its stream released; a store
  that breaks off after the first block ends the answer short of its
  `Content-Length`, the connection dropped, and that is logged once with its
  reference and the class names of its causes.
- **The headers** of the answer `200`: `Content-Type` `application/json` for
  the manifest and `application/zip` for a part; `Content-Length` as the store
  answered it; `Content-Disposition: attachment;
  filename="<scope>-export-<job>-<file>"`; for the manifest `Repr-Digest`,
  the `archive_digest` of the job as `sha-256=:<Base64>:` (a part carries
  none, the manifest carries its SHA-256); `Cache-Control: no-store`;
  `X-Content-Type-Options: nosniff`; `Content-Security-Policy: default-src
  'none'; sandbox`. Never `Kumbuka-Attachment-Redirect`. `If-None-Match` and
  `Range` are not read.
- Each object the store opened for a fetch is logged once, before its bytes
  travel, with the call, the technical address `export_job/<job>`, the name of
  the object, the acting subject as `subject/<sub>` -- the principal of the
  verified token, the same principal whose name `requested_by` stores raw for
  who started a job, shown here marked by `subject/` and cleaned (a character
  outside printable ASCII, and a blank, stands as `_`, so two subjects that
  differ only in such characters look alike in the log), never a name, an
  address or a value of the request -- and the identity of the scope. The
  line carries no request id: the id of a call may be the one a caller sent
  in `Kumbuka-Request-Id`, and these lines carry no value a caller chose,
  not in their logging context either.

```bash
curl -H "Authorization: Bearer $TOKEN" -OJ \
  "https://documents.example/api/handbook/admin/exports/0b1c2d3e-4f50-4617-8899-aabbccddeeff/manifest.json"
```

The order of the checks: the challenge, `Kumbuka-Surface`, the route, the
arguments and the form of the path, a scope the caller does not see
(`NOT_FOUND`), the permission (`SCOPE_READ_ONLY`), the reserved path
(`ACTOR_DELEGATED`), the job and the object.

### Delete

`DELETE /api/{scope}/admin/exports/{job}` deletes a job with every object of
its archive. The body is empty; a body that is not, and any argument, is
`ARGUMENT_UNKNOWN`. `If-Match` and `Idempotency-Key` are not read, and a
second deletion is `NOT_FOUND`.

- **The job.** One this scope of this tenant does not hold is `NOT_FOUND`; an
  overdue one is failed first, as a read fails it; one that then waits or
  runs is `EXPORT_RUNNING` (409), with that job under `next`, and is never
  aborted. A done and a failed job are deleted.
- **Three steps**, none holding a database connection across a request to
  the store: the job is read and checked in a transaction of its own; then,
  outside any transaction, every object of the bucket of the scope under
  exactly `export/<job>/` is deleted, listed page by page with
  `ListObjectsV2`, never derived from the manifest, so that what a failed run
  left goes as well -- a scope without a bucket has nothing to delete --,
  every request and the whole within five minutes, after which no request
  is sent; every key of a page is checked against that prefix before any of
  the page is deleted, and a page that names another key, or none while it
  says that more follow, is a failure of the store and nothing of it is
  deleted; then the row is deleted in a transaction of its own by a
  statement bound to the scope, the identity and a state of `done` or
  `failed`, and where it finds none the answer is `NOT_FOUND`.
- **A failure of the store**, or the five minutes passing, in the second step
  leaves the row as it stood and answers `UNEXPECTED_FAILURE`, logged once, so
  does a failure of the statement in the third; a further deletion goes on
  with what is left. The row never goes before its
  objects. No other key of the bucket is touched: neither the archives of
  other jobs nor `file/` and `image/`, and no content is destroyed.
- **The answer** is `200` with the job as its row stood just before it was
  deleted, in the form of [The job](#the-job).
- **The log.** Every line names the call, the technical address
  `export_job/<job>`, the acting subject as `subject/<sub>` (as for a fetch)
  and the identity of the scope, and for an interruption its reason, and
  nothing else: no content, no filter, no
  number, no key, and no request id (as for a fetch). `deletion begun`
  (INFO) once the job is checked, before any
  object is deleted; `deletion completed` (INFO) once the row is gone;
  `deletion interrupted` (WARN) where it stops after it began, with why --
  `STORE_FAILED`, `DEADLINE_PASSED`, `ROW_NOT_FOUND` or `ROW_FAILED` --,
  never with the text of an exception; beside it the line of the unexpected
  failure where the call is answered `UNEXPECTED_FAILURE` (every reason but
  `ROW_NOT_FOUND`, which is answered `NOT_FOUND`).

```bash
curl -X DELETE -H "Authorization: Bearer $TOKEN" \
  "https://documents.example/api/handbook/admin/exports/0b1c2d3e-4f50-4617-8899-aabbccddeeff"
```

The order of the checks: the challenge, `Kumbuka-Surface`, the route, the
arguments and the form of the path, a scope the caller does not see
(`NOT_FOUND`), the permission (`SCOPE_READ_ONLY`), the reserved path
(`ACTOR_DELEGATED`), the job.

### The job

The start, the read and the deletion answer the job in one form, and the
listing each job of its page:

```json
{
  "path": "/api/handbook/admin/exports/0b1c2d3e-4f50-4617-8899-aabbccddeeff",
  "job": "0b1c2d3e-4f50-4617-8899-aabbccddeeff",
  "state": "done",
  "filter": "existence eq 'trashed'",
  "requested_by": "probe-writer",
  "created_at": "2026-12-24T09:00:00.512345Z",
  "started_at": "2026-12-24T09:00:00.733016Z",
  "finished_at": "2026-12-24T09:00:04.204118Z",
  "archive_digest": "<64 hexadecimal digits>"
}
```

`filter` is there where the start sent one, `started_at` once the run began,
`finished_at` once the job ended, `error` where it failed and
`archive_digest` where it is done; a member without a value is absent. No
answer carries a number of documents, sections or parts: the filter may name
a person, and there is no figure per person. The state goes `queued`,
`running`, then `done` or `failed`. `error` holds one of four fixed values,
`DEADLINE_EXCEEDED`, `UNEXPECTED_FAILURE`, `UNIT_OVERSIZE` or
`ARCHIVE_OVERSIZE`, never the message of an exception and never a value a
caller sent.

### The run

- **In the background** of the instance that took the start: at most two runs
  at a time per instance, and at most 100 waiting `queued` in the instance's
  queue; a start beyond that is answered with its job already `failed`
  (`UNEXPECTED_FAILURE`), not left `queued` (but where failing it fails
  itself, as said under [Start](#start)). There is no scheduler, and
  nothing takes waiting or running jobs over when the service starts, since
  another instance may be running them.
- **The deadline.** A job still `queued` 60 minutes after its `created_at`,
  or still `running` 60 minutes after its `started_at`, counts as aborted.
  The run reads its clock before every page, before every document, between
  two pages of the sections of a document, before every request to the store
  that writes the archive, before the file of the manifest is created and
  before every line of the directory is copied into it, and once more after
  the manifest is stored, before it moves the job to `done`; once its 60
  minutes have passed it ends itself as `failed` with `DEADLINE_EXCEEDED`,
  a manifest begun deleted and not sent. Each request that lays down the
  bucket or writes the archive is bounded as a whole -- its connection, the
  transfer of its bytes and every retry -- by the time left until the
  deadline; a request cut off at it ends the run with `DEADLINE_EXCEEDED` as
  well, and the key of a part or the manifest cut off is deleted. A time left
  below one millisecond counts as passed: the request is not sent, since the
  timer of the store's client counts whole milliseconds and runs none for a
  bound of none. A start, a read, a listing, a fetch or a deletion that
  finds an overdue job -- its run is gone, with a restart for instance --
  fails it first with `DEADLINE_EXCEEDED`, so that a restart holds a scope for
  an hour at most. A failed job that waited is started and finished at the
  same moment.
- **Each change of the job** is conditional on the state it expects. Where
  moving it to `running` finds it in another state, the run stops before it
  writes anything; where moving it to `done` does, the run stops and deletes
  what it laid down.
- **The tenant.** The run carries no identity and no fact of the call that
  started it. It binds the tenant of the job itself and releases it in every
  exit; every step that reads or writes a table fails loudly where the tenant
  bound on its thread is another, and the scope comes from the row of the job.
  Every statement of the run names the scope of the job, but its reads of the
  job by its identity (the first, and those after a failure or a refusal of
  the executor), which learn the scope from the row.
- **The selection.** Without a filter every live document of every folder of
  the scope; with a filter exactly what `query` selects with the same filter
  over `*`. A document in the trash is in the archive only where the filter
  names `existence`, the rule of `query`. The documents are read page by
  page, by keyset, never as one list.
- **Consistency.** Each unit is consistent in itself: the document, its
  sections, its tags and its machine-maintained fields are read in one
  transaction under a shared lock of the row of the document, as the full text
  of a document is read; the sections in pages of at most 50, the tags and the
  machine-maintained fields of each page with it. The export as a whole is no
  snapshot: a document laid down, changed or deleted while the run goes on is
  in the archive or not, and as it stood, by the moment the run reads its page
  and its unit. No database connection is held across a request to the store.
  The one place where a transaction spans the writing of a file is a unit:
  while its transaction holds the lock, the unit is written piece by piece
  into the local temporary file of the open part, never to the store.
- **A failure.** A failure nobody foresaw -- the store out of reach, a
  statement refused -- is logged once with its reference and the class names
  of its causes, and the job fails with `UNEXPECTED_FAILURE`: also where it
  falls before the archive is begun, in the first read of the job or its move
  to `running`, where the job is read again and failed by a change on the
  state it then stands in, `queued` or `running`. A failed run -- by such a
  failure, by its deadline, by a unit past its bound or by the directory past
  its bound -- sets the job to
  `failed` first and then deletes the objects it laid down as far as it can,
  also where setting the state fails or finds no row; the key of an object is
  noted before the request that writes it, so that an object the store took
  before the request failed is deleted as well. The deletion starts no new
  request once five minutes have passed since it began, and each of its
  requests is bounded as a whole by the time left of those five minutes (one
  below a millisecond is not sent), so that a store that hangs holds no place
  of the instance for long; the name of each object is formed only when its
  request is about to be sent. Where the deletion fails,
  the job stays `failed`, and what is left in the bucket goes with the
  deletion of the job ([Delete](#delete)). Where setting the job to
  `failed` fails itself, or the binding or the release of the tenant, that
  failure is logged once, and the job stays as it is; it becomes overdue only
  where it still stands `queued` or `running` -- the release of the tenant
  comes after the run, when the job may already be `done` or `failed`.
- **The bound of a unit.** A unit that grows past 1 GiB before compression --
  its closing bytes counted, so a unit of exactly 1 GiB is written and one of
  a byte more is not -- ends the run as `failed` with `UNIT_OVERSIZE`, its
  objects deleted and its temporary files deleted, the unit in no part, and
  nothing is logged: a single document has no
  bound on its sections, and without this one a document could fill the
  temporary directory of the instance and keep its run busy until the
  deadline. A document or a section that carries more than 10000 tags ends
  the run the same way, since `tag_attach` sets no bound per object: the run
  reads the tags of a document, and those of a page of sections, with one
  statement each that answers at most 10001 rows; where a page answers more
  than 10000, they are dropped and read section by section, so that the run
  holds at most 10001 tags of the document and, beside them, at most 10001
  of a page or of one section at a time.
- **The bound of the directory.** The directory of the stored parts, from
  which the manifest is written, holds at most 256 MiB: the bytes of each line,
  its line end counted, are counted before it is written, and a line that would
  pass the bound is not written, so a directory of exactly 256 MiB is written.
  The run then ends as `failed` with `ARCHIVE_OVERSIZE`, nothing is logged, its
  objects, the part just stored among them, and its temporary files are
  deleted. So a run holds at most this in the temporary directory at a time:
  the file of the open part, whose units before its last are below 64 MiB
  before compression, plus that last unit of at most 1 GiB and at most one
  piece of it more, a head or a section, with which it passed the bound, plus
  the directory of at most 256 MiB -- below 1344 MiB and one piece; while the
  manifest is written, the directory and the manifest, which holds the lines
  of the directory without their line ends, the commas between them and its
  head -- at most 512 MiB and the head. The bytes of a part are counted before
  compression; its file holds them compressed, which for data that does not
  compress can be slightly more, and the management data of ZIP comes on top.
  With two runs at a time an instance holds at most twice that. The two runs
  share no counter, so the bound of one run never ends another; they do share
  the temporary directory and its disk.

### The archive

The archive lies in the bucket of the scope, which the run lays down where it
is absent: `export/<job>/part-<n>.zip`, `n` from 1, and last
`export/<job>/manifest.json`. The job is `done` only once the manifest lies
in the store, and `archive_digest` is the SHA-256 of the bytes of
`manifest.json`, in lower-case hexadecimal digits. No key under `export/` is
an object of the attachment store: the delivery refuses the kind `export`
with `ADDRESS_MALFORMED`, and the query of unreferenced objects never shows
such a key. The archive is fetched through the service on its own route of
the administration surface ([Fetch](#fetch)), never through the internal
redirect of the proxy, and stays in the bucket until its job is deleted
([Delete](#delete)). The attachments themselves are not in the archive, only their
references in the texts of the sections.

- **Parts.** A part is closed as soon as its units reach 64 MiB before
  compression, or 10000 units; a unit is never split, so a part may end above
  64 MiB by its last unit. A part is written into a temporary file, a unit in
  pieces as it is read, so that no unit is held in memory whole, and only the
  list of the units of the open part is; the units of a stored part go to a
  temporary file of their own, from which the manifest is written into a file
  as well. Every temporary file is readable by its owner alone, and the run
  deletes it in every exit as far as the deletion succeeds; one that fails is
  not retried. A process that is killed hard leaves its
  temporary files behind until the temporary directory of the container goes,
  and they hold content of a scope.
- **A unit** is one entry per document, `<folder>/<slug>.json`, in the
  canonical form of RFC 8785 (members ordered by the scheme, no white space).
  It holds every stored field of the document and of its sections under the
  names `read` uses, the complete address, the tags and the
  machine-maintained fields with their provenance, the number of the schema
  version of the document under `schema_version` where it carries one and
  the values of its declared fields under `values`, on the document and on
  each of its sections, the empty object where it holds none, a field a
  later version of the folder withdrew among them as long as the document
  carries an earlier one, in the form an answer carries them but for a number, which
  stands as the JSON string of the same decimal in plain notation with its
  scale (`"1.50"`): the canonical form of RFC 8785 writes a JSON number as
  the binary floating point value nearest to it and would change a decimal
  such as `0.123456789012345678901234567890`; the sections in the order
  of the outline, their texts exactly as stored -- nothing normalised,
  trimmed or changed in its line ends. A field without a value is absent. Not
  in a unit: the technical identities of the rows, the number of the order of
  a section (the order of `sections` states it), the `stale` of a
  machine-maintained field (computed on read from `input_version` and
  `version`, both in the unit), and the index of the edges and of the
  attachment references, which are derived from the texts. The stored
  `availability` of a section is written as stored; `read` computes
  `expired` from it and the validity window. Shown indented here:

```json
{
  "address": "documents://handbook/default/notes",
  "conflict_token": "2026-12-24T08:30:00.123456Z",
  "fields": {
    "contributor": "probe-second",
    "created_at": "2026-12-24T08:00:00Z",
    "creator": "probe-writer",
    "derived": {
      "summary": {
        "provenance": {
          "input_version": 1,
          "model": "model-a",
          "witnessed": false,
          "written_at": "2026-12-24T08:40:00Z",
          "written_by": "probe-agent"
        },
        "value": "Auto summary."
      }
    },
    "existence": "live",
    "language": "en",
    "purpose": "Notes of the team.",
    "tags": ["team"],
    "title": "Notes",
    "updated_at": "2026-12-24T08:30:00.123456Z",
    "values": {},
    "version": 2
  },
  "sections": [
    {
      "address": "documents://handbook/default/notes/intro",
      "conflict_token": "2026-12-24T08:10:00Z",
      "fields": {
        "availability": "active",
        "body": "Line one\r\nLine two  \r\n",
        "created_at": "2026-12-24T08:10:00Z",
        "existence": "live",
        "language_effective": "en",
        "protected": false,
        "slug": "intro",
        "tags": [],
        "title": "Intro",
        "updated_at": "2026-12-24T08:10:00Z",
        "valid_until": "2027-01-01T00:00:00Z",
        "values": {},
        "version": 1
      }
    }
  ]
}
```

- **The manifest** is canonical JSON as well: `format`
  (`kumbuka-documents-export/1`), the name of the scope, `job`, `filter` as
  sent (absent without one), `trash_included` (whether the filter names
  `existence`), `created_at` of the job, `finished_at` of the archive, and
  `parts`, each with its name, size and SHA-256 and its units, each with the
  address of its document, its entry and the SHA-256 of its bytes. It carries
  no sum and no number. An empty selection gives a manifest without a part,
  and the job is `done`. Shown indented here:

```json
{
  "created_at": "2026-12-24T09:00:00.512345Z",
  "filter": "existence eq 'trashed'",
  "finished_at": "2026-12-24T09:00:04.204118Z",
  "format": "kumbuka-documents-export/1",
  "job": "0b1c2d3e-4f50-4617-8899-aabbccddeeff",
  "parts": [
    {
      "name": "part-1.zip",
      "sha256": "<64 hexadecimal digits>",
      "size": 1873,
      "units": [
        {
          "address": "documents://handbook/default/notes",
          "entry": "default/notes.json",
          "sha256": "<64 hexadecimal digits>"
        }
      ]
    }
  ],
  "scope": "handbook",
  "trash_included": true
}
```

The bounds of a part, the deadline, the two runs at a time and the 100
waiting runs per instance, the bound of a unit, the bound of the tags of a
document or a section and the bound of the directory are provisional constants
until a measurement sets them; there is no limit of starts per day, no bound
of fetches at the same time and no deadline of the stream of a fetch as a
whole, provisional as well.

## Quick start

The image is published on GHCR. It needs:

- a **PostgreSQL** database in which the platform's schema `platform` and its
  views `platform.scope_access` and `platform.tag_access` already stand, and
  in which the runtime role `kumbuka_documents` already exists, with `USAGE`
  on the schema `platform` and `SELECT` on both views and nothing on their
  base tables; the migrating role needs `USAGE` on the schema `platform`.
  Neither role may carry superuser or `BYPASSRLS`;
- an **OpenID Connect issuer** whose tokens carry the configured audience and
  the realm roles above;
- for attachments, an **S3-compatible store** (SeaweedFS) and its one
  identity (`DOCUMENTS_STORE_*`); without it the service starts and is ready,
  and the calls on attachments alone fail.

```bash
docker run --rm -p 8080:8080 \
  -e DOCUMENTS_TENANT_ID=<tenant-uuid> \
  -e DOCUMENTS_DB_JDBC_URL=jdbc:postgresql://<db-host>:5432/<database> \
  -e DOCUMENTS_DB_PASSWORD=<runtime-role-password> \
  -e DOCUMENTS_MIGRATOR_USERNAME=<migrator-role> \
  -e DOCUMENTS_MIGRATOR_PASSWORD=<migrator-password> \
  -e DOCUMENTS_OIDC_ISSUER=https://<issuer>/realms/<realm> \
  -e DOCUMENTS_OIDC_AUDIENCE=<audience> \
  -e DOCUMENTS_CONSOLE_CLIENT_ID=<console-client-id> \
  -e DOCUMENTS_STORE_ENDPOINT=http://<store-host>:8333 \
  -e DOCUMENTS_STORE_ACCESS_KEY=<store-access-key> \
  -e DOCUMENTS_STORE_SECRET_KEY=<store-secret> \
  -e DOCUMENTS_STORE_READ_URL=http://<store-read-access> \
  ghcr.io/kumbuka-ai/kumbuka-documents:latest

curl -s http://localhost:8080/q/health/ready
```

The container listens on port 8080 only, serves plain HTTP and runs as a
non-root user; terminate TLS in front of it. Images are tagged `vX.Y.Z`,
`X.Y.Z` and `latest`. [`ci/start-probe.sh`](ci/start-probe.sh) starts the
image this way beside a database and an issuer and drives a document through
create, read, edit and query, writes a section on it and finds exactly that
section by a query of the target `section` filtered on `document/slug`, finds
the document with its purpose in the catalogue of
its scope, attaches a tag the scope declares and reads
it, has an undeclared one refused with `VALUE_UNDECLARED`, detaches the tag
and reads none, derives a summary on it and reads it back under `derived`,
not stale, then drives the document through trash, a restore refused to
another client and admitted to the console's, trash again, empty and read.

## Configuration

| Variable | Default | Meaning |
|---|---|---|
| `DOCUMENTS_TENANT_ID` | none, **required** | The tenant this deployment serves. |
| `DOCUMENTS_DB_JDBC_URL` | `jdbc:postgresql://localhost:5432/documents` | The database, used by both connections. |
| `DOCUMENTS_DB_USERNAME` | `kumbuka_documents` | The runtime role. |
| `DOCUMENTS_DB_PASSWORD` | `change-me-documents` | The runtime role's password. |
| `DOCUMENTS_MIGRATOR_USERNAME` | `documents_migrator` | The role Flyway migrates as; it owns the `documents` schema. |
| `DOCUMENTS_MIGRATOR_PASSWORD` | `change-me-documents-migrator` | The migrating role's password. |
| `DOCUMENTS_OIDC_ISSUER` | none, **required** | The issuer whose tokens are accepted. |
| `DOCUMENTS_OIDC_AUDIENCE` | none, **required** | The audience a token must carry. |
| `DOCUMENTS_CONSOLE_CLIENT_ID` | none, **required** | The client the console's tokens are issued to (claim `azp`); restore, unprotect, empty, unreferenced, erase, export, export_list, export_read, export_fetch and export_delete admit a call from this client without `act` alone. The service does not start without it. |
| `DOCUMENTS_STORE_ENDPOINT` | `http://localhost:8333` | The S3 API of the attachment store, addressed path-style. |
| `DOCUMENTS_STORE_REGION` | `us-east-1` | The region the requests to the store are signed for. |
| `DOCUMENTS_STORE_ACCESS_KEY` | `documents` | The access key of the service's one identity at the store. |
| `DOCUMENTS_STORE_SECRET_KEY` | `change-me-documents-store` | Its secret; the default is a development placeholder, as for the passwords. |
| `DOCUMENTS_STORE_READ_URL` | `http://localhost:8333` | The base URL of the store's internal read access, which the redirect header of a delivery names and the proxy alone reaches. |

The OIDC client id is `documents`, and the acting identity is the token's
`sub` claim (`backend/src/main/resources/application.properties`).

## Development

Requirements: JDK 21, Maven 3.9, and Docker for the integration tests and
probes; the integration tests of the attachment store start SeaweedFS
(`chrislusf/seaweedfs:4.58`) beside PostgreSQL.

```bash
cd backend
mvn -B -ntp verify
```

The conformance kit is resolved from GitHub Packages, which asks for a login
even for a public package: add a server `github` with a token that has
`read:packages` to your `~/.m2/settings.xml` (the repository `github` in
`backend/pom.xml`).

| Phase | What runs |
|---|---|
| `test` | The service's own `*Test`, then the kit's static probes. |
| `pre-integration-test` | The kit's probe of the packaged program in `target/quarkus-app`. |
| `integration-test` | The service's own `*IT` against PostgreSQL 16 under Testcontainers (those of the attachment store also against SeaweedFS), and the kit's black-box probes (Failsafe execution `kumbuka-guards-probes`). |
| `post-integration-test` | The kit's declaration probes, then the board entry `target/kumbuka-guards/board-entry.json`, written with `--check`. |

`-DskipITs` leaves out everything that needs Docker; the static probes and the
probe of the packaged program still run.

<details>
<summary><b>The black-box probes and the kit's copies</b></summary>

Each black-box probe builds the image from `backend/src/main/docker/Dockerfile`
and `target/quarkus-app`, starts it beside PostgreSQL and Keycloak with the
kit's test realms, and drives it over REST and MCP; the database probes read
what the image migrated. What they need of this service stands in the profile
`backend/src/test/resources/kumbuka-guards.yaml` and in the probe fixture
`backend/src/test/resources/kumbuka-guards-probe.yaml`, with the SQL under
`backend/src/test/resources/probe/` that lays down the roles and the platform's
read contracts, the scopes and the vocabulary of tags. Without Docker each is reported as skipped. The board entry
fails the build where a probe the profile binds is red or left no report.

The code every service carries alike (the tenancy template, the page, the
canonical JSON form of the declaration's version, the types of the log
facades) is a copy written by the kit's sync tool, and the kit's drift probe
compares it with the kit. Regenerate the copies, never edit them by hand:

```bash
mvn org.codehaus.mojo:exec-maven-plugin:3.5.0:java \
    -Dexec.mainClass=ai.kumbuka.guards.templates.TemplateSync \
    -Dexec.classpathScope=test
```

</details>

<details>
<summary><b>CI and releases</b></summary>

- **`ci.yml`**: `mvn verify`, a Docker build from the tested build output, a
  start-file check, `ci/start-probe.sh` against the built image, a Trivy image
  scan and the SonarQube Cloud analysis.
- **`security.yml`**: the shared security gates.
- **`release.yml`**: on a `vX.Y.Z` tag, refuses a version already on GHCR,
  re-runs the suite at the tag, builds and scans the image, pushes
  `ghcr.io/kumbuka-ai/kumbuka-documents:{vX.Y.Z, X.Y.Z, latest}`, deploys the
  library `ai.kumbuka:kumbuka-documents:X.Y.Z` to GitHub Packages, and creates
  the GitHub release, whose text is the tag's section of
  [`CHANGELOG.md`](CHANGELOG.md). A tag without that section is refused before
  anything is built.
- **`docs-fragment-check.yml`**: checks the documentation fragment the release
  publishes.

</details>

## Project layout

```text
backend/
├── Dockerfile                       the published image (JRE 21, port 8080)
├── pom.xml
└── src/
    ├── main/
    │   ├── docker/Dockerfile        image from target/quarkus-app, used by the probes
    │   ├── java/ai/kumbuka/documents/
    │   │   ├── adapter/             REST (rest/), MCP (mcp/) and their payloads
    │   │   ├── surface/             verbs, administration surface, the run of exports, declaration, refusal catalogue, start guards
    │   │   ├── domain/              the document, the section, their tags, the folders and their schema versions, the values of declared fields and their type check, their service, paging
    │   │   ├── repository/          persistence
    │   │   ├── platform/            scope directory, role mapping, facts of a call
    │   │   └── tenancy/             tenant resolution and binding
    │   └── resources/
    │       ├── application.properties
    │       ├── db/migration/        Flyway migrations
    │       ├── meta-schema.json     the meta-schema of the folder declarations, versioned
    │       └── messages/            every caller-facing text
    └── test/resources/              kit profile, probe fixture, probe SQL, the two surface declarations, the table of canonical forms
ci/start-probe.sh                    starts the built image and drives it
.github/workflows/                   ci, release, security, docs-fragment-check
```

## Part of Kumbuka

| Repository | What it is |
|---|---|
| [kumbuka](https://github.com/Kumbuka-ai/kumbuka) | Start here: what Kumbuka is, its concepts and documentation |
| [kumbuka-server](https://github.com/Kumbuka-ai/kumbuka-server) | The core management service: scopes, members, settings and the tenancy directory |
| [kumbuka-memory](https://github.com/Kumbuka-ai/kumbuka-memory) | Memory service: curated rules, decisions and conventions |
| [kumbuka-dispatch](https://github.com/Kumbuka-ai/kumbuka-dispatch) | Dispatch service: commissioned work and its returns |
| [kumbuka-worklist](https://github.com/Kumbuka-ai/kumbuka-worklist) | Worklist service: the inventory of what is to be done |
| [kumbuka-documents](https://github.com/Kumbuka-ai/kumbuka-documents) | Documents service: documents filed in the folders of a scope **(this repository)** |
| [kumbuka-guards](https://github.com/Kumbuka-ai/kumbuka-guards) | Conformance kit: one set of guards run against every service |
| [kumbuka-designsystem](https://github.com/Kumbuka-ai/kumbuka-designsystem) | Design tokens, components and rules for the Kumbuka interfaces |
| [cimd-proxy](https://github.com/Kumbuka-ai/cimd-proxy) | OAuth 2.1 server that lets MCP clients connect by URL alone |
| [workflows](https://github.com/Kumbuka-ai/workflows) | Shared CI security gates as reusable GitHub workflows |

## License

Licensed under the [GNU Affero General Public License v3.0 only](LICENSE)
(`AGPL-3.0-only`).

© 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
