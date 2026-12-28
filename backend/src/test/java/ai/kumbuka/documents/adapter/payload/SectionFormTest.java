/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.Projection;
import ai.kumbuka.documents.surface.Arguments;
import ai.kumbuka.documents.surface.BodyViolation;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.Verb;
import org.assertj.core.api.ThrowableAssert;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The form checks of the calls on sections (C1.2, REA-0001 S6): the address of
 * a section, as AddressParser and the form check answer the wrong number of
 * segments; the body against its bound of 65536 bytes in UTF-8 and against the
 * Markdown a section takes, refused and never cut or cleaned; the include of a
 * read; and the order of an edit.
 */
class SectionFormTest {

    private static final Caller ASSISTANT = new Caller("probe-writer", Set.of("owner"), true);
    private static final String SECTION = "documents://probe-documents/default/guide/intro";

    @Test
    void a_write_in_its_declared_form_is_read_into_its_address_token_and_fields() {
        Arguments arguments = ArgumentForm.close(Verb.WRITE, write(Map.of("title", "Intro", "body", "Some *text*.")),
            ASSISTANT);

        assertThat(arguments.section()).isEqualTo("intro");
        assertThat(arguments.target().slug()).isEqualTo("guide");
        assertThat(arguments.conflictToken()).contains("2026-12-14T06:00:00.123456Z");
        assertThat(arguments.written().title()).contains("Intro");
        assertThat(arguments.written().body()).contains("Some *text*.");
        assertThat(arguments.idempotencyKey()).contains("write-1");
    }

    @Test
    void the_address_of_a_write_and_a_remove_names_a_section_measured_by_its_segments() {
        for (Verb verb : List.of(Verb.WRITE, Verb.REMOVE)) {
            truncated(verb, "documents://probe-documents/default/guide", List.of("documents_read", "documents_edit",
                "documents_trash", "documents_tag_attach", "documents_tag_detach", "documents_derive",
                "documents_raise"));
            truncated(verb, "documents://probe-documents/default", List.of("documents_create", "documents_query"));
            truncated(verb, "documents://probe-documents", List.of("documents_digest"));
            Map<String, Object> sent = verb == Verb.WRITE ? write(Map.of("title", "t")) : remove();
            sent.put("address", "documents://probe-documents/default/guide/intro/more");
            refused(() -> ArgumentForm.close(verb, sent, ASSISTANT), RefusalCode.ADDRESS_MALFORMED,
                List.of("address"));
            sent.put("address", "documents://probe-documents/default/guide/Intro");
            refused(() -> ArgumentForm.close(verb, sent, ASSISTANT), RefusalCode.ADDRESS_MALFORMED,
                List.of("address"));
        }
    }

