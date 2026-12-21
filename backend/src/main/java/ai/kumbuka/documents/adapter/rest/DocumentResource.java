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
import ai.kumbuka.documents.adapter.payload.PagePayload;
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
import ai.kumbuka.documents.surface.Written;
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
 * <p>Routes (REA-0001 D9): {@code POST /api/{scope}/{folder}} lays down a
 * document, its slug and its fields in the body and its idempotency key in
 * {@code Idempotency-Key} (C10.4); {@code GET /api/{scope}/{folder}} lists the
 * documents of the folder, its arguments in the query; {@code GET
 * /api/{scope}/{folder}/{document}} reads a document, {@code include} a query
 * parameter, and answers a former address 308 with {@code Location}; {@code PATCH /api/{scope}/{folder}/{document}} edits it, its
 * fields in the body, its conflict token in {@code If-Match} (C10.3) and its
 * idempotency key in {@code Idempotency-Key}. The folder path is the create
 * path because C3.1 makes the collection the place a create posts to, and
 * because a create never replaces what stands at an address, which a
 * {@code PUT} on the document path would suggest. An edit is a {@code PATCH}
 * on the object because it changes some fields of the object at its address
 * and leaves the rest standing, which is what {@code PATCH} says, and because
 * C3.1 and D9 keep the colon segment for a verb that is not plain CRUD.
 *
 * <p>The section path, one segment more: {@code GET
 * /api/{scope}/{folder}/{document}/{section}} reads a section, {@code include}
 * a query parameter; {@code PUT} on it writes the section, its fields in the
 * body, its conflict token in {@code If-Match} and its idempotency key in
 * {@code Idempotency-Key} -- a {@code PUT} because the caller names the address
 * and the call puts the section there, laying it down where the address is
 * free (201 with {@code Location}) and writing it in place where it stands
 * (200); {@code POST .../{section}:remove} removes it, a colon verb because the
 * removal is the verb of the sections concept and not a {@code DELETE} of a
 * resource the caller may expect to find in a trash; {@code POST
 * .../{section}:curate} curates it, its fields in the body, and {@code POST
 * .../{section}:protect} protects it, and {@code POST
 * /api/{scope}/{folder}/{document}:trash} moves a document into the trash,
 * colon verbs of the lifecycle, which change no content (REA-0001 A1). Each
 * takes its conflict token in {@code If-Match} and its idempotency key in
 * {@code Idempotency-Key}, as a remove does. A path of one segment
 * after {@code /api}, or of more than four, is no route and answers
 * {@code NOT_FOUND}, before its arguments are read (C8.3, C8.4).
 */
@Path("/api")
public class DocumentResource {

    private static final String SURFACE_HEADER = "Kumbuka-Surface";
    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    private static final String SCOPE = "scope";
    private static final String FOLDER = "folder";
    private static final String ADDRESS = "address";
    private static final String IDEMPOTENCY_KEY = "idempotency_key";
    private static final String CONFLICT_TOKEN = "conflict_token";
    private static final String FIELDS = "fields";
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
    private record Route(Optional<Verb> verb, List<Verb> carried, String scope, List<String> rest) {
    }

