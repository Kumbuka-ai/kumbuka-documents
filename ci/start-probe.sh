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
# query of its folder -- also filtered by its slug and counted, in the query
# and in the body of $query, selected to its title alone, naming what it
# left out under omitted, and expanded one level along its outgoing edges,
# with edges and remaining under expanded, also with the option select=title
# and with the option filter=title ne 'x' of the relation accepted and
# answered in the same shape --, a section
# written on it and
# found by a query of
# the target section filtered on document/slug, and with its purpose in the
# catalogue of its scope, whose
# folders name default, through the started container; a tag the scope declares
# attached to it and read back, an undeclared one refused with
# VALUE_UNDECLARED, the tag detached and the document read without it; a
# summary derived on it and read back under derived, not stale; then
# moved into the trash under the token of the edit, which the tags left
# standing, its restore refused with ACTOR_DELEGATED to the token of a client that
# is not the console and admitted to the token of the console's client, moved
# into the trash again, emptied, and read as absent.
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
#     subject predicate, and the vocabulary of tags as the migration
#     V26__platform_tag_vocabulary.sql of kumbuka-server lays it down: the
#     table platform.tag under forced row level security and the view
#     platform.tag_access joined with platform.scope_access, owned by kumbuka.
#     The runtime role holds USAGE on the schema and SELECT on the two views
#     and nothing on the tables, the migrator USAGE on the schema, to name the
#     view in the policy of V1. The service's migration creates none of it;
#   - Keycloak with a realm of this script, whose token the service accepts:
#     the declaration is served to an authenticated caller only (C5.2), so the
#     declaration cannot be asked for without an issuer. Its user holds the
#     realm role owner, from which the service takes its permissions. The realm
#     has two clients: the one every call above uses, and the console's, whose
#     client id the image is given as DOCUMENTS_CONSOLE_CLIENT_ID; the
#     administration surface admits a call from the console's client without a
#     delegated identity alone, and the claim azp of a token names its client.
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
console_client=documents-ci-console
console_secret=start-probe-test-only-console
user=start-probe
user_password=start-probe-test-only
audience=kumbuka-documents
tenant=00000000-0000-4000-8000-000000000001
scope=start-probe
scope_id=00000000-0000-4000-8000-000000000010
tag=start-probe-tag
undeclared_tag=start-probe-undeclared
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
CREATE TABLE platform.tag (
    id           uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id    uuid        NOT NULL,
    scope_id     uuid        NOT NULL REFERENCES platform.scope(id) ON DELETE CASCADE,
    token        text        NOT NULL
                 CONSTRAINT tag_token_format CHECK (token ~ '^[a-z0-9][a-z0-9:-]{0,62}\$'),
    description  text        NULL
                 CONSTRAINT tag_description_length CHECK (char_length(description) <= 500),
    status       text        NOT NULL DEFAULT 'declared'
                 CONSTRAINT tag_status_values CHECK (status IN ('declared', 'withdrawn')),
    created_by   text        NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    withdrawn_at timestamptz NULL,
    CONSTRAINT uq_tag_scope_token UNIQUE (scope_id, token)
);
ALTER TABLE platform.tag ENABLE ROW LEVEL SECURITY;
ALTER TABLE platform.tag FORCE ROW LEVEL SECURITY;
CREATE POLICY tag_tenant_isolation ON platform.tag
    USING (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid);
CREATE VIEW platform.tag_access AS
    SELECT t.id AS tag_id, t.scope_id AS scope_id, t.token AS token, t.description AS description,
           t.status AS status
    FROM platform.tag t
    JOIN platform.scope_access sa ON sa.scope_id = t.scope_id;
ALTER TABLE platform.tag OWNER TO kumbuka;
ALTER VIEW platform.tag_access OWNER TO kumbuka;
GRANT USAGE ON SCHEMA platform TO kumbuka_$SERVICE;
GRANT SELECT ON platform.scope_access TO kumbuka_$SERVICE;
GRANT SELECT ON platform.tag_access TO kumbuka_$SERVICE;
GRANT USAGE ON SCHEMA platform TO documents_migrator;
INSERT INTO platform.scope (id, tenant_id, slug, kind) VALUES ('$scope_id', '$tenant', '$scope', 'project');
INSERT INTO platform.tag (tenant_id, scope_id, token, created_by)
    VALUES ('$tenant', '$scope_id', '$tag', 'start-probe');
