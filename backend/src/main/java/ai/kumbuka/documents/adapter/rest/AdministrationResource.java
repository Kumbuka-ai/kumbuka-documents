/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.adapter.payload.AdministrationForm;
import ai.kumbuka.documents.adapter.payload.AttachmentForm;
import ai.kumbuka.documents.adapter.payload.EmptiedPayload;
import ai.kumbuka.documents.adapter.payload.ErasedPayload;
import ai.kumbuka.documents.adapter.payload.ExportPayload;
import ai.kumbuka.documents.adapter.payload.UnreferencedPayload;
import ai.kumbuka.documents.adapter.payload.UploadedPayload;
import ai.kumbuka.documents.domain.AttachmentUpload;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.Uploaded;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.AdministrationCall;
import ai.kumbuka.documents.surface.AdministrationSurface;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.AttachmentCall;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.Erasure;
import ai.kumbuka.documents.surface.ExportCall;
import ai.kumbuka.documents.surface.ExportReading;
import ai.kumbuka.documents.surface.Exporting;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Unreferencing;
import ai.kumbuka.documents.surface.VerbName;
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

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The REST exposition of the administration surface of the lifecycle (C1.6,
 * C3.5; REA-0001 S10, S11, S12, S13, A1, D10), under {@code /api/{scope}/admin/},
 * the literal segment {@code admin} reserved and never a folder. Eight routes,
 * six {@code POST} and two {@code GET}, each a row of
 * {@code administration-surface.tsv}:
 *
 * <ul>
 *   <li>{@code POST /api/{scope}/admin/{folder}/{document}:restore} restores a
 *       document from the trash, its conflict token in {@code If-Match} and its
 *       idempotency key in {@code Idempotency-Key}, no member in the body;</li>
 *   <li>{@code POST /api/{scope}/admin/{folder}/{document}/{section}:unprotect}
 *       lifts the protection of a section, as a restore takes its token and
 *       its key;</li>
 *   <li>{@code POST /api/{scope}/admin/trash:empty} deletes the documents
 *       {@code {"addresses": [...]}} names from the trash; a conflict token or
 *       an idempotency key it is sent is not read;</li>
 *   <li>{@code POST /api/{scope}/admin/attachments} uploads the bytes of its
 *       body into the attachment store of the scope (REA-0001 S11), with its
 *       media type in {@code Content-Type} and its original file name, where
 *       one is sent, in {@code Content-Disposition: attachment; filename="..."};
 *       the media type is read as sent, before the framework parses it
 *       ({@link UploadContentTypeFilter}); the bytes are spooled into a
 *       temporary file and hashed on the way
 *       ({@link Spool}), and the file is deleted in every exit once spooled.
 *       It answers {@code 201} where it laid the object down and {@code 200}
 *       where the object stood already, with the same body
 *       ({@link UploadedPayload});</li>
 *   <li>{@code GET /api/{scope}/admin/attachments:unreferenced} answers a page
 *       of the objects of the attachment store of the scope that no section of
 *       it names ({@link UnreferencedPayload}), its page size and its cursor in
 *       the query as {@code page_size} and {@code after}, both optional;</li>
 *   <li>{@code POST /api/{scope}/admin/attachments/{kind}/{sha256}:erase}
 *       erases one object of that store ({@link ErasedPayload}), no argument in
 *       the query or the body; a conflict token or an idempotency key it is
 *       sent is not read;</li>
 *   <li>{@code POST /api/{scope}/admin/exports} starts the export of the scope
 *       (REA-0001 S13), its body empty, {@code {}} or {@code {"filter": "..."}},
 *       no argument in the query; a conflict token or an idempotency key it is
 *       sent is not read. It answers {@code 202} and the job as it stands
 *       ({@link ExportPayload});</li>
 *   <li>{@code GET /api/{scope}/admin/exports/{job}} reads an export job of the
 *       scope ({@link ExportPayload}), no argument in the query.</li>
 * </ul>
 *
 * <p>Every other path and every other method under {@code /api/{scope}/admin}
 * is answered here and falls through to no verb: {@code VERB_NOT_CARRIED} with
 * {@code Allow} naming the one method the path carries where the path is the
 * path of one of the calls a colon segment carries -- its object and a colon
 * segment on the last segment -- with another method or another colon verb,
 * the path of the upload or of the start of an export with another method,
 * or the path of the read of an export job with another method, {@code GET}
 * the one it carries (C3.3), else {@code NOT_FOUND}. The segment
 * {@code attachments} is no reserved folder:
 * on a path of three segments under a folder of that name the colon segment
 * alone decides between an erasure, {@code :erase}, and an unprotect, every
 * other colon segment; a restore of a document of that folder is a restore.
 * Nor is the segment {@code exports}: only a path of two segments without a
 * colon, {@code exports/{job}}, is the read of an export job, and a restore and
 * an unprotect under a folder of that name keep their routes.
 * The rules of the verb routes hold the same: the
 * challenge to an anonymous call (C15.4), then the header
 * {@code Kumbuka-Surface} (C14.5), the route, the form of the arguments
 * ({@code ARGUMENT_UNKNOWN} for a query parameter or a member of the body the
 * call does not take); then the administration surface decides the rest. The
 * MCP adapter has no way here (C4.8).
 */
