/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.AttachmentKind;
import ai.kumbuka.documents.domain.DigestCursor;
import ai.kumbuka.documents.domain.ExportCursor;
import ai.kumbuka.documents.domain.UnreferencedCursor;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Emptying;
import ai.kumbuka.documents.surface.Erasure;
import ai.kumbuka.documents.surface.ExportFetching;
import ai.kumbuka.documents.surface.ExportPaging;
import ai.kumbuka.documents.surface.ExportReading;
import ai.kumbuka.documents.surface.Exporting;
import ai.kumbuka.documents.surface.Unreferencing;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form checks of the calls of the administration surface (C1.2, C1.3;
 * REA-0001 S12), decided without a scope: a restore and an unprotect read
 * their address and their idempotency key as the verbs do; an emptying takes
 * {@code addresses} alone, 1 to 200 complete addresses of documents of the
 * scope of its path, each once, and refuses every other form, naming
 * {@code addresses} and never an address. The query of the unreferenced
 * objects of the attachment store takes {@code page_size} and {@code after}
 * from the query alone, the page size from 1 to 200 and 50 where absent, the
 * cursor of its own form, any key under {@code file/} or {@code image/} of at
 * most 1024 bytes and without U+0000, a cursor of another call foreign and
 * any other text malformed; an erasure takes the kind and the digest of its path, a
 * kind {@code image} or {@code file} and a digest of 64 lower-case
 * hexadecimal digits, and refuses every other path with
 * {@code ADDRESS_MALFORMED} naming the part. The bounds and forms are written
 * here from the order that builds the two calls; the form of the key of the
 * cursor from the first review of that order, which widened it from the key
 * of an object to any key under the two kinds so that every call moves on
 * unless a cursor would be written after a key that holds U+0000, in which
 * case the call fails. The start of an export takes {@code filter} alone, a text the parser
 * of query reads for the target {@code document}, as sent, a field it does
 * not know kept for the resolution, and refuses a parameter in the query and
 * every other member; the read of an export job takes the job as a UUID in
 * lower case with its hyphens, else {@code ADDRESS_MALFORMED} naming
 * {@code job} -- written from the order that builds the export.
 */
class AdministrationFormTest {

    private static final String SCOPE = "probe-documents";
    private static final String PREFIX = "documents://" + SCOPE + "/default/";
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test
    void a_restore_and_an_unprotect_read_their_address_token_and_key() {
        Arguments restore = AdministrationForm.restore(PREFIX + "guide", Optional.of("t"), Optional.of("key-1"));
        assertThat(restore.target()).isEqualTo(new AddressParser.Address(SCOPE, "default", "guide",
            Optional.empty()));
        assertThat(restore.conflictToken()).contains("t");
        assertThat(restore.idempotencyKey()).contains("key-1");

        Arguments unprotect = AdministrationForm.unprotect(PREFIX + "guide/intro", Optional.empty(),
            Optional.empty());
        assertThat(unprotect.section()).isEqualTo("intro");
        assertThat(unprotect.conflictToken()).as("a missing token is the object rule, decided later").isEmpty();
    }

    @Test
    void a_restore_and_an_unprotect_refuse_an_address_outside_the_grammar_and_a_key_outside_its_form() {
        refused(() -> AdministrationForm.restore(PREFIX + "Guide", Optional.empty(), Optional.empty()),
            RefusalCode.ADDRESS_MALFORMED, "address");
        refused(() -> AdministrationForm.unprotect(PREFIX + "guide/In-tro", Optional.empty(), Optional.empty()),
            RefusalCode.ADDRESS_MALFORMED, "address");
        refused(() -> AdministrationForm.restore(PREFIX + "guide", Optional.empty(), Optional.of("")),
            RefusalCode.ARGUMENT_INVALID, "idempotency_key");
        refused(() -> AdministrationForm.unprotect(PREFIX + "guide/intro", Optional.empty(),
            Optional.of("x".repeat(256))), RefusalCode.ARGUMENT_INVALID, "idempotency_key");
    }

