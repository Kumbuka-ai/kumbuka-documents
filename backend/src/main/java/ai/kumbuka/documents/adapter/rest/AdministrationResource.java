/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.adapter.payload.AdministrationForm;
import ai.kumbuka.documents.adapter.payload.EmptiedPayload;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.AdministrationCall;
import ai.kumbuka.documents.surface.AdministrationSurface;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The REST exposition of the administration surface of the lifecycle (C1.6,
 * C3.5; REA-0001 S10, S12, A1, D10), under {@code /api/{scope}/admin/}, the
 * literal segment {@code admin} reserved and never a folder. Three routes, all
 * {@code POST}, each a row of {@code administration-surface.tsv}:
 *
 * <ul>
 *   <li>{@code /api/{scope}/admin/{folder}/{document}:restore} restores a
 *       document from the trash, its conflict token in {@code If-Match} and its
 *       idempotency key in {@code Idempotency-Key}, no member in the body;</li>
 *   <li>{@code /api/{scope}/admin/{folder}/{document}/{section}:unprotect} lifts
 *       the protection of a section, as a restore takes its token and its
 *       key;</li>
 *   <li>{@code /api/{scope}/admin/trash:empty} deletes the documents
 *       {@code {"addresses": [...]}} names from the trash; a conflict token or
 *       an idempotency key it is sent is not read.</li>
 * </ul>
 *
 * <p>Every other path and every other method under {@code /api/{scope}/admin}
 * is answered here and falls through to no verb: {@code VERB_NOT_CARRIED} with
 * {@code Allow: POST} where the path is the path of one of the three calls --
 * its object and a colon segment on the last segment -- with another method
 * or another colon verb (C3.3), else {@code NOT_FOUND}. The rules of the verb routes hold the same: the
 * challenge to an anonymous call (C15.4), then the header
 * {@code Kumbuka-Surface} (C14.5), the route, the form of the arguments
 * ({@code ARGUMENT_UNKNOWN} for a query parameter or a member of the body the
 * call does not take); then the administration surface decides the rest. The
 * MCP adapter has no way here (C4.8).
 */
@Path("/api/{scope}/admin")
public class AdministrationResource {

    /** The one segment the path of an emptying names before its colon. */
    private static final String TRASH = "trash";

    private final AdministrationSurface administration;
    private final SecurityIdentity identity;
    private final RestCall call;

    public AdministrationResource(AdministrationSurface administration, SecurityIdentity identity, RestCall call) {
        this.administration = administration;
        this.identity = identity;
        this.call = call;
    }

    @POST
    @Path("{folder}/{document:[^/:]+}:restore")
    @Consumes(MediaType.WILDCARD)
    public Response restore(@PathParam("scope") String scope, @PathParam("folder") String folder,
                            @PathParam("document") String document, @Context HttpHeaders headers,
                            @Context UriInfo uri, @Nullable String body) {
        return restoring(scope, folder, document, headers, uri, body);
    }

    @POST
    @Path("{folder}/{document}/{section:[^/:]+}:unprotect")
    @Consumes(MediaType.WILDCARD)
    public Response unprotect(@PathParam("scope") String scope, @PathParam("folder") String folder,
                              @PathParam("document") String document, @PathParam("section") String section,
                              @Context HttpHeaders headers, @Context UriInfo uri, @Nullable String body) {
        return unprotecting(scope, folder, document, section, headers, uri, body);
    }

    @POST
    @Path("trash:empty")
    @Consumes(MediaType.WILDCARD)
    public Response empty(@PathParam("scope") String scope, @Context HttpHeaders headers, @Context UriInfo uri,
                          @Nullable String body) {
        return emptying(scope, headers, uri, body);
    }

    @GET
    @Path("{path: .*}")
    public Response get(@PathParam("path") String path, @Context HttpHeaders headers) {
        return notCarried(path, headers);
    }

    @POST
    @Path("{path: .*}")
    @Consumes(MediaType.WILDCARD)
    public Response post(@PathParam("scope") String scope, @PathParam("path") String path,
                         @Context HttpHeaders headers, @Context UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        caller(headers);
        String[] segments = segments(path);
        AdministrationCall carried = carried(segments)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        String last = segments[segments.length - 1];
        int colon = last.indexOf(':');
        if (!last.substring(colon + 1).equals(carried.spelled())) {
            throw notCarried(carried);
        }
        String object = last.substring(0, colon);
        return switch (carried) {
            case RESTORE -> restoring(scope, segments[0], object, headers, uri, body);
            case UNPROTECT -> unprotecting(scope, segments[0], segments[1], object, headers, uri, body);
            case EMPTY -> emptying(scope, headers, uri, body);
        };
    }

    @PATCH
    @Path("{path: .*}")
    @Consumes(MediaType.WILDCARD)
    public Response patch(@PathParam("path") String path, @Context HttpHeaders headers, @Nullable String body) {
        return notCarried(path, headers);
    }

