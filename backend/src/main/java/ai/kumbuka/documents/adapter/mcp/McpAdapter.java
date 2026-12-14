/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.mcp;

import ai.kumbuka.documents.adapter.payload.McpPayloads;
import ai.kumbuka.documents.surface.ProtocolMessages;
import ai.kumbuka.documents.surface.SurfaceDeclaration;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * The MCP adapter, written by hand (C4.1): JSON-RPC 2.0 at {@code POST /mcp},
 * protocol {@value #PROTOCOL}, the methods {@code initialize}, {@code ping},
 * {@code tools/list} and {@code tools/call}, a notification answered 202. It
 * never reaches the administration of a scope's vocabulary (C4.8).
 *
 * <p>The service declares no call yet, so {@code tools/list} names no tool and
 * every {@code tools/call} names a tool the service does not serve (-32602,
 * with the tools it serves under {@code accepts}). The calls of the first
 * object arrive through the verb surface, with their refusals answered as a
 * tool result carrying the envelope (C4.4).
 */
@Path("/mcp")
public class McpAdapter {

    /** The protocol version of MCP. */
    static final String PROTOCOL = "2025-06-18";

    private final ProtocolMessages messages;
    private final SecurityIdentity identity;
    private final ObjectMapper json;
    private final String version;

    public McpAdapter(ProtocolMessages messages, SecurityIdentity identity, ObjectMapper json,
                      @ConfigProperty(name = "quarkus.application.version") String version) {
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
            parsed = json.readValue(body == null ? "" : body, Object.class);
        } catch (JsonProcessingException unreadable) {
            return answer(failure(null, -32700, messages.parseError(), null));
        }
        if (!(parsed instanceof Map<?, ?> request) || !(request.get("method") instanceof String method)) {
            Object id = parsed instanceof Map<?, ?> other ? other.get("id") : null;
            return answer(failure(id, -32600, messages.invalidRequest(), null));
        }
        if (!request.containsKey("id")) {
            return Response.status(Response.Status.ACCEPTED).build();
        }
        Object id = request.get("id");
        return switch (method) {
            case "initialize" -> answer(result(id, new McpPayloads.Initialized(PROTOCOL,
                new McpPayloads.Capabilities(new McpPayloads.Empty()), new McpPayloads.ServerInfo(
                    SurfaceDeclaration.SERVICE, version))));
            case "ping" -> answer(result(id, new McpPayloads.Empty()));
            case "tools/list" -> answer(result(id, new McpPayloads.Tools(McpTools.list())));
            case "tools/call" -> answer(failure(id, -32602, messages.toolUnknown(),
                new McpPayloads.Accepts(McpTools.names())));
            default -> answer(failure(id, -32601, messages.methodUnknown(), null));
        };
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
