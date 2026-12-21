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
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.ProseReference;
import ai.kumbuka.documents.surface.AddressProduction;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The scanner of the references of a section body (REA-0001 S7, D1, D2, A3):
 * what it finds, what it refuses and where, what it passes over, and that it
 * runs in time linear in the length of the body, measured. The addresses of
 * the other services are built from the constants of the production code and
 * invented parts, scope {@code example}, selector {@code thing}, id {@code 1}.
 */
class ReferenceFormTest {

    private static final String SCOPE = "probe-documents";
    private static final String OFFENDER = "fields.body";
    private static final String DIGEST = "0123456789abcdef".repeat(4);
    private static final int BODY_BYTES = 65_536;

    @Test
    void an_address_in_a_fenced_and_in_an_inline_code_block_is_found_as_any_other() {
        BodyReferences found = scan("Text.\n\n```\ndocuments://s/f/d\n```\n\nAnd `documents://s/f/d/part` inline.");

        assertThat(found.addresses()).containsExactly(
            new ProseReference("documents://s/f/d", "s", Optional.of(new DocumentPath("f", "d", Optional.empty()))),
            new ProseReference("documents://s/f/d/part", "s",
                Optional.of(new DocumentPath("f", "d", Optional.of("part")))));
    }

    @Test
    void the_punctuation_that_ends_a_sentence_is_cut_from_the_address() {
        assertThat(targets("siehe documents://s/f/d.")).containsExactly("documents://s/f/d");
        assertThat(targets("(documents://s/f/d), documents://s/f/e; documents://s/f/g?! documents://s/f/h:"))
            .containsExactly("documents://s/f/d", "documents://s/f/e", "documents://s/f/g", "documents://s/f/h");
    }

    @Test
    void every_occurrence_of_an_address_is_found_each_time_it_occurs() {
        assertThat(targets("documents://s/f/d and documents://s/f/d again")).containsExactly("documents://s/f/d",
            "documents://s/f/d");
    }

    @Test
    void the_addresses_of_the_other_known_services_are_found_with_their_scope_and_no_path() {
        String memory = AddressProduction.MEMORY + "://example/thing/1";
        String worklist = AddressProduction.WORKLIST + "://example/thing/1";
        String dispatch = AddressProduction.DISPATCH + "://example/thing/1/2";

        BodyReferences found = scan(memory + " " + worklist + "\n" + dispatch);

        assertThat(found.addresses()).containsExactly(new ProseReference(memory, "example", Optional.empty()),
            new ProseReference(worklist, "example", Optional.empty()),
            new ProseReference(dispatch, "example", Optional.empty()));
    }

    @Test
    void a_scheme_outside_the_list_in_upper_case_or_inside_a_longer_name_is_no_address() {
        BodyReferences found = scan("Documents://s/f/d DOCUMENTS://s/f/d ftp://s/f/d xdocuments://s/f/d "
            + "a+documents://s/f/d a.documents://s/f/d a-documents://s/f/d 1documents://s/f/d documents:/s/f/d "
            + "documents//s/f/d");

        assertThat(found).isEqualTo(BodyReferences.NONE);
    }

    @Test
    void a_truncated_address_of_this_service_is_malformed() {
        malformed("See documents://s/f here.", 1, 5, "documents");
        malformed("documents://s", 1, 1, "documents");
        malformed("documents://", 1, 1, "documents");
    }

    @Test
    void an_address_of_this_service_with_an_upper_case_letter_or_a_slash_at_its_end_is_malformed() {
        malformed("documents://s/F/d", 1, 1, "documents");
        malformed("documents://S/f/d", 1, 1, "documents");
        malformed("documents://s/f/d/", 1, 1, "documents");
        malformed("documents://s/f/d/e/g", 1, 1, "documents");
    }

    @Test
    void an_address_of_another_service_outside_the_production_is_malformed() {
        malformed(AddressProduction.MEMORY + "://example/thing", 1, 1, AddressProduction.MEMORY);
        malformed("x " + AddressProduction.WORKLIST + "://example/thing//1", 1, 3, AddressProduction.WORKLIST);
        malformed(AddressProduction.WORKLIST + "://example/thing/", 1, 1, AddressProduction.WORKLIST);
        malformed(AddressProduction.DISPATCH + "://Example/thing/1", 1, 1, AddressProduction.DISPATCH);
        malformed(AddressProduction.DISPATCH + "://example/Thing/1", 1, 1, AddressProduction.DISPATCH);
    }

