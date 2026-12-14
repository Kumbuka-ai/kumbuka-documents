<!--
  Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
  SPDX-License-Identifier: AGPL-3.0-only
  This file is part of Kumbuka and is licensed under the GNU Affero
  General Public License v3.0 only. See the LICENSE file in the
  repository root for the full licence text.
-->
# kumbuka-documents

The documents service of Kumbuka.

## State: documents in the folder default, created and read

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
`default`; further folders come later. Two calls, the same on REST and MCP:

| Call | REST | MCP | Permission |
|---|---|---|---|
| create | `POST /api/{scope}/{folder}` with `slug` and `fields` (`title`, `purpose`, `language`) in the body, `Idempotency-Key` optional | `documents_create` | `documents.document.create` |
| read | `GET /api/{scope}/{folder}/{document}?include=meta` | `documents_read` | `documents.content.read` |

A slug is unique per scope and folder and fixed once the document stands; a
second create on an occupied address is refused with `ADDRESS_OCCUPIED`.
Beside them the service serves its health routes under `/q/health`, its
declaration at `GET /api/declaration` and the caller's view at
`GET /api/whoami`.

The service resolves scopes against the platform's read contract, the view
`platform.scope_access`, and keeps no scope table of its own. The permissions
come from the system roles of the token: `owner` grants both permissions of the
table above; a caller without a role of the service sees no scope of it. A
write to a locked or archived scope is refused with `SCOPE_LOCKED`. The platform's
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
tests and the probes of the declaration. `-DskipITs` leaves out what needs
Docker. The copies of the canonical sources are written, never edited by hand:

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
