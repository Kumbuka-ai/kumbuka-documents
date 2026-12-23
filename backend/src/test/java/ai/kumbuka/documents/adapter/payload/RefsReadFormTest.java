/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.AttachmentObject;
import ai.kumbuka.documents.domain.BodyReferences;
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
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form checks of a read of the edges and of the references of a write
 * (REA-0001 S7, S8): {@code include=refs} goes with a document and a section
 * address, and {@code after} with it; a cursor of the edges is read into its
 * form, a cursor of a view or of a query is handed on to be refused as
 * foreign, any other text is {@code CURSOR_MALFORMED}; a write hands on what
 * its body names, and a body that names a malformed reference is refused
 * before any scope is looked at, naming the body.
 */
class RefsReadFormTest {

    private static final Caller ASSISTANT = new Caller("probe-writer", Set.of("owner"), true);
    private static final String DOCUMENT = "documents://probe-documents/default/guide";
    private static final String SECTION = DOCUMENT + "/intro";
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID GUIDE = UUID.fromString("00000000-0000-4000-8000-0000000000d1");
    private static final Instant TOKEN = Instant.parse("2026-12-14T06:00:00.123456Z");
    private static final EdgeCursor CURSOR = new EdgeCursor(TENANT, "probe-documents", "default", "guide", GUIDE,
        Optional.of("intro"), new EdgeKey("incoming", "default/other/part", SECTION, "prose"));

    @Test
    void refs_is_read_on_a_document_and_on_a_section_address_without_and_with_a_cursor_of_the_edges() {
        assertThat(ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", "refs"), ASSISTANT).refs())
            .contains(new Arguments.Refs(Optional.empty()));
        Arguments read = ArgumentForm.close(Verb.READ, Map.of("address", SECTION, "include", "refs", "after",
            CURSOR.write()), ASSISTANT);

        assertThat(read.refs()).contains(new Arguments.Refs(Optional.of(new Arguments.EdgesCursor(CURSOR))));
        assertThat(read.paged()).isEmpty();
        assertThat(read.target().section()).contains("intro");
    }

    @Test
    void a_cursor_of_a_view_or_of_a_query_is_handed_on_as_another_and_any_other_text_is_malformed() {
        String outline = new OutlineCursor(TENANT, "probe-documents", "default", "guide", GUIDE, Projection.OUTLINE,
            TOKEN, 1, "intro").write();
        String listing = new PageCursor(TENANT, "probe-documents", "default", "document", SortKey.SLUG, false,
            PageCursor.UNFILTERED, TOKEN, "default", "guide").write();
        for (String other : new String[] {outline, listing}) {
            assertThat(ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", "refs", "after", other),
                ASSISTANT).refs().flatMap(Arguments.Refs::after)).contains(new Arguments.OtherCursor());
        }

        assertThatThrownBy(() -> ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", "refs",
            "after", "marked-cursor"), ASSISTANT)).isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.CURSOR_MALFORMED);
                assertThat(refused.offenders()).containsExactly("after");
                assertThat(refused.getMessage()).doesNotContain("marked-cursor");
            });
    }

    @Test
    void a_cursor_of_the_edges_sent_with_outline_or_fulldocument_is_handed_on_as_foreign_to_the_view() {
        for (String include : new String[] {"outline", "fulldocument"}) {
            assertThat(ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", include, "after",
                CURSOR.write()), ASSISTANT).paged().flatMap(Arguments.Paged::after)).as(include)
                .contains(new Arguments.QueryCursor());
        }
    }

    @Test
    void a_cursor_of_the_edges_with_meta_is_still_refused_naming_after() {
        assertThatThrownBy(() -> ArgumentForm.close(Verb.READ, Map.of("address", DOCUMENT, "include", "meta",
            "after", CURSOR.write()), ASSISTANT)).isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_INVALID);
                assertThat(refused.offenders()).containsExactly("after");
            });
    }

    @Test
    void a_write_hands_on_what_its_body_names_and_one_without_a_body_names_nothing() {
        String digest = "a".repeat(64);
        Arguments written = ArgumentForm.close(Verb.WRITE, Map.of("address", SECTION, "fields", Map.of("body",
            "See documents://probe-documents/default/other and /attachments/probe-documents/image/" + digest)),
            ASSISTANT);
        BodyReferences references = written.written().references();

        assertThat(references.addresses()).hasSize(1);
        assertThat(references.addresses().get(0).target()).isEqualTo("documents://probe-documents/default/other");
        assertThat(references.attachments()).containsExactly(new AttachmentObject("image", digest));
        assertThat(ArgumentForm.close(Verb.WRITE, Map.of("address", SECTION, "fields", Map.of("title", "T")),
            ASSISTANT).written().references()).isEqualTo(BodyReferences.NONE);
    }

    @Test
    void a_body_that_names_an_attachment_of_another_scope_is_refused_naming_the_body_and_never_its_text() {
        String body = "Line\n![x](/attachments/marked7f3a/image/" + "a".repeat(64) + ")";

        assertThatThrownBy(() -> ArgumentForm.close(Verb.WRITE, Map.of("address", SECTION, "fields",
            Map.of("body", body)), ASSISTANT)).isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.REFERENCE_MALFORMED);
                assertThat(refused.offenders()).containsExactly("fields.body");
                assertThat(refused.position()).hasValueSatisfying(position -> {
                    assertThat(position.line()).isEqualTo("2");
                    assertThat(position.column()).isEqualTo("6");
                });
                assertThat(refused.getMessage()).doesNotContain("marked7f3a");
            });
    }
}
