/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.adapter.payload.AttachmentForm;
import ai.kumbuka.documents.domain.AttachmentView;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.surface.AttachmentCall;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.VerbSurface;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.Encoded;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;

/**
 * The delivery of the attachment store (REA-0001 S11, D10; the sections
 * concept, section 21): {@code GET /attachments/{scope}/{kind}/{sha256}} with
 * an optional segment {@code /{file-name}}, host-relative, outside
 * {@code /api}, and declared nowhere, under {@code documents.content.read}.
 *
 * <p>The rules of the route, in this order: the challenge to an anonymous
 * call (C15.4); the form of the path ({@link AttachmentForm#delivery}):
 * {@code ADDRESS_MALFORMED} for a kind other than {@code image} and
 * {@code file} and for a digest outside its form, {@code NOT_FOUND} for a path
 * of another depth; then the verb surface, where a scope the caller does not
 * see, a missing read permission, an absent bucket and an absent object all
 * answer {@code NOT_FOUND}. The file name of the path is no part of the
 * lookup; it names the download alone. A query is not read.
 *
 * <p>A granted delivery answers {@code 200} without a body: no byte of the
 * object passes the service. The redirect header
 * {@link AttachmentHeaders#REDIRECT} names where the read access of the store
 * serves the object, and the proxy, which evaluates it on this route alone,
 * fetches it there and serves it in place of the empty body. Beside it the
 * answer carries {@code Content-Type} from the metadata of the object, never
 * guessed; {@code Content-Disposition}, {@code inline} for the raster formats
 * and PDF, {@code attachment} for every other type, with the file name of the
 * path, else that of the metadata; {@code Repr-Digest}; {@code ETag}, the
 * digest in quotes; {@code Cache-Control: private, no-cache};
 * {@code Content-Security-Policy: default-src 'none'; sandbox}; and
 * {@code X-Content-Type-Options: nosniff}. An {@code If-None-Match} that
 * matches the entity tag is answered, after the same checks, with {@code 304},
 * without the redirect header and without the headers of the content.
 */
@Path("/attachments")
public class AttachmentResource {

    private final VerbSurface verbs;
    private final SecurityIdentity identity;
    private final RestCall call;

    public AttachmentResource(VerbSurface verbs, SecurityIdentity identity, RestCall call) {
        this.verbs = verbs;
        this.identity = identity;
        this.call = call;
    }

    @GET
    @Path("{path: .*}")
    public Response deliver(@Encoded @PathParam("path") String path, @Context HttpHeaders headers) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = new Caller(identity.getPrincipal().getName(), identity.getRoles(), false);
        call.caller(caller);
        call.attempted(AttachmentCall.DELIVER.callName());
        AttachmentForm.Delivery delivery = AttachmentForm.delivery(path)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        AttachmentView found = verbs.deliver(delivery.scope(), delivery.kind(), delivery.sha256(), caller);
        String etag = AttachmentHeaders.etag(found.sha256());
        Response.ResponseBuilder answer;
        if (AttachmentHeaders.matches(headers.getHeaderString(HttpHeaders.IF_NONE_MATCH), etag)) {
            answer = Response.notModified();
        } else {
            call.delivered();
            answer = Response.ok()
                .header(AttachmentHeaders.REDIRECT, found.target().toString())
                .header(HttpHeaders.CONTENT_TYPE, found.contentType())
                .header("Content-Disposition", AttachmentHeaders.disposition(found.contentType(),
                    delivery.fileName().or(found::fileName)))
                .header("Repr-Digest", AttachmentHeaders.reprDigest(found.sha256()));
        }
        return answer.header(HttpHeaders.ETAG, etag)
            .header(HttpHeaders.CACHE_CONTROL, AttachmentHeaders.CACHE_CONTROL)
            .header("Content-Security-Policy", AttachmentHeaders.CONTENT_SECURITY_POLICY)
            .header("X-Content-Type-Options", AttachmentHeaders.NO_SNIFF)
            .build();
    }
}
