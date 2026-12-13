<!--
  Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
  SPDX-License-Identifier: AGPL-3.0-only
  This file is part of Kumbuka and is licensed under the GNU Affero
  General Public License v3.0 only. See the LICENSE file in the
  repository root for the full licence text.
-->
# kumbuka-documents

The documents service of Kumbuka.

## State: scaffold

This repository holds a scaffold, not the service. It is a single Quarkus
module under `backend/` that answers one request:

```
GET /api/hello  ->  200 {"service":"documents","edition":"community"}
```

and serves its health routes under `/q/health`. There is no domain, no
persistence and no identity yet. The scaffold exists so that the build, the
image, the release and the consumption of the released library by the
enterprise edition run end to end before the service itself is built; the
first real build replaces every class in it.

## Build and run

```
cd backend
mvn -B -ntp verify
docker build --build-context app=target/quarkus-app -t kumbuka-documents .
docker run --rm -p 8080:8080 kumbuka-documents
curl http://localhost:8080/api/hello
```

The container listens on port 8080 only and runs as a non-root user. TLS
terminates in front of it.

## Release

A tag `vX.Y.Z` releases the library `ai.kumbuka:kumbuka-documents:X.Y.Z` to
GitHub Packages and the image `ghcr.io/kumbuka-ai/kumbuka-documents:vX.Y.Z`
to GHCR (`.github/workflows/release.yml`).

## Licence

GNU Affero General Public License v3.0 only; see `LICENSE`.