@Path("/api/{scope}/admin")
public class AdministrationResource {

    /** The one segment the path of an emptying names before its colon. */
    private static final String TRASH = "trash";

    /** The one segment of the path of an upload, and the object of the query of the unreferenced objects. */
    private static final String ATTACHMENTS = "attachments";

    /** The path of the query of the unreferenced objects below {@code admin}. */
    private static final String UNREFERENCED_PATH = ATTACHMENTS + ":unreferenced";

    /** The method every call of this surface but the query of the unreferenced objects is carried on. */
    private static final String POST = "POST";

    /** The one segment of the path of the start of an export, and the first of the path of the read of a job. */
    private static final String EXPORTS = ExportCall.SEGMENT;

    private final AdministrationSurface administration;
    private final SecurityIdentity identity;
    private final RestCall call;

    public AdministrationResource(AdministrationSurface administration, SecurityIdentity identity, RestCall call) {
        this.administration = administration;
        this.identity = identity;
        this.call = call;
    }

    @POST
    @Path("{folder}/{document:[^/:]+}:restore")
    @Consumes(MediaType.WILDCARD)
    public Response restore(@PathParam("scope") String scope, @PathParam("folder") String folder,
                            @PathParam("document") String document, @Context HttpHeaders headers,
                            @Context UriInfo uri, @Nullable String body) {
        return restoring(scope, folder, document, headers, uri, body);
    }

    @POST
    @Path("{folder}/{document}/{section:[^/:]+}:unprotect")
    @Consumes(MediaType.WILDCARD)
    public Response unprotect(@PathParam("scope") String scope, @PathParam("folder") String folder,
                              @PathParam("document") String document, @PathParam("section") String section,
                              @Context HttpHeaders headers, @Context UriInfo uri, @Nullable String body) {
        return unprotecting(scope, folder, document, section, headers, uri, body);
    }

    @POST
    @Path("trash:empty")
    @Consumes(MediaType.WILDCARD)
    public Response empty(@PathParam("scope") String scope, @Context HttpHeaders headers, @Context UriInfo uri,
                          @Nullable String body) {
        return emptying(scope, headers, uri, body);
    }

