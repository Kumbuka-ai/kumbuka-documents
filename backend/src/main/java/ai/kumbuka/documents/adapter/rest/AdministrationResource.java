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
import ai.kumbuka.documents.adapter.payload.DeclarationForm;
import ai.kumbuka.documents.adapter.payload.EmptiedPayload;
import ai.kumbuka.documents.adapter.payload.ErasedPayload;
import ai.kumbuka.documents.adapter.payload.ExportPagePayload;
import ai.kumbuka.documents.adapter.payload.ExportPayload;
import ai.kumbuka.documents.adapter.payload.FolderStatePayload;
import ai.kumbuka.documents.adapter.payload.UnreferencedPayload;
import ai.kumbuka.documents.adapter.payload.UploadedPayload;
import ai.kumbuka.documents.domain.AttachmentUpload;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.ExportObject;
import ai.kumbuka.documents.domain.FolderDeclaration;
import ai.kumbuka.documents.domain.FolderView;
import ai.kumbuka.documents.domain.Uploaded;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.AdministrationCall;
import ai.kumbuka.documents.surface.AdministrationSurface;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.AttachmentCall;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.Erasure;
import ai.kumbuka.documents.surface.ExportCall;
import ai.kumbuka.documents.surface.ExportFetched;
import ai.kumbuka.documents.surface.ExportFetching;
import ai.kumbuka.documents.surface.ExportPaging;
import ai.kumbuka.documents.surface.ExportReading;
import ai.kumbuka.documents.surface.Exporting;
import ai.kumbuka.documents.surface.FolderAddressing;
import ai.kumbuka.documents.surface.FolderCall;
import ai.kumbuka.documents.surface.FolderCreation;
import ai.kumbuka.documents.surface.FolderDeclaring;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.UnexpectedFailures;
import ai.kumbuka.documents.surface.Unreferencing;
import ai.kumbuka.documents.surface.VerbName;
import io.quarkus.security.identity.SecurityIdentity;
import io.vertx.ext.web.RoutingContext;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HEAD;
import jakarta.ws.rs.OPTIONS;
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
import java.util.Objects;
import java.util.Optional;

