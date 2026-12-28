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
import ai.kumbuka.documents.repository.FieldValueRepository;
import ai.kumbuka.documents.repository.SchemaRepository;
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
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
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
 * technical identities, the number of the order or the derived indexes. A
 * document or a section of exactly 10000 tags is written, one of 10001 ends
 * its unit as {@code OVERSIZE}, the tags read cut at 10001 rows; and a page
 * whose sections carry more than 10000 tags together is read section by
 * section and written as the same tree, byte for byte.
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
    private final SchemaRepository schemas = mock(SchemaRepository.class);
    private final FieldValueRepository valueRows = mock(FieldValueRepository.class);
    private final ExportRun run = new ExportRun(mock(ExportJobRepository.class), documents, sections, tags,
        machineFields, mock(AttachmentRepository.class), CommunityFieldValues.of(schemas, valueRows), tenants);

    @Test
    void a_unit_carries_the_schema_version_and_the_values_of_the_document_a_number_as_its_exact_decimal() {
        UUID folder = UUID.fromString("00000000-0000-4000-8000-0000000000f1");
        SchemaVersion version = new SchemaVersion(UUID.fromString("00000000-0000-4000-8000-0000000000f2"), SCOPE_ID,
            folder, 2, 1, LAID);
        FieldDeclaration amountField = new FieldDeclaration("amount", "number", false, false, Optional.empty(),
            FieldDeclaration.CALLER, List.of(), List.of(), Optional.empty(), false, false);
        FieldDeclaration labelsField = new FieldDeclaration("labels", "text", true, false, Optional.empty(),
            FieldDeclaration.CALLER, List.of(), List.of(), Optional.empty(), false, false);
        FieldDeclaration spanField = new FieldDeclaration("span", "duration", false, false, Optional.empty(),
            FieldDeclaration.CALLER, List.of(), List.of(), Optional.empty(), false, false);
        FieldDefinition amount = new FieldDefinition(UUID.randomUUID(), SCOPE_ID, folder, amountField, 1);
        FieldDefinition labels = new FieldDefinition(UUID.randomUUID(), SCOPE_ID, folder, labelsField, 1);
        FieldDefinition span = new FieldDefinition(UUID.randomUUID(), SCOPE_ID, folder, spanField, 1);
        when(schemas.version(SCOPE_ID, version.id())).thenReturn(Optional.of(version));
        when(schemas.members(SCOPE_ID, version.id())).thenReturn(List.of(
            new SchemaVersionField(UUID.randomUUID(), version, amount, 0, amountField),
            new SchemaVersionField(UUID.randomUUID(), version, labels, 1, labelsField),
            new SchemaVersionField(UUID.randomUUID(), version, span, 2, spanField)));
        when(schemas.definitionsOf(SCOPE_ID, version.id())).thenReturn(List.of(amount, labels, span));
        Document document = new Document(HEAD.id(), SCOPE_ID, new DocumentDraft("reports", "q4", "Q4", "p", "en"),
            new Stamp("probe-writer", LAID), Optional.of(version.id()));
        when(valueRows.ofDocument(SCOPE_ID, document.id())).thenReturn(List.of(
            new StoredValue(UUID.randomUUID(), amount.id(), List.of("0.123456789012345678901234567890")),
            new StoredValue(UUID.randomUUID(), labels.id(), List.of("b", "a")),
            new StoredValue(UUID.randomUUID(), span.id(), List.of("5400000"))));
        when(sections.pageOfDocument(SCOPE_ID, document.id(), 0, ExportRun.SECTION_PAGE)).thenReturn(List.of());

        assertThat(written(document).text()).isEqualTo("{\"address\":\"documents://probe/reports/q4\","
            + "\"conflict_token\":\"2026-12-24T08:00:00.123456Z\",\"fields\":{\"contributor\":\"probe-writer\","
            + "\"created_at\":\"2026-12-24T08:00:00.123456Z\",\"creator\":\"probe-writer\",\"existence\":\"live\","
            + "\"language\":\"en\",\"purpose\":\"p\",\"schema_version\":2,\"tags\":[],\"title\":\"Q4\","
            + "\"updated_at\":\"2026-12-24T08:00:00.123456Z\",\"values\":{\"amount\":"
            + "\"0.123456789012345678901234567890\",\"labels\":[\"b\",\"a\"],\"span\":\"PT1H30M\"},"
            + "\"version\":1},\"sections\":[]}");
    }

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
        when(tags.ofDocumentUpTo(SCOPE_ID, document.id(), 10_001)).thenReturn(List.of("zeta", "alpha"));
        when(tags.ofSectionsUpTo(SCOPE_ID, List.of(intro.id(), after.id()), 10_001)).thenReturn(Map.of(intro.id(),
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
            + "\"title\":\"Notes  \",\"updated_at\":\"2026-12-24T08:00:00.123456Z\",\"values\":{},"
            + "\"version\":1},\"sections\":["
            + "{\"address\":\"documents://probe/default/notes/intro\",\"conflict_token\":\"2026-12-24T08:05:00Z\","
            + "\"fields\":{\"availability\":\"active\",\"body\":\"Line one\\r\\nLine two  \\r\\n\",\"contributor\":"
            + "\"probe-second\",\"created_at\":\"2026-12-24T08:05:00Z\",\"creator\":\"probe-second\",\"derived\":"
            + "{\"tag_suggestions\":{\"provenance\":{\"input_version\":1,\"model\":\"model-b\",\"node\":\"node-1\","
            + "\"witnessed\":false,\"written_at\":\"2026-12-24T08:11:00Z\",\"written_by\":\"probe-agent\"},"
            + "\"value\":[\"alpha\"]}},\"existence\":\"live\",\"language_effective\":\"en\",\"protected\":false,"
            + "\"slug\":\"intro\",\"tags\":[\"beta\"],\"title\":\"Intro \",\"updated_at\":\"2026-12-24T08:05:00Z\","
            + "\"values\":{},\"version\":1}},{\"address\":\"documents://probe/default/notes/after\",\"conflict_token\":"
            + "\"2026-12-24T08:06:00Z\",\"fields\":{\"availability\":\"active\",\"body\":\"\u00e9 vs e\u0301\","
            + "\"contributor\":\"probe-writer\",\"created_at\":\"2026-12-24T08:06:00Z\",\"creator\":\"probe-writer\","
            + "\"existence\":\"live\",\"language_effective\":\"en\",\"protected\":false,\"slug\":\"after\",\"tags\":[],"
            + "\"title\":\"After\",\"updated_at\":\"2026-12-24T08:06:00Z\",\"values\":{},\"version\":1}}]}");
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
            + "\"values\":{},\"version\":1},\"sections\":[]}");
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

    @Test
    void a_document_of_exactly_ten_thousand_tags_is_written_and_one_of_ten_thousand_and_one_is_oversize() {
        Document document = document("tagged");
        when(sections.pageOfDocument(SCOPE_ID, document.id(), 0, ExportRun.SECTION_PAGE)).thenReturn(List.of());
        when(tags.ofDocumentUpTo(SCOPE_ID, document.id(), 10_001)).thenReturn(tokens("t", 10_000));

        assertThat(written(document).text()).contains("\"tags\":" + array(tokens("t", 10_000)) + ",\"title\"");

        when(tags.ofDocumentUpTo(SCOPE_ID, document.id(), 10_001)).thenReturn(tokens("t", 10_001));
        Attempt over = attempted(document);
        assertThat(over.outcome()).isEqualTo(ExportRun.UnitOutcome.OVERSIZE);
        assertThat(over.opened()).as("no entry opened").isEmpty();
    }

    @Test
    void a_section_of_exactly_ten_thousand_tags_is_written_and_one_of_ten_thousand_and_one_is_oversize() {
        Document document = document("tagged");
        Section only = new Section(new UUID(0xE0, 1), document, "s1", 1, "T1", "B1", new Stamp("probe-writer", LAID));
        when(sections.pageOfDocument(SCOPE_ID, document.id(), 0, ExportRun.SECTION_PAGE)).thenReturn(List.of(only));
        when(tags.ofSectionsUpTo(SCOPE_ID, List.of(only.id()), 10_001))
            .thenReturn(Map.of(only.id(), tokens("t", 10_000)));

        assertThat(written(document).text())
            .contains("\"slug\":\"s1\",\"tags\":" + array(tokens("t", 10_000)) + ",\"title\"");
        verify(tags, never()).ofSectionUpTo(any(), any(), anyInt());

        when(tags.ofSectionsUpTo(SCOPE_ID, List.of(only.id()), 10_001))
            .thenReturn(Map.of(only.id(), tokens("t", 10_001)));
        when(tags.ofSectionUpTo(SCOPE_ID, only.id(), 10_001)).thenReturn(tokens("t", 10_001));
        assertThat(attempted(document).outcome()).isEqualTo(ExportRun.UnitOutcome.OVERSIZE);
    }

    @Test
    void a_page_whose_sections_carry_more_than_ten_thousand_tags_together_is_read_section_by_section_as_one_tree() {
        Document document = document("many");
        List<Section> outline = new ArrayList<>();
        List<String> prefixes = List.of("a", "b", "c");
        for (int n = 1; n <= 3; n++) {
            outline.add(new Section(new UUID(0xE0, n), document, "s" + n, n, "T" + n, "B" + n,
                new Stamp("probe-writer", LAID)));
        }
        List<UUID> ids = outline.stream().map(Section::id).toList();
        when(sections.pageOfDocument(SCOPE_ID, document.id(), 0, ExportRun.SECTION_PAGE)).thenReturn(outline);
        when(tags.ofSectionsUpTo(SCOPE_ID, ids, 10_001)).thenReturn(Map.of(ids.get(0), tokens("a", 4_000),
            ids.get(1), tokens("b", 4_000), ids.get(2), tokens("c", 2_001)));
        for (int n = 0; n < 3; n++) {
            when(tags.ofSectionUpTo(SCOPE_ID, ids.get(n), 10_001)).thenReturn(tokens(prefixes.get(n), 4_000));
        }

        String text = written(document).text();

        StringBuilder expected = new StringBuilder("{\"address\":\"documents://probe/default/many\","
            + "\"conflict_token\":\"2026-12-24T08:00:00.123456Z\",\"fields\":{\"contributor\":\"probe-writer\","
            + "\"created_at\":\"2026-12-24T08:00:00.123456Z\",\"creator\":\"probe-writer\",\"existence\":\"live\","
            + "\"language\":\"en\",\"purpose\":\"p\",\"tags\":[],\"title\":\"T\",\"updated_at\":"
            + "\"2026-12-24T08:00:00.123456Z\",\"values\":{},\"version\":1},\"sections\":[");
        for (int n = 1; n <= 3; n++) {
            expected.append(n == 1 ? "" : ",").append("{\"address\":\"documents://probe/default/many/s").append(n)
                .append("\",\"conflict_token\":\"2026-12-24T08:00:00.123456Z\",\"fields\":{\"availability\":"
                    + "\"active\",\"body\":\"B").append(n).append("\",\"contributor\":\"probe-writer\","
                    + "\"created_at\":\"2026-12-24T08:00:00.123456Z\",\"creator\":\"probe-writer\",\"existence\":"
                    + "\"live\",\"language_effective\":\"en\",\"protected\":false,\"slug\":\"s").append(n)
                .append("\",\"tags\":").append(array(tokens(prefixes.get(n - 1), 4_000))).append(",\"title\":\"T")
                .append(n).append("\",\"updated_at\":\"2026-12-24T08:00:00.123456Z\",\"values\":{},\"version\":1}}");
        }
        expected.append("]}");
        assertThat(text).isEqualTo(expected.toString());
        for (UUID id : ids) {
            verify(tags).ofSectionUpTo(SCOPE_ID, id, 10_001);
        }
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
        when(tags.ofSectionsUpTo(any(), anyList(), anyInt())).thenReturn(Map.of());
        when(machineFields.ofSectionsIn(any(), anyList())).thenReturn(List.of());

        Written unit = written(document);

        StringBuilder expected = new StringBuilder("{\"address\":\"documents://probe/default/long\","
            + "\"conflict_token\":\"2026-12-24T08:00:00.123456Z\",\"fields\":{\"contributor\":\"probe-writer\","
            + "\"created_at\":\"2026-12-24T08:00:00.123456Z\",\"creator\":\"probe-writer\",\"existence\":\"live\","
            + "\"language\":\"en\",\"purpose\":\"p\",\"tags\":[],\"title\":\"Long\",\"updated_at\":"
            + "\"2026-12-24T08:00:00.123456Z\",\"values\":{},\"version\":1},\"sections\":[");
        for (int n = 1; n <= count; n++) {
            expected.append(n == 1 ? "" : ",").append("{\"address\":\"documents://probe/default/long/s").append(n)
                .append("\",\"conflict_token\":\"2026-12-24T08:00:00.123456Z\",\"fields\":{\"availability\":"
                    + "\"active\",\"body\":\"B").append(n).append("\",\"contributor\":\"probe-writer\","
                    + "\"created_at\":\"2026-12-24T08:00:00.123456Z\",\"creator\":\"probe-writer\",\"existence\":"
                    + "\"live\",\"language_effective\":\"en\",\"protected\":false,\"slug\":\"s").append(n)
                .append("\",\"tags\":[],\"title\":\"T").append(n).append("\",\"updated_at\":"
                    + "\"2026-12-24T08:00:00.123456Z\",\"values\":{},\"version\":1}}");
        }
        expected.append("]}");
        assertThat(unit.text()).isEqualTo(expected.toString());
        assertThat(unit.writer().bytes()).isEqualTo(unit.bytes().length);
    }

    /** A document of the scope without tags or sections of its own, titled {@code T}. */
    private static Document document(String slug) {
        return new Document(UUID.fromString("00000000-0000-4000-8000-0000000000d4"), SCOPE_ID,
            new DocumentDraft("default", slug, "T", "p", "en"), new Stamp("probe-writer", LAID));
    }

    /** {@code count} tokens {@code <prefix>00000} upwards, in the order of their bytes. */
    private static List<String> tokens(String prefix, int count) {
        List<String> tokens = new ArrayList<>();
        for (int n = 0; n < count; n++) {
            tokens.add(prefix + String.format("%05d", n));
        }
        return tokens;
    }

    /** {@code tokens} as a JSON array of strings, in their order. */
    private static String array(List<String> tokens) {
        return tokens.stream().map(token -> "\"" + token + "\"").collect(Collectors.joining(",", "[", "]"));
    }

    /** What became of a unit and the entries it opened. */
    private record Attempt(ExportRun.UnitOutcome outcome, List<String> opened) {
    }

    /** Reads the unit of {@code document} through the run into a writer of the archive, whatever its outcome. */
    private Attempt attempted(Document document) {
        when(tenants.current()).thenReturn(TENANT);
        when(documents.shareById(SCOPE_ID, HEAD.id())).thenReturn(Optional.of(document));
        List<String> opened = new ArrayList<>();
        CanonicalUnit writer = new CanonicalUnit(new CanonicalUnit.Entries() {
            @Override
            public OutputStream open(String entry) {
                opened.add(entry);
                return OutputStream.nullOutputStream();
            }

            @Override
            public void close() {
                opened.add("closed");
            }
        }, Long.MAX_VALUE, () -> false);
        ExportJobView job = new ExportJobView(UUID.randomUUID(), SCOPE_ID, "running", Optional.empty(), "probe-writer",
            LAID, Optional.of(LAID), Optional.empty(), Optional.empty(), Optional.empty());
        try {
            return new Attempt(run.unit(TENANT, job, HEAD, PREFIX, writer), opened);
        } catch (IOException unwritten) {
            throw new IllegalStateException(unwritten);
        }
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
