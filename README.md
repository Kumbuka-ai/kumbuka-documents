<!--
  Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
  SPDX-License-Identifier: AGPL-3.0-only
  This file is part of Kumbuka and is licensed under the GNU Affero
  General Public License v3.0 only. See the LICENSE file in the
  repository root for the full licence text.
-->
# kumbuka-documents

The documents service of Kumbuka.

## State: skeleton on the guard kit, without a kind of object

This repository holds the skeleton of the service, not yet the service. It is
a single Quarkus module under `backend/`, written from the service skeleton of
the conformance kit [kumbuka-guards](https://github.com/Kumbuka-ai/kumbuka-guards)
and checked by it:

- the kit is pinned in test scope (`backend/pom.xml`, `kumbuka-guards.version`)
  and never reaches the image;
- the guard profile `backend/src/test/resources/kumbuka-guards.yaml` says what
  the service is and declares every departure with its reason;
- the code every service must carry alike (the tenancy template, the page,
  the canonical JSON form of the declaration's version, the types of the log
  facades) is a copy written by the kit's sync tool, and the kit's drift probe
  compares it with the kit.

The service carries no kind of object, no call on one, and no schema yet:
no migration, no table. It serves its health routes under `/q/health`, its
declaration at `GET /api/declaration`, the caller's view at `GET /api/whoami`
and the MCP protocol at `POST /mcp` without a tool. The first kind of object
arrives with its schema in a later step, and with it the departures of the
profile that exist only because there is none yet fall.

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

The image needs PostgreSQL, the service's two database roles and an OIDC
issuer, all named by environment variables `DOCUMENTS_*`
(`backend/src/main/resources/application.properties`); `ci/start-probe.sh`
starts it that way and asks it. The container listens on port 8080 only and
runs as a non-root user. TLS terminates in front of it.

## Release

A tag `vX.Y.Z` releases the library `ai.kumbuka:kumbuka-documents:X.Y.Z` to
GitHub Packages and the image `ghcr.io/kumbuka-ai/kumbuka-documents:vX.Y.Z`
to GHCR (`.github/workflows/release.yml`).

## Licence

GNU Affero General Public License v3.0 only; see `LICENSE`.
