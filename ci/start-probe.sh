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
# this script says the image runs it: one port, 8080, a non-root user, ready
# on /q/health/ready within a deadline, GET /api/declaration answered 200
# with the declaration of the service documents by the started container, and
# a document laid down, read back, edited under the token read and found by a
# query of its folder, through the started container.
#
# WHAT THE IMAGE NEEDS TO START. The service migrates and reads its database
# at the start and answers its routes only to a bearer token. Beside the image
# the script therefore starts, on a network of their own:
#   - PostgreSQL 16, with the two roles a deployment gives the service: the
#     runtime role kumbuka_documents and the migration role
#     documents_migrator, neither a superuser and neither BYPASSRLS;
#   - in it, the platform's read contract the service resolves its scopes
#     against, staged as the platform has it (the substrate): the schema
#     platform, owned by the platform's role kumbuka (neither a superuser nor
#     BYPASSRLS), its base tables of scopes and members under forced row level
#     security, and the view platform.scope_access with its own tenant and
#     subject predicate. The runtime role holds USAGE on the schema and SELECT
#     on the view, the migrator USAGE on the schema, to name the view in the
#     policy of V1. The service's migration creates none of it;
#   - Keycloak with a realm of this script, whose token the service accepts:
#     the declaration is served to an authenticated caller only (C5.2), so the
#     declaration cannot be asked for without an issuer. Its user holds the
#     realm role owner, from which the service takes its permissions.
# The edit is asked over MCP (POST /mcp, documents_edit): the busybox wget the
# questions are asked with sends GET and POST and no PATCH, and the tool is the
# same verb of the same verb surface as PATCH on REST.
# The image is started with the variables DOCUMENTS_* the configuration reads
# (backend/src/main/resources/application.properties). Every password here is
# a test credential of this script.
#
# The questions are asked from a second container that joins the network
# namespace of the service (--network container:), so 127.0.0.1:8080 is the
# service's own port, whatever the runner does with published ports. The
# second container is the same image: it carries busybox wget, so no further
# image is pulled for it.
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
SERVICE=documents

# Pinned by digest: what the probe starts beside the image does not move under it.
POSTGRES_IMAGE='postgres:16-alpine@sha256:38fc304aa5b136f221507ef048367b45c83eb46f171b72bb944de128966a79d6'
KEYCLOAK_IMAGE='quay.io/keycloak/keycloak:26.0@sha256:09a381c715ab0b111835b70f2905955274843a219c6f27efb348e4d9f4086858'

run="${GITHUB_RUN_ID:-local}-${GITHUB_RUN_ATTEMPT:-$$}"
name="kumbuka-documents-ci-$run"
database="kumbuka-documents-ci-db-$run"
issuer_host="kumbuka-documents-ci-kc-$run"
network="kumbuka-documents-ci-net-$run"

realm=documents-ci
client=documents-ci
client_secret=start-probe-test-only
user=start-probe
user_password=start-probe-test-only
audience=kumbuka-documents
tenant=00000000-0000-4000-8000-000000000001
scope=start-probe
scope_id=00000000-0000-4000-8000-000000000010
runtime_password=start-probe-test-only-runtime
migrator_password=start-probe-test-only-migrator

workdir="$(mktemp -d)"
cleanup() {
  echo "--- container log of the service (tail)"
  docker logs "$name" 2>&1 | tail -60 || true
  echo "--- container log of the issuer (tail)"
  docker logs "$issuer_host" 2>&1 | tail -15 || true
  docker rm -f "$name" "$database" "$issuer_host" >/dev/null 2>&1 || true
  docker network rm "$network" >/dev/null 2>&1 || true
  rm -rf "$workdir"
}
trap cleanup EXIT

# --- the image itself ---------------------------------------------------------
ports="$(docker image inspect "$IMAGE" --format '{{json .Config.ExposedPorts}}')"
image_user="$(docker image inspect "$IMAGE" --format '{{.Config.User}}')"
echo "exposed ports: $ports"
echo "user: $image_user"
[ "$ports" = '{"8080/tcp":{}}' ] \
  || { echo "::error::the image exposes $ports, not exactly 8080/tcp"; exit 1; }
