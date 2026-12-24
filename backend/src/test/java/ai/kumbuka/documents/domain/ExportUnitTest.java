/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.surface.CanonicalJson;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The unit of an export (REA-0001 S13) in its canonical form (RFC 8785),
 * against a literal written by hand from the order that builds the export:
 * every stored field under the name read uses, the address, the tags and the
 * machine fields with their provenance, the sections in the order of the
 * outline, the texts exactly as stored -- a line end CR LF, white space at the
 * end of a title and a line, a letter with a combining accent beside the same
 * letter precomposed --, a field without a value absent, and nothing of the
 * technical identities, the number of the order or the derived indexes.
 */
class ExportUnitTest {

    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String PREFIX = "documents://probe/";
    private static final Instant LAID = Instant.parse("2026-12-24T08:00:00.123456Z");

    @Test
    void a_unit_is_the_document_and_its_sections_as_stored_in_canonical_form() {
        Document document = new Document(UUID.fromString("00000000-0000-4000-8000-0000000000d1"), SCOPE_ID,
            new DocumentDraft("default", "notes", "Notes  ", "Cafe\u0301 and Caf\u00e9.", "en"),
            new Stamp("probe-writer", LAID));
        Section intro = new Section(UUID.fromString("00000000-0000-4000-8000-0000000000e1"), document, "intro", 1,
            "Intro ", "Line one\r\nLine two  \r\n", new Stamp("probe-second", Instant.parse("2026-12-24T08:05:00Z")));
        Section after = new Section(UUID.fromString("00000000-0000-4000-8000-0000000000e2"), document, "after", 2,
            "After", "\u00e9 vs e\u0301", new Stamp("probe-writer", Instant.parse("2026-12-24T08:06:00Z")));
        MachineField summary = MachineField.of(document, MachineField.SUMMARY, "A summary.", "probe-agent",
            new Derivation(Map.of(MachineField.SUMMARY, Optional.of("A summary.")), "model-a", Optional.empty(), 1),
            Instant.parse("2026-12-24T08:10:00Z"));
        MachineField suggestions = MachineField.of(intro, MachineField.TAG_SUGGESTIONS, List.of("alpha"),
            "probe-agent", new Derivation(Map.of(MachineField.TAG_SUGGESTIONS, Optional.of(List.of("alpha"))),
                "model-b", Optional.of("node-1"), 1), Instant.parse("2026-12-24T08:11:00Z"));

        ExportUnit unit = ExportUnit.of(PREFIX, document, List.of(intro, after), Map.of(document.id(),
            List.of("zeta", "alpha"), intro.id(), List.of("beta")), List.of(suggestions, summary));

        assertThat(unit.address()).isEqualTo("documents://probe/default/notes");
        assertThat(unit.entry()).isEqualTo("default/notes.json");
        assertThat(CanonicalJson.write(unit.content())).isEqualTo("{\"address\":\"documents://probe/default/notes\","
            + "\"conflict_token\":\"2026-12-24T08:00:00.123456Z\",\"fields\":{\"contributor\":\"probe-writer\","
            + "\"created_at\":\"2026-12-24T08:00:00.123456Z\",\"creator\":\"probe-writer\",\"derived\":{\"summary\":"
            + "{\"provenance\":{\"input_version\":1,\"model\":\"model-a\",\"witnessed\":false,\"written_at\":"
            + "\"2026-12-24T08:10:00Z\",\"written_by\":\"probe-agent\"},\"value\":\"A summary.\"}},\"existence\":"
            + "\"live\",\"language\":\"en\",\"purpose\":\"Cafe\u0301 and Caf\u00e9.\",\"tags\":[\"alpha\",\"zeta\"],"
            + "\"title\":\"Notes  \",\"updated_at\":\"2026-12-24T08:00:00.123456Z\",\"version\":1},\"sections\":["
            + "{\"address\":\"documents://probe/default/notes/intro\",\"conflict_token\":\"2026-12-24T08:05:00Z\","
            + "\"fields\":{\"availability\":\"active\",\"body\":\"Line one\\r\\nLine two  \\r\\n\",\"contributor\":"
            + "\"probe-second\",\"created_at\":\"2026-12-24T08:05:00Z\",\"creator\":\"probe-second\",\"derived\":"
            + "{\"tag_suggestions\":{\"provenance\":{\"input_version\":1,\"model\":\"model-b\",\"node\":\"node-1\","
            + "\"witnessed\":false,\"written_at\":\"2026-12-24T08:11:00Z\",\"written_by\":\"probe-agent\"},"
            + "\"value\":[\"alpha\"]}},\"existence\":\"live\",\"language_effective\":\"en\",\"protected\":false,"
            + "\"slug\":\"intro\",\"tags\":[\"beta\"],\"title\":\"Intro \",\"updated_at\":\"2026-12-24T08:05:00Z\","
            + "\"version\":1}},{\"address\":\"documents://probe/default/notes/after\",\"conflict_token\":"
            + "\"2026-12-24T08:06:00Z\",\"fields\":{\"availability\":\"active\",\"body\":\"\u00e9 vs e\u0301\","
            + "\"contributor\":\"probe-writer\",\"created_at\":\"2026-12-24T08:06:00Z\",\"creator\":\"probe-writer\","
            + "\"existence\":\"live\",\"language_effective\":\"en\",\"protected\":false,\"slug\":\"after\",\"tags\":[],"
            + "\"title\":\"After\",\"updated_at\":\"2026-12-24T08:06:00Z\",\"version\":1}}]}");
        assertThat(CanonicalJson.write(unit.content()).getBytes(StandardCharsets.UTF_8))
            .as("the combining accent stays two characters in UTF-8, the precomposed letter one")
            .containsSequence(0x65, 0xCC, 0x81).containsSequence(0xC3, 0xA9);
    }

    @Test
    void a_document_in_the_trash_carries_who_moved_it_there_and_when_and_no_section_carries_an_empty_outline() {
        Document document = new Document(UUID.fromString("00000000-0000-4000-8000-0000000000d2"), SCOPE_ID,
            new DocumentDraft("default", "gone", "Gone", "p", "de"), new Stamp("probe-writer", LAID));
        document.trash(new Stamp("probe-second", Instant.parse("2026-12-24T09:00:00Z")));

        ExportUnit unit = ExportUnit.of(PREFIX, document, List.of(), Map.of(), List.of());

        assertThat(CanonicalJson.write(unit.content())).isEqualTo("{\"address\":\"documents://probe/default/gone\","
            + "\"conflict_token\":\"2026-12-24T09:00:00Z\",\"fields\":{\"contributor\":\"probe-second\","
            + "\"created_at\":\"2026-12-24T08:00:00.123456Z\",\"creator\":\"probe-writer\",\"existence\":\"trashed\","
            + "\"language\":\"de\",\"purpose\":\"p\",\"tags\":[],\"title\":\"Gone\",\"trashed_at\":"
            + "\"2026-12-24T09:00:00Z\",\"trashed_by\":\"probe-second\",\"updated_at\":\"2026-12-24T09:00:00Z\","
            + "\"version\":1},\"sections\":[]}");
    }
}