    @Test
    void a_run_beyond_1024_characters_is_malformed_and_one_of_1024_is_read() {
        String atBound = "documents://s/f/" + "d".repeat(ReferenceForm.RUN_MAXIMUM - "s/f/".length());

        malformed("documents://s/f/" + "d".repeat(ReferenceForm.RUN_MAXIMUM), 1, 1, "documents");
        assertThatThrownBy(() -> scan(atBound)).as("a run of 1024 is read, and its slug is too long")
            .isInstanceOf(SurfaceException.class);
        assertThat(targets(AddressProduction.MEMORY + "://example/thing/"
            + "1".repeat(ReferenceForm.RUN_MAXIMUM - "example/thing/".length())))
            .as("a run of 1024 characters is checked by its grammar").hasSize(1);
        malformed(AddressProduction.MEMORY + "://example/thing/"
            + "1".repeat(ReferenceForm.RUN_MAXIMUM + 1 - "example/thing/".length()), 1, 1, AddressProduction.MEMORY);
    }

    @Test
    void the_position_names_the_line_and_the_column_in_code_points_from_1_of_the_first_malformed_reference() {
        malformed("one\ntwo\nä😀 documents://s/f and documents://s", 3, 4, "documents");
        malformed("one\r\ntwo documents://s/f/d " + AddressProduction.MEMORY + "://x", 2, 23,
            AddressProduction.MEMORY);
        malformed("one\rtwo /attachments/other/image/" + DIGEST, 2, 5, "attachments");
    }

    @Test
    void an_attachment_path_into_the_own_scope_is_found_once_per_object() {
        String image = "/attachments/" + SCOPE + "/image/" + DIGEST;

        BodyReferences found = scan("![a](" + image + ") and ![b](" + image + "/name.png) and\n" + image + " and \""
            + "/attachments/" + SCOPE + "/file/" + DIGEST + "/r%C3%A9sum%C3%A9.pdf\".");

        assertThat(found.attachments()).containsExactlyInAnyOrder(new AttachmentObject("image", DIGEST),
            new AttachmentObject("file", DIGEST));
        assertThat(found.addresses()).isEmpty();
    }

    @Test
    void an_attachment_path_into_another_scope_is_malformed() {
        malformed("Here:\n  ![a](/attachments/other-scope/image/" + DIGEST + ")", 2, 8, "attachments");
    }

    @Test
    void an_attachment_path_outside_its_form_is_malformed() {
        malformed("/attachments/" + SCOPE + "/export/" + DIGEST, 1, 1, "attachments");
        malformed("/attachments/" + SCOPE + "/image/" + DIGEST.substring(1), 1, 1, "attachments");
        malformed("/attachments/" + SCOPE + "/image/" + DIGEST.toUpperCase(java.util.Locale.ROOT), 1, 1,
            "attachments");
        malformed("/attachments/" + SCOPE + "/image/" + DIGEST + "/a/b", 1, 1, "attachments");
        malformed("/attachments/" + SCOPE + "/image/" + DIGEST + "/", 1, 1, "attachments");
        malformed("/attachments/" + SCOPE + "/image", 1, 1, "attachments");
        malformed("=/attachments/", 1, 2, "attachments");
    }

    @Test
    void a_path_that_does_not_begin_after_white_space_or_an_opener_is_no_attachment_path() {
        assertThat(scan("https://host/attachments/other/image/x and a/attachments/other/file/y"))
            .isEqualTo(BodyReferences.NONE);
    }

    @Test
    void the_first_malformed_reference_in_the_text_decides_the_position() {
        malformed("documents://s/f/d /attachments/other/image/" + DIGEST + " documents://s", 1, 19, "attachments");
    }