case "$image_user" in
  ''|root|0|0:*|root:*) echo "::error::the image runs as '${image_user:-root}', not as a non-root user"; exit 1 ;;
esac

docker network create "$network" >/dev/null

# --- PostgreSQL, with the roles of a deployment -------------------------------
docker run -d --name "$database" --network "$network" \
  -e POSTGRES_PASSWORD=start-probe-test-only-superuser -e POSTGRES_DB="$SERVICE" \
  "$POSTGRES_IMAGE" >/dev/null
db_ready=""
for _ in $(seq 1 60); do
  if docker exec "$database" pg_isready -U postgres -d "$SERVICE" -h 127.0.0.1 >/dev/null 2>&1; then
    db_ready=yes; break
  fi
  sleep 1
done
[ -n "$db_ready" ] || { echo "::error::PostgreSQL did not accept connections within 60 s"; exit 1; }
docker exec "$database" psql -v ON_ERROR_STOP=1 -U postgres -d "$SERVICE" -c "
  CREATE ROLE documents_migrator LOGIN PASSWORD '$migrator_password' CREATEROLE NOSUPERUSER NOBYPASSRLS;
  CREATE ROLE kumbuka_$SERVICE LOGIN PASSWORD '$runtime_password' NOSUPERUSER NOBYPASSRLS;
  GRANT CREATE ON DATABASE $SERVICE TO documents_migrator;" >/dev/null
echo "database: $POSTGRES_IMAGE, roles documents_migrator and kumbuka_$SERVICE (NOSUPERUSER NOBYPASSRLS)"

# --- the platform's read contract (the substrate) -----------------------------
# The shape kumbuka-memory's substrate and the service's integration tests stage
# (backend/src/test/java/ai/kumbuka/documents/DatabaseResource.java).
docker exec -i "$database" psql -v ON_ERROR_STOP=1 -U postgres -d "$SERVICE" >/dev/null <<SQL
CREATE ROLE kumbuka NOLOGIN NOSUPERUSER NOBYPASSRLS;
CREATE SCHEMA platform AUTHORIZATION kumbuka;
REVOKE ALL ON SCHEMA platform FROM PUBLIC;
CREATE TABLE platform.scope (id uuid PRIMARY KEY, tenant_id uuid NOT NULL, slug text NOT NULL, kind text NOT NULL,
    archived boolean NOT NULL DEFAULT false, locked boolean NOT NULL DEFAULT false, created_by text);
CREATE TABLE platform.user_account (id bigserial PRIMARY KEY, tenant_id uuid NOT NULL, subject text NOT NULL,
    status text NOT NULL DEFAULT 'active', muted boolean NOT NULL DEFAULT false);
ALTER TABLE platform.scope ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.scope FORCE ROW LEVEL SECURITY;
CREATE POLICY scope_tenant_isolation ON platform.scope
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
ALTER TABLE platform.user_account ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.user_account FORCE ROW LEVEL SECURITY;
CREATE POLICY user_account_tenant_isolation ON platform.user_account
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE VIEW platform.scope_access AS
    SELECT s.id AS scope_id, s.tenant_id AS tenant_id, s.slug AS slug, s.archived AS archived, s.kind AS kind,
           s.locked AS locked, (NOT s.locked AND (s.kind = 'private' OR NOT ua.muted)) AS can_write
    FROM platform.scope s
    JOIN platform.user_account ua ON ua.tenant_id = s.tenant_id
    WHERE s.tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid
      AND ua.subject = NULLIF(current_setting('app.subject', true), '')
      AND ua.status = 'active'
      AND (s.kind <> 'private' OR s.created_by IS NULL
           OR s.created_by = NULLIF(current_setting('app.subject', true), ''));
