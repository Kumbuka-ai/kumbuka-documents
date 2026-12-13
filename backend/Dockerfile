# syntax=docker/dockerfile:1
# Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
# SPDX-License-Identifier: AGPL-3.0-only
# This file is part of Kumbuka and is licensed under the GNU Affero
# General Public License v3.0 only. See the LICENSE file in the
# repository root for the full licence text.
# ---------------------------------------------------------------------------
# The documents service — multi-stage build, the arrangement of kumbuka-memory.
#
# stage 1  Maven and a JDK build the Quarkus fast-jar. Only the POM is copied
#          first, so the dependency layer survives a source change that does
#          not touch dependencies.
# stage 2  A JRE carrying the fast-jar payload and nothing else.
#
# The image contains no credential and no hostname.
# ---------------------------------------------------------------------------

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /work

COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline -DskipTests || true

COPY src src

# Tests are not run here: the pipeline runs the suite before the image is
# built, and the release workflow runs it again at the tag.
RUN mvn -B -ntp package -DskipTests

# ---------------------------------------------------------------------------

# The application, and nothing else: the fast-jar layout at the root.
#
# TWO WAYS IN, ONE FILE. CI and the release never compile in this Dockerfile:
# they run the suite in the job and pass its output as a named context,
#   --build-context app=backend/target/quarkus-app
# which REPLACES this stage, so neither it nor the Maven stage runs and the
# image carries exactly the build the suite tested. Locally, `docker build`
# with no context builds it from the Maven stage.
FROM scratch AS app
COPY --from=build /work/target/quarkus-app/ /

# ---------------------------------------------------------------------------

FROM eclipse-temurin:21-jre-alpine

# Patch the base image's OS packages before anything else lands: a base image
# is rebuilt on its own schedule and routinely carries a package whose fix is
# already published.
RUN apk --no-cache upgrade
WORKDIR /app

COPY --from=app /lib/     /app/lib/
COPY --from=app /*.jar    /app/
COPY --from=app /app/     /app/app/
COPY --from=app /quarkus/ /app/quarkus/

# The one port: the REST surface under /api and the health routes under
# /q/health. TLS terminates in front of the service; the port is not published
# at the edge.
EXPOSE 8080
ENV LANG=en_US.UTF-8 LANGUAGE=en_US:en
USER 1000

ENTRYPOINT ["java", "-jar", "/app/quarkus-run.jar"]
