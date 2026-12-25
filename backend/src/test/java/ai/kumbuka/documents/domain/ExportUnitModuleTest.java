/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.AttachmentRepository;
import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.ExportJobRepository;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.SectionRepository;
import ai.kumbuka.documents.repository.TagAttachmentRepository;
import ai.kumbuka.documents.surface.CanonicalUnit;
import ai.kumbuka.documents.tenancy.TenantContext;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
class ExportUnitModuleTest {

    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String PREFIX = "documents://probe/";
    private static final Instant LAID = Instant.parse("2026-12-24T08:00:00.123456Z");
    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final ExportHead HEAD = new ExportHead(UUID.fromString("00000000-0000-4000-8000-0000000000d1"),
        "default", "notes", LAID);

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final SectionRepository sections = mock(SectionRepository.class);
    private final TagAttachmentRepository tags = mock(TagAttachmentRepository.class);
    private final MachineFieldRepository machineFields = mock(MachineFieldRepository.class);
    private final TenantContext tenants = mock(TenantContext.class);
    private final ExportRun run = new ExportRun(mock(ExportJobRepository.class), documents, sections, tags,
        machineFields, mock(AttachmentRepository.class), tenants);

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

        when(sections.pageOfDocument(SCOPE_ID, document.id(), 0, ExportRun.SECTION_PAGE))
            .thenReturn(List.of(intro, after));
        when(tags.ofDocuments(SCOPE_ID, List.of(document.id()))).thenReturn(Map.of(document.id(),
            List.of("zeta", "alpha")));
        when(tags.ofSections(SCOPE_ID, List.of(intro.id(), after.id()))).thenReturn(Map.of(intro.id(),
            List.of("beta")));
        when(machineFields.ofDocumentIn(SCOPE_ID, document.id())).thenReturn(List.of(summary));
        when(machineFields.ofSectionsIn(SCOPE_ID, List.of(intro.id(), after.id()))).thenReturn(List.of(suggestions));

        Written unit = written(document);

        assertThat(unit.writer().address()).isEqualTo("documents://probe/default/notes");
        assertThat(unit.entry()).isEqualTo("default/notes.json");
        assertThat(unit.text()).isEqualTo("{\"address\":\"documents://probe/default/notes\","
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
        assertThat(unit.bytes())
            .as("the combining accent stays two characters in UTF-8, the precomposed letter one")
            .containsSequence(0x65, 0xCC, 0x81).containsSequence(0xC3, 0xA9);
    }

    @Test
    void a_document_in_the_trash_carries_who_moved_it_there_and_when_and_no_section_carries_an_empty_outline() {
        Document document = new Document(UUID.fromString("00000000-0000-4000-8000-0000000000d2"), SCOPE_ID,
            new DocumentDraft("default", "gone", "Gone", "p", "de"), new Stamp("probe-writer", LAID));
        document.trash(new Stamp("probe-second", Instant.parse("2026-12-24T09:00:00Z")));

        when(sections.pageOfDocument(SCOPE_ID, document.id(), 0, ExportRun.SECTION_PAGE)).thenReturn(List.of());

        assertThat(written(document).text()).isEqualTo("{\"address\":\"documents://probe/default/gone\","
            + "\"conflict_token\":\"2026-12-24T09:00:00Z\",\"fields\":{\"contributor\":\"probe-second\","
            + "\"created_at\":\"2026-12-24T08:00:00.123456Z\",\"creator\":\"probe-writer\",\"existence\":\"trashed\","
            + "\"language\":\"de\",\"purpose\":\"p\",\"tags\":[],\"title\":\"Gone\",\"trashed_at\":"
            + "\"2026-12-24T09:00:00Z\",\"trashed_by\":\"probe-second\",\"updated_at\":\"2026-12-24T09:00:00Z\","
            + "\"version\":1},\"sections\":[]}");
    }

    @Test
    void a_document_of_more_than_one_page_of_sections_is_written_byte_for_byte_as_one_tree() {
        assertSections(60);
        verify(sections).pageOfDocument(any(), any(), eq(50L), eq(ExportRun.SECTION_PAGE));
    }

    @Test
    void a_document_of_one_section_is_written_byte_for_byte_as_one_tree() {
        assertSections(1);
        verify(sections, never()).pageOfDocument(any(), any(), eq(1L), eq(ExportRun.SECTION_PAGE));
    }

    @Test
    void a_document_of_exactly_one_full_page_of_sections_asks_for_the_next_page_and_finds_it_empty() {
        assertSections(50);
        verify(sections).pageOfDocument(any(), any(), eq(50L), eq(ExportRun.SECTION_PAGE));
    }