ALTER TABLE platform.scope OWNER TO kumbuka;
ALTER TABLE platform.user_account OWNER TO kumbuka;
ALTER VIEW platform.scope_access OWNER TO kumbuka;
GRANT USAGE ON SCHEMA platform TO kumbuka_$SERVICE;
GRANT SELECT ON platform.scope_access TO kumbuka_$SERVICE;
GRANT USAGE ON SCHEMA platform TO documents_migrator;
INSERT INTO platform.scope (id, tenant_id, slug, kind) VALUES ('$scope_id', '$tenant', '$scope', 'project');
SQL
owner="$(docker exec "$database" psql -At -U postgres -d "$SERVICE" -c "
  SELECT r.rolname || ' ' || r.rolsuper || ' ' || r.rolbypassrls FROM pg_class c JOIN pg_roles r ON r.oid = c.relowner
  WHERE c.oid = 'platform.scope_access'::regclass")"
echo "substrate: platform.scope_access, owner $owner (name, superuser, bypassrls)"
[ "$owner" = "kumbuka false false" ] \
  || { echo "::error::the view platform.scope_access is owned by '$owner', not by kumbuka without superuser and bypassrls"; exit 1; }

# --- the issuer ---------------------------------------------------------------
cat > "$workdir/realm.json" <<EOF
{
  "realm": "$realm",
  "enabled": true,
  "sslRequired": "none",
  "roles": { "realm": [ { "name": "owner" } ] },
  "clients": [
    {
      "clientId": "$client",
      "enabled": true,
      "publicClient": false,
      "secret": "$client_secret",
      "standardFlowEnabled": false,
      "directAccessGrantsEnabled": true,
      "protocolMappers": [
        {
          "name": "service audience",
          "protocol": "openid-connect",
          "protocolMapper": "oidc-audience-mapper",
          "config": {
            "included.custom.audience": "$audience",
            "id.token.claim": "false",
            "access.token.claim": "true"
          }
        }
      ]
    }
  ],
  "users": [
    {
      "username": "$user",
      "email": "$user@example.invalid",
      "emailVerified": true,
      "firstName": "Start",
      "lastName": "Probe",
      "enabled": true,
      "requiredActions": [],
      "realmRoles": ["owner"],
      "credentials": [ { "type": "password", "value": "$user_password", "temporary": false } ]
    }
  ]
}
EOF
# The image has no import directory before its first start, so docker cp has no
# place to put the realm; the container writes it there itself, from the
# variable, and then starts the issuer with the import.
docker run -d --name "$issuer_host" --network "$network" \
  -e KC_BOOTSTRAP_ADMIN_USERNAME=admin -e KC_BOOTSTRAP_ADMIN_PASSWORD=start-probe-test-only-admin \
  -e KC_HOSTNAME="http://$issuer_host:8080" \
  -e START_PROBE_REALM="$(cat "$workdir/realm.json")" \
  --entrypoint /bin/bash "$KEYCLOAK_IMAGE" -c \
  "mkdir -p /opt/keycloak/data/import && printf '%s' \"\$START_PROBE_REALM\" > /opt/keycloak/data/import/$realm.json \
   && exec /opt/keycloak/bin/kc.sh start-dev --import-realm --http-port=8080" >/dev/null
ISSUER="http://$issuer_host:8080/realms/$realm"

# fetch <container> <url> [wget option]...: prints the HTTP status code on the
# first line and the body after it, asked from inside the network namespace of
# <container>. busybox wget writes the response headers to stderr with -S and
# exits non-zero on a status >= 400.
fetch() {
  local container="$1" url="$2"
  shift 2
  docker run --rm --network "container:$container" --entrypoint sh "$IMAGE" -c '
    url="$1"; shift
    wget -q -S -O /tmp/body "$@" "$url" 2>/tmp/headers || true
    sed -n "s#^ *HTTP/[0-9.]* \([0-9][0-9]*\).*#\1#p" /tmp/headers | tail -1
    cat /tmp/body 2>/dev/null || true
  ' fetch "$url" "$@"
}

