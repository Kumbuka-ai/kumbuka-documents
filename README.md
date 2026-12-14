<!--
  Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
  SPDX-License-Identifier: AGPL-3.0-only
  This file is part of Kumbuka and is licensed under the GNU Affero
  General Public License v3.0 only. See the LICENSE file in the
  repository root for the full licence text.
-->
# kumbuka-documents

The documents service of Kumbuka.

## State: documents in the folder default, created, read, edited and listed

The service holds documents. A single Quarkus module under `backend/`,
written from the service skeleton of the conformance kit
[kumbuka-guards](https://github.com/Kumbuka-ai/kumbuka-guards) and checked by
it:

- the kit is pinned in test scope (`backend/pom.xml`, `kumbuka-guards.version`)
  and never reaches the image;
- the guard profile `backend/src/test/resources/kumbuka-guards.yaml` says what
  the service is and declares every departure with its reason;
- the code every service must carry alike (the tenancy template, the page,
  the canonical JSON form of the declaration's version, the types of the log
  facades) is a copy written by the kit's sync tool, and the kit's drift probe
  compares it with the kit.

A document lies in a folder of a scope, at the address
`documents://<scope>/<folder>/<document>`. Every scope has the folder
`default`; further folders come later. Four calls, the same on REST and MCP:

| Call | REST | MCP | Permission |
|---|---|---|---|
| create | `POST /api/{scope}/{folder}` with `slug` and `fields` (`title`, `purpose`, `language`) in the body, `Idempotency-Key` optional | `documents_create` | `documents.document.create` |
| read | `GET /api/{scope}/{folder}/{document}?include=meta` | `documents_read` | `documents.content.read` |
| edit | `PATCH /api/{scope}/{folder}/{document}` with `fields` (`title`, `purpose`, `summary`, at least one) in the body, the conflict token in `If-Match`, `Idempotency-Key` optional | `documents_edit`, the token as `conflict_token` | `documents.document.edit` |
| query | `GET /api/{scope}/{folder}?target=document`, with `page_size` (1 to 200, default 50), `sort` (`slug`, the default, or `created_at`), `direction` (`asc`, the default, or `desc`) and `after` | `documents_query` | `documents.content.read` |

A slug is unique per scope and folder and fixed once the document stands; a
second create on an occupied address is refused with `ADDRESS_OCCUPIED`. An
edit changes the head of a document under its conflict token: without one it
is refused with `CONFLICT_TOKEN_MISSING`, with one that is no longer current
with `CONFLICT_TOKEN_STALE`, which carries the document as it stands. An edit
that changes something raises the version and moves `updated_at` and the
token; one that changes nothing moves none of them. The slug and the language
are not changed by an edit, and `null` removes nothing. A query answers one
page `{objects, next_cursor}`; `next_cursor` is absent on the last page, and a
cursor is accepted only by the listing that handed it out.

Beside them the service serves its health routes under `/q/health`, its
declaration at `GET /api/declaration` and the caller's view at
`GET /api/whoami`.

The service resolves scopes against the platform's read contract, the view
`platform.scope_access`, and keeps no scope table of its own. The permissions
come from the system roles of the token: `owner` grants the three permissions
of the table above; `documents-reader` grants `documents.content.read` alone,
so its holder reads and lists, and a create or an edit of it in a scope it sees
is refused with `SCOPE_READ_ONLY`; a caller without a role of the service sees
no scope of it. A write to a locked or archived scope by a caller who may write
is refused with `SCOPE_LOCKED`. The platform's
schema and view stand before the service's first migration runs: the runtime
role `kumbuka_documents` holds `USAGE` on the schema `platform` and `SELECT` on
the view, and the migrator holds `USAGE` on the schema, because the policy of
the first migration names the view.

## Build and run

```
cd backend
mvn -B -ntp verify
```

`mvn verify` runs the service's own tests, the static probes of the kit, the
probe of the packaged program and, where Docker is reachable, the integration
tests, the black-box probes of the kit and the probes of the declaration.
`-DskipITs` leaves out what needs Docker.

The black-box probes run in the Failsafe execution `kumbuka-guards-probes`
after `package`. Each builds the image from `backend/src/main/docker/Dockerfile`
and `target/quarkus-app`, starts it beside PostgreSQL 16 and Keycloak with the
kit's test realms, and drives it over REST and MCP; the database probes read
what the image migrated. What they need of this service stands in the profile
(`settings.Image`, `Environment`, `Identity`, `Database`) and in the probe
fixture `backend/src/test/resources/kumbuka-guards-probe.yaml`: the calls, the
scopes, the grants of the runtime role, and the SQL under `probe/` that lays
down the roles, the platform's read contract and the seed. They need Docker;
without it each is reported as skipped. After them the board entry
`target/kumbuka-guards/board-entry.json` is written with `--check`, which fails
the build where a probe the profile binds is red or left no report.

The copies of the canonical sources are written, never edited by hand:

```
mvn org.codehaus.mojo:exec-maven-plugin:3.5.0:java \
    -Dexec.mainClass=ai.kumbuka.guards.templates.TemplateSync \
    -Dexec.classpathScope=test
```

The kit is resolved from GitHub Packages, which asks for a login even for a
public package (the repository `github` in `backend/pom.xml`).

The image needs PostgreSQL with the platform's read contract, the service's
two database roles and an OIDC issuer, all named by environment variables
`DOCUMENTS_*`
(`backend/src/main/resources/application.properties`); `ci/start-probe.sh`
starts it that way and asks it. The container listens on port 8080 only and
runs as a non-root user. TLS terminates in front of it.

## Release

A tag `vX.Y.Z` releases the library `ai.kumbuka:kumbuka-documents:X.Y.Z` to
GitHub Packages and the image `ghcr.io/kumbuka-ai/kumbuka-documents:vX.Y.Z`
to GHCR (`.github/workflows/release.yml`).

## Licence

GNU Affero General Public License v3.0 only; see `LICENSE`.