/**
 * The REST exposition of the administration surface of the lifecycle (C1.6,
 * C3.5; REA-0001 S10, S11, S12, S13, A1, D10), under {@code /api/{scope}/admin/},
 * the literal segment {@code admin} reserved and never a folder. Twenty-three
 * routes, each a row of {@code administration-surface.tsv}: sixteen of the
 * calls, ten {@code POST}, five {@code GET} and one {@code DELETE}, listed
 * here, and seven catch-alls on {@code {path: .*}}, one per method --
 * {@code GET}, {@code HEAD}, {@code OPTIONS}, {@code POST}, {@code PATCH},
 * {@code PUT} and {@code DELETE} --, which carry no call of their own (the
 * paragraph after the list). The calls:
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
 *   <li>{@code GET /api/{scope}/admin/exports} answers a page of the export
 *       jobs of the scope, the newest first ({@link ExportPagePayload}), its
 *       page size and its cursor in the query as {@code page_size} and
 *       {@code after}, both optional;</li>
 *   <li>{@code GET /api/{scope}/admin/exports/{job}} reads an export job of the
 *       scope ({@link ExportPayload}), no argument in the query;</li>
 *   <li>{@code DELETE /api/{scope}/admin/exports/{job}} deletes an export job of
 *       the scope with every object of its archive and answers the job as it
 *       stood just before ({@link ExportPayload}), no argument in the query and
 *       an empty body; a conflict token or an idempotency key it is sent is not
 *       read;</li>
 *   <li>{@code GET /api/{scope}/admin/exports/{job}/{file}} answers the object
 *       {@code file} -- {@code manifest.json} or {@code part-<n>.zip} -- of the
 *       archive of a done export job of the scope, streamed through the
 *       service from the store ({@link ExportDelivery}), never through the
 *       redirect of a delivery of an attachment, no argument in the query;
 *       {@code If-None-Match} and {@code Range} are not read;</li>
 *   <li>{@code POST /api/{scope}/admin/folders} creates a folder of the scope
 *       (REA-0002 S1), its body {@code {"selector", "title", "purpose"}}, its
 *       idempotency key in {@code Idempotency-Key}, no argument in the query;
 *       it answers {@code 201}, the folder ({@link FolderStatePayload}), its
 *       conflict token in {@code ETag} and the path of its read in
 *       {@code Location};</li>
 *   <li>{@code GET /api/{scope}/admin/folders/{folder}} reads a folder of the
 *       scope ({@link FolderStatePayload}), its conflict token in {@code ETag}
 *       where it has a row, no argument in the query;</li>
 *   <li>{@code POST /api/{scope}/admin/{folder}:withdraw} withdraws a folder
 *       and {@code POST /api/{scope}/admin/{folder}:restore} restores a
 *       withdrawn one, each with its conflict token in {@code If-Match}, an
 *       empty body and no argument in the query; an idempotency key either is
 *       sent is not read. Both answer {@code 200}, the folder as it then stands
 *       and its new conflict token in {@code ETag};</li>
 *   <li>{@code POST /api/{scope}/admin/{folder}:declare} declares the schema,
 *       the title, the purpose and, before the first document of the folder,
 *       the selector of a folder (REA-0002 S1, S2), its conflict token in
 *       {@code If-Match}, its body {@code {"title", "purpose", "fields",
 *       "selector"?}} ({@link DeclarationForm}), no argument in the query; an
 *       idempotency key it is sent is not read. It answers {@code 200}, the
 *       folder as {@code folder_read} answers it and its conflict token in
 *       {@code ETag}.</li>
 * </ul>
 *
 * <p>Every other path and every other method under {@code /api/{scope}/admin},
 * {@code HEAD} and {@code OPTIONS} on every path among them (their own
 * routes, so that a {@code HEAD} never reaches a {@code GET} route and the
 * framework answers no {@code OPTIONS} itself),
 * is answered here and falls through to no verb: {@code VERB_NOT_CARRIED} with
 * {@code Allow} naming the methods the path carries where the path is the
 * path of one of the calls a colon segment carries -- its object and a colon
 * segment on the last segment -- with another method or another colon verb,
 * the path of the upload with another method ({@code POST}), the path
 * {@code exports} with another method ({@code GET, POST}), the path of an
 * export job with another method ({@code GET, DELETE}), the path of an
 * object of its archive with another method ({@code GET}), the path
 * {@code folders} with another method ({@code POST}), the path of the read of
 * a folder with another method ({@code GET}), or the path of a folder with a
 * colon segment with another method or another colon verb ({@code POST},
 * naming the withdrawal, the restore and the declaration) (C3.3), else
 * {@code NOT_FOUND}. The
 * segment
 * {@code attachments} is no reserved folder:
 * on a path of three segments under a folder of that name the colon segment
 * alone decides between an erasure, {@code :erase}, and an unprotect, every
 * other colon segment; a restore of a document of that folder is a restore.
 * Nor is the segment {@code exports}: only a path of two segments without a
 * colon, {@code exports/{job}}, is the path of an export job, only a path of
 * three segments without a colon, {@code exports/{job}/{file}}, the path of an
 * object of its archive, and a restore and an unprotect under a folder of that
 * name keep their routes. Nor is the segment {@code folders}: only the path
 * {@code folders} itself is the creation and only a path of two segments
 * without a colon, {@code folders/{folder}}, the read of a folder, and a
 * restore and an unprotect under a folder of that name keep their routes. A
 * path of one segment with a colon is a folder with its colon segment --
 * {@code :withdraw}, {@code :restore} and {@code :declare} for every folder, {@code attachments}
 * and {@code exports} among them --, but for {@code trash:...} and every other
 * colon segment on {@code attachments}, which keep the emptying and the query
 * of the unreferenced objects.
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

    /** The method of the upload and of every call a colon segment carries but the query of the unreferenced objects. */
    private static final String POST = "POST";

    /** The path of the start and of the listing of the export, and the first segment of every other path of it. */
    private static final String EXPORTS = ExportCall.SEGMENT;

    /** The calls of the path {@code exports}: the listing and the start. */
    private static final List<ExportCall> EXPORTS_CALLS = List.of(ExportCall.LIST, ExportCall.START);

    /** The calls of the path {@code exports/{job}}: the read and the deletion. */
    private static final List<ExportCall> JOB_CALLS = List.of(ExportCall.READ, ExportCall.DELETE);

    /** The call of the path {@code exports/{job}/{file}}: the fetch. */
    private static final List<ExportCall> FILE_CALLS = List.of(ExportCall.FETCH);

    /** The path of the creation of a folder, and the first segment of the path of its read. */
    private static final String FOLDERS = FolderCall.SEGMENT;

    /**
     * The calls a path of one segment with a colon carries for its folder: the
     * withdrawal, the restore and the declaration.
     */
    private static final List<FolderCall> FOLDER_COLON_CALLS = List.of(FolderCall.WITHDRAW, FolderCall.RESTORE,
        FolderCall.DECLARE);

    /** A browser and every cache keep no copy of an object of an archive. */
    private static final String NO_STORE = "no-store";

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
    @Path("{folder:[^/:]+}:withdraw")
    @Consumes(MediaType.WILDCARD)
    public Response folderWithdraw(@PathParam("scope") String scope, @PathParam("folder") String folder,
                                   @Context HttpHeaders headers, @Context UriInfo uri, @Nullable String body) {
        return folderChanging(FolderCall.WITHDRAW, scope, folder, headers, uri, body);
    }

    @POST
    @Path("{folder:[^/:]+}:restore")
    @Consumes(MediaType.WILDCARD)
    public Response folderRestore(@PathParam("scope") String scope, @PathParam("folder") String folder,
                                  @Context HttpHeaders headers, @Context UriInfo uri, @Nullable String body) {
        return folderChanging(FolderCall.RESTORE, scope, folder, headers, uri, body);
    }

    @POST
    @Path("{folder:[^/:]+}:declare")
    @Consumes(MediaType.WILDCARD)
    public Response folderDeclare(@PathParam("scope") String scope, @PathParam("folder") String folder,
                                  @Context HttpHeaders headers, @Context UriInfo uri, @Nullable String body) {
        return folderDeclaring(scope, folder, headers, uri, body);
    }

    @POST
    @Path(FOLDERS)
    @Consumes(MediaType.WILDCARD)
    public Response folderCreate(@PathParam("scope") String scope, @Context HttpHeaders headers,
                                 @Context UriInfo uri, @Nullable String body) {
        return declaring(scope, headers, uri, body);
    }

    /**
     * The read of a folder. A path whose last segment holds a colon is no
     * read of a folder but the path of a restore under a folder named
     * {@code folders}, refused with {@code VERB_NOT_CARRIED} on {@code GET}:
     * the pattern of {@code folder} excludes the colon, and the method decides
     * it once more, since {@link #exported} records that the integration
     * tests of Quarkus 3.33.4 handed such a path to a method despite its
     * pattern.
     */
    @GET
    @Path(FOLDERS + "/{folder:[^/:]+}")
    public Response folderRead(@PathParam("scope") String scope, @PathParam("folder") String folder,
                               @Context HttpHeaders headers, @Context UriInfo uri) {
        if (folder.contains(":")) {
            return notCarried(FOLDERS + "/" + folder, headers);
        }
        return folderReading(scope, folder, headers, uri);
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
    @Path(EXPORTS)
    public Response listed(@PathParam("scope") String scope, @Context HttpHeaders headers, @Context UriInfo uri) {
        return listing(scope, headers, uri);
    }

    /**
     * The fetch of an object of the archive of an export job. A path one of
     * whose last two segments holds a colon is no fetch but the path of an
     * unprotect under a folder named {@code exports}, refused with
     * {@code VERB_NOT_CARRIED} on {@code GET}, as {@link #exported} decides
     * it for a restore.
     */
    @GET
    @Path(EXPORTS + "/{job:[^/:]+}/{file:[^/:]+}")
    public Response fetched(@PathParam("scope") String scope, @PathParam("job") String job,
                            @PathParam("file") String file, @Context HttpHeaders headers, @Context UriInfo uri,
                            @Context RoutingContext routing) {
        if (job.contains(":") || file.contains(":")) {
            return notCarried(EXPORTS + "/" + job + "/" + file, headers);
        }
        return fetching(scope, job, file, headers, uri, routing);
    }

    /**
     * The deletion of an export job with its archive. A path whose last
     * segment holds a colon is no deletion but the path of a restore under a
     * folder named {@code exports}, refused with {@code VERB_NOT_CARRIED}, as
     * {@link #exported} decides it.
     */
    @DELETE
    @Path(EXPORTS + "/{job:[^/:]+}")
    @Consumes(MediaType.WILDCARD)
    public Response deleted(@PathParam("scope") String scope, @PathParam("job") String job,
                            @Context HttpHeaders headers, @Context UriInfo uri, @Nullable String body) {
        if (job.contains(":")) {
            return notCarried(EXPORTS + "/" + job, headers);
        }
        return deleting(scope, job, headers, uri, body);
    }

    @GET
    @Path("{path: .*}")
    public Response get(@PathParam("scope") String scope, @PathParam("path") String path,
                        @Context HttpHeaders headers, @Context UriInfo uri, @Context RoutingContext routing) {
        if (path.equals(UNREFERENCED_PATH)) {
            return unreferencing(scope, headers, uri);
        }
        if (path.equals(EXPORTS)) {
            return listing(scope, headers, uri);
        }
        String[] segments = segments(path);
        if (exportJob(segments)) {
            return reading(scope, segments[1], headers, uri);
        }
        if (exportFile(segments)) {
            return fetching(scope, segments[1], segments[2], headers, uri, routing);
        }
        if (folderPath(segments)) {
            return folderReading(scope, segments[1], headers, uri);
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

    /**
     * The listing of the export jobs of a scope, reached from {@link #listed}
     * and from {@link #get}, as the query of the unreferenced objects is
     * reached from the catch-all of its method too: a page of the jobs,
     * {@code 200}.
     */
    private Response listing(String scope, HttpHeaders headers, UriInfo uri) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(ExportCall.LIST.callName());
        ExportPaging paging = AdministrationForm.exportList(scope, uri.getQueryParameters());
        return Response.ok(ExportPagePayload.of(paging.scope(), administration.exports(paging, caller)),
            MediaType.APPLICATION_JSON).build();
    }

    /**
     * The fetch of an object of the archive of an export job, reached from
     * {@link #fetched} and from {@link #get}: {@code 200} and the object as the
     * store keeps it, streamed through the service ({@link ExportDelivery}),
     * never through the redirect of a delivery of an attachment; its media
     * type, its number of bytes as the store answered it, the download's file
     * name {@code <scope>-export-<job>-<file>}, for the manifest the digest of
     * the archive as {@code Repr-Digest}, and the headers that keep a browser
     * from storing, sniffing or running it. {@code If-None-Match} and
     * {@code Range} are not read. The first block of the object is read before
     * the answer is built ({@link ExportDelivery#opened}), so that a store that
     * fails it is answered {@code UNEXPECTED_FAILURE}; from then on the bytes of
     * the store are released once in every exit: by the copy, by the end of
     * the request where the copy never runs -- its end handler, registered
     * before the object is opened and meeting the copy in an
     * {@link ExportHandover}, so that an end before the handover releases it
     * at the handover; it also runs where the connection closes first --, or
     * here where the answer cannot be built.
     */
    private Response fetching(String scope, String job, String file, HttpHeaders headers, UriInfo uri,
                              RoutingContext routing) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(ExportCall.FETCH.callName());
        ExportFetching fetching = AdministrationForm.exportFetch(scope, job, file, uri.getQueryParameters());
        ExportHandover handover = new ExportHandover();
        routing.addEndHandler(ended -> handover.ended());
        ExportFetched fetched = administration.fetch(fetching, caller);
        ExportObject object = fetched.object();
        ExportDelivery delivery = ExportDelivery.opened(object, () -> routing.response().reset(),
            UnexpectedFailures::report);
        boolean built = false;
        try {
            if (routing.response().closed()) {
                handover.ended();
            }
            handover.hand(delivery);
            Response.ResponseBuilder answer = Response.ok(delivery)
                .header(HttpHeaders.CONTENT_TYPE, object.file().mediaType())
                .header(HttpHeaders.CONTENT_LENGTH, object.size())
                .header("Content-Disposition", "attachment; filename=\"" + fetching.scope() + "-export-"
                    + fetched.job().id() + "-" + object.file().name() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .header("X-Content-Type-Options", AttachmentHeaders.NO_SNIFF)
                .header("Content-Security-Policy", AttachmentHeaders.CONTENT_SECURITY_POLICY);
            if (object.file().manifest()) {
                fetched.job().archiveDigest().ifPresent(digest -> answer.header("Repr-Digest",
                    AttachmentHeaders.reprDigest(digest)));
            }
            Response granted = answer.build();
            built = true;
            return granted;
        } finally {
            if (!built) {
                delivery.release();
            }
        }
    }

    /**
     * The deletion of an export job with every object of its archive, reached
     * from {@link #deleted} and from {@link #delete}: {@code 200} and the job
     * as its row stood just before it was deleted. A conflict token or an
     * idempotency key it is sent is not read.
     */
    private Response deleting(String scope, String job, HttpHeaders headers, UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(ExportCall.DELETE.callName());
        ExportReading deletion = AdministrationForm.exportDelete(scope, job, uri.getQueryParameters(), body);
        return Response.ok(ExportPayload.of(deletion.scope(), administration.delete(deletion, caller)),
            MediaType.APPLICATION_JSON).build();
    }

    /**
     * Whether {@code segments} is the path of the read and of the deletion of
     * an export job: {@code exports/{job}}, no colon in it.
     */
    private static boolean exportJob(String[] segments) {
        return segments.length == 2 && segments[0].equals(EXPORTS) && !segments[1].isEmpty()
            && !segments[1].contains(":");
    }

    /**
     * Whether {@code segments} is the path of the fetch of an object of the
     * archive of an export job: {@code exports/{job}/{file}}, no segment empty
     * and no colon in it.
     */
    private static boolean exportFile(String[] segments) {
        return segments.length == 3 && segments[0].equals(EXPORTS) && !segments[1].isEmpty()
            && !segments[2].isEmpty() && !segments[1].contains(":") && !segments[2].contains(":");
    }

    /**
     * Whether {@code segments} is the path of the read of a folder:
     * {@code folders/{folder}}, no segment empty and no colon in it.
     */
    private static boolean folderPath(String[] segments) {
        return segments.length == 2 && segments[0].equals(FOLDERS) && !segments[1].isEmpty()
            && !segments[1].contains(":");
    }

    /**
     * Whether {@code segments} is the path of a folder with a colon segment:
     * one segment, a folder before its first colon, and after it
     * {@code withdraw}, {@code restore}, {@code declare}, or another colon verb on a segment
     * that is neither {@code trash} nor {@code attachments}, whose colon
     * segments are the emptying's and the query of the unreferenced objects'
     * ({@link #carried}). So a folder named {@code attachments} is withdrawn,
     * restored and declared as every other folder.
     */
    private static boolean folderColonPath(String[] segments) {
        if (segments.length != 1) {
            return false;
        }
        int colon = segments[0].indexOf(':');
        if (colon <= 0) {
            return false;
        }
        String object = segments[0].substring(0, colon);
        return folderColon(segments).isPresent() || (!object.equals(TRASH) && !object.equals(ATTACHMENTS));
    }

    /**
     * The call of a folder a path of one segment carries with its colon
     * segment: {@code {folder}:withdraw} the withdrawal, {@code {folder}:restore}
     * the restore, {@code {folder}:declare} the declaration, whatever the
     * folder is named; empty for every other path.
     */
    private static Optional<FolderCall> folderColon(String[] segments) {
        if (segments.length != 1) {
            return Optional.empty();
        }
        int colon = segments[0].indexOf(':');
        if (colon <= 0) {
            return Optional.empty();
        }
        String verb = segments[0].substring(colon + 1);
        return FOLDER_COLON_CALLS.stream().filter(named -> named.spelled().orElseThrow().equals(verb)).findFirst();
    }

    /**
     * The creation of a folder, reached from {@link #folderCreate} and from
     * {@link #post}: {@code 201} and the folder as it stands, its conflict
     * token in {@code ETag} and the path of its read in {@code Location}; a
     * repeated idempotency key answers the folder its first call created, as
     * it now stands, with the same status. The form of the scope is decided
     * before the body is read, then the query, the members and the key.
     */
    private Response declaring(String scope, HttpHeaders headers, UriInfo uri, @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(FolderCall.CREATE.callName());
        AddressParser.scope(scope);
        Map<String, Object> members = uri.getQueryParameters().isEmpty() ? RestCall.members(body) : Map.of();
        FolderCreation creation = AdministrationForm.folderCreate(scope, uri.getQueryParameters(), members,
            key(headers));
        FolderDeclaration declared = administration.folderCreate(creation, caller);
        return folder(201, declared.folder())
            .header("Location", FolderCall.path(creation.scope(), declared.folder().folder())).build();
    }

    /**
     * The read of a folder, reached from {@link #folderRead} and from
     * {@link #get}: {@code 200} and the folder as it stands, its conflict
     * token in {@code ETag} where it has a row.
     */
    private Response folderReading(String scope, String folder, HttpHeaders headers, UriInfo uri) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(FolderCall.READ.callName());
        FolderAddressing addressing = AdministrationForm.folder(scope, folder, uri.getQueryParameters(),
            Optional.empty());
        return folder(200, administration.folderRead(addressing, caller)).build();
    }

    /**
     * A withdrawal or a restore of a folder, reached from
     * {@link #folderWithdraw}, {@link #folderRestore} and {@link #post}:
     * {@code 200} and the folder as it then stands, its new conflict token in
     * {@code ETag}. The form of the path and the query is decided first,
     * then the body, which holds no member with a value. Its conflict token
     * comes from {@code If-Match}; an idempotency key it is sent is not read.
     */
    private Response folderChanging(FolderCall named, String scope, String folder, HttpHeaders headers, UriInfo uri,
                                    @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(named.callName());
        FolderAddressing addressing = AdministrationForm.folder(scope, folder, uri.getQueryParameters(),
            DocumentResource.token(headers.getHeaderString(HttpHeaders.IF_MATCH)));
        if (RestCall.members(body).values().stream().anyMatch(Objects::nonNull)) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of());
        }
        FolderView changed = named == FolderCall.WITHDRAW ? administration.folderWithdraw(addressing, caller)
            : administration.folderRestore(addressing, caller);
        return folder(200, changed).build();
    }

    /**
     * A declaration of a folder, reached from {@link #folderDeclare} and
     * {@link #post}: {@code 200} and the folder as it then stands, with its
     * schema version in force, its conflict token in {@code ETag}. The form
     * of the path, the query and the body is decided first
     * ({@link DeclarationForm}); its conflict token comes from
     * {@code If-Match}; an idempotency key it is sent is not read.
     */
    private Response folderDeclaring(String scope, String folder, HttpHeaders headers, UriInfo uri,
                                     @Nullable String body) {
        if (identity.isAnonymous()) {
            return RestCall.challenge();
        }
        Caller caller = caller(headers);
        call.attempted(FolderCall.DECLARE.callName());
        AddressParser.scope(scope);
        AddressParser.folder(folder);
        Map<String, Object> members = uri.getQueryParameters().isEmpty() ? RestCall.members(body) : Map.of();
        FolderDeclaring declaring = DeclarationForm.folderDeclare(scope, folder, uri.getQueryParameters(), members,
            DocumentResource.token(headers.getHeaderString(HttpHeaders.IF_MATCH)));
        return folder(200, administration.folderDeclare(declaring, caller)).build();
    }

    /** The answer about a folder, its conflict token as {@code ETag} where it has a row (C10.3). */
    private static Response.ResponseBuilder folder(int status, FolderView folder) {
        Response.ResponseBuilder built = Response.status(status).entity(FolderStatePayload.of(folder))
            .type(MediaType.APPLICATION_JSON);
        return folder.stored().map(stored -> built.header("ETag", "\"" + stored.token() + "\"")).orElse(built);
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
        if (path.equals(FOLDERS)) {
            return declaring(scope, headers, uri, body);
        }
        String[] segments = segments(path);
        Optional<FolderCall> folderCall = folderColon(segments);
        if (folderCall.isPresent()) {
            String object = segments[0].substring(0, segments[0].indexOf(':'));
            return folderCall.get() == FolderCall.DECLARE ? folderDeclaring(scope, object, headers, uri, body)
                : folderChanging(folderCall.get(), scope, object, headers, uri, body);
        }
        caller(headers);
        if (folderColonPath(segments)) {
            throw notCarriedFolder(FOLDER_COLON_CALLS);
        }
        if (exportJob(segments)) {
            throw notCarried(JOB_CALLS);
        }
        if (exportFile(segments)) {
            throw notCarried(FILE_CALLS);
        }
        if (folderPath(segments)) {
            throw notCarriedFolder(List.of(FolderCall.READ));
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

    /**
     * {@code HEAD} on every path under {@code /api/{scope}/admin}: refused as
     * every method a path does not carry. Without this route the framework
     * would hand a {@code HEAD} to the {@code GET} route of the path and drop
     * the body it answers -- for a fetch, an object opened in the store and
     * never copied -- so the route stands here and no {@code GET} is reached
     * by a {@code HEAD}.
     */
    @HEAD
    @Path("{path: .*}")
    public Response head(@PathParam("path") String path, @Context HttpHeaders headers) {
        return notCarried(path, headers);
    }

    /**
     * {@code OPTIONS} on every path under {@code /api/{scope}/admin}: refused
     * as every method a path does not carry, with {@code Allow} naming what
     * the path carries, in place of the framework's own answer.
     */
    @OPTIONS
    @Path("{path: .*}")
    public Response options(@PathParam("path") String path, @Context HttpHeaders headers) {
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
    @Consumes(MediaType.WILDCARD)
    public Response delete(@PathParam("scope") String scope, @PathParam("path") String path,
                           @Context HttpHeaders headers, @Context UriInfo uri, @Nullable String body) {
        String[] segments = segments(path);
        if (exportJob(segments)) {
            return deleting(scope, segments[1], headers, uri, body);
        }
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
     * take: {@code VERB_NOT_CARRIED} with {@code Allow} naming the methods of
     * the calls of the path where the path is the path of a call, its object
     * and a colon segment, the path of the upload or a path of the export
     * (C3.3), else {@code NOT_FOUND}, before its arguments are read.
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
            throw notCarried(EXPORTS_CALLS);
        }
        if (exportJob(segments(path))) {
            throw notCarried(JOB_CALLS);
        }
        if (exportFile(segments(path))) {
            throw notCarried(FILE_CALLS);
        }
        if (path.equals(FOLDERS)) {
            throw notCarriedFolder(List.of(FolderCall.CREATE));
        }
        if (folderPath(segments(path))) {
            throw notCarriedFolder(List.of(FolderCall.READ));
        }
        if (folderColonPath(segments(path))) {
            throw notCarriedFolder(FOLDER_COLON_CALLS);
        }
        throw notCarried(carried(segments(path))
            .orElseThrow(() -> new DocumentsException(DocumentsException.Reason.NOT_FOUND)));
    }

    /**
     * The refusal of a method a path of the export does not carry (C3.3):
     * {@code Allow} names the methods of {@code calls}, the path's calls, in
     * their order, the read first, and {@code accepts} their names.
     */
    private SurfaceException notCarried(List<ExportCall> calls) {
        call.allow(String.join(", ", calls.stream().map(ExportCall::method).toList()));
        return SurfaceException.accepts(RefusalCode.VERB_NOT_CARRIED,
            calls.stream().map(carried -> carried.callName().toString()).toList()).beforeTheRoute();
    }

    /**
     * The refusal of a method or a colon verb a path of the folders does not
     * carry (C3.3): {@code Allow} names the methods of {@code calls}, the
     * path's calls, each once, and {@code accepts} their names.
     */
    private SurfaceException notCarriedFolder(List<FolderCall> calls) {
        call.allow(String.join(", ", calls.stream().map(FolderCall::method).distinct().toList()));
        return SurfaceException.accepts(RefusalCode.VERB_NOT_CARRIED,
            calls.stream().map(carried -> carried.callName().toString()).toList()).beforeTheRoute();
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