SQL
owner="$(docker exec "$database" psql -At -U postgres -d "$SERVICE" -c "
  SELECT r.rolname || ' ' || r.rolsuper || ' ' || r.rolbypassrls FROM pg_class c JOIN pg_roles r ON r.oid = c.relowner
  WHERE c.oid = 'platform.scope_access'::regclass")"
echo "substrate: platform.scope_access, owner $owner (name, superuser, bypassrls)"
[ "$owner" = "kumbuka false false" ] \
  || { echo "::error::the view platform.scope_access is owned by '$owner', not by kumbuka without superuser and bypassrls"; exit 1; }
tag_owner="$(docker exec "$database" psql -At -U postgres -d "$SERVICE" -c "
  SELECT r.rolname || ' ' || r.rolsuper || ' ' || r.rolbypassrls FROM pg_class c JOIN pg_roles r ON r.oid = c.relowner
  WHERE c.oid = 'platform.tag_access'::regclass")"
echo "substrate: platform.tag_access, owner $tag_owner (name, superuser, bypassrls), the tag $tag declared in $scope"
[ "$tag_owner" = "kumbuka false false" ] \
  || { echo "::error::the view platform.tag_access is owned by '$tag_owner', not by kumbuka without superuser and bypassrls"; exit 1; }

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
    },
    {
      "clientId": "$console_client",
      "enabled": true,
      "publicClient": false,
      "secret": "$console_secret",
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
  -e DOCUMENTS_CONSOLE_CLIENT_ID="$console_client" \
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
# its realm role owner, the system role platform.SystemRoles maps to every
# permission of the service, must be in the token.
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
edited_token="$(jq -r '.result.structuredContent.conflict_token' <<<"$(printf '%s\n' "$edited" | tail -n +2)")"

# The query with a selection (REA-0001 S8): select=title carries the title
# alone under fields, the version of the standard selection left out, which
# the object names under omitted beside its fields, and title not, on a page of
# exactly objects and next_cursor (C9.2).
selected="$(ask "/api/$scope/default?target=document&filter=slug%20eq%20%27start-probe%27&select=title" \
  --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$selected" | sed -n 1p)"
