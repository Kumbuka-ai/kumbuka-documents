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
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.ext.Provider;

/**
 * The guard of the internal redirect header of the attachment store
 * ({@link AttachmentHeaders#REDIRECT}): it leaves the header on the answer
 * {@code 200} of a granted delivery, which {@link AttachmentResource} marks on
 * the call, and removes it from every other answer of the service, a refusal
 * of the delivery route and a {@code 304} among them. The header of a
 * request is never copied into an answer; this filter holds that for the
 * header of that name, whatever a resource or a mapper would set.
 */
@Provider
@Priority(Priorities.HEADER_DECORATOR)
public class AttachmentRedirectFilter implements ContainerResponseFilter {

    private static final int GRANTED = 200;

    private final RestCall call;

    public AttachmentRedirectFilter(RestCall call) {
        this.call = call;
    }

    @Override
    public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        if (!call.isDelivered() || response.getStatus() != GRANTED) {
            response.getHeaders().remove(AttachmentHeaders.REDIRECT);
        }
    }
}
