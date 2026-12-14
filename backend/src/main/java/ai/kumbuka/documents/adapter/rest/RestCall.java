/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.VerbName;
import jakarta.enterprise.context.RequestScoped;
import jakarta.ws.rs.core.Response;
import org.jboss.logging.MDC;
import org.jspecify.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * What the REST adapter knows of the call in hand, for the refusal mapper at
 * its edge: the request id (C14.2), the caller once authenticated, the call
 * once the route stands ({@code attempted}, C6.2), and the methods an address
 * carries, for a refused method (C3.3).
 */
@RequestScoped
public class RestCall {

    /** The header of the request id (C14.2). */
    public static final String REQUEST_ID = "Kumbuka-Request-Id";

    private static final Pattern UUID_FORM =
        Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private String requestId = "";
    private @Nullable String allow;
    private @Nullable Caller caller;
    private @Nullable VerbName attempted;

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
}
