/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.AttachmentKind;
import ai.kumbuka.documents.domain.AttachmentObject;
import ai.kumbuka.documents.domain.AttachmentUpload;
import ai.kumbuka.documents.domain.BodyReferences;
import ai.kumbuka.documents.surface.AttachmentViolation;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The form of the calls on the attachment store: the headers of an upload,
 * its body, the path its answer names -- held against the grammar of a section
 * body, so that a section that names it is taken --, and the path of a
 * delivery. The expected values are written here from the order of the
 * attachment store and RFC 6266, not taken from the class.
 */
class AttachmentFormTest {

    private static final String SCOPE = "probe-documents";
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final byte[] PNG = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    @Test
    void a_media_type_is_taken_once_in_its_form_its_type_in_lower_case() {
        assertThat(AttachmentForm.contentType(List.of("image/PNG"))).isEqualTo("image/png");
        assertThat(AttachmentForm.contentType(List.of("text/plain; charset=utf-8"))).isEqualTo("text/plain; "
            + "charset=utf-8");
        assertThat(AttachmentForm.contentType(List.of("text/plain;charset=\"utf-8\""))).isEqualTo("text/plain;"
            + "charset=\"utf-8\"");
        assertThat(AttachmentForm.essence("Text/Plain; charset=utf-8")).isEqualTo("text/plain");
        assertThat(AttachmentForm.contentType(List.of("text/plain; title=\"a \\\"b\\\" c\"")))
            .as("a parameter with quoted-pairs, kept as sent").isEqualTo("text/plain; title=\"a \\\"b\\\" c\"");

        for (List<String> refused : List.of(List.<String>of(), List.of("image/png", "image/png"), List.of("image"),
                List.of("image/"), List.of("/png"), List.of("image/png;"), List.of("image/png; charset"),
                List.of("image/png; a=\"b\u0001\""), List.of("image png"), List.of("image/png/x"),
                List.of("text/" + "x".repeat(251)))) {
            refused(() -> AttachmentForm.contentType(refused), AttachmentViolation.CONTENT_TYPE);
        }
    }

