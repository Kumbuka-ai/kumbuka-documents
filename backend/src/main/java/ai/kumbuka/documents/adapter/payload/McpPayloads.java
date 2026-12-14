/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * The bodies of the MCP adapter (C4.1, C7.1): JSON-RPC 2.0 and the results of
 * its methods, in the spelling of the MCP specification.
 */
public final class McpPayloads {

    /** The version of JSON-RPC. */
    public static final String JSONRPC = "2.0";

    private McpPayloads() {
    }

    /**
     * The answer to a request.
     *
     * @param jsonrpc the protocol version
     * @param id      the id of the request; written as null where the request carried none that could be read
     * @param result  the result
     */
    public record Result(@JsonProperty("jsonrpc") String jsonrpc,
                         @JsonProperty("id") @JsonInclude(JsonInclude.Include.ALWAYS) @Nullable Object id,
                         @JsonProperty("result") Object result) {
    }

    /**
     * The error of a request.
     *
     * @param jsonrpc the protocol version
     * @param id      the id of the request; written as null where the request carried none that could be read
     * @param error   the error
     */
    public record Failure(@JsonProperty("jsonrpc") String jsonrpc,
                          @JsonProperty("id") @JsonInclude(JsonInclude.Include.ALWAYS) @Nullable Object id,
                          @JsonProperty("error") Error error) {
    }

    /**
     * A JSON-RPC error.
     *
     * @param code    its code
     * @param message what to do
     * @param data    the tool names, for an unknown tool (C4.3); absent otherwise
     */
    public record Error(@JsonProperty("code") int code, @JsonProperty("message") String message,
                        @JsonProperty("data") @Nullable Accepts data) {
    }

    /**
     * What a call accepts.
     *
     * @param accepts the names
     */
    public record Accepts(@JsonProperty("accepts") List<String> accepts) {
    }

    /**
     * The result of {@code initialize}.
     *
     * @param protocolVersion the protocol version of MCP
     * @param capabilities    what the server offers
     * @param serverInfo      the server's name and version
     */
    public record Initialized(@JsonProperty("protocolVersion") String protocolVersion,
                              @JsonProperty("capabilities") Capabilities capabilities,
                              @JsonProperty("serverInfo") ServerInfo serverInfo) {
    }

    /**
     * The capabilities: tools.
     *
     * @param tools the tool capability, without options
     */
    public record Capabilities(@JsonProperty("tools") Empty tools) {
    }

    /**
     * The server's name and version.
     *
     * @param name    the service
     * @param version the version of its build (C4.5)
     */
    public record ServerInfo(@JsonProperty("name") String name, @JsonProperty("version") String version) {
    }

    /** An object without members: the result of {@code ping}, and a capability without options. */
    public record Empty() {
    }

    /**
     * The result of {@code tools/list}.
     *
     * @param tools the tools, one per call of the declaration
     */
    public record Tools(@JsonProperty("tools") List<Tool> tools) {
    }

    /**
     * A tool, generated from a call of the declaration (C4.2, C4.7).
     *
     * @param name        the identity of the call
     * @param description the description of the call
     * @param inputSchema the arguments as JSON Schema, closed at every level
     */
    public record Tool(@JsonProperty("name") String name, @JsonProperty("description") String description,
                       @JsonProperty("inputSchema") Map<String, Object> inputSchema) {
    }

    /**
     * The result of {@code tools/call} (C4.4).
     *
     * @param content           the structured content as text
     * @param structuredContent the answer, or the envelope of a refusal
     * @param isError           whether the call was refused
     */
    public record ToolResult(@JsonProperty("content") List<Content> content,
                             @JsonProperty("structuredContent") Object structuredContent,
                             @JsonProperty("isError") boolean isError) {
    }

    /**
     * One item of content.
     *
     * @param type its type, {@code text}
     * @param text the text
     */
    public record Content(@JsonProperty("type") String type, @JsonProperty("text") String text) {
    }
}
