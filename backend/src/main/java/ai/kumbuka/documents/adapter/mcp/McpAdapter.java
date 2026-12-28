/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.mcp;

import ai.kumbuka.documents.adapter.payload.ArgumentForm;
import ai.kumbuka.documents.adapter.payload.DigestPayload;
import ai.kumbuka.documents.adapter.payload.DocumentPayload;
import ai.kumbuka.documents.adapter.payload.Envelopes;
import ai.kumbuka.documents.adapter.payload.McpPayloads;
import ai.kumbuka.documents.adapter.payload.PagePayload;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.ProtocolMessages;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceDeclaration;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import ai.kumbuka.documents.surface.VerbSurface;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The MCP adapter, written by hand (C4.1): JSON-RPC 2.0 at {@code POST /mcp},
 * protocol {@value #PROTOCOL}, the methods {@code initialize}, {@code ping},
 * {@code tools/list} and {@code tools/call}, a notification answered 202. A
 * refusal of a call is a tool result with {@code isError} carrying the
 * envelope (C4.4); this class is the edge of the adapter and its catch-all
 * (C8.2, C8.3). It never reaches the administration surface -- neither the
 * administration of a scope's vocabulary nor restore, unprotect and empty
 * (C4.8, REA-0001 D10): a tool name of one of them is an unknown tool.
 */
@Path("/mcp")
public class McpAdapter {

    /** The protocol version of MCP. */
    static final String PROTOCOL = "2025-06-18";

    /** The member of {@code tools/call} that carries the arguments of the call. */
    private static final String ARGUMENTS = "arguments";
    /** The most characters of an identifier of a request this adapter echoes. */
    static final int ID_MAXIMUM = 255;

    private final VerbSurface surface;
    private final SurfaceDeclaration declaration;
    private final Envelopes envelopes;
    private final ProtocolMessages messages;
    private final SecurityIdentity identity;
    private final ObjectMapper json;
    private final String version;

    public McpAdapter(VerbSurface surface, SurfaceDeclaration declaration, Envelopes envelopes,
                      ProtocolMessages messages, SecurityIdentity identity, ObjectMapper json,
                      @ConfigProperty(name = "quarkus.application.version") String version) {
        this.surface = surface;
        this.declaration = declaration;
        this.envelopes = envelopes;
        this.messages = messages;
        this.identity = identity;
        this.json = json;
        this.version = version;
    }

    @POST
    @Consumes(MediaType.WILDCARD)
    public Response post(String body) {
        if (identity.isAnonymous()) {
            return Response.status(Response.Status.UNAUTHORIZED).header("WWW-Authenticate", "Bearer").build();
        }
        Object parsed;
        try {
            parsed = parsed(json, body == null ? "" : body);
        } catch (JsonProcessingException unreadable) {
            return answer(failure(null, -32700, messages.parseError(), null));
        }
        Optional<Object> echoed = parsed instanceof Map<?, ?> other ? identifier(other.get("id")) : Optional.empty();
        if (!(parsed instanceof Map<?, ?> request) || !(request.get("method") instanceof String method)) {
            return answer(failure(echoed.orElse(null), -32600, messages.invalidRequest(), null));
        }
        if (!request.containsKey("id")) {
            return Response.status(Response.Status.ACCEPTED).build();
        }
        if (echoed.isEmpty()) {
            return answer(failure(null, -32600, messages.invalidRequest(), null));
        }
        Object id = echoed.get();
        Map<?, ?> params = request.get("params") instanceof Map<?, ?> given ? given : Map.of();
        return switch (method) {
            case "initialize" -> answer(result(id, new McpPayloads.Initialized(PROTOCOL,
                new McpPayloads.Capabilities(new McpPayloads.Empty()), new McpPayloads.ServerInfo(
                    SurfaceDeclaration.SERVICE, version))));
            case "ping" -> answer(result(id, new McpPayloads.Empty()));
            case "tools/list" -> answer(result(id, new McpPayloads.Tools(McpTools.list(declaration))));
            case "tools/call" -> answer(call(id, params));
            default -> answer(failure(id, -32601, messages.methodUnknown(), null));
        };
    }

    /**
     * The JSON-RPC request {@code body}, read by {@code json}, the mapper of
     * the service, with every number that carries a fraction or an exponent
     * read from its literal as an exact decimal, never through a binary
     * floating point value, so that the value of a declared field of type
     * number reaches the service as it was sent (DEC-0060 C12).
     */
    static Object parsed(ObjectMapper json, String body) throws JsonProcessingException {
        return json.readerFor(Object.class).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readValue(body);
    }

    /**
     * {@code id} where it is an identifier this adapter echoes: a string of
     * at most {@value #ID_MAXIMUM} characters, or an integer the JSON reader
     * read as an {@code int} or a {@code long}; empty for anything else -- a
     * longer string, a number with a fraction or an exponent, an integer
     * beyond the range of a {@code long}, {@code null}, an object, a list.
     * A request whose identifier is empty is answered with the JSON-RPC
     * refusal of an invalid request and the identifier {@code null}, so no
     * number of unbounded plain notation and no string of unbounded length is
     * ever written back.
     */
    static Optional<Object> identifier(@Nullable Object id) {
        return switch (id) {
            case String text when text.length() <= ID_MAXIMUM -> Optional.of(text);
            case Integer number -> Optional.of(number);
            case Long number -> Optional.of(number);
            case null, default -> Optional.empty();
        };
    }

    @SuppressWarnings("unchecked")
    private Object call(@Nullable Object id, Map<?, ?> params) {
        Optional<Verb> verb = params.get("name") instanceof String name ? Verb.tool(name) : Optional.empty();
        if (verb.isEmpty()) {
            return failure(id, -32602, messages.toolUnknown(), new McpPayloads.Accepts(McpTools.names()));
        }
        Caller caller = new Caller(identity.getPrincipal().getName(), identity.getRoles(), true);
        try {
            if (params.get(ARGUMENTS) != null && !(params.get(ARGUMENTS) instanceof Map<?, ?>)) {
                throw SurfaceException.of(RefusalCode.PAYLOAD_MALFORMED);
            }
            Map<String, Object> sent = params.get(ARGUMENTS) instanceof Map<?, ?> arguments
                ? new LinkedHashMap<>((Map<String, Object>) arguments) : new LinkedHashMap<>();
            Arguments arguments = ArgumentForm.close(verb.get(), sent, caller);
            Object answer = switch (verb.get()) {
                case CREATE -> DocumentPayload.of(surface.create(arguments, caller));
                case READ -> DocumentPayload.of(surface.read(arguments, caller));
                case EDIT -> DocumentPayload.of(surface.edit(arguments, caller));
                case QUERY -> PagePayload.of(surface.query(arguments, caller));
                case WRITE -> DocumentPayload.of(surface.write(arguments, caller).answer());
                case REMOVE -> DocumentPayload.of(surface.remove(arguments, caller));
                case CURATE -> DocumentPayload.of(surface.curate(arguments, caller));
                case PROTECT -> DocumentPayload.of(surface.protect(arguments, caller));
                case TRASH -> DocumentPayload.of(surface.trash(arguments, caller));
                case TAG_ATTACH -> DocumentPayload.of(surface.tagAttach(arguments, caller));
                case TAG_DETACH -> DocumentPayload.of(surface.tagDetach(arguments, caller));
                case DIGEST -> DigestPayload.of(surface.digest(arguments, caller));
                case DERIVE -> DocumentPayload.of(surface.derive(arguments, caller));
                case RAISE -> DocumentPayload.of(surface.raise(arguments, caller));
            };
            return result(id, tool(answer, false));
        } catch (SurfaceException refused) {
            return result(id, tool(envelopes.of(refused, Optional.of(caller.name(verb.get()))), true));
        } catch (DocumentsException refused) {
            Object envelope = RefusalCode.of(refused.reason()) == RefusalCode.NOT_FOUND
                ? envelopes.notFound() : envelopes.of(refused, caller, caller.name(verb.get()));
            return result(id, tool(envelope, true));
        } catch (RuntimeException failure) {
            return result(id, tool(envelopes.unexpected(failure, Optional.of(caller.name(verb.get()))), true));
        }
    }

    private McpPayloads.ToolResult tool(Object structured, boolean error) {
        String text;
        try {
            text = json.writeValueAsString(structured);
        } catch (JsonProcessingException unwritable) {
            throw new IllegalStateException("an answer cannot be written as JSON", unwritable);
        }
        return new McpPayloads.ToolResult(List.of(new McpPayloads.Content("text", text)), structured, error);
    }

    private static McpPayloads.Result result(@Nullable Object id, Object result) {
        return new McpPayloads.Result(McpPayloads.JSONRPC, id, result);
    }

    private static McpPayloads.Failure failure(@Nullable Object id, int code, String message,
                                               McpPayloads.@Nullable Accepts data) {
        return new McpPayloads.Failure(McpPayloads.JSONRPC, id, new McpPayloads.Error(code, message, data));
    }

    private static Response answer(Object envelope) {
        return Response.ok(envelope, MediaType.APPLICATION_JSON).build();
    }
}
