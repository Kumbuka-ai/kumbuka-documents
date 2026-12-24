/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import io.quarkus.vertx.http.runtime.VertxHttpRecorder;
import io.vertx.core.http.HttpMethod;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import java.util.regex.Pattern;

/**
 * The bound of the body of every route but the upload into the attachment
 * store: 10 MiB, the default of Quarkus, which held for every route before the
 * upload raised {@code quarkus.http.limits.max-body-size} to 26 MiB for its
 * objects (application.properties). Only {@code POST /api/{scope}/admin/attachments}
 * keeps the 26 MiB; every other route, {@code /mcp} among them, takes at most
 * 10 MiB again.
 *
 * <p>The bound is Quarkus's own, set per request: the request bound the HTTP
 * layer of Quarkus keeps for a request on its routing context
 * ({@link VertxHttpRecorder#MAX_REQUEST_SIZE_KEY}), which the input stream of
 * Quarkus REST reads and holds against the bytes the connection has read of
 * the body, with {@code Content-Length} and without it (chunked). Past the
 * bound it answers {@code 413} itself, without the envelope of the service,
 * and ends the read of the body with a failure (as read in
 * {@code VertxInputStream} of resteasy-reactive-vertx 3.33.4). This route of the router runs after the route
 * of Quarkus (order -2) that sets the bound of 26 MiB for a body without
 * {@code Content-Length} and refuses a {@code Content-Length} beyond it, so
 * that the bound set here is the one the body is read under.
 */
@ApplicationScoped
public class BodyLimitFilter {

    /** The most bytes of a body every route but the upload takes: 10 MiB, the default of Quarkus. */
    public static final long MAXIMUM = 10L * 1024 * 1024;

    /** The order of the route among the routes of the router: after the bound of Quarkus (-2), before the rest. */
    private static final int ORDER = -1;

    /** The path of the upload, which keeps the bound of the configuration. */
    private static final Pattern UPLOAD = Pattern.compile("/api/[^/]+/admin/attachments");

    void bound(@Observes Router router) {
        router.route().order(ORDER).handler(this::bound);
    }

    /** Sets the bound of 10 MiB on every request but an upload, and hands the request on. */
    void bound(RoutingContext context) {
        if (!isUpload(context.request().method(), context.normalizedPath())) {
            context.put(VertxHttpRecorder.MAX_REQUEST_SIZE_KEY, MAXIMUM);
        }
        context.next();
    }

    /** Whether {@code method} on {@code path} is the upload into the attachment store. */
    static boolean isUpload(HttpMethod method, String path) {
        return HttpMethod.POST.equals(method) && UPLOAD.matcher(path).matches();
    }
}
