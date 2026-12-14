/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.surface.SurfaceDeclaration;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

/**
 * The declaration of the service at {@code GET /api/declaration} and nowhere
 * else, with {@code ETag} equal to its version (C5.1), for any valid token and
 * no role (C5.2). Another method and a path below the reserved name are
 * answered as {@link LiteralPathResource} answers them.
 */
@Path("/api/declaration")
public class DeclarationResource extends LiteralPathResource {

    private final SurfaceDeclaration declaration;

    public DeclarationResource(SurfaceDeclaration declaration, SecurityIdentity identity, RestCall call) {
        super(identity, call);
        this.declaration = declaration;
    }

    @GET
    public Response declaration() {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        return Response.ok(declaration.text(), MediaType.APPLICATION_JSON)
            .header("ETag", "\"" + declaration.version() + "\"").build();
    }
}
