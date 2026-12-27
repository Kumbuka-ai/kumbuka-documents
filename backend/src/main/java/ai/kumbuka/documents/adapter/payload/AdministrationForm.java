/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.AttachmentKind;
import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.domain.ExportCursor;
import ai.kumbuka.documents.domain.ExportFile;
import ai.kumbuka.documents.domain.ExportSelection;
import ai.kumbuka.documents.domain.FolderDraft;
import ai.kumbuka.documents.domain.Folders;
import ai.kumbuka.documents.domain.DocumentDraft;
import ai.kumbuka.documents.domain.QueryModel;
import ai.kumbuka.documents.domain.UnreferencedCursor;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Emptying;
import ai.kumbuka.documents.surface.Erasure;
import ai.kumbuka.documents.surface.ExportFetching;
import ai.kumbuka.documents.surface.ExportPaging;
import ai.kumbuka.documents.surface.ExportReading;
import ai.kumbuka.documents.surface.FolderAddressing;
import ai.kumbuka.documents.surface.FolderCreation;
import ai.kumbuka.documents.surface.Exporting;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Unreferencing;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The form checks of the calls of the administration surface (C1.2, C1.3),
 * each decided before any scope is looked at. A restore and an unprotect take
 * their address from the path, their conflict token from {@code If-Match} and
 * their idempotency key from {@code Idempotency-Key}, held as for the verbs:
 * the address against the grammar ({@code ADDRESS_MALFORMED}), the key against
 * its form ({@code ARGUMENT_INVALID}); a missing token is the object rule
 * {@code CONFLICT_TOKEN_MISSING}, decided later.
 *
 * <p>An emptying takes {@code addresses} alone (REA-0001 S12): 1 to 200
 * complete addresses of documents of the scope of its path. Absent, or an
 * empty list, is {@code ARGUMENT_MISSING}; no list, more than 200, a member
 * that is no text, the address of a section, an address of another scope and
 * an address named twice are {@code ARGUMENT_INVALID}; an address outside the
 * grammar is {@code ADDRESS_MALFORMED}, as {@link AddressParser#read} refuses
 * it for every verb. Each names {@code addresses}, never the address.
 *
 * <p>The query of the unreferenced objects of the attachment store takes
 * {@code page_size} and {@code after} from the query of its request, both
 * optional, and nothing else ({@code ARGUMENT_UNKNOWN}, naming the two under
 * {@code accepts}): the page size by the rule of a query
 * ({@code PAGE_SIZE_REJECTED}), the cursor in its own form, a cursor of
 * another call of the service {@code CURSOR_FOREIGN} and any other text
 * {@code CURSOR_MALFORMED}, as a digest reads its cursor. An erasure takes the
 * kind and the digest of its path, a kind other than {@code image} and
 * {@code file} ({@code export} among them) and a digest other than 64
 * lower-case hexadecimal digits {@code ADDRESS_MALFORMED}, naming the part.
 *
 * <p>The start of an export takes {@code filter} alone, a member of its body,
 * optional, read by the parser of query for the target {@code document}; a
 * parameter in the query of its request is {@code ARGUMENT_UNKNOWN}. The read
 * of an export job takes the job from its path, a UUID in lower case with its
 * hyphens, else {@code ADDRESS_MALFORMED} naming {@code job}, and no
 * parameter in the query; so does its deletion, whose body is empty, and the
 * fetch of an object of its archive, which takes the object from its path as
 * well, {@code manifest.json} or {@code part-<n>.zip}, else
 * {@code ADDRESS_MALFORMED} naming {@code file}. The listing of the export
 * jobs takes {@code page_size} and {@code after} as the query of the
 * unreferenced objects takes them, the cursor in its own form.
 *
 * <p>{@code folder_create} takes the members {@code selector}, {@code title}
 * and {@code purpose} of its body, all three required, and no parameter in
 * the query of its request: a member with a value or a parameter beyond them
 * is {@code ARGUMENT_UNKNOWN}, naming the three under {@code accepts}, and a
 * member of {@code null} beyond them is absent (C7.4); an absent
 * member, or one of {@code null} (C7.4), {@code ARGUMENT_MISSING}, naming every
 * absent one; a member that is no text, a selector outside the selector
 * grammar ({@link AddressParser#isFolder}) or one of the reserved
 * {@code admin} and {@code trash}, and a title or a purpose that is blank,
 * longer than a document's ({@link DocumentDraft#TITLE_MAXIMUM},
 * {@link DocumentDraft#PURPOSE_MAXIMUM}) or holds U+0000,
 * {@code ARGUMENT_INVALID}, naming the member. The selector {@code default}
 * is in its form: that the scope has it already is an object rule, decided
 * later. Its idempotency key is held as for a create. {@code folder_read},
 * {@code folder_withdraw} and {@code folder_restore} take the folder of their
 * path, in the selector grammar, else {@code ADDRESS_MALFORMED} naming
 * {@code folder}, and no parameter in the query; a withdrawal and a restore
 * take their conflict token from {@code If-Match}.
 */
public final class AdministrationForm {

    /** The one argument of an emptying. */
    public static final String ADDRESSES = "addresses";

    private static final String PAGE_SIZE = "page_size";
    private static final String AFTER = "after";

    /** The one argument of the start of an export, a member of its body (REA-0001 S13). */
    public static final String FILTER = "filter";

    /** The form of the identity of an export job in its path: a UUID in lower case with its hyphens. */
    private static final Pattern JOB = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /** The arguments of the query of the unreferenced objects, in the query of its request. */
    public static final List<String> UNREFERENCED_ARGUMENTS = List.of(PAGE_SIZE, AFTER);

    /** The arguments of the listing of the export jobs, in the query of its request. */
    public static final List<String> LIST_ARGUMENTS = List.of(PAGE_SIZE, AFTER);

    /** The part of the path of a fetch that names the object of the archive. */
    private static final String FILE = "file";

    /** The member of the body of {@code folder_create} that names the selector of the folder. */
    public static final String SELECTOR = "selector";

    /** The member of the body of {@code folder_create} that names its title. */
    public static final String TITLE = "title";

    /** The member of the body of {@code folder_create} that names its purpose. */
    public static final String PURPOSE = "purpose";

    /** The members of the body of {@code folder_create}, in their declared order. */
    public static final List<String> FOLDER_MEMBERS = List.of(SELECTOR, TITLE, PURPOSE);

    private AdministrationForm() {
    }

    /**
     * The arguments of {@code folder_create} in {@code scope}, from the
     * parameters of the query of its request, the members of its body and its
     * idempotency key.
     */
    public static FolderCreation folderCreate(String scope, Map<String, List<String>> query,
                                              Map<String, Object> members, Optional<String> idempotencyKey) {
        String target = AddressParser.scope(scope);
        if (!query.isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, FOLDER_MEMBERS);
        }
        for (Map.Entry<String, Object> member : members.entrySet()) {
            if (!FOLDER_MEMBERS.contains(member.getKey()) && member.getValue() != null) {
                throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, FOLDER_MEMBERS);
            }
        }
        List<String> missing = FOLDER_MEMBERS.stream().filter(name -> members.get(name) == null).toList();
        if (!missing.isEmpty()) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, missing);
        }
        String selector = folderText(members, SELECTOR);
        if (!AddressParser.isFolder(selector) || Folders.reserved(selector)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(SELECTOR));
        }
        String title = folderText(members, TITLE);
        if (!ArgumentForm.holds(title, DocumentDraft.TITLE_MAXIMUM)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(TITLE));
        }
        String purpose = folderText(members, PURPOSE);
        if (!ArgumentForm.holds(purpose, DocumentDraft.PURPOSE_MAXIMUM)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(PURPOSE));
        }
        return new FolderCreation(target, new FolderDraft(selector, title, purpose),
            ArgumentForm.key(idempotencyKey));
    }

    /** The member {@code name} of the body of {@code folder_create}, a text, else {@code ARGUMENT_INVALID}. */
    private static String folderText(Map<String, Object> members, String name) {
        if (!(members.get(name) instanceof String text)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(name));
        }
        return text;
    }

    /**
     * The arguments of {@code folder_read}, {@code folder_withdraw} or
     * {@code folder_restore} of the folder {@code folder} of {@code scope},
     * with the conflict token of {@code If-Match} where the call sends one;
     * a parameter in the query of its request is {@code ARGUMENT_UNKNOWN}.
     */
    public static FolderAddressing folder(String scope, String folder, Map<String, List<String>> query,
                                          Optional<String> conflictToken) {
        String target = AddressParser.scope(scope);
        String selector = AddressParser.folder(folder);
        if (!query.isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of());
        }
        return new FolderAddressing(target, selector, conflictToken);
    }

    /** The arguments of a restore of the document at {@code address}. */
    public static Arguments restore(String address, Optional<String> conflictToken, Optional<String> idempotencyKey) {
        AddressParser.Address read = AddressParser.read(address);
        if (read.section().isPresent()) {
            throw SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of("address"));
        }
        return Arguments.addressed(read, conflictToken, ArgumentForm.key(idempotencyKey));
    }

    /** The arguments of an unprotect of the section at {@code address}. */
    public static Arguments unprotect(String address, Optional<String> conflictToken,
                                      Optional<String> idempotencyKey) {
        AddressParser.Address read = AddressParser.read(address);
        if (read.section().isEmpty()) {
            throw SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of("address"));
        }
        return Arguments.addressed(read, conflictToken, ArgumentForm.key(idempotencyKey));
    }

    /**
     * The arguments of an emptying of the trash of {@code scope}, from the
     * members of its body; a member other than {@code addresses} that carries
     * a value is refused with {@code ARGUMENT_UNKNOWN} (C7.8), and
     * {@code null} is an absent member (C7.4).
     */
    public static Emptying empty(String scope, Map<String, Object> members) {
        String target = AddressParser.scope(scope);
        for (Map.Entry<String, Object> member : members.entrySet()) {
            if (!member.getKey().equals(ADDRESSES) && member.getValue() != null) {
                throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of(ADDRESSES));
            }
        }
        Object sent = members.get(ADDRESSES);
        if (sent == null) {
            throw missing();
        }
        if (!(sent instanceof List<?> listed)) {
            throw invalid();
        }
        if (listed.isEmpty()) {
            throw missing();
        }
        if (listed.size() > DocumentService.EMPTY_MAXIMUM) {
            throw invalid();
        }
        List<AddressParser.Address> addresses = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Object member : listed) {
            if (!(member instanceof String text)) {
                throw invalid();
            }
            AddressParser.Address address = AddressParser.parse(text)
                .orElseThrow(() -> SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of(ADDRESSES)));
            if (address.section().isPresent() || !address.scope().equals(target) || !seen.add(address.toString())) {
                throw invalid();
            }
            addresses.add(address);
        }
        return new Emptying(target, addresses);
    }

    /**
     * The arguments of a query of the unreferenced objects of the attachment
     * store of {@code scope}, from the parameters of the query of its request,
     * each named once; the first value of a parameter named twice is read, as
     * for a query of documents.
     */
    public static Unreferencing unreferenced(String scope, Map<String, List<String>> parameters) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> parameter : parameters.entrySet()) {
            if (!UNREFERENCED_ARGUMENTS.contains(parameter.getKey())) {
                throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, UNREFERENCED_ARGUMENTS);
            }
            String value = parameter.getValue().get(0);
            arguments.put(parameter.getKey(), parameter.getKey().equals(AFTER) ? value : number(value));
        }
        String target = AddressParser.scope(scope);
        int size = ArgumentForm.pageSize(arguments);
        Optional<UnreferencedCursor> after = Optional.ofNullable((String) arguments.get(AFTER))
            .map(AdministrationForm::unreferencedCursor);
        return new Unreferencing(target, size, after);
    }

    /** The arguments of an erasure of the object of {@code kind} and {@code sha256} from the store of {@code scope}. */
    public static Erasure erasure(String scope, String kind, String sha256) {
        String target = AddressParser.scope(scope);
        AttachmentKind parsed = AttachmentKind.parse(kind).orElseThrow(() -> malformed("kind"));
        if (!AttachmentForm.DIGEST.matcher(sha256).matches()) {
            throw malformed("sha256");
        }
        return new Erasure(target, parsed, sha256);
    }

    /**
     * The arguments of the start of an export of {@code scope} (REA-0001
     * S13): no parameter in the query of the request ({@code ARGUMENT_UNKNOWN}),
     * the scope in its grammar, and of the members of the body {@code filter}
     * alone, a text, which the parser of query reads for the target
     * {@code document} ({@link ArgumentForm#filter}): the same bounds and the
     * same refusals, a field the model does not know kept in the filter and
     * refused where its fields are resolved. Every other member that carries a
     * value is refused with {@code ARGUMENT_UNKNOWN} (C7.8); {@code null} is an
     * absent member (C7.4); a filter that is no text is refused with
     * {@code ARGUMENT_INVALID} naming {@code filter}.
     */
    public static Exporting export(String scope, Map<String, List<String>> parameters, Map<String, Object> members) {
        if (!parameters.isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of(FILTER));
        }
        String target = AddressParser.scope(scope);
        for (Map.Entry<String, Object> member : members.entrySet()) {
            if (!member.getKey().equals(FILTER) && member.getValue() != null) {
                throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of(FILTER));
            }
        }
        Object sent = members.get(FILTER);
        if (sent == null) {
            return new Exporting(target, Optional.empty());
        }
        if (!(sent instanceof String text)) {
            throw SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(FILTER));
        }
        return new Exporting(target, Optional.of(new ExportSelection(text,
            ArgumentForm.filter(text, QueryModel.Target.DOCUMENT))));
    }

    /**
     * The arguments of the read of the export job {@code job} of
     * {@code scope} (REA-0001 S13): no parameter in the query of the request
     * ({@code ARGUMENT_UNKNOWN}), the scope in its grammar, and the job a UUID
     * in lower case with its hyphens, else {@code ADDRESS_MALFORMED} naming
     * {@code job}.
     */
    public static ExportReading exportRead(String scope, String job, Map<String, List<String>> parameters) {
        if (!parameters.isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of());
        }
        String target = AddressParser.scope(scope);
        if (!JOB.matcher(job).matches()) {
            throw malformed("job");
        }
        return new ExportReading(target, UUID.fromString(job));
    }

    /**
     * The arguments of the listing of the export jobs of {@code scope}
     * (REA-0001 S13), from the parameters of the query of its request, the
     * first value of a parameter named twice read, as for the query of the
     * unreferenced objects: the page size
     * by the rule of a query ({@code PAGE_SIZE_REJECTED}), the cursor in its
     * own form, a cursor of another call of the service {@code CURSOR_FOREIGN}
     * and any other text {@code CURSOR_MALFORMED}; every other parameter is
     * {@code ARGUMENT_UNKNOWN}, naming the two under {@code accepts}.
     */
    public static ExportPaging exportList(String scope, Map<String, List<String>> parameters) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> parameter : parameters.entrySet()) {
            if (!LIST_ARGUMENTS.contains(parameter.getKey())) {
                throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, LIST_ARGUMENTS);
            }
            String value = parameter.getValue().get(0);
            arguments.put(parameter.getKey(), parameter.getKey().equals(AFTER) ? value : number(value));
        }
        String target = AddressParser.scope(scope);
        int size = ArgumentForm.pageSize(arguments);
        Optional<ExportCursor> after = Optional.ofNullable((String) arguments.get(AFTER))
            .map(AdministrationForm::exportCursor);
        return new ExportPaging(target, size, after);
    }

    /**
     * The arguments of the fetch of the object {@code file} of the archive of
     * the export job {@code job} of {@code scope} (REA-0001 S13): no parameter
     * in the query of the request ({@code ARGUMENT_UNKNOWN}), the scope in its
     * grammar, the job as for its read, and the object exactly
     * {@code manifest.json} or {@code part-<n>.zip} ({@link ExportFile#parse}),
     * else {@code ADDRESS_MALFORMED} naming {@code file}.
     */
    public static ExportFetching exportFetch(String scope, String job, String file,
                                             Map<String, List<String>> parameters) {
        ExportReading reading = exportRead(scope, job, parameters);
        ExportFile object = exportFile(file);
        return new ExportFetching(reading.scope(), reading.job(), object);
    }

    /**
     * The object of an archive {@code text} names, {@code manifest.json} or
     * {@code part-<n>.zip}; else {@code ADDRESS_MALFORMED} naming
     * {@code file}, never the text.
     */
    public static ExportFile exportFile(String text) {
        return ExportFile.parse(text).orElseThrow(() -> malformed(FILE));
    }

    /**
     * The arguments of the deletion of the export job {@code job} of
     * {@code scope} (REA-0001 S13): no parameter in the query of the request
     * and an empty body, else {@code ARGUMENT_UNKNOWN}; the scope in its
     * grammar and the job as for its read.
     */
    public static ExportReading exportDelete(String scope, String job, Map<String, List<String>> parameters,
                                             @Nullable String body) {
        if (body != null && !body.isEmpty()) {
            throw SurfaceException.accepts(RefusalCode.ARGUMENT_UNKNOWN, List.of());
        }
        return exportRead(scope, job, parameters);
    }

    /**
     * The cursor of the listing of the export jobs {@code text} spells;
     * {@code CURSOR_FOREIGN} where it spells a cursor of another call of the
     * service, else {@code CURSOR_MALFORMED}, each naming {@code after}, never
     * the cursor.
     */
    private static ExportCursor exportCursor(String text) {
        try {
            return ExportCursor.read(text);
        } catch (IllegalArgumentException notOfThisListing) {
            ArgumentForm.requireReadable(text);
            throw SurfaceException.offenders(RefusalCode.CURSOR_FOREIGN, List.of(AFTER));
        }
    }

    /**
     * The cursor of the query of the unreferenced objects {@code text}
     * spells; {@code CURSOR_FOREIGN} where it spells a cursor of another call
     * of the service, else {@code CURSOR_MALFORMED}, each naming
     * {@code after}, never the cursor.
     */
    private static UnreferencedCursor unreferencedCursor(String text) {
        try {
            return UnreferencedCursor.read(text);
        } catch (IllegalArgumentException notOfThisQuery) {
            ArgumentForm.requireReadable(text);
            throw SurfaceException.offenders(RefusalCode.CURSOR_FOREIGN, List.of(AFTER));
        }
    }

    /** A page size in the query as a number where it reads as one, else the text, for the form to refuse. */
    private static Object number(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException notANumber) {
            return value;
        }
    }

    private static SurfaceException malformed(String part) {
        return SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of(part));
    }

    private static SurfaceException missing() {
        return SurfaceException.offenders(RefusalCode.ARGUMENT_MISSING, List.of(ADDRESSES));
    }

    private static SurfaceException invalid() {
        return SurfaceException.offenders(RefusalCode.ARGUMENT_INVALID, List.of(ADDRESSES));
    }
}