issuer_ready=""
for _ in $(seq 1 120); do
  if [ "$(docker inspect -f '{{.State.Running}}' "$issuer_host")" != true ]; then
    echo "::error::the issuer exited before it served its realm"
    exit 1
  fi
  if [ "$(fetch "$issuer_host" "http://127.0.0.1:8080/realms/$realm/.well-known/openid-configuration" | sed -n 1p)" = 200 ]; then
    issuer_ready=yes; break
  fi
  sleep 1
done
[ -n "$issuer_ready" ] || { echo "::error::the issuer did not serve its realm within 120 s"; exit 1; }
echo "issuer: $KEYCLOAK_IMAGE, realm $realm"

# --- the service ----------------------------------------------------------------
docker run -d --name "$name" --network "$network" \
  -e DOCUMENTS_DB_JDBC_URL="jdbc:postgresql://$database:5432/$SERVICE" \
  -e DOCUMENTS_DB_USERNAME="kumbuka_$SERVICE" \
  -e DOCUMENTS_DB_PASSWORD="$runtime_password" \
  -e DOCUMENTS_MIGRATOR_USERNAME=documents_migrator \
  -e DOCUMENTS_MIGRATOR_PASSWORD="$migrator_password" \
  -e DOCUMENTS_OIDC_ISSUER="$ISSUER" \
  -e DOCUMENTS_OIDC_AUDIENCE="$audience" \
  -e DOCUMENTS_TENANT_ID="$tenant" \
  "$IMAGE" >/dev/null

# ask <path> [wget option]...: the same, asked of the service on its own port.
ask() {
  local path="$1"
  shift
  fetch "$name" "http://127.0.0.1:8080$path" "$@"
}

ready=""
for _ in $(seq 1 90); do
  if [ "$(docker inspect -f '{{.State.Running}}' "$name")" != true ]; then
    echo "::error::the container exited before it became ready"
    exit 1
  fi
  if [ "$(ask /q/health/ready | sed -n 1p)" = 200 ]; then ready=yes; break; fi
  sleep 1
done
[ -n "$ready" ] || { echo "::error::the container did not report ready on /q/health/ready within 90 s"; exit 1; }
echo "GET /q/health/ready -> 200"

# Without a token the declaration is refused, with the challenge (C5.2, C15.4).
anonymous="$(ask /api/declaration | sed -n 1p)"
echo "GET /api/declaration without a token -> $anonymous"
[ "$anonymous" = 401 ] \
  || { echo "::error::GET /api/declaration without a token answered $anonymous, not 401"; exit 1; }

grant="$(fetch "$name" "$ISSUER/protocol/openid-connect/token" \
  --post-data "grant_type=password&client_id=$client&client_secret=$client_secret&username=$user&password=$user_password")"
[ "$(printf '%s\n' "$grant" | sed -n 1p)" = 200 ] \
  || { echo "::error::the issuer handed out no token: $(printf '%s\n' "$grant" | sed -n 1p)"; exit 1; }
token="$(printf '%s\n' "$grant" | tail -n +2 | jq -r '.access_token')"

answer="$(ask /api/declaration --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$answer" | sed -n 1p)"
body="$(printf '%s\n' "$answer" | tail -n +2)"
echo "GET /api/declaration -> $status $(jq -c '{service, scheme, shape_version, version}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::GET /api/declaration answered $status, not 200"; exit 1; }
jq -e --arg service "$SERVICE" '.service == $service and .scheme == $service' <<<"$body" >/dev/null \
  || { echo "::error::GET /api/declaration does not declare the service $SERVICE"; exit 1; }

# A document laid down and read back by the started image, through the scope of
# the substrate: the migration, the policies, the grants and the read contract
# under the real roles. The token's subject is made a member of the tenant, and
# its realm role owner, the system role platform.SystemRoles maps to the three
# permissions of the service, must be in the token.
subject="$(printf '%s' "$token" | cut -d. -f2 | tr '_-' '/+' | awk '{ while (length($0) % 4) $0 = $0 "="; print }' \
  | base64 -d 2>/dev/null | jq -r '.sub // empty')"
[ -n "$subject" ] || { echo "::error::the token carries no subject"; exit 1; }
roles="$(printf '%s' "$token" | cut -d. -f2 | tr '_-' '/+' | awk '{ while (length($0) % 4) $0 = $0 "="; print }' \
  | base64 -d 2>/dev/null | jq -c '.realm_access.roles // []')"
echo "token: realm roles $roles"
jq -e 'index("owner") != null' <<<"$roles" >/dev/null \
  || { echo "::error::the token carries no realm role owner"; exit 1; }