body="$(printf '%s\n' "$selected" | tail -n +2)"
echo "GET /api/$scope/default?target=document&filter=slug eq 'start-probe'&select=title -> $status $(jq -c '{objects: [.objects[] | {address, fields, omitted}], members: keys}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::the query with select=title answered $status, not 200"; exit 1; }
jq -e --arg address "$address" '[.objects[] | .address] == [$address]
  and .objects[0].fields == {title: "Start probe, edited"}
  and ((.objects[0].omitted // []) | index("version")) != null
  and ((.objects[0].omitted // []) | index("title")) == null
  and (keys - ["objects", "next_cursor"]) == []' <<<"$body" >/dev/null \
  || { echo "::error::the query with select=title does not carry the title alone, with version and not title under omitted, on a page of objects and next_cursor"; exit 1; }

# The query with an expansion (REA-0001 S8): expand=outgoing(levels=1) on the
# document laid down carries expanded beside its fields, with the member
# outgoing alone, and in it edges, a list, and remaining, a number, on a page
# of exactly objects and next_cursor (C9.2).
expanded="$(ask "/api/$scope/default?target=document&filter=slug%20eq%20%27start-probe%27&expand=outgoing%28levels%3D1%29" \
  --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$expanded" | sed -n 1p)"
body="$(printf '%s\n' "$expanded" | tail -n +2)"
echo "GET /api/$scope/default?target=document&filter=slug eq 'start-probe'&expand=outgoing(levels=1) -> $status $(jq -c '{objects: [.objects[] | {address, expanded}], members: keys}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::the query with expand=outgoing(levels=1) answered $status, not 200"; exit 1; }
jq -e --arg address "$address" '[.objects[] | .address] == [$address]
  and (.objects[0].expanded | keys) == ["outgoing"]
  and (.objects[0].expanded.outgoing | keys) == ["edges", "remaining"]
  and (.objects[0].expanded.outgoing.edges | type) == "array"
  and (.objects[0].expanded.outgoing.remaining | type) == "number"
  and (keys - ["objects", "next_cursor"]) == []' <<<"$body" >/dev/null \
  || { echo "::error::the query with expand=outgoing(levels=1) does not carry expanded.outgoing with edges and remaining on a page of objects and next_cursor"; exit 1; }

# The query with a selection per relation (REA-0001 S8):
# expand=outgoing(levels=1;select=title) on the document laid down answers 200
# and carries expanded with the member outgoing alone, and in it edges, a list,
# and remaining, a number, on a page of exactly objects and next_cursor (C9.2):
# the image takes the option; what it chooses is the integration tests' to show.
selected="$(ask "/api/$scope/default?target=document&filter=slug%20eq%20%27start-probe%27&expand=outgoing%28levels%3D1%3Bselect%3Dtitle%29" \
  --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$selected" | sed -n 1p)"
body="$(printf '%s\n' "$selected" | tail -n +2)"
echo "GET /api/$scope/default?target=document&filter=slug eq 'start-probe'&expand=outgoing(levels=1;select=title) -> $status $(jq -c '{objects: [.objects[] | {address, expanded}], members: keys}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::the query with expand=outgoing(levels=1;select=title) answered $status, not 200"; exit 1; }
jq -e --arg address "$address" '[.objects[] | .address] == [$address]
  and (.objects[0].expanded | keys) == ["outgoing"]
  and (.objects[0].expanded.outgoing | keys) == ["edges", "remaining"]
  and (.objects[0].expanded.outgoing.edges | type) == "array"
  and (.objects[0].expanded.outgoing.remaining | type) == "number"
  and (keys - ["objects", "next_cursor"]) == []' <<<"$body" >/dev/null \
  || { echo "::error::the query with expand=outgoing(levels=1;select=title) does not carry expanded.outgoing with edges and remaining on a page of objects and next_cursor"; exit 1; }

# The query with a filter per relation (REA-0001 S8):
# expand=outgoing(levels=1;filter=title ne 'x') on the document laid down
# answers 200 and carries expanded with the member outgoing alone, and in it
# edges, a list, and remaining, a number, on a page of exactly objects and
# next_cursor (C9.2): the image takes the option and holds the filter in its
# statements; which edges it lets through is the integration tests' to show.
narrowed="$(ask "/api/$scope/default?target=document&filter=slug%20eq%20%27start-probe%27&expand=outgoing%28levels%3D1%3Bfilter%3Dtitle%20ne%20%27x%27%29" \
  --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$narrowed" | sed -n 1p)"
body="$(printf '%s\n' "$narrowed" | tail -n +2)"
echo "GET /api/$scope/default?target=document&filter=slug eq 'start-probe'&expand=outgoing(levels=1;filter=title ne 'x') -> $status $(jq -c '{objects: [.objects[] | {address, expanded}], members: keys}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::the query with expand=outgoing(levels=1;filter=title ne 'x') answered $status, not 200"; exit 1; }
jq -e --arg address "$address" '[.objects[] | .address] == [$address]
  and (.objects[0].expanded | keys) == ["outgoing"]
  and (.objects[0].expanded.outgoing | keys) == ["edges", "remaining"]
  and (.objects[0].expanded.outgoing.edges | type) == "array"
  and (.objects[0].expanded.outgoing.remaining | type) == "number"
  and (keys - ["objects", "next_cursor"]) == []' <<<"$body" >/dev/null \
  || { echo "::error::the query with expand=outgoing(levels=1;filter=title ne 'x') does not carry expanded.outgoing with edges and remaining on a page of objects and next_cursor"; exit 1; }

# The query filtered and counted (REA-0001 S8): a filter on the slug of the
# document laid down, with count, finds exactly it and counts 1, in the query
# and with the same arguments in the body of $query.
filtered="$(ask "/api/$scope/default?target=document&filter=slug%20eq%20%27start-probe%27&count=true" \
  --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$filtered" | sed -n 1p)"
