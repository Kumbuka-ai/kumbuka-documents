/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.adapter.payload.ArgumentForm;
import ai.kumbuka.documents.adapter.payload.DigestPayload;
import ai.kumbuka.documents.adapter.payload.DocumentPayload;
import ai.kumbuka.documents.adapter.payload.PagePayload;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.Answer;
import ai.kumbuka.documents.surface.ArgumentNames;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceDeclaration;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import ai.kumbuka.documents.surface.VerbSurface;
import ai.kumbuka.documents.surface.Written;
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
 * document, its slug, its fields and the values of its declared fields
 * ({@code values}) in the body and its idempotency key in
 * {@code Idempotency-Key} (C10.4); {@code GET /api/{scope}/{folder}} lists the
 * documents of the folder, or with the target {@code section} their sections
 * -- of every folder of the scope where the folder segment is {@code *} --,
 * its arguments in the query, and {@code POST
 * /api/{scope}/{folder}/$query} lists them with the same arguments as one JSON
 * object in the body (REA-0001 A1), where a query parameter beside the body,
 * and a member the query does not take, is refused with
 * {@code ARGUMENT_UNKNOWN} (C7.8), an empty body lacks {@code target}, and
 * every other method answers {@code VERB_NOT_CARRIED} with
 * {@code Allow: POST}; {@code GET
 * /api/{scope}/{folder}/{document}} reads a document, {@code include} a query
 * parameter, and answers a former address 308 with {@code Location};
 * {@code PATCH /api/{scope}/{folder}/{document}} edits it, its fields and its
 * {@code values} in the body, its conflict token in {@code If-Match} (C10.3) and its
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
 * a query parameter; {@code PUT} on it writes the section, its fields and the
 * values of its declared fields ({@code values}) in the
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
 * {@code Idempotency-Key}, as a remove does. {@code POST
 * /api/{scope}/{folder}/{document}:tag_attach} and {@code :tag_detach}, and
 * the same two on the section path, attach a tag to the object and detach it,
 * the token in the body as {@code {"tag": "<token>"}} (ADR-0054 C17): they
 * take no conflict token and no idempotency key, and a sent {@code If-Match}
 * or {@code Idempotency-Key} is not read. {@code POST
 * /api/{scope}/{folder}/{document}:derive}, and the same on the section path,
 * writes the machine-maintained fields of the object, its body
 * {@code {"fields": {...}, "model": "...", "node": "...", "input_version": n}}
 * with {@code node} free: as for a tag, no conflict token and no idempotency
 * key, and {@code If-Match} and {@code Idempotency-Key} are not read.
 * {@code POST /api/{scope}/{folder}/{document}:raise} raises a document to
 * the schema version in force of its folder (REA-0002 S4, A3), a colon verb
 * because the act is no plain change of fields: its values in the body as
 * {@code {"values": {...}}}, the body optional, its conflict token in
 * {@code If-Match} and its idempotency key in {@code Idempotency-Key}, as for
 * an edit; it is no verb of the section path.
 *
 * <p>A path of one segment after {@code /api} is the scope, and carries one
 * verb: {@code POST /api/{scope}:digest} reads the catalogue of the scope
 * (REA-0001 S8), its page size and cursor in the body as
 * {@code {"page_size": <n>, "after": "<cursor>"}}, both optional, an absent or
 * empty body the first page of the standard size; a query parameter, and
 * every other member of the body, is refused with {@code ARGUMENT_UNKNOWN}
 * (C7.8), and {@code If-Match} and {@code Idempotency-Key} are not read. Every
 * other method on the scope, with or without the colon segment, and every
 * other colon verb there answers {@code VERB_NOT_CARRIED} with
 * {@code Allow: POST} and the digest under {@code accepts} (C3.3), before the
 * scope is looked at. The reserved names stay reserved: a path of one segment
 * whose scope part, before its colon, is {@code declaration} or {@code whoami}
 * answers {@code ADDRESS_MALFORMED} naming {@code scope}, and the two literal
 * paths themselves are {@link LiteralPathResource}'s. The empty path, and a
 * path of more than four segments, is no route and answers {@code NOT_FOUND},
 * before its arguments are read (C8.3, C8.4). Every path
 * under {@code /api/{scope}/admin} is the administration surface's
 * ({@link AdministrationResource}, C3.5), whose literal segment JAX-RS matches
 * before this class's template; none reaches a verb here.
 */