    @Test
    void a_document_of_one_section_more_than_a_page_is_written_byte_for_byte_as_one_tree() {
        assertSections(51);
        verify(sections).pageOfDocument(any(), any(), eq(50L), eq(ExportRun.SECTION_PAGE));
    }

    /**
     * Writes a document of {@code count} sections, served in pages of 50 as
     * the store serves them, and compares the unit with the text the test
     * builds itself from the template of one section.
     */
    private void assertSections(int count) {
        Document document = new Document(UUID.fromString("00000000-0000-4000-8000-0000000000d3"), SCOPE_ID,
            new DocumentDraft("default", "long", "Long", "p", "en"), new Stamp("probe-writer", LAID));
        List<Section> outline = new ArrayList<>();
        for (int n = 1; n <= count; n++) {
            outline.add(new Section(new UUID(0xE0, n), document, "s" + n, n, "T" + n, "B" + n,
                new Stamp("probe-writer", LAID)));
        }
        for (int first = 0; first <= count; first += ExportRun.SECTION_PAGE) {
            when(sections.pageOfDocument(SCOPE_ID, document.id(), first, ExportRun.SECTION_PAGE))
                .thenReturn(outline.subList(first, Math.min(count, first + ExportRun.SECTION_PAGE)));
        }
        when(tags.ofSections(any(), anyList())).thenReturn(Map.of());
        when(machineFields.ofSectionsIn(any(), anyList())).thenReturn(List.of());

        Written unit = written(document);

        StringBuilder expected = new StringBuilder("{\"address\":\"documents://probe/default/long\","
            + "\"conflict_token\":\"2026-12-24T08:00:00.123456Z\",\"fields\":{\"contributor\":\"probe-writer\","
            + "\"created_at\":\"2026-12-24T08:00:00.123456Z\",\"creator\":\"probe-writer\",\"existence\":\"live\","
            + "\"language\":\"en\",\"purpose\":\"p\",\"tags\":[],\"title\":\"Long\",\"updated_at\":"
            + "\"2026-12-24T08:00:00.123456Z\",\"version\":1},\"sections\":[");
        for (int n = 1; n <= count; n++) {
            expected.append(n == 1 ? "" : ",").append("{\"address\":\"documents://probe/default/long/s").append(n)
                .append("\",\"conflict_token\":\"2026-12-24T08:00:00.123456Z\",\"fields\":{\"availability\":"
                    + "\"active\",\"body\":\"B").append(n).append("\",\"contributor\":\"probe-writer\","
                    + "\"created_at\":\"2026-12-24T08:00:00.123456Z\",\"creator\":\"probe-writer\",\"existence\":"
                    + "\"live\",\"language_effective\":\"en\",\"protected\":false,\"slug\":\"s").append(n)
                .append("\",\"tags\":[],\"title\":\"T").append(n).append("\",\"updated_at\":"
                    + "\"2026-12-24T08:00:00.123456Z\",\"version\":1}}");
        }
        expected.append("]}");
        assertThat(unit.text()).isEqualTo(expected.toString());
        assertThat(unit.writer().bytes()).isEqualTo(unit.bytes().length);
    }

    /** What a unit wrote: its writer, the entry it opened and its bytes. */
    private record Written(CanonicalUnit writer, String entry, byte[] bytes) {

        String text() {
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    /** The unit of {@code document}, read by the run under its head and written by the writer of the archive. */
    private Written written(Document document) {
        when(tenants.current()).thenReturn(TENANT);
        when(documents.shareById(SCOPE_ID, HEAD.id())).thenReturn(Optional.of(document));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<String> opened = new ArrayList<>();
        CanonicalUnit writer = new CanonicalUnit(new CanonicalUnit.Entries() {
            @Override
            public OutputStream open(String entry) {
                opened.add(entry);
                return out;
            }

            @Override
            public void close() {
                opened.add("closed");
            }
        }, Long.MAX_VALUE, () -> false);
        ExportJobView job = new ExportJobView(UUID.randomUUID(), SCOPE_ID, "running", Optional.empty(), "probe-writer",
            LAID, Optional.of(LAID), Optional.empty(), Optional.empty(), Optional.empty());
        try {
            assertThat(run.unit(TENANT, job, HEAD, PREFIX, writer)).isEqualTo(ExportRun.UnitOutcome.WRITTEN);
        } catch (IOException unwritten) {
            throw new IllegalStateException(unwritten);
        }
        assertThat(opened).as("one entry, opened and closed").hasSize(2).endsWith("closed");
        return new Written(writer, opened.get(0), out.toByteArray());
    }
}
