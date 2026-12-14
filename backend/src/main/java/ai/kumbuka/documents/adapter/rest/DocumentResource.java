/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.adapter.payload.ArgumentForm;
import ai.kumbuka.documents.adapter.payload.DocumentPayload;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.Answer;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceDeclaration;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import ai.kumbuka.documents.surface.VerbSurface;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The REST adapter of the verbs (C3.1, REA-0001 D9): every route under
 * {@code /api} but the two literal paths, read by hand so that this class keeps
 * the order of C14.5 and C1.3 -- authentication, the header
 * {@code Kumbuka-Surface}, the route, the arguments; the verb surface decides
 * the rest. A refusal travels to {@link RefusalMapper}, which answers it at the
 * edge (C8.2).
 *
 * <p>Routes: {@code POST /api/{scope}/{folder}} lays down a document, its slug
 * and its fields in the body and its idempotency key in
 * {@code Idempotency-Key} (C10.4); {@code GET /api/{scope}/{folder}/{document}}
 * reads it, {@code include} a query parameter. The folder path is the create
 * path because C3.1 makes the collection the place a create posts to, and
 * because a create never replaces what stands at an address, which a
 * {@code PUT} on the document path would suggest; {@code GET} on the folder
 * path is the listing of a later step and is not carried yet. A section path,
 * one segment more, reads as a section address, which names nothing in this
 * step.
 */
@Path("/api")
public class DocumentResource {

    private static final String SURFACE = "Kumbuka-Surface";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final VerbSurface surface;
    private final SecurityIdentity identity;
    private final RestCall call;

    public DocumentResource(VerbSurface surface, SecurityIdentity identity, RestCall call) {
        this.surface = surface;
        this.identity = identity;
        this.call = call;
    }

    @GET
    @Path("{path: .*}")
    public Response get(@PathParam("path") String path, @Context HttpHeaders headers, @Context UriInfo uri) {
        return handle("GET", path, headers, uri, null);
    }

    @POST
    @Path("{path: .*}")
    @Consumes(MediaType.WILDCARD)
    public Response post(@PathParam("path") String path, @Context HttpHeaders headers, @Context UriInfo uri,
                         String body) {
        return handle("POST", path, headers, uri, body);
    }

    @PATCH
    @Path("{path: .*}")
    @Consumes(MediaType.WILDCARD)
    public Response patch(@PathParam("path") String path, @Context HttpHeaders headers, @Context UriInfo uri,
                          String body) {
        return handle("PATCH", path, headers, uri, body);
    }

    @PUT
    @Path("{path: .*}")
    @Consumes(MediaType.WILDCARD)
    public Response put(@PathParam("path") String path, @Context HttpHeaders headers, @Context UriInfo uri,
                        String body) {
        return handle("PUT", path, headers, uri, body);
    }

    @DELETE
    @Path("{path: .*}")
    public Response delete(@PathParam("path") String path, @Context HttpHeaders headers, @Context UriInfo uri) {
        return handle("DELETE", path, headers, uri, null);
    }

    /**
     * One route: the verb it carries for the method, the verbs carried at its
     * address, and its segments after the scope.
     */
    private record Route(@Nullable Verb verb, List<Verb> carried, String scope, List<String> rest) {
    }

