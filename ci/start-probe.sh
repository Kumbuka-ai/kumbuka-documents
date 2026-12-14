#!/usr/bin/env bash
# Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
# SPDX-License-Identifier: AGPL-3.0-only
# This file is part of Kumbuka and is licensed under the GNU Affero
# General Public License v3.0 only. See the LICENSE file in the
# repository root for the full licence text.
#
# AN IMAGE THAT DOES NOT START IS NEVER GREEN.
#
#   ci/start-probe.sh <image-ref>
#
# The start file check in the workflow says the application is in the image;
# this script says the image runs it: one port, 8080, a non-root user, and
# GET /api/hello answered 200 with the expected body by the started container.
#
# The question is asked from a second container that joins the network
# namespace of the first (--network container:), so 127.0.0.1:8080 is the
# service's own port, whatever the runner does with published ports. The
# second container is the same image: it carries busybox wget, so no further
# image is pulled.
#
# The script lives outside .github/ on purpose: what the started service is
# asked, and what it must answer, changes with the service, and changing it
# must not need a change to a workflow file.
set -euo pipefail

if [ "$#" -ne 1 ] || [ -z "$1" ]; then
  echo "usage: $0 <image-ref>" >&2
  exit 2
fi
IMAGE="$1"
EXPECTED='{"service":"documents","edition":"red-probe"}'

name="kumbuka-documents-ci-${GITHUB_RUN_ID:-local}-${GITHUB_RUN_ATTEMPT:-$$}"
cleanup() {
  echo "--- container log (tail)"
  docker logs "$name" 2>&1 | tail -40 || true
  docker rm -f "$name" >/dev/null 2>&1 || true
}
trap cleanup EXIT

ports="$(docker image inspect "$IMAGE" --format '{{json .Config.ExposedPorts}}')"
user="$(docker image inspect "$IMAGE" --format '{{.Config.User}}')"
echo "exposed ports: $ports"
echo "user: $user"
[ "$ports" = '{"8080/tcp":{}}' ] \
  || { echo "::error::the image exposes $ports, not exactly 8080/tcp"; exit 1; }
case "$user" in
  ''|root|0|0:*|root:*) echo "::error::the image runs as '${user:-root}', not as a non-root user"; exit 1 ;;
esac

docker run -d --name "$name" "$IMAGE" >/dev/null
# ask <path>: prints the HTTP status code on the first line and the body after
# it. busybox wget writes the response headers to stderr with -S and exits
# non-zero on a status >= 400.
ask() {
  docker run --rm --network "container:$name" --entrypoint sh "$IMAGE" -c '
    wget -q -S -O /tmp/body "http://127.0.0.1:8080$1" 2>/tmp/headers || true
    sed -n "s#^ *HTTP/[0-9.]* \([0-9][0-9]*\).*#\1#p" /tmp/headers | tail -1
    cat /tmp/body 2>/dev/null || true
  ' ask "$1"
}

ready=""
for _ in $(seq 1 60); do
  if [ "$(docker inspect -f '{{.State.Running}}' "$name")" != true ]; then
    echo "::error::the container exited before it became ready"
    exit 1
  fi
  if [ "$(ask /q/health/ready | sed -n 1p)" = 200 ]; then ready=yes; break; fi
  sleep 1
done
[ -n "$ready" ] || { echo "::error::the container did not report ready on /q/health/ready within 60 s"; exit 1; }

answer="$(ask /api/hello)"
status="$(printf '%s\n' "$answer" | sed -n 1p)"
body="$(printf '%s\n' "$answer" | tail -n +2)"
echo "GET /api/hello -> $status $body"
[ "$status" = 200 ] \
  || { echo "::error::GET /api/hello answered $status, not 200"; exit 1; }
jq -e --argjson want "$EXPECTED" '. == $want' <<<"$body" >/dev/null \
  || { echo "::error::GET /api/hello answered '$body', not $EXPECTED"; exit 1; }
echo "GREEN: the started image answers GET /api/hello with 200 and $EXPECTED"