    @Test
    void a_file_name_is_one_segment_of_1_to_255_characters_without_slash_backslash_or_control_character() {
        assertThat(AttachmentForm.fileName(List.of())).isEmpty();
        assertThat(AttachmentForm.fileName(List.of("attachment"))).isEmpty();
        assertThat(AttachmentForm.fileName(List.of("attachment; filename=\"plan v2.png\""))).contains("plan v2.png");
        assertThat(AttachmentForm.fileName(List.of("Attachment; FILENAME=plan.png"))).contains("plan.png");
        assertThat(AttachmentForm.fileName(List.of("attachment; filename=\"" + "n".repeat(255) + "\"")))
            .contains("n".repeat(255));
        String utf8 = new String("résumé.pdf".getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
        assertThat(AttachmentForm.fileName(List.of("attachment; filename=\"" + utf8 + "\"")))
            .as("the bytes of UTF-8, as the HTTP layer hands them on").contains("résumé.pdf");
        String euro = new String("€uro.pdf".getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1);
        assertThat(AttachmentForm.fileName(List.of("attachment; filename=\"" + euro + "\"")))
            .as("a byte of UTF-8 in the range of the C1 controls of ISO-8859-1").contains("€uro.pdf");
        assertThat(AttachmentForm.fileName(List.of("attachment ;filename = \"a.png\" "))).contains("a.png");

        assertThat(AttachmentForm.fileName(List.of("attachment; filename=\"a\\b\""))).as("a quoted-pair of b")
            .contains("ab");
        assertThat(AttachmentForm.fileName(List.of("attachment; filename=\"say \\\"hi\\\".txt\"")))
            .as("an escaped quote, decoded").contains("say \"hi\".txt");
        refused(() -> AttachmentForm.fileName(List.of("attachment; filename=\"tab\\\there.txt\"")),
            AttachmentViolation.FILE_NAME);

        for (String refused : List.of("../x", "a/b", "a\\\\b", "a\\/b", "a\u0000b", "n".repeat(256), "")) {
            refused(() -> AttachmentForm.fileName(List.of("attachment; filename=\"" + refused + "\"")),
                AttachmentViolation.FILE_NAME);
        }
        for (String refused : List.of("inline; filename=\"a.png\"", "attachment; filename*=UTF-8''a.png",
                "attachments; filename=\"a.png\"", "attachment; filename=\"a.png", "attachment filename=a.png",
                "attachment; filename=\"a.png\"; size=3", "attachment; filename=", "form-data; name=\"a\"",
                "attachment; filename=\"a\\\u0001b\"", "attachment; filename=\"ab\\\"")) {
            refused(() -> AttachmentForm.fileName(List.of(refused)), AttachmentViolation.FILE_NAME);
        }
        refused(() -> AttachmentForm.fileName(List.of("attachment", "attachment")), AttachmentViolation.FILE_NAME);
        assertThat(AttachmentForm.isFileName("a\u0000b")).as("U+0000").isFalse();
        assertThat(AttachmentForm.isFileName("a\u007Fb")).as("DEL").isFalse();
    }

    @Test
    void the_body_is_refused_oversized_empty_or_without_the_signature_of_its_declared_format() {
        Path file = Path.of("spooled.part");

        refused(() -> AttachmentForm.upload(new AttachmentForm.Spooled(file, 26_214_400, DIGEST, PNG, true),
            "image/png", Optional.empty()), AttachmentViolation.OVERSIZE);
        refused(() -> AttachmentForm.upload(new AttachmentForm.Spooled(file, 0, DIGEST, new byte[0], false),
            "image/png", Optional.empty()), AttachmentViolation.EMPTY);
        refused(() -> AttachmentForm.upload(new AttachmentForm.Spooled(file, 8, DIGEST, "%PDF-1.7".getBytes(
            StandardCharsets.US_ASCII), false), "image/png", Optional.empty()), AttachmentViolation.SIGNATURE);

        AttachmentUpload image = AttachmentForm.upload(new AttachmentForm.Spooled(file, 8, DIGEST, PNG, false),
            "image/png", Optional.of("a.png"));
        assertThat(image).isEqualTo(new AttachmentUpload(AttachmentKind.IMAGE, DIGEST, 8, "image/png",
            Optional.of("a.png"), file));
        assertThat(AttachmentForm.upload(new AttachmentForm.Spooled(file, 8, DIGEST, PNG, false), "image/svg+xml",
            Optional.empty()).kind()).isEqualTo(AttachmentKind.FILE);
        assertThat(AttachmentUpload.MAXIMUM).as("25 MiB (REA-0001 A4)").isEqualTo(26_214_400);
    }

    @Test
    void the_path_of_an_object_carries_its_file_name_where_a_section_body_takes_it_unchanged() {
        String bare = "/attachments/probe-documents/image/" + DIGEST;

        assertThat(AttachmentForm.path(SCOPE, AttachmentKind.IMAGE, DIGEST, Optional.empty())).isEqualTo(bare);
        assertThat(AttachmentForm.path(SCOPE, AttachmentKind.IMAGE, DIGEST, Optional.of("Plan_v2-final.png")))
            .isEqualTo(bare + "/Plan_v2-final.png");
        for (String outside : List.of("plan v2.png", "résumé.png", "a%20b.png", "a+b.png", "trailing.", "(a).png")) {
            assertThat(AttachmentForm.path(SCOPE, AttachmentKind.IMAGE, DIGEST, Optional.of(outside)))
                .as(outside).isEqualTo(bare);
        }

        for (String path : List.of(bare, bare + "/Plan_v2-final.png",
                AttachmentForm.path(SCOPE, AttachmentKind.FILE, DIGEST, Optional.of("report.pdf")))) {
            BodyReferences taken = ReferenceForm.of("See ![plan](" + path + ") and " + path + ".", SCOPE, "body");
            assertThat(taken.attachments()).as("a section of the scope that names " + path + " is taken")
                .containsExactly(new AttachmentObject(path.contains("/image/") ? "image" : "file", DIGEST));
            assertThat(taken.attachments().iterator().next().sha256()).isEqualTo(DIGEST);
        }
    }

    @Test
    void the_path_of_a_delivery_is_parsed_and_its_parts_refused_where_outside_their_form() {
        assertThat(AttachmentForm.delivery("probe-documents/image/" + DIGEST)).contains(new AttachmentForm.Delivery(
            SCOPE, AttachmentKind.IMAGE, DIGEST, Optional.empty()));
        assertThat(AttachmentForm.delivery("probe-documents/file/" + DIGEST + "/r%C3%A9sum%C3%A9.pdf")).contains(
            new AttachmentForm.Delivery(SCOPE, AttachmentKind.FILE, DIGEST, Optional.of("résumé.pdf")));

        assertThat(AttachmentForm.delivery("probe-documents/image")).as("two segments: no route").isEmpty();
        assertThat(AttachmentForm.delivery("probe-documents/image/" + DIGEST + "/a/b")).as("five segments").isEmpty();
        malformed("probe-documents/export/" + DIGEST, "kind");
        malformed("probe-documents/images/" + DIGEST, "kind");
        malformed("probe-documents/image/" + DIGEST.toUpperCase(java.util.Locale.ROOT), "sha256");
        malformed("probe-documents/image/" + DIGEST.substring(1), "sha256");
        malformed("probe-documents/image/" + DIGEST + "/", "file_name");
        malformed("probe-documents/image/" + DIGEST + "/a%2Fb", "file_name");
        malformed("probe-documents/image/" + DIGEST + "/a%00b", "file_name");
        malformed("probe-documents/image/" + DIGEST + "/a%ZZ", "file_name");
        malformed("Probe/image/" + DIGEST, "scope");
    }

    private static void refused(ThrowingCallable call, AttachmentViolation violation) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SurfaceException.class, refusal -> {
            assertThat(refusal.code()).isEqualTo(violation.code());
            assertThat(refusal.attachment()).contains(violation);
        });
    }

    private static void malformed(String path, String part) {
        assertThatThrownBy(() -> AttachmentForm.delivery(path)).as(path)
            .isInstanceOfSatisfying(SurfaceException.class, refusal -> {
                assertThat(refusal.code()).isEqualTo(RefusalCode.ADDRESS_MALFORMED);
                assertThat(refusal.offenders()).containsExactly(part);
            });
    }
}