    private Response handle(String method, String path, HttpHeaders headers, UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = new Caller(identity.getPrincipal().getName(), assistant(headers));
        call.caller(caller);
        String[] segments = path.isEmpty() ? new String[0] : path.split("/", -1);
        if (segments.length >= 1 && AddressParser.reserved(segments[0])) {
            throw SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of("scope")).beforeTheRoute();
        }
        Route route = route(method, segments)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        Verb verb = route.verb();
        if (verb == null) {
            call.allow(allow(route.carried()));
            throw SurfaceException.accepts(RefusalCode.VERB_NOT_CARRIED, caller.names(route.carried()))
                .beforeTheRoute();
        }
        call.attempted(caller.name(verb));
        Arguments arguments = ArgumentForm.close(verb, arguments(verb, route, headers, uri, body), caller);
        return switch (verb) {
            case CREATE -> object(201, surface.create(arguments, caller));
            case READ -> object(200, surface.read(arguments, caller));
        };
    }

    private static Response object(int status, Answer answer) {
        return Response.status(status).entity(DocumentPayload.of(answer)).type(MediaType.APPLICATION_JSON)
            .header("ETag", "\"" + answer.view().token() + "\"").build();
    }

    /**
     * Whether the call is answered in the names of the assistant surface (C14.4):
     * {@code Kumbuka-Surface} absent, or once with the value {@code assistant};
     * anything else is refused before anything else is read (C14.5).
     */
    private static boolean assistant(HttpHeaders headers) {
        List<String> values = new ArrayList<>();
        for (String value : Optional.ofNullable(headers.getRequestHeader(SURFACE)).orElse(List.of())) {
            for (String part : value.split(",", -1)) {
                values.add(part.strip());
            }
        }
        if (values.isEmpty()) {
            return false;
        }
        if (values.size() == 1 && values.get(0).equals("assistant")) {
            return true;
        }
        throw SurfaceException.of(RefusalCode.HEADER_INVALID).beforeTheRoute();
    }

    /** The route a method and a path stand for; empty where no route of the service is at the path. */
    private static Optional<Route> route(String method, String[] segments) {
        if (segments.length < 2 || segments.length > 4) {
            return Optional.empty();
        }
        List<String> rest = List.of(segments).subList(1, segments.length);
        boolean colon = rest.stream().anyMatch(segment -> segment.contains(":"));
        List<Verb> carried = segments.length == 2 ? List.of(Verb.CREATE) : List.of(Verb.READ);
        String carrying = segments.length == 2 ? "POST" : "GET";
        Verb verb = !colon && method.equals(carrying) ? carried.get(0) : null;
        return Optional.of(new Route(verb, carried, segments[0], rest));
    }

    /** The methods that carry {@code verbs}, for {@code Allow} (C3.3). */
    private static String allow(List<Verb> verbs) {
        List<String> methods = new ArrayList<>();
        for (Verb verb : verbs) {
            String method = switch (verb) {
                case READ -> "GET";
                case CREATE -> "POST";
            };
            if (!methods.contains(method)) {
                methods.add(method);
            }
        }
        return String.join(", ", methods);
    }

    /** The arguments of the call: the address from the path, the query, the body and the idempotency key. */
    private static Map<String, Object> arguments(Verb verb, Route route, HttpHeaders headers, UriInfo uri,
                                                 @Nullable String body) {
        List<String> queryNames = verb == Verb.READ ? List.of("include") : List.of();
        Map<String, Object> arguments = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> parameter : uri.getQueryParameters().entrySet()) {
            if (!queryNames.contains(parameter.getKey())) {
                throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, verb.top());
            }
            arguments.put(parameter.getKey(), parameter.getValue().get(0));
        }
        switch (verb) {
            case CREATE -> {
                for (Map.Entry<String, Object> member : members(body).entrySet()) {
                    if (!member.getKey().equals("slug") && !member.getKey().equals("fields")) {
                        if (member.getValue() != null) {
                            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, verb.top());
                        }
                        continue;
                    }
                    arguments.put(member.getKey(), member.getValue());
                }
                arguments.put("scope", route.scope());
                arguments.put("folder", route.rest().get(0));
                arguments.put("idempotency_key", headers.getHeaderString("Idempotency-Key"));
            }
            case READ -> arguments.put("address", SurfaceDeclaration.SERVICE + "://" + route.scope() + "/"
                + String.join("/", route.rest()));
        }
        return arguments;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> members(@Nullable String body) {
        if (body == null || body.isBlank()) {
            return Map.of();
        }
        try {
            if (JSON.readValue(body, Object.class) instanceof Map<?, ?> members) {
                return (Map<String, Object>) members;
            }
        } catch (JsonProcessingException unreadable) {
            throw SurfaceException.of(RefusalCode.PAYLOAD_MALFORMED);
        }
        throw SurfaceException.of(RefusalCode.PAYLOAD_MALFORMED);
    }
}
