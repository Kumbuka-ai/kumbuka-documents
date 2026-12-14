/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.adapter.payload.WhoamiPayload;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.tenancy.TenantContext;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;

/**
 * The platform view of the authenticated caller at {@code GET /api/whoami}
 * (C16.2). Another method answers {@code VERB_NOT_CARRIED}; a path below the
 * reserved name answers {@code ADDRESS_MALFORMED}, decided before any route
 * (C3.2).
 */
@Path("/api/whoami")
public class WhoamiResource {

    private final TenantContext tenants;
    private final SecurityIdentity identity;
    private final RestCall call;

    public WhoamiResource(TenantContext tenants, SecurityIdentity identity, RestCall call) {
        this.tenants = tenants;
        this.identity = identity;
        this.call = call;
    }

    @GET
    public Response whoami() {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        return Response.ok(new WhoamiPayload(identity.getPrincipal().getName(), tenants.current().toString()),
            MediaType.APPLICATION_JSON).build();
    }

    @POST
    @Consumes(MediaType.WILDCARD)
    public Response post(String body) {
        return notCarried();
    }

    @PATCH
    @Consumes(MediaType.WILDCARD)
    public Response patch(String body) {
        return notCarried();
    }

    @PUT
    @Consumes(MediaType.WILDCARD)
    public Response put(String body) {
        return notCarried();
    }

    @DELETE
    public Response delete() {
        return notCarried();
    }

    @GET
    @Path("{below: .+}")
    public Response getBelow() {
        return below();
    }

    @POST
    @Path("{below: .+}")
    @Consumes(MediaType.WILDCARD)
    public Response postBelow(String body) {
        return below();
    }

    @PATCH
    @Path("{below: .+}")
    @Consumes(MediaType.WILDCARD)
    public Response patchBelow(String body) {
        return below();
    }

    @PUT
    @Path("{below: .+}")
    @Consumes(MediaType.WILDCARD)
    public Response putBelow(String body) {
        return below();
    }

    @DELETE
    @Path("{below: .+}")
    public Response deleteBelow() {
        return below();
    }

    private Response notCarried() {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        call.allow("GET");
        throw SurfaceException.accepts(RefusalCode.VERB_NOT_CARRIED, List.of()).beforeTheRoute();
    }

    private Response below() {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        throw SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of("scope")).beforeTheRoute();
    }
}