docker exec "$database" psql -v ON_ERROR_STOP=1 -U postgres -d "$SERVICE" -c "
  INSERT INTO platform.user_account (tenant_id, subject) VALUES ('$tenant', '$subject')" >/dev/null
created="$(ask "/api/$scope/default" --header "Authorization: Bearer $token" \
  --header "Content-Type: application/json" \
  --post-data '{"slug":"start-probe","fields":{"title":"Start probe","purpose":"Proves the started image.","language":"en"}}')"
status="$(printf '%s\n' "$created" | sed -n 1p)"
body="$(printf '%s\n' "$created" | tail -n +2)"
echo "POST /api/$scope/default -> $status $(jq -c '{address, conflict_token}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 201 ] \
  || { echo "::error::POST /api/$scope/default answered $status, not 201"; exit 1; }
address="$(jq -r '.address' <<<"$body")"
[ "$address" = "documents://$scope/default/start-probe" ] \
  || { echo "::error::the document was laid down at '$address'"; exit 1; }
read_back="$(ask "/api/$scope/default/start-probe?include=meta" --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$read_back" | sed -n 1p)"
body="$(printf '%s\n' "$read_back" | tail -n +2)"
echo "GET /api/$scope/default/start-probe?include=meta -> $status $(jq -c '{address, title: .fields.title}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::GET /api/$scope/default/start-probe answered $status, not 200"; exit 1; }
jq -e --arg address "$address" '.address == $address and .fields.title == "Start probe"' <<<"$body" >/dev/null \
  || { echo "::error::the document read back is not the one laid down"; exit 1; }
read_token="$(jq -r '.conflict_token' <<<"$body")"
[ -n "$read_token" ] && [ "$read_token" != null ] \
  || { echo "::error::the document read back carries no conflict token"; exit 1; }

# The document edited under the token read: the version rises to 2, the title is
# the new one, and the token moves (REA-0001 S6, C10.1).
edit_request="$(jq -cn --arg address "$address" --arg token "$read_token" '{jsonrpc: "2.0", id: 1,
  method: "tools/call", params: {name: "documents_edit", arguments: {address: $address, conflict_token: $token,
  fields: {title: "Start probe, edited"}}}}')"
edited="$(ask /mcp --header "Authorization: Bearer $token" --header "Content-Type: application/json" \
  --post-data "$edit_request")"
status="$(printf '%s\n' "$edited" | sed -n 1p)"
body="$(printf '%s\n' "$edited" | tail -n +2)"
echo "POST /mcp documents_edit -> $status $(jq -c '{isError: .result.isError, version: .result.structuredContent.fields.version, conflict_token: .result.structuredContent.conflict_token}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::POST /mcp documents_edit answered $status, not 200"; exit 1; }
jq -e --arg address "$address" --arg token "$read_token" '.result.isError == false
  and .result.structuredContent.address == $address
  and .result.structuredContent.fields.title == "Start probe, edited"
  and .result.structuredContent.fields.version == 2
  and .result.structuredContent.conflict_token != $token' <<<"$body" >/dev/null \
  || { echo "::error::documents_edit did not change the document under the token read: $(printf '%s' "$body" | head -c 300)"; exit 1; }

# The folder listed by query: the document is on the page, as edited.
listed="$(ask "/api/$scope/default?target=document" --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$listed" | sed -n 1p)"
body="$(printf '%s\n' "$listed" | tail -n +2)"
echo "GET /api/$scope/default?target=document -> $status $(jq -c '{objects: [.objects[] | {address, title: .fields.title, version: .fields.version}], next_cursor}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::GET /api/$scope/default?target=document answered $status, not 200"; exit 1; }
jq -e --arg address "$address" '[.objects[] | select(.address == $address
  and .fields.title == "Start probe, edited" and .fields.version == 2)] | length == 1' <<<"$body" >/dev/null \
  || { echo "::error::the query of the folder does not find the edited document"; exit 1; }
echo "GREEN: the started image is ready, serves the declaration of the service $SERVICE, lays down and reads back a document, edits it under the token read and finds it by a query of its folder"