    @Test
    void a_write_names_at_least_one_field_and_takes_only_title_and_body() {
        refused(() -> ArgumentForm.close(Verb.WRITE, write(Map.of()), ASSISTANT), RefusalCode.ARGUMENT_MISSING,
            List.of("fields"));
        assertThatThrownBy(() -> ArgumentForm.close(Verb.WRITE, write(Map.of("slug", "other")), ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN);
                assertThat(refused.accepts()).containsExactly("fields.title", "fields.body");
            });
        refused(() -> ArgumentForm.close(Verb.WRITE, write(Map.of("title", " ")), ASSISTANT),
            RefusalCode.ARGUMENT_INVALID, List.of("fields.title"));
        refused(() -> ArgumentForm.close(Verb.WRITE, write(Map.of("body", 7)), ASSISTANT),
            RefusalCode.ARGUMENT_INVALID, List.of("fields.body"));
    }

    @Test
    void a_body_of_65536_bytes_is_taken_and_one_of_65537_is_refused_as_oversize() {
        String atTheBound = "ä".repeat(32_768);
        assertThat(atTheBound.getBytes(StandardCharsets.UTF_8)).hasSize(65_536);
        assertThat(ArgumentForm.close(Verb.WRITE, write(Map.of("body", atTheBound)), ASSISTANT).written().body())
            .as("taken whole, never cut").contains(atTheBound);

        String overTheBound = atTheBound + "a";
        assertThat(overTheBound.getBytes(StandardCharsets.UTF_8)).hasSize(65_537);
        refused(() -> ArgumentForm.close(Verb.WRITE, write(Map.of("body", overTheBound)), ASSISTANT),
            RefusalCode.BODY_OVERSIZE, List.of("fields.body"));
        assertThat(overTheBound.length()).as("the bound counts bytes, not characters").isLessThan(65_536);
    }

    @Test
    void the_size_is_decided_before_the_markdown() {
        String html = "<div>" + "a".repeat(65_536) + "</div>";
        refused(() -> ArgumentForm.close(Verb.WRITE, write(Map.of("body", html)), ASSISTANT),
            RefusalCode.BODY_OVERSIZE, List.of("fields.body"));
    }

    @Test
    void a_body_with_raw_html_or_a_control_character_is_refused_naming_the_violation() {
        malformed("<div>\nA block of HTML.\n</div>\n", BodyViolation.HTML_BLOCK);
        malformed("<!-- a comment -->\n", BodyViolation.HTML_BLOCK);
        malformed("<script>alert(1)</script>\n", BodyViolation.HTML_BLOCK);
        malformed("Text with <span>inline</span> HTML.", BodyViolation.HTML_INLINE);
        malformed("A table\n\n| a | b |\n|---|---|\n| <b>x</b> | y |\n", BodyViolation.HTML_INLINE);
        malformed("A bell \u0007 in the text.", BodyViolation.CONTROL_CHARACTER);
        malformed("A null \u0000 in the text.", BodyViolation.CONTROL_CHARACTER);
        malformed("A delete \u007F in the text.", BodyViolation.CONTROL_CHARACTER);
    }

    @Test
    void commonmark_with_gfm_tables_tab_line_feed_and_carriage_return_is_taken() {
        String markdown = "# Heading\r\n\r\nSome *emphasis*, **strong**, `code` and a [link](https://example.org)"
            + " and <https://example.org>.\n\n\tindented code\n\n| a | b |\n|---|---|\n| 1 | 2 |\n\n- one\n- two\n\n"
            + "> quoted\n\n```java\nint x = 1 < 2 ? 1 : 0;\n```\n\nA < b and a & b.\n";
        assertThat(MarkdownForm.violation(markdown)).isEmpty();
        assertThat(MarkdownForm.violation("")).isEmpty();
    }

    @Test
    void a_built_body_of_64_kb_is_checked_and_parsed_within_two_seconds() {
        for (String built : List.of("[".repeat(32_768) + "]".repeat(32_768), "*_".repeat(16_384) + "a"
                + "_*".repeat(16_383), "[*_`".repeat(16_384), "![a](".repeat(13_107), "> ".repeat(32_768))) {
            assertThat(built.getBytes(StandardCharsets.UTF_8).length).isBetween(65_000, 65_536);
            Optional<BodyViolation> found = assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> MarkdownForm.violation(built), "the check and the parser of a body of 64 KB");
            assertThat(found).isEmpty();
            assertTimeoutPreemptively(Duration.ofSeconds(2),
                () -> ArgumentForm.close(Verb.WRITE, write(Map.of("body", built)), ASSISTANT),
                "the form check of a write with a body of 64 KB");
        }
    }

    @Test
    void a_remove_takes_its_address_token_and_key_and_no_fields() {
        Arguments arguments = ArgumentForm.close(Verb.REMOVE, remove(), ASSISTANT);
        assertThat(arguments.section()).isEqualTo("intro");
        assertThat(arguments.conflictToken()).contains("2026-12-14T06:00:00.123456Z");

        Map<String, Object> sent = remove();
        sent.put("fields", Map.of("title", "t"));
        assertThatThrownBy(() -> ArgumentForm.close(Verb.REMOVE, sent, ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused ->
                assertThat(refused.code()).isEqualTo(RefusalCode.ARGUMENT_UNKNOWN));
        Map<String, Object> tokenless = remove();
        tokenless.remove("conflict_token");
        assertThat(ArgumentForm.close(Verb.REMOVE, tokenless, ASSISTANT).conflictToken())
            .as("a missing token is the object rule CONFLICT_TOKEN_MISSING").isEmpty();
    }

    @Test
    void a_read_of_a_section_takes_meta_and_body_and_a_read_of_a_document_meta_outline_and_fulldocument() {
        assertThat(ArgumentForm.close(Verb.READ, Map.of("address", SECTION, "include", "body"), ASSISTANT)
            .withBody()).isTrue();
        assertThat(ArgumentForm.close(Verb.READ, Map.of("address", SECTION, "include", "meta"), ASSISTANT)
            .withBody()).isFalse();
        refused(() -> ArgumentForm.close(Verb.READ, Map.of("address", "documents://probe-documents/default/guide",
            "include", "body"), ASSISTANT), RefusalCode.ARGUMENT_INVALID, List.of("include"));
        for (Projection projection : Projection.values()) {
            assertThat(ArgumentForm.close(Verb.READ, Map.of("address", "documents://probe-documents/default/guide",
                "include", projection.value()), ASSISTANT).paged()).as(projection.value())
                .contains(new Arguments.Paged(projection, Optional.empty()));
            refused(() -> ArgumentForm.close(Verb.READ, Map.of("address", SECTION, "include", projection.value()),
                ASSISTANT), RefusalCode.ARGUMENT_INVALID, List.of("include"));
        }
    }

    @Test
    void an_edit_takes_an_order_of_slugs_and_no_section_address() {
        Map<String, Object> sent = edit(Map.of("order", List.of("b", "a")));
        assertThat(ArgumentForm.close(Verb.EDIT, sent, ASSISTANT).changed().order()).contains(List.of("b", "a"));
        for (Object order : List.of("a", List.of("A"), List.of(1), List.of("a/b"))) {
            refused(() -> ArgumentForm.close(Verb.EDIT, edit(Map.of("order", order)), ASSISTANT),
                RefusalCode.ARGUMENT_INVALID, List.of("fields.order"));
        }
        Map<String, Object> section = edit(Map.of("title", "t"));
        section.put("address", SECTION);
        assertThatThrownBy(() -> ArgumentForm.close(Verb.EDIT, section, ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.VERB_NOT_CARRIED);
                assertThat(refused.accepts()).containsExactly("documents_read", "documents_write", "documents_remove",
                    "documents_curate", "documents_protect", "documents_tag_attach", "documents_tag_detach",
                    "documents_derive");
            });
    }

    private static void truncated(Verb verb, String address, List<String> accepts) {
        Map<String, Object> sent = verb == Verb.WRITE ? write(Map.of("title", "t")) : remove();
        sent.put("address", address);
        assertThatThrownBy(() -> ArgumentForm.close(verb, sent, ASSISTANT)).as(verb + " " + address)
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.ADDRESS_TRUNCATED);
                assertThat(refused.accepts()).containsExactlyElementsOf(accepts);
            });
    }

    private static void malformed(String body, BodyViolation violation) {
        assertThat(MarkdownForm.violation(body)).as(body).contains(violation);
        assertThatThrownBy(() -> ArgumentForm.close(Verb.WRITE, write(Map.of("body", body)), ASSISTANT))
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.BODY_MALFORMED);
                assertThat(refused.offenders()).containsExactly("fields.body");
                assertThat(refused.violation()).contains(violation);
            });
    }

    private static void refused(ThrowableAssert.ThrowingCallable call, RefusalCode code, List<String> offenders) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refused -> {
            assertThat(refused.code()).isEqualTo(code);
            assertThat(refused.offenders()).isEqualTo(offenders);
        });
    }

    private static Map<String, Object> write(Map<String, Object> fields) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", SECTION);
        sent.put("conflict_token", "2026-12-14T06:00:00.123456Z");
        sent.put("fields", fields);
        sent.put("idempotency_key", "write-1");
        return sent;
    }

    private static Map<String, Object> remove() {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", SECTION);
        sent.put("conflict_token", "2026-12-14T06:00:00.123456Z");
        return sent;
    }

    private static Map<String, Object> edit(Map<String, Object> fields) {
        Map<String, Object> sent = new HashMap<>();
        sent.put("address", "documents://probe-documents/default/guide");
        sent.put("conflict_token", "2026-12-14T06:00:00.123456Z");
        sent.put("fields", fields);
        return sent;
    }
}
