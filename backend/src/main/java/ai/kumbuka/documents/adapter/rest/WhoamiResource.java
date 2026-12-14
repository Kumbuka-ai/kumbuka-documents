/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.adapter.payload.WhoamiPayload;
import ai.kumbuka.documents.tenancy.TenantContext;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/**
 * The platform view of the authenticated caller at {@code GET /api/whoami}
 * (C16.2). Another method and a path below the reserved name are answered as
 * {@link LiteralPathResource} answers them.
 */
@Path("/api/whoami")
public class WhoamiResource extends LiteralPathResource {

    private final TenantContext tenants;

    public WhoamiResource(TenantContext tenants, SecurityIdentity identity, RestCall call) {
        super(identity, call);
        this.tenants = tenants;
    }

    @GET
    public Response whoami() {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        return Response.ok(new WhoamiPayload(identity.getPrincipal().getName(), tenants.current().toString()),
            MediaType.APPLICATION_JSON).build();
    }
}
