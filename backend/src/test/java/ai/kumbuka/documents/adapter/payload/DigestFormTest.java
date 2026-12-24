/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.DigestCursor;
import ai.kumbuka.documents.domain.UnreferencedCursor;
import ai.kumbuka.documents.domain.EdgeCursor;
import ai.kumbuka.documents.domain.EdgeKey;
import ai.kumbuka.documents.domain.OutlineCursor;
import ai.kumbuka.documents.domain.PageCursor;
import ai.kumbuka.documents.domain.Projection;
import ai.kumbuka.documents.domain.SortKey;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form checks of a digest (REA-0001 S8, A4; ADR-0049 C3, C4): the scope
 * required and in its grammar; the page size by the one rule of a query, 50
 * where it is left out; the cursor read as a cursor of the catalogue, a
 * cursor of another call handed on to be refused as foreign, and any other
 * text {@code CURSOR_MALFORMED}; every other argument {@code ARGUMENT_UNKNOWN}
 * naming the three the call takes. And a cursor of the catalogue at a read of
 * a view or of the edges is handed on there as a foreign one.
 */
class DigestFormTest {

    private static final Caller ASSISTANT = new Caller("probe-writer", Set.of("owner"), true);
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final DigestCursor CURSOR = new DigestCursor(TENANT, "probe-documents", "default", "guide");
    private static final String DOCUMENT = "documents://probe-documents/default/guide";

    @Test
    void a_digest_without_paging_arguments_asks_for_the_first_page_of_50() {
        Arguments arguments = ArgumentForm.close(Verb.DIGEST, Map.of("scope", "probe-documents"), ASSISTANT);

        assertThat(arguments.scope()).isEqualTo("probe-documents");
        assertThat(arguments.digested()).isEqualTo(new Arguments.Catalogued(50, Optional.empty()));
    }

    @Test
    void the_page_size_is_held_to_the_rule_of_a_query() {
        assertThat(ArgumentForm.close(Verb.DIGEST, sent("page_size", 200), ASSISTANT).digested().size())
            .isEqualTo(200);
        assertThat(ArgumentForm.close(Verb.DIGEST, sent("page_size", 1), ASSISTANT).digested().size()).isEqualTo(1);
        for (Object size : List.of(0, 201, "10", 1.5, 2.0, 10_000_000_000L)) {
            for (Verb verb : List.of(Verb.DIGEST, Verb.QUERY)) {
                Map<String, Object> sent = verb == Verb.DIGEST ? sent("page_size", size) : query(size);
                refused(() -> ArgumentForm.close(verb, sent, ASSISTANT), RefusalCode.PAGE_SIZE_REJECTED,
                    List.of("page_size"));
            }
        }
        Map<String, Object> none = sent("page_size", null);
        assertThat(ArgumentForm.close(Verb.DIGEST, none, ASSISTANT).digested().size()).as("null is left out")
            .isEqualTo(50);
    }