    @Test
    void an_emptying_reads_its_addresses_in_the_order_of_the_call() {
        Emptying emptying = AdministrationForm.empty(SCOPE, Map.of("addresses", List.of(PREFIX + "b", PREFIX + "a")));

        assertThat(emptying.scope()).isEqualTo(SCOPE);
        assertThat(emptying.addresses()).extracting(AddressParser.Address::slug).containsExactly("b", "a");
        Map<String, Object> withNull = new HashMap<>();
        withNull.put("addresses", List.of(PREFIX + "a"));
        withNull.put("reason", null);
        assertThat(AdministrationForm.empty(SCOPE, withNull).addresses()).as("null is an absent member (C7.4)")
            .hasSize(1);
        List<String> most = IntStream.range(0, 200).mapToObj(n -> PREFIX + "d" + n).toList();
        assertThat(AdministrationForm.empty(SCOPE, Map.of("addresses", most)).addresses()).hasSize(200);
    }

    @Test
    void an_emptying_without_addresses_or_with_none_is_missing_them() {
        refused(() -> AdministrationForm.empty(SCOPE, Map.of()), RefusalCode.ARGUMENT_MISSING, "addresses");
        Map<String, Object> nulled = new HashMap<>();
        nulled.put("addresses", null);
        refused(() -> AdministrationForm.empty(SCOPE, nulled), RefusalCode.ARGUMENT_MISSING, "addresses");
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", List.of())), RefusalCode.ARGUMENT_MISSING,
            "addresses");
    }

    @Test
    void an_emptying_refuses_every_other_form_of_its_list() {
        List<String> tooMany = IntStream.range(0, 201).mapToObj(n -> PREFIX + "d" + n).toList();
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", tooMany)), RefusalCode.ARGUMENT_INVALID,
            "addresses");
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", PREFIX + "a")),
            RefusalCode.ARGUMENT_INVALID, "addresses");
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", List.of(PREFIX + "a", PREFIX + "a"))),
            RefusalCode.ARGUMENT_INVALID, "addresses");
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", List.of(PREFIX + "a/intro"))),
            RefusalCode.ARGUMENT_INVALID, "addresses");
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses",
            List.of("documents://other-documents/default/a"))), RefusalCode.ARGUMENT_INVALID, "addresses");
        List<Object> notText = new ArrayList<>();
        notText.add(PREFIX + "a");
        notText.add(7);
        refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", notText)), RefusalCode.ARGUMENT_INVALID,
            "addresses");
    }

    @Test
    void an_emptying_refuses_an_address_outside_the_grammar_as_the_verbs_do() {
        for (String outside : List.of(PREFIX + "Upper", "documents://" + SCOPE + "/default", "documents://" + SCOPE,
                "elsewhere://" + SCOPE + "/default/a", PREFIX + "a/b/c")) {
            refused(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", List.of(outside))),
                RefusalCode.ADDRESS_MALFORMED, "addresses");
        }
        refused(() -> AdministrationForm.empty("Probe", Map.of("addresses", List.of(PREFIX + "a"))),
            RefusalCode.ADDRESS_MALFORMED, "scope");
    }

    @Test
    void an_emptying_takes_no_other_member() {
        assertThatThrownBy(() -> AdministrationForm.empty(SCOPE, Map.of("addresses", List.of(PREFIX + "a"),
                "all", true)))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).containsExactly("addresses");
            });
    }

    @Test
    void the_query_of_the_unreferenced_objects_reads_its_page_size_and_its_cursor_from_the_query() {
        String key = "image/" + DIGEST;
        String cursor = new UnreferencedCursor(TENANT, SCOPE, key).write();

        Unreferencing first = AdministrationForm.unreferenced(SCOPE, Map.of());
        assertThat(first.size()).as("50 where the call names none").isEqualTo(50);
        assertThat(first.after()).isEmpty();
        Unreferencing next = AdministrationForm.unreferenced(SCOPE, Map.of("page_size", List.of("200"),
            "after", List.of(cursor)));
        assertThat(next.size()).isEqualTo(200);
        assertThat(next.after().map(UnreferencedCursor::lastKey)).contains(key);
        assertThat(next.scope()).isEqualTo(SCOPE);
        assertThat(AdministrationForm.unreferenced(SCOPE, Map.of("page_size", List.of("1"))).size()).isEqualTo(1);
    }

    @Test
    void the_query_of_the_unreferenced_objects_refuses_a_page_size_outside_its_bounds_and_another_argument() {
        for (String size : List.of("0", "201", "-1", "1.5", "fifty", "")) {
            refused(() -> AdministrationForm.unreferenced(SCOPE, Map.of("page_size", List.of(size))),
                RefusalCode.PAGE_SIZE_REJECTED, "page_size");
        }
        assertThatThrownBy(() -> AdministrationForm.unreferenced(SCOPE, Map.of("kind", List.of("image"))))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).containsExactly("page_size", "after");
            });
        refused(() -> AdministrationForm.unreferenced("Probe", Map.of()), RefusalCode.ADDRESS_MALFORMED, "scope");
    }

    @Test
    void the_query_of_the_unreferenced_objects_refuses_a_cursor_of_another_call_as_foreign_and_any_other_text() {
        String catalogue = new DigestCursor(TENANT, SCOPE, "default", "guide").write();
        refused(() -> AdministrationForm.unreferenced(SCOPE, Map.of("after", List.of(catalogue))),
            RefusalCode.CURSOR_FOREIGN, "after");
        for (String text : List.of("not a cursor", encode("a2|" + TENANT + "|" + SCOPE + "|export/x"),
                encode("a2|" + TENANT + "|" + SCOPE + "|export/" + DIGEST),
                encode("a2|" + TENANT + "|" + SCOPE + "|files/" + DIGEST),
                encode("a2|" + TENANT + "|" + SCOPE + "|file/" + "a".repeat(1020)),
                encode("a2|" + TENANT + "|" + SCOPE + "|file/z\u0000"),
                encode("a1|" + TENANT + "|" + SCOPE + "|file/" + DIGEST))) {
            refused(() -> AdministrationForm.unreferenced(SCOPE, Map.of("after", List.of(text))),
                RefusalCode.CURSOR_MALFORMED, "after");
        }
    }

    @Test
    void an_erasure_reads_the_kind_and_the_digest_of_its_path() {
        assertThat(AdministrationForm.erasure(SCOPE, "image", DIGEST))
            .isEqualTo(new Erasure(SCOPE, AttachmentKind.IMAGE, DIGEST));
        assertThat(AdministrationForm.erasure(SCOPE, "file", DIGEST))
            .isEqualTo(new Erasure(SCOPE, AttachmentKind.FILE, DIGEST));
    }

    @Test
    void an_erasure_refuses_a_kind_other_than_image_and_file_and_a_digest_outside_its_form() {
        for (String kind : List.of("export", "Image", "files", "")) {
            refused(() -> AdministrationForm.erasure(SCOPE, kind, DIGEST), RefusalCode.ADDRESS_MALFORMED, "kind");
        }
        for (String digest : List.of(DIGEST.substring(1), DIGEST + "0", DIGEST.toUpperCase(java.util.Locale.ROOT),
                DIGEST.substring(0, 63) + "g", "")) {
            refused(() -> AdministrationForm.erasure(SCOPE, "file", digest), RefusalCode.ADDRESS_MALFORMED,
                "sha256");
        }
        refused(() -> AdministrationForm.erasure("Probe", "file", DIGEST), RefusalCode.ADDRESS_MALFORMED, "scope");
    }

    @Test
    void the_start_of_an_export_takes_a_filter_alone_read_as_query_reads_it_and_stored_as_sent() {
        assertThat(AdministrationForm.export(SCOPE, Map.of(), Map.of()).selection()).as("an empty body").isEmpty();
        Map<String, Object> nulled = new HashMap<>();
        nulled.put("filter", null);
        assertThat(AdministrationForm.export(SCOPE, Map.of(), nulled).selection()).as("null is absent (C7.4)")
            .isEmpty();
        String text = "existence eq 'trashed' and  author eq 'x'";
        Exporting exporting = AdministrationForm.export(SCOPE, Map.of(), Map.of("filter", text));
        assertThat(exporting.scope()).isEqualTo(SCOPE);
        assertThat(exporting.selection()).hasValueSatisfying(selection -> {
            assertThat(selection.text()).as("as sent, its spaces among it").isEqualTo(text);
            assertThat(selection.filter().refusal()).as("a field query does not know is kept for the resolution")
                .hasValueSatisfying(refusal -> assertThat(refusal.reason().name()).isEqualTo("PREDICATE_UNKNOWN"));
        });
    }

    @Test
    void the_start_of_an_export_refuses_every_other_argument_and_a_filter_query_refuses() {
        assertThatThrownBy(() -> AdministrationForm.export(SCOPE, Map.of("filter", List.of("slug eq 'a'")), Map.of()))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).containsExactly("filter");
            });
        assertThatThrownBy(() -> AdministrationForm.export(SCOPE, Map.of(), Map.of("folder", "default")))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).containsExactly("filter");
            });
        refused(() -> AdministrationForm.export(SCOPE, Map.of(), Map.of("filter", 7)), RefusalCode.ARGUMENT_INVALID,
            "filter");
        refused(() -> AdministrationForm.export(SCOPE, Map.of(), Map.of("filter", "slug eq")),
            RefusalCode.ARGUMENT_INVALID, "filter");
        refused(() -> AdministrationForm.export(SCOPE, Map.of(), Map.of("filter", "x".repeat(2001))),
            RefusalCode.ARGUMENT_INVALID, "filter");
        refused(() -> AdministrationForm.export("Upper", Map.of(), Map.of()), RefusalCode.ADDRESS_MALFORMED, "scope");
    }

    @Test
    void the_read_of_an_export_job_takes_a_uuid_in_lower_case_with_its_hyphens_and_nothing_in_the_query() {
        ExportReading reading = AdministrationForm.exportRead(SCOPE, "0b1c2d3e-4f50-4617-8899-aabbccddeeff", Map.of());
        assertThat(reading.job()).isEqualTo(UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff"));

        for (String malformed : List.of("0B1C2D3E-4F50-4617-8899-AABBCCDDEEFF", "0b1c2d3e4f5046178899aabbccddeeff",
                "{0b1c2d3e-4f50-4617-8899-aabbccddeeff}", "0b1c2d3e-4f50-4617-8899-aabbccddeef", "job")) {
            refused(() -> AdministrationForm.exportRead(SCOPE, malformed, Map.of()), RefusalCode.ADDRESS_MALFORMED,
                "job");
        }
        assertThatThrownBy(() -> AdministrationForm.exportRead(SCOPE, "0b1c2d3e-4f50-4617-8899-aabbccddeeff",
                Map.of("verbose", List.of("1"))))
            .isInstanceOfSatisfying(SurfaceException.class,
                refused -> assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN));
    }

    @Test
    void the_listing_of_the_export_jobs_reads_its_page_size_and_its_cursor_from_the_query() {
        ExportCursor written = new ExportCursor(TENANT, SCOPE, Instant.parse("2026-12-24T10:00:00.123456Z"),
            UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff"));

        ExportPaging first = AdministrationForm.exportList(SCOPE, Map.of());
        assertThat(first.size()).as("50 where the call names none").isEqualTo(50);
        assertThat(first.after()).isEmpty();
        ExportPaging next = AdministrationForm.exportList(SCOPE, Map.of("page_size", List.of("200"),
            "after", List.of(written.write())));
        assertThat(next.size()).isEqualTo(200);
        assertThat(next.after()).contains(written);
        assertThat(next.scope()).isEqualTo(SCOPE);
        assertThat(AdministrationForm.exportList(SCOPE, Map.of("page_size", List.of("1"))).size()).isEqualTo(1);
    }

    @Test
    void the_listing_of_the_export_jobs_refuses_a_page_size_outside_its_bounds_and_another_argument() {
        for (String size : List.of("0", "201", "-1", "1.5", "fifty", "")) {
            refused(() -> AdministrationForm.exportList(SCOPE, Map.of("page_size", List.of(size))),
                RefusalCode.PAGE_SIZE_REJECTED, "page_size");
        }
        for (String other : List.of("state", "sort", "count", "total")) {
            assertThatThrownBy(() -> AdministrationForm.exportList(SCOPE, Map.of(other, List.of("1"))))
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                    assertThat(refused.accepts()).containsExactly("page_size", "after");
                });
        }
        refused(() -> AdministrationForm.exportList("Probe", Map.of()), RefusalCode.ADDRESS_MALFORMED, "scope");
    }

    @Test
    void the_listing_refuses_a_cursor_of_another_call_as_foreign_and_a_forged_text_as_malformed() {
        String unreferenced = new UnreferencedCursor(TENANT, SCOPE, "file/" + DIGEST).write();
        String catalogue = new DigestCursor(TENANT, SCOPE, "default", "guide").write();
        for (String other : List.of(unreferenced, catalogue)) {
            refused(() -> AdministrationForm.exportList(SCOPE, Map.of("after", List.of(other))),
                RefusalCode.CURSOR_FOREIGN, "after");
        }
        String head = "x1|" + TENANT + "|" + SCOPE + "|";
        for (String text : List.of("not a cursor", encode(head + "2026-12-24T10:00:00Z"),
                encode(head + "yesterday|0b1c2d3e-4f50-4617-8899-aabbccddeeff"),
                encode(head + "2026-12-24T10:00:00Z|job"),
                encode("x2|" + TENANT + "|" + SCOPE + "|2026-12-24T10:00:00Z|0b1c2d3e-4f50-4617-8899-aabbccddeeff"))) {
            refused(() -> AdministrationForm.exportList(SCOPE, Map.of("after", List.of(text))),
                RefusalCode.CURSOR_MALFORMED, "after");
        }
        String listing = new ExportCursor(TENANT, SCOPE, Instant.parse("2026-12-24T10:00:00Z"),
            UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff")).write();
        refused(() -> AdministrationForm.unreferenced(SCOPE, Map.of("after", List.of(listing))),
            RefusalCode.CURSOR_FOREIGN, "after");
    }

    @Test
    void the_fetch_takes_the_job_as_its_read_and_exactly_the_manifest_or_a_part_and_nothing_in_the_query() {
        String job = "0b1c2d3e-4f50-4617-8899-aabbccddeeff";

        ExportFetching manifest = AdministrationForm.exportFetch(SCOPE, job, "manifest.json", Map.of());
        assertThat(manifest.scope()).isEqualTo(SCOPE);
        assertThat(manifest.job()).isEqualTo(UUID.fromString(job));
        assertThat(manifest.file().name()).isEqualTo("manifest.json");
        for (String part : List.of("part-1.zip", "part-2147483647.zip")) {
            assertThat(AdministrationForm.exportFetch(SCOPE, job, part, Map.of()).file().name()).isEqualTo(part);
        }
        for (String file : List.of("part-0.zip", "part-01.zip", "part-2147483648.zip", "PART-1.zip", "part-1.ZIP",
                "manifest.JSON", "part-1.zip/", "")) {
            refused(() -> AdministrationForm.exportFetch(SCOPE, job, file, Map.of()), RefusalCode.ADDRESS_MALFORMED,
                "file");
        }
        refused(() -> AdministrationForm.exportFetch(SCOPE, job.toUpperCase(java.util.Locale.ROOT), "manifest.json",
            Map.of()), RefusalCode.ADDRESS_MALFORMED, "job");
        refused(() -> AdministrationForm.exportFetch("Upper", job, "manifest.json", Map.of()),
            RefusalCode.ADDRESS_MALFORMED, "scope");
        assertThatThrownBy(() -> AdministrationForm.exportFetch(SCOPE, job, "manifest.json",
                Map.of("download", List.of("1"))))
            .isInstanceOfSatisfying(SurfaceException.class,
                refused -> assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN));
    }

    @Test
    void the_deletion_takes_the_job_as_its_read_an_empty_body_and_nothing_in_the_query() {
        String job = "0b1c2d3e-4f50-4617-8899-aabbccddeeff";

        assertThat(AdministrationForm.exportDelete(SCOPE, job, Map.of(), null).job()).isEqualTo(UUID.fromString(job));
        assertThat(AdministrationForm.exportDelete(SCOPE, job, Map.of(), "").scope()).isEqualTo(SCOPE);
        for (String body : List.of("{}", "{\"force\":true}", " ")) {
            assertThatThrownBy(() -> AdministrationForm.exportDelete(SCOPE, job, Map.of(), body)).as(body)
                .isInstanceOfSatisfying(SurfaceException.class,
                    refused -> assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN));
        }
        assertThatThrownBy(() -> AdministrationForm.exportDelete(SCOPE, job, Map.of("force", List.of("1")), null))
            .isInstanceOfSatisfying(SurfaceException.class,
                refused -> assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN));
        refused(() -> AdministrationForm.exportDelete(SCOPE, "job", Map.of(), null), RefusalCode.ADDRESS_MALFORMED,
            "job");
    }

    private static String encode(String text) {
        return java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void refused(ThrowingCallable call, RefusalCode code,
                                String offender) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).containsExactly(offender);
        });
    }
}