    @POST
    @Path(ATTACHMENTS)
    @Consumes(MediaType.WILDCARD)
    public Response upload(@PathParam("scope") String scope, @Context HttpHeaders headers, @Context UriInfo uri,
                           InputStream body) throws IOException {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(AttachmentCall.UPLOAD.callName());
        if (!uri.getQueryParameters().isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of());
        }
        String target = AddressParser.scope(scope);
        String contentType = AttachmentForm.contentType(call.declaredContentType()
            .orElseGet(() -> values(headers, HttpHeaders.CONTENT_TYPE)));
        Optional<String> fileName = AttachmentForm.fileName(values(headers, "Content-Disposition"));
        AttachmentForm.Spooled spooled = Spool.read(body, AttachmentUpload.MAXIMUM);
        try {
            Uploaded uploaded = administration.upload(target, AttachmentForm.upload(spooled, contentType, fileName),
                caller);
            return Response.status(uploaded.created() ? Response.Status.CREATED : Response.Status.OK)
                .entity(UploadedPayload.of(target, uploaded.attachment())).type(MediaType.APPLICATION_JSON).build();
        } finally {
            Files.deleteIfExists(spooled.file());
        }
    }

    @GET
    @Path(ATTACHMENTS + ":unreferenced")
    public Response unreferenced(@PathParam("scope") String scope, @Context HttpHeaders headers,
                                 @Context UriInfo uri) {
        return unreferencing(scope, headers, uri);
    }

    /**
     * The query of the unreferenced objects, reached from {@link #unreferenced}
     * and from {@link #get}: in the integration tests of Quarkus 3.33.4 a
     * {@code GET} on its path reached the catch-all {@link #get}, which then
     * answered {@code VERB_NOT_CARRIED}, so the catch-all hands that path
     * here as well.
     */
    private Response unreferencing(String scope, HttpHeaders headers, UriInfo uri) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(AdministrationCall.UNREFERENCED.callName());
        Unreferencing unreferencing = AdministrationForm.unreferenced(scope, uri.getQueryParameters());
        return Response.ok(UnreferencedPayload.of(unreferencing.scope(),
            administration.unreferenced(unreferencing, caller)), MediaType.APPLICATION_JSON).build();
    }

    @POST
    @Path(ATTACHMENTS + "/{kind:[^/:]+}/{sha256:[^/:]+}:erase")
    @Consumes(MediaType.WILDCARD)
    public Response erase(@PathParam("scope") String scope, @PathParam("kind") String kind,
                          @PathParam("sha256") String sha256, @Context HttpHeaders headers, @Context UriInfo uri,
                          @Nullable String body) {
        return erasing(scope, kind, sha256, headers, uri, body);
    }

    @POST
    @Path(EXPORTS)
    @Consumes(MediaType.WILDCARD)
    public Response export(@PathParam("scope") String scope, @Context HttpHeaders headers, @Context UriInfo uri,
                           @Nullable String body) {
        return exporting(scope, headers, uri, body);
    }

    /**
     * The read of an export job. A path whose last segment holds a colon is
     * no read of a job but the path of a restore under a folder named
     * {@code exports}, refused with {@code VERB_NOT_CARRIED} on {@code GET}:
     * in the integration tests of Quarkus 3.33.4 a {@code GET} on
     * {@code exports/<document>:restore} reached this method despite the
     * pattern of {@code job}, so the method decides that itself.
     */
    @GET
    @Path(EXPORTS + "/{job:[^/:]+}")
    public Response exported(@PathParam("scope") String scope, @PathParam("job") String job,
                             @Context HttpHeaders headers, @Context UriInfo uri) {
        if (job.contains(":")) {
            return notCarried(EXPORTS + "/" + job, headers);
        }
        return reading(scope, job, headers, uri);
    }

    @GET
    @Path("{path: .*}")
    public Response get(@PathParam("scope") String scope, @PathParam("path") String path,
                        @Context HttpHeaders headers, @Context UriInfo uri) {
        if (path.equals(UNREFERENCED_PATH)) {
            return unreferencing(scope, headers, uri);
        }
        String[] segments = segments(path);
        if (exportJob(segments)) {
            return reading(scope, segments[1], headers, uri);
        }
        return notCarried(path, headers);
    }

    /**
     * The start of an export, reached from {@link #export} and from
     * {@link #post}, as the query of the unreferenced objects is reached from
     * the catch-all of its method too: it answers the job as it stands,
     * {@code 202}, its run handed over (REA-0001 S13).
     */
    private Response exporting(String scope, HttpHeaders headers, UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(ExportCall.START.callName());
        Map<String, Object> members = uri.getQueryParameters().isEmpty() ? RestCall.members(body) : Map.of();
        Exporting exporting = AdministrationForm.export(scope, uri.getQueryParameters(), members);
        return Response.status(Response.Status.ACCEPTED)
            .entity(ExportPayload.of(exporting.scope(), administration.export(exporting, caller)))
            .type(MediaType.APPLICATION_JSON).build();
    }

    /**
     * The read of an export job, reached from {@link #exported} and from
     * {@link #get}: it answers the job as it stands, {@code 200}.
     */
    private Response reading(String scope, String job, HttpHeaders headers, UriInfo uri) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(ExportCall.READ.callName());
        ExportReading reading = AdministrationForm.exportRead(scope, job, uri.getQueryParameters());
        return Response.ok(ExportPayload.of(reading.scope(), administration.exported(reading, caller)),
            MediaType.APPLICATION_JSON).build();
    }

    /** Whether {@code segments} is the path of the read of an export job: {@code exports/{job}}, no colon in it. */
    private static boolean exportJob(String[] segments) {
        return segments.length == 2 && segments[0].equals(EXPORTS) && !segments[1].isEmpty()
            && !segments[1].contains(":");
    }

    @POST
    @Path("{path: .*}")
    @Consumes(MediaType.WILDCARD)
    public Response post(@PathParam("scope") String scope, @PathParam("path") String path,
                         @Context HttpHeaders headers, @Context UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        if (path.equals(EXPORTS)) {
            return exporting(scope, headers, uri, body);
        }
        caller(headers);
        String[] segments = segments(path);
        if (exportJob(segments)) {
            throw notCarried(ExportCall.READ.callName(), ExportCall.READ.method());
        }
        AdministrationCall carried = carried(segments)
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND));
        String last = segments[segments.length - 1];
        int colon = last.indexOf(':');
        if (!carried.method().equals(POST) || !last.substring(colon + 1).equals(carried.spelled())) {
            throw notCarried(carried);
        }
        String object = last.substring(0, colon);
        return switch (carried) {
            case RESTORE -> restoring(scope, segments[0], object, headers, uri, body);
            case UNPROTECT -> unprotecting(scope, segments[0], segments[1], object, headers, uri, body);
            case EMPTY -> emptying(scope, headers, uri, body);
            case ERASE -> erasing(scope, segments[1], object, headers, uri, body);
            case UNREFERENCED -> throw notCarried(carried);
        };
    }

    @PATCH
    @Path("{path: .*}")
    @Consumes(MediaType.WILDCARD)
    public Response patch(@PathParam("path") String path, @Context HttpHeaders headers, @Nullable String body) {
        return notCarried(path, headers);
    }

    @PUT
    @Path("{path: .*}")
    @Consumes(MediaType.WILDCARD)
    public Response put(@PathParam("path") String path, @Context HttpHeaders headers, @Nullable String body) {
        return notCarried(path, headers);
    }

    @DELETE
    @Path("{path: .*}")
    public Response delete(@PathParam("path") String path, @Context HttpHeaders headers) {
        return notCarried(path, headers);
    }

    private Response restoring(String scope, String folder, String document, HttpHeaders headers, UriInfo uri,
                               @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = admitted(AdministrationCall.RESTORE, headers, uri, body);
        Arguments arguments = AdministrationForm.restore(address(scope, folder, document),
            DocumentResource.token(headers.getHeaderString(HttpHeaders.IF_MATCH)), key(headers));
        return DocumentResource.answered(200, administration.restore(arguments, caller)).build();
    }

    private Response unprotecting(String scope, String folder, String document, String section, HttpHeaders headers,
                                  UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = admitted(AdministrationCall.UNPROTECT, headers, uri, body);
        Arguments arguments = AdministrationForm.unprotect(address(scope, folder, document) + "/" + section,
            DocumentResource.token(headers.getHeaderString(HttpHeaders.IF_MATCH)), key(headers));
        return DocumentResource.answered(200, administration.unprotect(arguments, caller)).build();
    }

    private Response emptying(String scope, HttpHeaders headers, UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(AdministrationCall.EMPTY.callName());
        if (!uri.getQueryParameters().isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of(AdministrationForm.ADDRESSES));
        }
        Map<String, Object> members = RestCall.members(body);
        return Response.ok(EmptiedPayload.of(administration.empty(AdministrationForm.empty(scope, members), caller)),
            MediaType.APPLICATION_JSON).build();
    }

    /**
     * A method the routes of a path under {@code /api/{scope}/admin} do not
     * take: {@code VERB_NOT_CARRIED} with {@code Allow} naming the method of
     * the call where the path is the path of a call, its object and a colon
     * segment, or the path of the upload (C3.3), else {@code NOT_FOUND},
     * before its arguments are read.
     */
    private Response notCarried(String path, HttpHeaders headers) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        caller(headers);
        if (path.equals(ATTACHMENTS)) {
            throw notCarried(AttachmentCall.UPLOAD.callName(), POST);
        }
        if (path.equals(EXPORTS)) {
            throw notCarried(ExportCall.START.callName(), ExportCall.START.method());
        }
        if (exportJob(segments(path))) {
            throw notCarried(ExportCall.READ.callName(), ExportCall.READ.method());
        }
        throw notCarried(carried(segments(path))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND)));
    }

    /** The refusal of a method or a colon verb the path of {@code carried} does not carry (C3.3). */
    private SurfaceException notCarried(AdministrationCall carried) {
        return notCarried(carried.callName(), carried.method());
    }

    /**
     * The refusal of a method or a colon verb the path of the call
     * {@code named} does not carry (C3.3), {@code method} the one it does.
     */
    private SurfaceException notCarried(VerbName named, String method) {
        call.allow(method);
        return SurfaceException.accepts(RefusalCode.VERB_NOT_CARRIED, List.of(named.toString())).beforeTheRoute();
    }

    /** The values of the header {@code name} of the request; none where it is absent. */
    private static List<String> values(HttpHeaders headers, String name) {
        return Optional.ofNullable(headers.getRequestHeader(name)).orElse(List.of());
    }

    private static String[] segments(String path) {
        return path.isEmpty() ? new String[0] : path.split("/", -1);
    }

    /**
     * The call the object of a path carries, where the path names one with a
     * colon segment on its last segment alone: {@code trash:...} the emptying,
     * {@code attachments:...} the query of the unreferenced objects,
     * {@code {folder}/{document}:...} the restore,
     * {@code attachments/{kind}/{sha256}:erase} the erasure, and every other
     * {@code {folder}/{document}/{section}:...} the unprotect, a folder named
     * {@code attachments} among them. Whether the colon segment spells that
     * call, and whether the method is its method, is the caller's to decide.
     */
    private static Optional<AdministrationCall> carried(String[] segments) {
        if (segments.length == 0 || segments.length > 3) {
            return Optional.empty();
        }
        for (int leading = 0; leading < segments.length - 1; leading++) {
            if (segments[leading].contains(":")) {
                return Optional.empty();
            }
        }
        String last = segments[segments.length - 1];
        int colon = last.indexOf(':');
        if (colon < 0) {
            return Optional.empty();
        }
        String object = last.substring(0, colon);
        if (segments.length == 1) {
            if (object.equals(TRASH)) {
                return Optional.of(AdministrationCall.EMPTY);
            }
            return object.equals(ATTACHMENTS) ? Optional.of(AdministrationCall.UNREFERENCED) : Optional.empty();
        }
        if (segments.length == 2) {
            return Optional.of(AdministrationCall.RESTORE);
        }
        boolean erasure = segments[0].equals(ATTACHMENTS)
            && last.substring(colon + 1).equals(AdministrationCall.ERASE.spelled());
        return Optional.of(erasure ? AdministrationCall.ERASE : AdministrationCall.UNPROTECT);
    }

    private Response erasing(String scope, String kind, String sha256, HttpHeaders headers, UriInfo uri,
                             @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = admitted(AdministrationCall.ERASE, headers, uri, body);
        Erasure erasure = AdministrationForm.erasure(scope, kind, sha256);
        return Response.ok(ErasedPayload.of(erasure.scope(), administration.erase(erasure, caller)),
            MediaType.APPLICATION_JSON).build();
    }

    /**
     * The caller of a restore, an unprotect or an erasure, once the call stands: the header
     * read, the call named, and neither a query parameter nor a member of the
     * body with a value, since the call takes none (C7.8).
     */
    private Caller admitted(AdministrationCall named, HttpHeaders headers, UriInfo uri, @Nullable String body) {
        Caller caller = caller(headers);
        call.attempted(named.callName());
        if (!uri.getQueryParameters().isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of());
        }
        if (RestCall.members(body).values().stream().anyMatch(value -> value != null)) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of());
        }
        return caller;
    }

    /** The caller, its header {@code Kumbuka-Surface} read first (C14.5). */
    private Caller caller(HttpHeaders headers) {
        Caller caller = new Caller(identity.getPrincipal().getName(), identity.getRoles(),
            RestCall.assistant(headers));
        call.caller(caller);
        return caller;
    }

    private static Optional<String> key(HttpHeaders headers) {
        return Optional.ofNullable(headers.getHeaderString("Idempotency-Key"));
    }

    private static String address(String scope, String folder, String document) {
        return AddressParser.render(scope, folder, document);
    }
}