    @Test
    void a_cursor_of_the_catalogue_is_read_into_its_form_and_a_cursor_of_another_call_is_handed_on_as_foreign() {
        assertThat(ArgumentForm.close(Verb.DIGEST, sent("after", CURSOR.write()), ASSISTANT).digested().after())
            .contains(new Arguments.CatalogueCursor(CURSOR));
        Instant token = Instant.parse("2026-12-22T06:00:00Z");
        UUID document = UUID.randomUUID();
        for (String other : List.of(
                new PageCursor(TENANT, "probe-documents", "default", "document", SortKey.SLUG, false,
                    PageCursor.UNFILTERED, token, "default", "guide")
                    .write(),
                new OutlineCursor(TENANT, "probe-documents", "default", "guide", document, Projection.OUTLINE, token,
                    1, "intro").write(),
                new OutlineCursor(TENANT, "probe-documents", "default", "guide", document, Projection.FULLDOCUMENT,
                    token, 1, "intro").write(),
                new EdgeCursor(TENANT, "probe-documents", "default", "guide", document, Optional.empty(),
                    new EdgeKey("outgoing", "default/guide", "default/other", "prose")).write())) {
            assertThat(ArgumentForm.close(Verb.DIGEST, sent("after", other), ASSISTANT).digested().after())
                .contains(new Arguments.ForeignCursor());
        }
        for (String malformed : List.of("", "marked-cursor", "not base64 at all!")) {
            assertThatThrownBy(() -> ArgumentForm.close(Verb.DIGEST, sent("after", malformed), ASSISTANT))
                .as(malformed).isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.CURSOR_MALFORMED);
                    assertThat(refused.offenders()).containsExactly("after");
                    assertThat(refused.getMessage()).doesNotContain("marked-cursor");
                });
        }
    }

    @Test
    void a_cursor_of_the_catalogue_at_a_read_of_a_view_or_of_the_edges_is_handed_on_as_foreign() {
        for (String include : List.of("outline", "fulldocument")) {
            assertThat(ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", include, "after",
                CURSOR.write()), ASSISTANT).paged().flatMap(Arguments.Paged::after))
                .as(include).contains(new Arguments.QueryCursor());
        }
        assertThat(ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", "refs", "after",
            CURSOR.write()), ASSISTANT).refs().flatMap(Arguments.Refs::after)).contains(new Arguments.OtherCursor());
    }

    @Test
    void a_cursor_of_the_query_of_unreferenced_objects_is_handed_on_as_foreign_at_a_digest_a_view_and_the_edges() {
        String unreferenced = new UnreferencedCursor(TENANT, "probe-documents",
            "file/ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad").write();

        assertThat(ArgumentForm.close(Verb.DIGEST, sent("after", unreferenced), ASSISTANT).digested().after())
            .contains(new Arguments.ForeignCursor());
        assertThat(ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", "outline", "after",
            unreferenced), ASSISTANT).paged().flatMap(Arguments.Paged::after)).contains(new Arguments.QueryCursor());
        assertThat(ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", "refs", "after",
            unreferenced), ASSISTANT).refs().flatMap(Arguments.Refs::after)).contains(new Arguments.OtherCursor());
    }

    @Test
    void every_argument_the_digest_does_not_declare_is_unknown() {
        for (String name : List.of("sort", "direction", "folder", "target", "conflict_token", "idempotency_key",
                "fields")) {
            Map<String, Object> sent = sent(name, "x");
            assertThatThrownBy(() -> ArgumentForm.close(Verb.DIGEST, sent, ASSISTANT)).as(name)
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                    assertThat(refused.accepts()).containsExactly("scope", "page_size", "after");
                });
        }
    }

    @Test
    void the_scope_is_required_a_text_and_in_its_grammar() {
        refused(() -> ArgumentForm.close(Verb.DIGEST, Map.of("page_size", 5), ASSISTANT),
            RefusalCode.ARGUMENT_MISSING, List.of("scope"));
        refused(() -> ArgumentForm.close(Verb.DIGEST, Map.of("scope", 7), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("scope"));
        for (String scope : List.of("Probe", "declaration", "whoami", "a_b", "")) {
            refused(() -> ArgumentForm.close(Verb.DIGEST, Map.of("scope", scope), ASSISTANT),
                RefusalCode.ADDRESS_MALFORMED, List.of("scope"));
        }
        refused(() -> ArgumentForm.close(Verb.DIGEST, sent("after", 7), ASSISTANT), RefusalCode.ARGUMENT_INVALID,
            List.of("after"));
    }

    private static Map<String, Object> sent(String name, Object value) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("scope", "probe-documents");
        sent.put(name, value);
        return sent;
    }

    private static Map<String, Object> query(Object size) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("scope", "probe-documents");
        sent.put("folder", "default");
        sent.put("target", "document");
        sent.put("page_size", size);
        return sent;
    }

    private static void refused(Runnable call, RefusalCode code, List<String> offenders) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).containsExactlyElementsOf(offenders);
        });
    }
}