body="$(printf '%s\n' "$filtered" | tail -n +2)"
echo "GET /api/$scope/default?target=document&filter=slug eq 'start-probe'&count=true -> $status $(jq -c '{objects: [.objects[] | .address], count}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::the filtered query answered $status, not 200"; exit 1; }
jq -e --arg address "$address" '[.objects[] | .address] == [$address] and .count == 1' <<<"$body" >/dev/null \
  || { echo "::error::the filtered query does not find exactly the document laid down with count 1"; exit 1; }
filtered="$(ask "/api/$scope/default/\$query" --header "Authorization: Bearer $token" \
  --header "Content-Type: application/json" \
  --post-data '{"target":"document","filter":"slug eq '"'"'start-probe'"'"'","count":true}')"
status="$(printf '%s\n' "$filtered" | sed -n 1p)"
body="$(printf '%s\n' "$filtered" | tail -n +2)"
echo "POST /api/$scope/default/\$query -> $status $(jq -c '{objects: [.objects[] | .address], count}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::POST /api/$scope/default/\$query answered $status, not 200"; exit 1; }
jq -e --arg address "$address" '[.objects[] | .address] == [$address] and .count == 1' <<<"$body" >/dev/null \
  || { echo "::error::\$query does not find exactly the document laid down with count 1"; exit 1; }

# The query of the sections (REA-0001 S8): the document holds no section at this
# point of the probe, so one is written on it first, through the tool, which
# takes the same arguments as PUT; the query with the target section and a
# filter on document/slug then finds exactly that section, counted 1, with the
# title of its document and the state of its machine-maintained summary. The
# new section moves the time and the conflict token of the document and not its
# version (REA-0001 S7), so the token the steps below work under is read again.
write_request="$(jq -cn --arg address "$address/intro" '{jsonrpc: "2.0", id: 1, method: "tools/call",
  params: {name: "documents_write", arguments: {address: $address,
  fields: {title: "Intro", body: "Proves the query of sections."}}}}')"
written="$(ask /mcp --header "Authorization: Bearer $token" --header "Content-Type: application/json" \
  --post-data "$write_request")"
status="$(printf '%s\n' "$written" | sed -n 1p)"
body="$(printf '%s\n' "$written" | tail -n +2)"
echo "POST /mcp documents_write $address/intro -> $status $(jq -c '{isError: .result.isError, address: .result.structuredContent.address}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] && jq -e --arg address "$address/intro" '.result.isError == false
  and .result.structuredContent.address == $address' <<<"$body" >/dev/null \
  || { echo "::error::documents_write did not lay down the section $address/intro: $(printf '%s' "$body" | head -c 300)"; exit 1; }
sections="$(ask "/api/$scope/default?target=section&filter=document%2Fslug%20eq%20%27start-probe%27&count=true" \
  --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$sections" | sed -n 1p)"
body="$(printf '%s\n' "$sections" | tail -n +2)"
echo "GET /api/$scope/default?target=section&filter=document/slug eq 'start-probe'&count=true -> $status $(jq -c '{objects: [.objects[] | {address, document: .fields.document.title, state: .fields.derived_summary_state}], count}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::the query of the sections answered $status, not 200"; exit 1; }
jq -e --arg address "$address/intro" '[.objects[] | .address] == [$address] and .count == 1
  and .objects[0].fields.document.title == "Start probe, edited"
  and .objects[0].fields.derived_summary_state == "absent"' <<<"$body" >/dev/null \
  || { echo "::error::the query of the sections does not find exactly the section written, counted 1, with its document"; exit 1; }
reread="$(ask "/api/$scope/default/start-probe?include=meta" --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$reread" | sed -n 1p)"
body="$(printf '%s\n' "$reread" | tail -n +2)"
[ "$status" = 200 ] && jq -e '.fields.version == 2' <<<"$body" >/dev/null \
  || { echo "::error::the document read after the section answered $status, or its version moved"; exit 1; }
edited_token="$(jq -r '.conflict_token' <<<"$body")"
[ -n "$edited_token" ] && [ "$edited_token" != null ] \
  || { echo "::error::the document read after the section carries no conflict token"; exit 1; }