    @Test
    void bodies_built_against_a_pattern_engine_are_read_within_a_second_each_and_in_linear_time() {
        for (Body body : Body.values()) {
            String single = body.of(BODY_BYTES);
            String doubled = body.of(2 * BODY_BYTES);
            assertThat(single.getBytes(StandardCharsets.UTF_8)).as(body + " at 64 KB").hasSize(BODY_BYTES);
            assertThat(doubled.getBytes(StandardCharsets.UTF_8)).as(body + " at 128 KB").hasSize(2 * BODY_BYTES);

            long once = nanos(single);
            long twice = nanos(doubled);

            assertThat(once).as(body + ": the body of 64 KB is read within a second").isLessThan(1_000_000_000L);
            assertThat(twice).as(body + ": twice the text takes at most four times as long (" + once + " ns, "
                + twice + " ns)").isLessThanOrEqualTo(4 * once);
        }
    }

    /** The bodies the order of the step names, and two that hold only well-formed references. */
    private enum Body {
        /** {@code documents://} again and again. */
        SCHEMES {
            @Override
            String of(int bytes) {
                return fill("documents://", bytes);
            }
        },
        /** One run that never ends: {@code documents://a/} and then {@code a-} to the bound. */
        ONE_RUN {
            @Override
            String of(int bytes) {
                return "documents://a/" + fill("a-", bytes - "documents://a/".length());
            }
        },
        /** {@code /attachments/} and a space, again and again. */
        ATTACHMENT_OPENERS {
            @Override
            String of(int bytes) {
                return fill("/attachments/ ", bytes);
            }
        },
        /** A well-formed address again and again, each found and checked. */
        ADDRESSES {
            @Override
            String of(int bytes) {
                return fill("documents://s/f/d ", bytes);
            }
        },
        /** A well-formed attachment path again and again, each found and checked. */
        ATTACHMENTS {
            @Override
            String of(int bytes) {
                return fill("/attachments/" + SCOPE + "/file/" + DIGEST + " ", bytes);
            }
        };

        abstract String of(int bytes);

        /** {@code unit} repeated, then cut, so that the text holds exactly {@code bytes} bytes. */
        private static String fill(String unit, int bytes) {
            return unit.repeat(bytes / unit.length() + 1).substring(0, bytes);
        }
    }

    /**
     * The least time one scan of {@code body} takes, in nanoseconds: of five
     * rounds, each repeating the scan for at least 50 ms after a round to warm
     * up, so that the time of a scan that stops early is measured above the
     * resolution of the clock.
     */
    private static long nanos(String body) {
        long least = Long.MAX_VALUE;
        for (int round = 0; round < 6; round++) {
            long start = System.nanoTime();
            int scans = 0;
            long elapsed;
            do {
                try {
                    ReferenceForm.of(body, SCOPE, OFFENDER);
                } catch (SurfaceException malformed) {
                    assertThat(malformed.code()).isEqualTo(RefusalCode.REFERENCE_MALFORMED);
                }
                scans++;
                elapsed = System.nanoTime() - start;
            } while (elapsed < 50_000_000L);
            if (round > 0) {
                least = Math.min(least, elapsed / scans);
            }
        }
        return least;
    }

    private static BodyReferences scan(String body) {
        return ReferenceForm.of(body, SCOPE, OFFENDER);
    }

    private static List<String> targets(String body) {
        return scan(body).addresses().stream().map(ProseReference::target).toList();
    }

    /** That {@code body} is refused with REFERENCE_MALFORMED at {@code line} and {@code column}, of {@code kind}. */
    private static void malformed(String body, int line, int column, String kind) {
        assertThatThrownBy(() -> scan(body)).as(body)
            .isInstanceOfSatisfying(SurfaceException.class, refused -> {
                assertThat(refused.code()).isEqualTo(RefusalCode.REFERENCE_MALFORMED);
                assertThat(refused.offenders()).containsExactly(OFFENDER);
                assertThat(refused.position()).as("the position of " + body).hasValueSatisfying(position -> {
                    assertThat(position.kind()).isEqualTo(kind);
                    assertThat(position.line()).isEqualTo(Integer.toString(line));
                    assertThat(position.column()).isEqualTo(Integer.toString(column));
                });
            });
    }
}