    private Response handle(String method, String path, HttpHeaders headers, UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = new Caller(identity.getPrincipal().getName(), identity.getRoles(), assistant(headers));
        call.caller(caller);
        String[] segments = path.isEmpty() ? new String[0] : path.split("/", -1);
        if (segments.length >= 1 && AddressParser.reserved(segments[0])) {
            throw SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of(SCOPE)).beforeTheRoute();
        }
        Route route = route(method, segments)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        if (route.verb().isEmpty()) {
            call.allow(allow(route.carried()));
            throw SurfaceException.accepts(RefusalCode.VERB_NOT_CARRIED, caller.names(route.carried()))
                .beforeTheRoute();
        }
        Verb verb = route.verb().get();
        call.attempted(caller.name(verb));
        Arguments arguments = ArgumentForm.close(verb, arguments(verb, route, headers, uri, body), caller);
        return switch (verb) {
            case CREATE -> object(201, surface.create(arguments, caller));
            case READ -> read(surface.read(arguments, caller), uri);
            case EDIT -> object(200, surface.edit(arguments, caller));
            case QUERY -> Response.ok(PagePayload.of(surface.query(arguments, caller)), MediaType.APPLICATION_JSON)
                .build();
            case WRITE -> written(surface.write(arguments, caller));
            case REMOVE -> object(200, surface.remove(arguments, caller));
            case CURATE -> object(200, surface.curate(arguments, caller));
            case PROTECT -> object(200, surface.protect(arguments, caller));
            case TRASH -> object(200, surface.trash(arguments, caller));
        };
    }

    private static Response object(int status, Answer answer) {
        return answered(status, answer).build();
    }

    /**
     * A read is answered 200; the read of a former address 308 with the path
     * of the current address under {@code Location}, the query of the call
     * appended unchanged, so that a client that follows it reads the same view
     * there, and the answer about the redirect as the body (REA-0001 A1).
     */
    private static Response read(Answer answer, UriInfo uri) {
        if (answer.current().isEmpty()) {
            return object(200, answer);
        }
        String query = uri.getRequestUri().getRawQuery();
        return answered(308, answer).header("Location", path(answer.current().get())
            + (query == null || query.isEmpty() ? "" : "?" + query)).build();
    }

    /** A section laid down is answered 201 with its location, one written in place 200. */
    private static Response written(Written written) {
        if (!written.created()) {
            return object(200, written.answer());
        }
        return answered(201, written.answer()).header("Location", path(written.answer().address())).build();
    }

    /** The REST path of a complete address: {@code /api/} and the address after its scheme. */
    private static String path(String address) {
        return "/api/" + address.substring((SurfaceDeclaration.SERVICE + "://").length());
    }

    /** The answer about an object, its conflict token as {@code ETag} where it has one (C10.3). */
    private static Response.ResponseBuilder answered(int status, Answer answer) {
        Response.ResponseBuilder built = Response.status(status).entity(DocumentPayload.of(answer))
            .type(MediaType.APPLICATION_JSON);
        return answer.token().map(token -> built.header("ETag", "\"" + token + "\"")).orElse(built);
    }

    /**
     * Whether the call is answered in the names of the assistant surface (C14.4):
     * {@code Kumbuka-Surface} absent, or once with the value {@code assistant};
     * anything else is refused before anything else is read (C14.5).
     */
    private static boolean assistant(HttpHeaders headers) {
        List<String> values = new ArrayList<>();
        for (String value : Optional.ofNullable(headers.getRequestHeader(SURFACE_HEADER)).orElse(List.of())) {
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

    /**
     * The route a method and a path stand for; empty where no route of the
     * service is at the path: a folder (two segments), a document (three) and
     * a section (four). The colon verbs are {@code :trash} on a document and
     * {@code :remove}, {@code :curate} and {@code :protect} on a section, each
     * with {@code POST} on the last segment alone; every other colon segment
     * carries no verb.
     */
    private static Optional<Route> route(String method, String[] segments) {
        if (segments.length < 2 || segments.length > 4) {
            return Optional.empty();
        }
        List<String> rest = List.of(segments).subList(1, segments.length);
        List<Verb> carried = switch (segments.length) {
            case 2 -> List.of(Verb.CREATE, Verb.QUERY);
            case 3 -> List.of(Verb.READ, Verb.EDIT, Verb.TRASH);
            default -> List.of(Verb.READ, Verb.WRITE, Verb.REMOVE, Verb.CURATE, Verb.PROTECT);
        };
        String last = rest.get(rest.size() - 1);
        int colon = last.indexOf(':');
        boolean leading = rest.subList(0, rest.size() - 1).stream().anyMatch(segment -> segment.contains(":"));
        if (colon >= 0 && !leading && method.equals("POST")) {
            String spelled = last.substring(colon + 1);
            Optional<Verb> named = carried.stream().filter(DocumentResource::colonVerb)
                .filter(candidate -> candidate.rest().equals(spelled)).findFirst();
            if (named.isPresent()) {
                List<String> object = new ArrayList<>(rest.subList(0, rest.size() - 1));
                object.add(last.substring(0, colon));
                return Optional.of(new Route(named, carried, segments[0], List.copyOf(object)));
            }
        }
        boolean anyColon = rest.stream().anyMatch(segment -> segment.contains(":"));
        Optional<Verb> verb = anyColon ? Optional.empty() : carried.stream()
            .filter(candidate -> !colonVerb(candidate) && method.equals(method(candidate))).findFirst();
        return Optional.of(new Route(verb, carried, segments[0], rest));
    }

    /** Whether {@code verb} is carried by a colon segment on its object's path, never by the bare path. */
    private static boolean colonVerb(Verb verb) {
        return switch (verb) {
            case REMOVE, CURATE, PROTECT, TRASH -> true;
            case CREATE, READ, EDIT, QUERY, WRITE -> false;
        };
    }

    /** The methods that carry {@code verbs}, for {@code Allow} (C3.3). */
    private static String allow(List<Verb> verbs) {
        return String.join(", ", verbs.stream().map(DocumentResource::method).distinct().toList());
    }

    /** The method that carries {@code verb}. */
    private static String method(Verb verb) {
        return switch (verb) {
            case READ, QUERY -> "GET";
            case CREATE, REMOVE, CURATE, PROTECT, TRASH -> "POST";
            case EDIT -> "PATCH";
            case WRITE -> "PUT";
        };
    }

    /**
     * The arguments of the call: the address from the path, the query, the
     * body, the conflict token and the idempotency key. A page size in the
     * query is handed on as a number where it reads as one, and as the text
     * otherwise, so that the form check refuses it with
     * {@code PAGE_SIZE_REJECTED}.
     */
    private static Map<String, Object> arguments(Verb verb, Route route, HttpHeaders headers, UriInfo uri,
                                                 @Nullable String body) {
        List<String> queryNames = switch (verb) {
            case READ -> List.of("include", "after");
            case QUERY -> List.of("target", "page_size", "after", "sort", "direction");
            case CREATE, EDIT, WRITE, REMOVE, CURATE, PROTECT, TRASH -> List.of();
        };
        Map<String, Object> arguments = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> parameter : uri.getQueryParameters().entrySet()) {
            if (!queryNames.contains(parameter.getKey())) {
                throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, verb.top());
            }
            String value = parameter.getValue().get(0);
            arguments.put(parameter.getKey(), parameter.getKey().equals("page_size") ? number(value) : value);
        }
        switch (verb) {
            case CREATE -> {
                bodyMembers(verb, body, List.of("slug", FIELDS), arguments);
                arguments.put(SCOPE, route.scope());
                arguments.put(FOLDER, route.rest().get(0));
                arguments.put(IDEMPOTENCY_KEY, headers.getHeaderString(IDEMPOTENCY_KEY_HEADER));
            }
            case READ -> arguments.put(ADDRESS, address(route));
            case EDIT, WRITE, CURATE -> {
                bodyMembers(verb, body, List.of(FIELDS), arguments);
                arguments.put(ADDRESS, address(route));
                token(headers.getHeaderString("If-Match")).ifPresent(token -> arguments.put(CONFLICT_TOKEN, token));
                arguments.put(IDEMPOTENCY_KEY, headers.getHeaderString(IDEMPOTENCY_KEY_HEADER));
            }
            case REMOVE, PROTECT, TRASH -> {
                bodyMembers(verb, body, List.of(), arguments);
                arguments.put(ADDRESS, address(route));
                token(headers.getHeaderString("If-Match")).ifPresent(token -> arguments.put(CONFLICT_TOKEN, token));
                arguments.put(IDEMPOTENCY_KEY, headers.getHeaderString(IDEMPOTENCY_KEY_HEADER));
            }
            case QUERY -> {
                arguments.put(SCOPE, route.scope());
                arguments.put(FOLDER, route.rest().get(0));
            }
        }
        return arguments;
    }

    /** The members of the body the call takes; any other member that carries a value is refused (C7.8). */
    private static void bodyMembers(Verb verb, @Nullable String body, List<String> taken,
                                    Map<String, Object> arguments) {
        for (Map.Entry<String, Object> member : members(body).entrySet()) {
            if (!taken.contains(member.getKey())) {
                if (member.getValue() != null) {
                    throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, verb.top());
                }
                continue;
            }
            arguments.put(member.getKey(), member.getValue());
        }
    }

    private static String address(Route route) {
        return SurfaceDeclaration.SERVICE + "://" + route.scope() + "/" + String.join("/", route.rest());
    }

    private static Object number(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException notANumber) {
            return value;
        }
    }

    /**
     * The conflict token of {@code If-Match}: the entity tag without its quotes
     * and its weak mark (C10.3); empty where the header is absent or blank, so
     * that the call carries no token and the object rule answers
     * {@code CONFLICT_TOKEN_MISSING}.
     */
    static Optional<String> token(@Nullable String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return Optional.empty();
        }
        String token = ifMatch.strip();
        if (token.startsWith("W/")) {
            token = token.substring(2);
        }
        if (token.length() >= 2 && token.startsWith("\"") && token.endsWith("\"")) {
            token = token.substring(1, token.length() - 1);
        }
        return Optional.of(token);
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