# The catalogue of the scope (digest, REA-0001 S8): the document is on its first
# page with its purpose, and the folders name default.
catalogue="$(ask "/api/$scope:digest" --header "Authorization: Bearer $token" \
  --header "Content-Type: application/json" --post-data '{}')"
status="$(printf '%s\n' "$catalogue" | sed -n 1p)"
body="$(printf '%s\n' "$catalogue" | tail -n +2)"
echo "POST /api/$scope:digest -> $status $(jq -c '{scope, folders, documents: [.documents[] | {address, purpose: .fields.purpose}], remaining}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] \
  || { echo "::error::POST /api/$scope:digest answered $status, not 200"; exit 1; }
jq -e --arg address "$address" '[.documents[] | select(.address == $address
  and .fields.purpose == "Proves the started image.")] | length == 1' <<<"$body" >/dev/null \
  || { echo "::error::the catalogue of the scope does not name the document with its purpose"; exit 1; }
jq -e '[.folders[] | select(.folder == "default")] | length == 1' <<<"$body" >/dev/null \
  || { echo "::error::the catalogue of the scope does not name the folder default"; exit 1; }

# Tags (ADR-0054): the tag the scope declares is attached to the document and
# read back, an undeclared one is refused with VALUE_UNDECLARED, and the tag is
# detached again; neither call moves the version or the conflict token of the
# document, so the trash below goes through under the token of the edit.
# tagged <verb> <token>: the answer of POST .../start-probe:<verb> with the tag.
tagged() {
  ask "/api/$scope/default/start-probe:$1" --header "Authorization: Bearer $token" \
    --header "Content-Type: application/json" --post-data "{\"tag\":\"$2\"}"
}
# read_tags: the tags of the document as include=meta reads them.
read_tags() {
  local answer status body
  answer="$(ask "/api/$scope/default/start-probe?include=meta" --header "Authorization: Bearer $token")"
  status="$(printf '%s\n' "$answer" | sed -n 1p)"
  body="$(printf '%s\n' "$answer" | tail -n +2)"
  echo "GET /api/$scope/default/start-probe?include=meta -> $status $(jq -c '{tags: .fields.tags}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)" >&2
  [ "$status" = 200 ] || { echo "::error::the read answered $status, not 200" >&2; return 1; }
  jq -c '.fields.tags' <<<"$body"
}
attached="$(tagged tag_attach "$tag")"
status="$(printf '%s\n' "$attached" | sed -n 1p)"
body="$(printf '%s\n' "$attached" | tail -n +2)"
echo "POST /api/$scope/default/start-probe:tag_attach $tag -> $status $(jq -c '{tags: .fields.tags, version: .fields.version, conflict_token}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] && jq -e --arg tag "$tag" --arg token "$edited_token" '.fields.tags == [$tag]
  and .fields.version == 2 and .conflict_token == $token' <<<"$body" >/dev/null \
  || { echo "::error::tag_attach answered $status, not 200 with the tag and the document unmoved"; exit 1; }
[ "$(read_tags)" = "[\"$tag\"]" ] \
  || { echo "::error::the read does not show the attached tag"; exit 1; }

undeclared="$(tagged tag_attach "$undeclared_tag")"
status="$(printf '%s\n' "$undeclared" | sed -n 1p)"
body="$(printf '%s\n' "$undeclared" | tail -n +2)"
echo "POST /api/$scope/default/start-probe:tag_attach $undeclared_tag -> $status $(jq -c '{reason, data}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 422 ] \
  || { echo "::error::tag_attach of an undeclared tag answered $status, not 422"; exit 1; }
# busybox wget keeps no body of an answer of 400 or above. Where a body came, it
# must name VALUE_UNDECLARED; 422 is the class of no other refusal of this call
# but VALUE_WITHDRAWN, and the tag was never declared, let alone withdrawn.
if [ -n "$body" ]; then
  jq -e '.reason == "VALUE_UNDECLARED"' <<<"$body" >/dev/null \
    || { echo "::error::tag_attach of an undeclared tag was refused for another reason"; exit 1; }
fi

