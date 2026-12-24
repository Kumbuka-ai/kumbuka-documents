/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.ExportUnit;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The archive of an export (REA-0001 S13) as it is written, against
 * expectations written here: a part closes once the bytes of its units before
 * compression reach the threshold, which the test sets small, and a unit is
 * never split; each entry holds the canonical bytes of its unit; a part names
 * its size and its SHA-256, each unit its address, its entry and the SHA-256
 * of its bytes, all computed here over the bytes the test reads back; and the
 * manifest is the literal written by hand, with no sum and no number in it.
 */
class ExportArchiveTest {

    private static final Instant BEGUN = Instant.parse("2026-12-24T10:00:00Z");

    @Test
    void a_part_closes_once_its_units_reach_the_threshold_and_never_splits_a_unit() throws IOException {
        ExportArchive archive = new ExportArchive(20, BEGUN);
        List<ExportArchive.Part> parts = new ArrayList<>();
        try {
            assertThat(archive.add(unit("a", "aaaa"))).as("12 bytes, below 20").isEmpty();
            archive.add(unit("b", "bbbb")).ifPresent(parts::add);
            assertThat(parts).as("24 bytes reach 20: the part closes with its second unit").hasSize(1);
            assertThat(archive.add(unit("c", "c".repeat(40)))).as("one unit of 48 bytes, above 20, is a part of its own")
                .isPresent().get().satisfies(parts::add);
            archive.add(unit("d", "dddd")).ifPresent(parts::add);
            archive.finish().ifPresent(parts::add);

            assertThat(parts).extracting(ExportArchive.Part::name)
                .containsExactly("part-1.zip", "part-2.zip", "part-3.zip");
            assertThat(parts.get(0).units()).extracting(ExportArchive.Unit::entry)
                .containsExactly("default/a.json", "default/b.json");
            assertThat(parts.get(1).units()).extracting(ExportArchive.Unit::entry).containsExactly("default/c.json");
            assertThat(parts.get(2).units()).extracting(ExportArchive.Unit::entry).containsExactly("default/d.json");
            for (ExportArchive.Part part : parts) {
                byte[] bytes = Files.readAllBytes(part.file());
                assertThat(part.size()).isEqualTo(bytes.length);
                assertThat(part.sha256()).isEqualTo(sha256(bytes));
            }
            Map<String, String> entries = entries(parts.get(0).file());
            assertThat(entries).containsExactly(Map.entry("default/a.json", "{\"n\":\"aaaa\"}"),
                Map.entry("default/b.json", "{\"n\":\"bbbb\"}"));
            assertThat(parts.get(0).units()).containsExactly(
                new ExportArchive.Unit("documents://probe/default/a", "default/a.json",
                    sha256("{\"n\":\"aaaa\"}".getBytes(StandardCharsets.UTF_8))),
                new ExportArchive.Unit("documents://probe/default/b", "default/b.json",
                    sha256("{\"n\":\"bbbb\"}".getBytes(StandardCharsets.UTF_8))));
            try (ZipFile zip = new ZipFile(parts.get(0).file().toFile())) {
                ZipEntry first = zip.getEntry("default/a.json");
                assertThat(first.getLastModifiedTime().toInstant()).as("every entry carries the time the archive was begun")
                    .isEqualTo(BEGUN);
            }
        } finally {
            archive.discard();
            for (ExportArchive.Part part : parts) {
                Files.deleteIfExists(part.file());
            }
        }
    }

    @Test
    void the_file_of_a_part_still_open_is_deleted_by_discard_and_an_archive_without_a_unit_has_no_part()
            throws IOException {
        ExportArchive empty = new ExportArchive(ExportArchive.PART_MAXIMUM, BEGUN);
        assertThat(empty.finish()).isEmpty();
        assertThat(ExportArchive.PART_MAXIMUM).as("64 MiB").isEqualTo(67_108_864L);

        ExportArchive archive = new ExportArchive(1_000, BEGUN);
        List<Path> before = temporaryParts();
        assertThat(archive.add(unit("open", "x"))).isEmpty();
        List<Path> during = temporaryParts();
        during.removeAll(before);
        assertThat(during).as("the open part lies in a temporary file").hasSize(1);

        archive.discard();

        assertThat(Files.exists(during.get(0))).as("discard deletes the file of the open part").isFalse();
        assertThat(archive.finish()).as("and no part is open afterwards").isEmpty();
    }

    @Test
    void the_manifest_is_canonical_json_with_the_parts_and_their_units_and_no_count() {
        UUID job = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff");
        ExportArchive.Part part = new ExportArchive.Part("part-1.zip", Path.of("unused"), 321,
            "1111111111111111111111111111111111111111111111111111111111111111", List.of(
                new ExportArchive.Unit("documents://probe/default/a", "default/a.json",
                    "2222222222222222222222222222222222222222222222222222222222222222")));

        byte[] manifest = ExportArchive.manifest("probe", job, Optional.of("existence eq 'trashed'"), true,
            Instant.parse("2026-12-24T09:00:00.5Z"), Instant.parse("2026-12-24T09:30:00Z"), List.of(part));
        byte[] empty = ExportArchive.manifest("probe", job, Optional.empty(), false,
            Instant.parse("2026-12-24T09:00:00Z"), Instant.parse("2026-12-24T09:00:01Z"), List.of());

        assertThat(new String(manifest, StandardCharsets.UTF_8)).isEqualTo("{\"created_at\":"
            + "\"2026-12-24T09:00:00.500Z\",\"filter\":\"existence eq 'trashed'\",\"finished_at\":"
            + "\"2026-12-24T09:30:00Z\",\"format\":\"kumbuka-documents-export/1\",\"job\":"
            + "\"0b1c2d3e-4f50-4617-8899-aabbccddeeff\",\"parts\":[{\"name\":\"part-1.zip\",\"sha256\":"
            + "\"1111111111111111111111111111111111111111111111111111111111111111\",\"size\":321,\"units\":["
            + "{\"address\":\"documents://probe/default/a\",\"entry\":\"default/a.json\",\"sha256\":"
            + "\"2222222222222222222222222222222222222222222222222222222222222222\"}]}],\"scope\":\"probe\","
            + "\"trash_included\":true}");
        assertThat(new String(empty, StandardCharsets.UTF_8)).isEqualTo("{\"created_at\":\"2026-12-24T09:00:00Z\","
            + "\"finished_at\":\"2026-12-24T09:00:01Z\",\"format\":\"kumbuka-documents-export/1\",\"job\":"
            + "\"0b1c2d3e-4f50-4617-8899-aabbccddeeff\",\"parts\":[],\"scope\":\"probe\",\"trash_included\":false}");
        assertThat(ExportArchive.sha256(empty)).isEqualTo(sha256(empty));
    }

    private static ExportUnit unit(String slug, String text) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("n", text);
        return new ExportUnit("documents://probe/default/" + slug, "default/" + slug + ".json", content);
    }

    private static Map<String, String> entries(Path part) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(part.toFile())) {
            for (ZipEntry entry : java.util.Collections.list(zip.entries())) {
                entries.put(entry.getName(), new String(zip.getInputStream(entry).readAllBytes(),
                    StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    private static List<Path> temporaryParts() throws IOException {
        try (var listed = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return new ArrayList<>(listed.filter(path -> path.getFileName().toString().startsWith("kumbuka-export-"))
                .toList());
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("no SHA-256 in this runtime", absent);
        }
    }
}
