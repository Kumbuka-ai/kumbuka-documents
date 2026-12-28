/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.VerbName;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.RequestScoped;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.MDC;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * What the REST adapter knows of the call in hand, for the refusal mapper at
 * its edge: the request id (C14.2), the caller once authenticated, the call
 * once the route stands ({@code attempted}, C6.2), and the methods an address
 * carries, for a refused method (C3.3); and the two readings of a request both
 * resources make, the header {@code Kumbuka-Surface} and the members of a body.
 */
@RequestScoped
public class RestCall {

    /** The header of the request id (C14.2). */
    public static final String REQUEST_ID = "Kumbuka-Request-Id";

    private static final String SURFACE_HEADER = "Kumbuka-Surface";
    /**
     * The reader of a body: a JSON number with a fraction or an exponent is
     * read from its literal as an exact decimal, never through a binary
     * floating point value, so that the value of a declared field of type
     * number reaches the service as it was sent (DEC-0060 C12). Visible in
     * the package, so that a test can read with it and with its setting
     * switched off.
     */
    static final ObjectMapper JSON = new ObjectMapper()
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private static final Pattern UUID_FORM =
        Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private String requestId = "";
    private @Nullable String allow;
    private @Nullable Caller caller;
    private @Nullable VerbName attempted;
    private boolean delivered;
    private @Nullable List<String> declaredContentType;

    /** Takes the request id a caller sent where it is a UUID, mints one otherwise, and holds it in the MDC. */
    void begin(@Nullable String sent) {
        requestId = sent != null && UUID_FORM.matcher(sent).matches() ? sent : UUID.randomUUID().toString();
        MDC.put("request_id", requestId);
    }

    /** Ends the call: the request id leaves the MDC. */
    void end() {
        MDC.remove("request_id");
    }

    /** The request id of the call. */
    public String requestId() {
        return requestId;
    }

    void caller(Caller authenticated) {
        this.caller = authenticated;
    }

    /** The caller, once authenticated. */
    public Optional<Caller> caller() {
        return Optional.ofNullable(caller);
    }

    void attempted(VerbName call) {
        this.attempted = call;
    }

    /** The call, once the route stands. */
    public Optional<VerbName> attempted() {
        return Optional.ofNullable(attempted);
    }

    /** Marks the call as a granted delivery of the attachment store, whose answer carries the redirect header. */
    void delivered() {
        this.delivered = true;
    }

    /** Whether the call is a granted delivery of the attachment store. */
    boolean isDelivered() {
        return delivered;
    }

    /** Keeps the values of {@code Content-Type} an upload sent, before the request goes on without them. */
    void declaredContentType(List<String> values) {
        this.declaredContentType = List.copyOf(values);
    }

    /** The values of {@code Content-Type} an upload sent; empty where none were kept. */
    Optional<List<String>> declaredContentType() {
        return Optional.ofNullable(declaredContentType);
    }

    void allow(String methods) {
        this.allow = methods;
    }

    /** The methods the address of a refused method carries. */
    public Optional<String> allow() {
        return Optional.ofNullable(allow);
    }

    /** The protocol's own challenge to an anonymous call, without an envelope (C15.4). */
    static Response challenge() {
        return Response.status(Response.Status.UNAUTHORIZED).header("WWW-Authenticate", "Bearer").build();
    }

    /**
     * Whether the call is answered in the names of the assistant surface (C14.4):
     * {@code Kumbuka-Surface} absent, or once with the value {@code assistant};
     * anything else is refused before anything else is read (C14.5).
     */
    static boolean assistant(HttpHeaders headers) {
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
     * The members of a JSON object body; none where the body is absent or
     * blank, and {@code PAYLOAD_MALFORMED} where it is no JSON object. A
     * number with a fraction or an exponent is an exact decimal
     * ({@link java.math.BigDecimal}), a whole number an {@code Integer}, a
     * {@code Long} or a {@code BigInteger} by its size.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> members(@Nullable String body) {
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
