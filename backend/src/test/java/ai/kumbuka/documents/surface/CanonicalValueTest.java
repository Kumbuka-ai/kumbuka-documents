/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The canonical form of a value (DEC-0060 C6) beside the table of
 * {@code adapter.payload.CanonicalFormTableTest}: that no production path
 * calls it, read off the sources of the service, and what it refuses. The
 * canonical form belongs to the later checksum of the audit line; an answer
 * and the export carry the answer form.
 */
class CanonicalValueTest {

    private static final Path SOURCES = Path.of("src/main/java");
    private static final String NAME = "CanonicalValue";

    @Test
    void no_production_class_but_its_own_names_the_canonical_form() throws IOException {
        List<Path> naming;
        try (Stream<Path> files = Files.walk(SOURCES)) {
            naming = files.filter(file -> file.toString().endsWith(".java"))
                .filter(file -> !file.getFileName().toString().equals(NAME + ".java"))
                .filter(file -> read(file).contains(NAME)).toList();
        }
        assertThat(naming).as("the production classes that name " + NAME).isEmpty();
        assertThat(read(SOURCES.resolve("ai/kumbuka/documents/surface/" + NAME + ".java")))
            .as("the scan reads the tree the class lives in").contains("public final class " + NAME);
    }

    @Test
    void a_field_that_is_not_many_takes_one_element_and_a_type_outside_the_catalogue_none() {
        assertThatThrownBy(() -> CanonicalValue.of("text", false, List.of("a", "b")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CanonicalValue.of("record", false, List.of("{}")))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(new String(CanonicalValue.of("text", true, List.of()), StandardCharsets.UTF_8)).isEqualTo("[]");
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException unreadable) {
            throw new IllegalStateException(unreadable);
        }
    }

    @Test
    void a_text_escapes_the_controls_as_json_stringify_does_and_leaves_the_rest_as_it_stands() {
        String text = "\b\t\n\f\r\u0001\u001f\u007f/\u00e9\"\\";
        assertThat(new String(CanonicalValue.of("text", false, List.of(text)), StandardCharsets.UTF_8))
            .as("the five short escapes, other C0 controls as \\u00xx in lower-case hex, U+007F, the solidus and "
                + "non-ASCII unescaped (RFC 8785, section 3.2.2.2)")
            .isEqualTo("\"\\b\\t\\n\\f\\r\\u0001\\u001f\u007f/\u00e9\\\"\\\\\"");
    }
}
