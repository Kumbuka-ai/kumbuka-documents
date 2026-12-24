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
import jakarta.ws.rs.container.PreMatching;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.ext.Provider;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Takes the {@code Content-Type} of an upload into the attachment store out of
 * the hands of the framework, before the route is matched: the header is the
 * declared media type of the object, which the upload holds against its own
 * form in its own order of checks ({@code HEADER_INVALID}), while the
 * framework would refuse a value it cannot parse itself, bare, before the
 * resource runs. The values as sent are kept on the call, and the request
 * goes on as {@code application/octet-stream}, the bytes of the body read as
 * they are.
 */
@Provider
@PreMatching
@Priority(Priorities.AUTHENTICATION - 200)
public class UploadContentTypeFilter implements ContainerRequestFilter {

    private static final Pattern UPLOAD = Pattern.compile("/?api/[^/]+/admin/attachments");

    private final RestCall call;

    public UploadContentTypeFilter(RestCall call) {
        this.call = call;
    }

    @Override
    public void filter(ContainerRequestContext request) {
        if (request.getMethod().equals("POST") && UPLOAD.matcher(request.getUriInfo().getPath()).matches()) {
            call.declaredContentType(Optional.ofNullable(request.getHeaders().get(HttpHeaders.CONTENT_TYPE))
                .map(List::copyOf).orElse(List.of()));
            request.getHeaders().putSingle(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_OCTET_STREAM);
        }
    }
}