detached="$(tagged tag_detach "$tag")"
status="$(printf '%s\n' "$detached" | sed -n 1p)"
body="$(printf '%s\n' "$detached" | tail -n +2)"
echo "POST /api/$scope/default/start-probe:tag_detach $tag -> $status $(jq -c '{tags: .fields.tags, version: .fields.version, conflict_token}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] && jq -e --arg token "$edited_token" '.fields.tags == [] and .fields.version == 2
  and .conflict_token == $token' <<<"$body" >/dev/null \
  || { echo "::error::tag_detach answered $status, not 200 without the tag and the document unmoved"; exit 1; }
[ "$(read_tags)" = "[]" ] \
  || { echo "::error::the read still shows the detached tag"; exit 1; }

# A machine-maintained field (derive): a summary derived from the text of the
# document at the version read, 2, answered 200 with it under derived, and read
# back with include=meta under derived, not stale. Like a tag, derive moves
# neither the version nor the conflict token of the document, so the trash
# below goes through under the token of the edit.
derive_request="$(jq -cn '{fields: {summary: "Proves the started image, derived."}, model: "start-probe-model",
  input_version: 2}')"
derived="$(ask "/api/$scope/default/start-probe:derive" --header "Authorization: Bearer $token" \
  --header "Content-Type: application/json" --post-data "$derive_request")"
status="$(printf '%s\n' "$derived" | sed -n 1p)"
body="$(printf '%s\n' "$derived" | tail -n +2)"
echo "POST /api/$scope/default/start-probe:derive -> $status $(jq -c '{derived: .fields.derived, version: .fields.version, conflict_token}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] && jq -e --arg token "$edited_token" '.fields.derived.summary.value == "Proves the started image, derived."
  and .fields.derived.summary.stale == false and .fields.derived.summary.provenance.input_version == 2
  and .fields.version == 2 and .conflict_token == $token' <<<"$body" >/dev/null \
  || { echo "::error::derive answered $status, not 200 with the summary under derived and the document unmoved"; exit 1; }
read_derived="$(ask "/api/$scope/default/start-probe?include=meta" --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$read_derived" | sed -n 1p)"
body="$(printf '%s\n' "$read_derived" | tail -n +2)"
echo "GET /api/$scope/default/start-probe?include=meta -> $status $(jq -c '{derived: .fields.derived}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] && jq -e '.fields.derived.summary.value == "Proves the started image, derived."
  and .fields.derived.summary.stale == false' <<<"$body" >/dev/null \
  || { echo "::error::the read does not show the derived summary under derived, not stale"; exit 1; }

# The administration surface (REA-0001 S9, S10, S12): the reserved path is
# decided on the image with real tokens of two clients. The token above is the
# client documents-ci's, the console's is the second client's; both carry the
# same user, so the permission is the same and only the client differs.
console_grant="$(fetch "$name" "$ISSUER/protocol/openid-connect/token" \
  --post-data "grant_type=password&client_id=$console_client&client_secret=$console_secret&username=$user&password=$user_password")"
[ "$(printf '%s\n' "$console_grant" | sed -n 1p)" = 200 ] \
  || { echo "::error::the issuer handed out no token to the console's client"; exit 1; }
console_token="$(printf '%s\n' "$console_grant" | tail -n +2 | jq -r '.access_token')"
for pair in "$client:$token" "$console_client:$console_token"; do
  azp="$(printf '%s' "${pair#*:}" | cut -d. -f2 | tr '_-' '/+' | awk '{ while (length($0) % 4) $0 = $0 "="; print }' \
    | base64 -d 2>/dev/null | jq -r '.azp // empty')"
  [ "$azp" = "${pair%%:*}" ] \
    || { echo "::error::the token of ${pair%%:*} names the client '$azp' under azp"; exit 1; }
done
echo "tokens: azp $client and azp $console_client"

