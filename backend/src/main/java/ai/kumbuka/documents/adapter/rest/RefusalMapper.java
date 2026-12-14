/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.adapter.payload.Envelopes;
import ai.kumbuka.documents.adapter.payload.RefusalPayload;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

import java.util.List;
import java.util.Optional;

/**
 * The edge of the REST adapter (C8.2): one {@code ExceptionMapper} per refusal
 * type, and the catch-all of C8.3. A framework 404 is answered as
 * {@code NOT_FOUND} and a framework 405 as {@code VERB_NOT_CARRIED} with
 * {@code Allow}; every other status of the framework, the 401 and 403 of the
 * security layer among them, is handed back unchanged; everything else is an
 * {@code UNEXPECTED_FAILURE} with a fresh reference.
 */
public final class RefusalMapper {

    private RefusalMapper() {
    }

    /** The domain refusal. */
    @Provider
    public static final class Domain implements ExceptionMapper<DocumentsException> {

        private final Envelopes envelopes;
        private final RestCall call;

        public Domain(Envelopes envelopes, RestCall call) {
            this.envelopes = envelopes;
            this.call = call;
        }

        @Override
        public Response toResponse(DocumentsException refused) {
            RefusalCode code = RefusalCode.of(refused.reason());
            if (code == RefusalCode.NOT_FOUND) {
                return answer(code.status(), envelopes.notFound(), call);
            }
            Caller caller = call.caller().orElseThrow(() -> new IllegalStateException("a domain refusal before "
                + "the caller is known"));
            return answer(code.status(), envelopes.of(refused, caller, call.attempted().orElseThrow(
                () -> new IllegalStateException("a domain refusal before the route stands"))), call);
        }
    }

    /** The refusal of grammar and transport. */
    @Provider
    public static final class Grammar implements ExceptionMapper<SurfaceException> {

        private final Envelopes envelopes;
        private final RestCall call;

        public Grammar(Envelopes envelopes, RestCall call) {
            this.envelopes = envelopes;
            this.call = call;
        }

        @Override
        public Response toResponse(SurfaceException refused) {
            return answer(refused.code().status(), envelopes.of(refused, call.attempted()), call);
        }
    }

    /** The statuses of the framework: 404 and 405 in the envelope, every other one unchanged. */
    @Provider
    public static final class Framework implements ExceptionMapper<WebApplicationException> {

        private final Envelopes envelopes;
        private final RestCall call;

        public Framework(Envelopes envelopes, RestCall call) {
            this.envelopes = envelopes;
            this.call = call;
        }

        @Override
        public Response toResponse(WebApplicationException failure) {
            int status = failure.getResponse().getStatus();
            if (status == 404) {
                return answer(404, envelopes.notFound(), call);
            }
            if (status == 405) {
                String allow = failure.getResponse().getHeaderString("Allow");
                if (allow != null) {
                    call.allow(allow);
                }
                return answer(405, envelopes.of(SurfaceException.accepts(RefusalCode.VERB_NOT_CARRIED, List.of())
                    .beforeTheRoute(), Optional.empty()), call);
            }
            return failure.getResponse();
        }
    }

    /** Everything that is no refusal and no status of the framework (C8.3). */
    @Provider
    public static final class Unexpected implements ExceptionMapper<Throwable> {

        private final Envelopes envelopes;
        private final RestCall call;

        public Unexpected(Envelopes envelopes, RestCall call) {
            this.envelopes = envelopes;
            this.call = call;
        }

        @Override
        public Response toResponse(Throwable failure) {
            return answer(500, envelopes.unexpected(failure, call.attempted()), call);
        }
    }

    private static Response answer(int status, RefusalPayload envelope, RestCall call) {
        Response.ResponseBuilder answer = Response.status(status).entity(envelope).type(MediaType.APPLICATION_JSON);
        call.allow().ifPresent(methods -> answer.header("Allow", methods));
        return answer.build();
    }
}
