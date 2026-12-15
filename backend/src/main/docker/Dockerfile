# Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
# SPDX-License-Identifier: AGPL-3.0-only
# This file is part of Kumbuka and is licensed under the GNU Affero
# General Public License v3.0 only. See the LICENSE file in the
# repository root for the full licence text.

# The image of the documents service, built from target/quarkus-app, which Maven
# has built already: the runtime stage of C24.1. The black-box probes of the kit
# build it from here (settings.Image of src/test/resources/kumbuka-guards.yaml).
# It is the runtime stage of backend/Dockerfile, which the workflows build, on
# the same base and with the same patch of the base image's packages.
FROM eclipse-temurin:21-jre-alpine
RUN apk --no-cache upgrade
ENV LANG=en_US.UTF-8
WORKDIR /deployments
COPY --chown=1000 lib/ /deployments/lib/
COPY --chown=1000 app/ /deployments/app/
COPY --chown=1000 quarkus/ /deployments/quarkus/
COPY --chown=1000 quarkus-run.jar /deployments/quarkus-run.jar
USER 1000
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/deployments/quarkus-run.jar"]