# trash <token>: moves the document into the trash under the conflict token, and
# prints the token it then carries.
trash() {
  local answer status body
  answer="$(ask "/api/$scope/default/start-probe:trash" --header "Authorization: Bearer $token" \
    --header "If-Match: \"$1\"" --post-data '')"
  status="$(printf '%s\n' "$answer" | sed -n 1p)"
  body="$(printf '%s\n' "$answer" | tail -n +2)"
  echo "POST /api/$scope/default/start-probe:trash -> $status $(jq -c '{existence: .fields.existence}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)" >&2
  [ "$status" = 200 ] && jq -e '.fields.existence == "trashed"' <<<"$body" >/dev/null \
    || { echo "::error::the trash answered $status, not 200 with the document in the trash" >&2; return 1; }
  jq -r '.conflict_token' <<<"$body"
}
trashed_token="$(trash "$edited_token")"

restore_path="/api/$scope/admin/default/start-probe:restore"
refused="$(ask "$restore_path" --header "Authorization: Bearer $token" --header "If-Match: \"$trashed_token\"" \
  --post-data '')"
status="$(printf '%s\n' "$refused" | sed -n 1p)"
body="$(printf '%s\n' "$refused" | tail -n +2)"
echo "POST $restore_path with the token of $client -> $status $(jq -c '{reason, data}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 403 ] \
  || { echo "::error::the restore with the token of another client answered $status, not 403"; exit 1; }
# busybox wget keeps no body of an answer of 400 or above. Where a body came, it
# must name ACTOR_DELEGATED; where none came, the 403 is that refusal all the
# same: the user holds owner, so no permission is missing, and the same restore
# of the same user is admitted below from the console's client alone.
if [ -n "$body" ]; then
  jq -e '.reason == "ACTOR_DELEGATED"' <<<"$body" >/dev/null \
    || { echo "::error::the restore with the token of another client was refused for another reason"; exit 1; }
fi

restored="$(ask "$restore_path" --header "Authorization: Bearer $console_token" \
  --header "If-Match: \"$trashed_token\"" --post-data '')"
status="$(printf '%s\n' "$restored" | sed -n 1p)"
body="$(printf '%s\n' "$restored" | tail -n +2)"
echo "POST $restore_path with the token of $console_client -> $status $(jq -c '{existence: .fields.existence, version: .fields.version}' <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] && jq -e '.fields.existence == "live" and .fields.version == 2' <<<"$body" >/dev/null \
  || { echo "::error::the restore with the token of the console answered $status, not 200 with the document live"; exit 1; }
trashed_token="$(trash "$(jq -r '.conflict_token' <<<"$body")")"
[ -n "$trashed_token" ] || exit 1

empty_path="/api/$scope/admin/trash:empty"
emptied="$(ask "$empty_path" --header "Authorization: Bearer $console_token" \
  --header "Content-Type: application/json" --post-data "{\"addresses\":[\"$address\"]}")"
status="$(printf '%s\n' "$emptied" | sed -n 1p)"
body="$(printf '%s\n' "$emptied" | tail -n +2)"
echo "POST $empty_path with the token of $console_client -> $status $(jq -c . <<<"$body" 2>/dev/null || printf '%s' "$body" | head -c 300)"
[ "$status" = 200 ] && jq -e --arg address "$address" '.addresses == [$address]' <<<"$body" >/dev/null \
  || { echo "::error::the emptying answered $status, not 200 naming the document"; exit 1; }

gone="$(ask "/api/$scope/default/start-probe?include=meta" --header "Authorization: Bearer $token")"
status="$(printf '%s\n' "$gone" | sed -n 1p)"
echo "GET /api/$scope/default/start-probe?include=meta after the emptying -> $status"
[ "$status" = 404 ] \
  || { echo "::error::the emptied document is read with $status, not 404"; exit 1; }
echo "GREEN: the started image is ready, serves the declaration of the service $SERVICE, lays down and reads back a document, edits it under the token read and finds it by a query of its folder, filtered by its slug and counted 1 in the query and in the body of \$query, writes a section on it and finds exactly that section by a query of the target section filtered on document/slug, and with its purpose in the catalogue of its scope, attaches a declared tag and reads it, refuses an undeclared one with VALUE_UNDECLARED, detaches the tag and reads none, derives a summary and reads it under derived, not stale, refuses its restore to another client with ACTOR_DELEGATED, restores it for the console, empties it from the trash and reads it as absent"
