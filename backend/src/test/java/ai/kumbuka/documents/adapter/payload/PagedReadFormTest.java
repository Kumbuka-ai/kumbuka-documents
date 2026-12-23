/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form checks of a read of the outline or the full document (REA-0001 S8,
 * ADR-0049): the cursor {@code after} goes with {@code include=outline} and
 * {@code include=fulldocument} on a document address alone; there it is read
 * as the cursor of a view, a cursor of a query is handed on to be refused as
 * foreign, and any other text is {@code CURSOR_MALFORMED} naming {@code after},
 * never the cursor.
 */
class PagedReadFormTest {

    private static final Caller ASSISTANT = new Caller("probe-writer", Set.of("owner"), true);
    private static final String DOCUMENT = "documents://probe-documents/default/guide";
    private static final String SECTION = DOCUMENT + "/intro";
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final Instant TOKEN = Instant.parse("2026-12-14T06:00:00.123456Z");
    private static final OutlineCursor CURSOR = new OutlineCursor(TENANT, "probe-documents", "default", "guide",
        UUID.fromString("00000000-0000-4000-8000-0000000000d1"), Projection.OUTLINE, TOKEN, 100, "part-100");

    @Test
    void a_cursor_of_a_view_is_read_into_its_form() {
        Arguments read = ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", "outline", "after",
            CURSOR.write()), ASSISTANT);

        assertThat(read.paged()).contains(new Arguments.Paged(Projection.OUTLINE,
            Optional.of(new Arguments.OwnCursor(CURSOR))));
    }

    @Test
    void a_cursor_of_a_query_is_handed_on_as_one_and_any_other_text_is_malformed() {
        String listing = new PageCursor(TENANT, "probe-documents", "default", "document", SortKey.SLUG, false,
            PageCursor.UNFILTERED, TOKEN, "default", "guide").write();
        assertThat(ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", "fulldocument", "after",
            listing), ASSISTANT).paged().flatMap(Arguments.Paged::after)).contains(new Arguments.QueryCursor());

        assertThatThrownBy(() -> ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", "outline",
            "after", "marked-cursor"), ASSISTANT)).isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.CURSOR_MALFORMED);
                assertThat(refused.offenders()).containsExactly("after");
                assertThat(refused.getMessage()).doesNotContain("marked-cursor");
            });
    }

    @Test
    void after_with_meta_or_body_and_on_a_section_address_is_refused_naming_after() {
        for (Map<String, Object> sent : List.<Map<String, Object>>of(
                Map.of("address", DOCUMENT, "include", "meta", "after", CURSOR.write()),
                Map.of("address", SECTION, "include", "meta", "after", CURSOR.write()),
                Map.of("address", SECTION, "include", "body", "after", CURSOR.write()))) {
            assertThatThrownBy(() -> ArgumentForm.close(Verb.READ, sent, ASSISTANT)).as(sent.toString())
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("after");
                });
        }
    }

    @Test
    void outline_and_fulldocument_on_a_section_address_are_refused_naming_include_even_with_a_cursor() {
        for (String include : new String[] {"outline", "fulldocument"}) {
            assertThatThrownBy(() -> ArgumentForm.close(Verb.READ, Map.of("address", SECTION, "include", include,
                "after", CURSOR.write()), ASSISTANT)).as(include)
                .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                    assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_INVALID);
                    assertThat(refused.offenders()).containsExactly("include");
                });
        }
    }
}