@Path("/api")
public class DocumentResource {

    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    private static final String SCOPE = "scope";
    private static final String FOLDER = "folder";
    private static final String ADDRESS = "address";
    private static final String IDEMPOTENCY_KEY = "idempotency_key";
    private static final String CONFLICT_TOKEN = "conflict_token";
    private static final String FIELDS = "fields";
    private static final String TAG = "tag";
    private static final String PAGE_SIZE = "page_size";
    private static final String AFTER = "after";
    private static final String COUNT = "count";
    /** The last segment of the query with its options in the body (REA-0001 A1). */
    private static final String QUERY_SEGMENT = "$query";
    private static final String QUERY_METHOD = "POST";
    /** The arguments of a query a call sends in the query or, on {@code $query}, in the body. */
    private static final List<String> QUERY_ARGUMENTS = List.of("target", "filter", "select", "expand", COUNT,
        PAGE_SIZE, AFTER, "sort", "direction");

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
    private record Route(Optional<Verb> verb, List<Verb> carried, String scope, List<String> rest, boolean inBody) {

        Route(Optional<Verb> verb, List<Verb> carried, String scope, List<String> rest) {
            this(verb, carried, scope, rest, false);
        }
    }

    private Response handle(String method, String path, HttpHeaders headers, UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = new Caller(identity.getPrincipal().getName(), identity.getRoles(), RestCall.assistant(headers));
        call.caller(caller);
        String[] segments = path.isEmpty() ? new String[0] : path.split("/", -1);
        if (segments.length >= 1 && AddressParser.reserved(segments.length == 1 ? scopeOf(segments[0])
                : segments[0])) {
            throw SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of(SCOPE)).beforeTheRoute();
        }
        Route route = route(method, segments)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        if (route.verb().isEmpty()) {
            call.allow(route.inBody() ? QUERY_METHOD : allow(route.carried()));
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
            case TAG_ATTACH -> object(200, surface.tagAttach(arguments, caller));
            case TAG_DETACH -> object(200, surface.tagDetach(arguments, caller));
            case DIGEST -> Response.ok(DigestPayload.of(surface.digest(arguments, caller)),
                MediaType.APPLICATION_JSON).build();
            case DERIVE -> object(200, surface.derive(arguments, caller));
            case RAISE -> object(200, surface.raise(arguments, caller));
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
    static Response.ResponseBuilder answered(int status, Answer answer) {
        Response.ResponseBuilder built = Response.status(status).entity(DocumentPayload.of(answer))
            .type(MediaType.APPLICATION_JSON);
        return answer.token().map(token -> built.header("ETag", "\"" + token + "\"")).orElse(built);
    }

    /**
     * The route a method and a path stand for; empty where no route of the
     * service is at the path: a scope (one segment), a folder (two), a
     * document (three) and a section (four). The colon verbs are
     * {@code :digest} on a scope, {@code :trash} and {@code :raise} on a document,
     * {@code :remove}, {@code :curate} and {@code :protect} on a section, and
     * {@code :tag_attach}, {@code :tag_detach} and {@code :derive} on both, each with
     * {@code POST} on the last segment alone; every other colon segment
     * carries no verb.
     */
    private static Optional<Route> route(String method, String[] segments) {
        if (segments.length < 1 || segments.length > 4) {
            return Optional.empty();
        }
        if (segments.length == 1) {
            return Optional.of(scopeRoute(method, segments[0]));
        }
        List<String> rest = List.of(segments).subList(1, segments.length);
        if (segments.length == 3 && segments[2].equals(QUERY_SEGMENT)) {
            return Optional.of(new Route(method.equals(QUERY_METHOD) ? Optional.of(Verb.QUERY) : Optional.empty(),
                List.of(Verb.QUERY), segments[0], List.of(segments[1]), true));
        }
        List<Verb> carried = switch (segments.length) {
            case 2 -> List.of(Verb.CREATE, Verb.QUERY);
            case 3 -> List.of(Verb.READ, Verb.EDIT, Verb.TRASH, Verb.TAG_ATTACH, Verb.TAG_DETACH, Verb.DERIVE,
                Verb.RAISE);
            default -> List.of(Verb.READ, Verb.WRITE, Verb.REMOVE, Verb.CURATE, Verb.PROTECT, Verb.TAG_ATTACH,
                Verb.TAG_DETACH, Verb.DERIVE);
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

    /**
     * The route of a path of one segment, the scope: it carries the digest
     * alone, as {@code POST /api/{scope}:digest} (REA-0001 S8); every other
     * method, the bare segment and every other colon verb carry nothing.
     */
    private static Route scopeRoute(String method, String segment) {
        int colon = segment.indexOf(':');
        boolean digest = colon >= 0 && method.equals(method(Verb.DIGEST))
            && segment.substring(colon + 1).equals(Verb.DIGEST.rest());
        return new Route(digest ? Optional.of(Verb.DIGEST) : Optional.empty(), List.of(Verb.DIGEST),
            scopeOf(segment), List.of());
    }

    /** The scope a path of one segment names: the segment before its first colon. */
    private static String scopeOf(String segment) {
        int colon = segment.indexOf(':');
        return colon >= 0 ? segment.substring(0, colon) : segment;
    }

    /** Whether {@code verb} is carried by a colon segment on its object's path, never by the bare path. */
    private static boolean colonVerb(Verb verb) {
        return switch (verb) {
            case REMOVE, CURATE, PROTECT, TRASH, TAG_ATTACH, TAG_DETACH, DIGEST, DERIVE, RAISE -> true;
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
            case CREATE, REMOVE, CURATE, PROTECT, TRASH, TAG_ATTACH, TAG_DETACH, DIGEST, DERIVE, RAISE -> "POST";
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
            case READ -> List.of("include", AFTER);
            case QUERY -> route.inBody() ? List.of() : QUERY_ARGUMENTS;
            case CREATE, EDIT, WRITE, REMOVE, CURATE, PROTECT, TRASH, TAG_ATTACH, TAG_DETACH, DIGEST, DERIVE, RAISE ->
                List.of();
        };
        Map<String, Object> arguments = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> parameter : uri.getQueryParameters().entrySet()) {
            if (!queryNames.contains(parameter.getKey())) {
                throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, verb.top());
            }
            String value = parameter.getValue().get(0);
            arguments.put(parameter.getKey(), switch (parameter.getKey()) {
                case PAGE_SIZE -> number(value);
                case COUNT -> truth(value);
                default -> value;
            });
        }
        switch (verb) {
            case CREATE -> {
                bodyMembers(verb, body, List.of("slug", FIELDS, ArgumentNames.VALUES), arguments);
                arguments.put(SCOPE, route.scope());
                arguments.put(FOLDER, route.rest().get(0));
                arguments.put(IDEMPOTENCY_KEY, headers.getHeaderString(IDEMPOTENCY_KEY_HEADER));
            }
            case READ -> arguments.put(ADDRESS, address(route));
            case EDIT, WRITE, CURATE -> {
                bodyMembers(verb, body, verb == Verb.CURATE ? List.of(FIELDS) : List.of(FIELDS, ArgumentNames.VALUES),
                    arguments);
                arguments.put(ADDRESS, address(route));
                token(headers.getHeaderString("If-Match")).ifPresent(token -> arguments.put(CONFLICT_TOKEN, token));
                arguments.put(IDEMPOTENCY_KEY, headers.getHeaderString(IDEMPOTENCY_KEY_HEADER));
            }
            case REMOVE, PROTECT, TRASH, RAISE -> {
                bodyMembers(verb, body, verb == Verb.RAISE ? List.of(ArgumentNames.VALUES) : List.of(), arguments);
                arguments.put(ADDRESS, address(route));
                token(headers.getHeaderString("If-Match")).ifPresent(token -> arguments.put(CONFLICT_TOKEN, token));
                arguments.put(IDEMPOTENCY_KEY, headers.getHeaderString(IDEMPOTENCY_KEY_HEADER));
            }
            case QUERY -> {
                if (route.inBody()) {
                    bodyMembers(verb, body, QUERY_ARGUMENTS, arguments);
                }
                arguments.put(SCOPE, route.scope());
                arguments.put(FOLDER, route.rest().get(0));
            }
            case TAG_ATTACH, TAG_DETACH -> {
                bodyMembers(verb, body, List.of(TAG), arguments);
                arguments.put(ADDRESS, address(route));
            }
            case DIGEST -> {
                bodyMembers(verb, body, List.of(PAGE_SIZE, AFTER), arguments);
                arguments.put(SCOPE, route.scope());
            }
            case DERIVE -> {
                bodyMembers(verb, body, List.of(FIELDS, "model", "node", "input_version"), arguments);
                arguments.put(ADDRESS, address(route));
            }
        }
        return arguments;
    }

    /** The members of the body the call takes; any other member that carries a value is refused (C7.8). */
    private static void bodyMembers(Verb verb, @Nullable String body, List<String> taken,
                                    Map<String, Object> arguments) {
        for (Map.Entry<String, Object> member : RestCall.members(body).entrySet()) {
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

    /**
     * A truth value in the query, {@code true} or {@code false}, as a truth
     * value; any other text as it is, for the form check to refuse.
     */
    private static Object truth(String value) {
        return switch (value) {
            case "true" -> Boolean.TRUE;
            case "false" -> Boolean.FALSE;
            default -> value;
        };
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
}
