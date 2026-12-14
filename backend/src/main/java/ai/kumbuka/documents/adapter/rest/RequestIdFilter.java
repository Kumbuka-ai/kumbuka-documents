/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.ext.Provider;

/**
 * The request id of every call, on both adapters (C14.2): taken where it is a
 * UUID, minted otherwise, held in the MDC for the duration of the call and
 * returned in the response header, refusals and challenges included.
 */
@Provider
@Priority(Priorities.AUTHENTICATION - 100)
public class RequestIdFilter implements ContainerRequestFilter, ContainerResponseFilter {

    private final RestCall call;

    public RequestIdFilter(RestCall call) {
        this.call = call;
    }

    @Override
    public void filter(ContainerRequestContext request) {
        call.begin(request.getHeaderString(RestCall.REQUEST_ID));
    }

    @Override
    public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        response.getHeaders().putSingle(RestCall.REQUEST_ID, call.requestId());
        call.end();
    }
}