    @PUT
    @Path("{path: .*}")
    @Consumes(MediaType.WILDCARD)
    public Response put(@PathParam("path") String path, @Context HttpHeaders headers, @Nullable String body) {
        return notCarried(path, headers);
    }

    @DELETE
    @Path("{path: .*}")
    public Response delete(@PathParam("path") String path, @Context HttpHeaders headers) {
        return notCarried(path, headers);
    }

    private Response restoring(String scope, String folder, String document, HttpHeaders headers, UriInfo uri,
                               @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = admitted(AdministrationCall.RESTORE, headers, uri, body);
        Arguments arguments = AdministrationForm.restore(address(scope, folder, document),
            DocumentResource.token(headers.getHeaderString(HttpHeaders.IF_MATCH)), key(headers));
        return DocumentResource.answered(200, administration.restore(arguments, caller)).build();
    }

    private Response unprotecting(String scope, String folder, String document, String section, HttpHeaders headers,
                                  UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = admitted(AdministrationCall.UNPROTECT, headers, uri, body);
        Arguments arguments = AdministrationForm.unprotect(address(scope, folder, document) + "/" + section,
            DocumentResource.token(headers.getHeaderString(HttpHeaders.IF_MATCH)), key(headers));
        return DocumentResource.answered(200, administration.unprotect(arguments, caller)).build();
    }

    private Response emptying(String scope, HttpHeaders headers, UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(AdministrationCall.EMPTY.callName());
        if (!uri.getQueryParameters().isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of(AdministrationForm.ADDRESSES));
        }
        Map<String, Object> members = RestCall.members(body);
        return Response.ok(EmptiedPayload.of(administration.empty(AdministrationForm.empty(scope, members), caller)),
            MediaType.APPLICATION_JSON).build();
    }

    /**
     * A method other than {@code POST} under {@code /api/{scope}/admin}:
     * {@code VERB_NOT_CARRIED} with {@code Allow: POST} where the path is the
     * path of a call, its object and a colon segment (C3.3), else
     * {@code NOT_FOUND}, before its arguments are read.
     */
    private Response notCarried(String path, HttpHeaders headers) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        caller(headers);
        throw notCarried(carried(segments(path))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND)));
    }

    /** The refusal of a method or a colon verb the path of {@code carried} does not carry (C3.3). */
    private SurfaceException notCarried(AdministrationCall carried) {
        call.allow("POST");
        return SurfaceException.accepts(RefusalCode.VERB_NOT_CARRIED, List.of(carried.callName().toString()))
            .beforeTheRoute();
    }

    private static String[] segments(String path) {
        return path.isEmpty() ? new String[0] : path.split("/", -1);
    }

    /**
     * The call the object of a path carries, where the path names one with a
     * colon segment on its last segment alone: {@code trash:...} the emptying,
     * {@code {folder}/{document}:...} the restore,
     * {@code {folder}/{document}/{section}:...} the unprotect. Whether the
     * colon segment spells that call is the caller's to decide.
     */
    private static Optional<AdministrationCall> carried(String[] segments) {
        if (segments.length == 0 || segments.length > 3) {
            return Optional.empty();
        }
        for (int leading = 0; leading < segments.length - 1; leading++) {
            if (segments[leading].contains(":")) {
                return Optional.empty();
            }
        }
        String last = segments[segments.length - 1];
        int colon = last.indexOf(':');
        if (colon < 0) {
            return Optional.empty();
        }
        return switch (segments.length) {
            case 1 -> last.substring(0, colon).equals(TRASH) ? Optional.of(AdministrationCall.EMPTY)
                : Optional.empty();
            case 2 -> Optional.of(AdministrationCall.RESTORE);
            default -> Optional.of(AdministrationCall.UNPROTECT);
        };
    }

    /**
     * The caller of a restore or an unprotect, once the call stands: the header
     * read, the call named, and neither a query parameter nor a member of the
     * body with a value, since the call takes none (C7.8).
     */
    private Caller admitted(AdministrationCall named, HttpHeaders headers, UriInfo uri, @Nullable String body) {
        Caller caller = caller(headers);
        call.attempted(named.callName());
        if (!uri.getQueryParameters().isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of());
        }
        if (RestCall.members(body).values().stream().anyMatch(value -> value != null)) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of());
        }
        return caller;
    }

    /** The caller, its header {@code Kumbuka-Surface} read first (C14.5). */
    private Caller caller(HttpHeaders headers) {
        Caller caller = new Caller(identity.getPrincipal().getName(), identity.getRoles(),
            RestCall.assistant(headers));
        call.caller(caller);
        return caller;
    }

    private static Optional<String> key(HttpHeaders headers) {
        return Optional.ofNullable(headers.getHeaderString("Idempotency-Key"));
    }

    private static String address(String scope, String folder, String document) {
        return AddressParser.render(scope, folder, document);
    }
}
