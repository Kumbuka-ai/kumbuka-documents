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
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The archive of an export (REA-0001 S13) as it is written, against
 * expectations written here: a part closes once the bytes of its units before
 * compression reach the bound, or its units reach their number, both set small
 * here, and a unit is never split; each entry holds the canonical bytes of its
 * unit, written in pieces; a part names its size and its SHA-256, each unit
 * its address, its entry and the SHA-256 of its bytes, all computed here over
 * the bytes the test reads back; a writer stops a unit past its bound; the
 * manifest, written from the directory of the stored parts into a file, is
 * the literal written by hand, with no sum and no number in it; the file of a
 * part and of the manifest is its owner's alone; discard deletes the file of
 * the part still open and the directory, while the files of closed parts and
 * of the manifest are the caller's to delete; the directory takes lines up to
 * exactly its bound, set small here, and not one that passes it by a byte;
 * and a manifest whose deadline passes before its file or before a line, or
 * whose writing fails, is not answered and leaves no file.
 */
class ExportArchiveTest {

    private static final Instant BEGUN = Instant.parse("2026-12-24T10:00:00Z");
    private static final UUID JOB = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff");

    @Test
    void a_part_closes_once_its_units_reach_the_bound_in_bytes_and_never_splits_a_unit() throws IOException {
        ExportArchive archive = new ExportArchive(40, 1_000, ExportArchive.DIRECTORY_MAXIMUM, BEGUN);
        List<ExportArchive.Part> parts = new ArrayList<>();
        try {
            assertThat(write(archive, "a", "aaaa")).as("26 bytes, below 40").isEmpty();
            write(archive, "b", "bbbb").ifPresent(parts::add);
            assertThat(parts).as("52 bytes reach 40: the part closes with its second unit").hasSize(1);
            write(archive, "c", "c".repeat(40)).ifPresent(parts::add);
            assertThat(parts).as("one unit of 62 bytes is a part of its own").hasSize(2);
            write(archive, "d", "dddd").ifPresent(parts::add);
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
                assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(part.file())))
                    .as("the owner's alone").isEqualTo("rw-------");
            }
            assertThat(entries(parts.get(0).file())).containsExactly(
                Map.entry("default/a.json", "{\"n\":\"aaaa\",\"sections\":[]}"),
                Map.entry("default/b.json", "{\"n\":\"bbbb\",\"sections\":[]}"));
            assertThat(parts.get(0).units()).containsExactly(
                new ExportArchive.Unit("documents://probe/default/a", "default/a.json",
                    sha256("{\"n\":\"aaaa\",\"sections\":[]}".getBytes(StandardCharsets.UTF_8))),
                new ExportArchive.Unit("documents://probe/default/b", "default/b.json",
                    sha256("{\"n\":\"bbbb\",\"sections\":[]}".getBytes(StandardCharsets.UTF_8))));
            try (ZipFile zip = new ZipFile(parts.get(0).file().toFile())) {
                assertThat(zip.getEntry("default/a.json").getLastModifiedTime().toInstant())
                    .as("every entry carries the time the archive was begun").isEqualTo(BEGUN);
            }
        } finally {
            archive.discard();
            for (ExportArchive.Part part : parts) {
                Files.deleteIfExists(part.file());
            }
        }
    }

    @Test
    void a_part_closes_once_its_units_reach_their_number() throws IOException {
        ExportArchive archive = new ExportArchive(ExportArchive.PART_MAXIMUM, 2,
            ExportArchive.DIRECTORY_MAXIMUM, BEGUN);
        List<ExportArchive.Part> parts = new ArrayList<>();
        try {
            assertThat(write(archive, "a", "a")).isEmpty();
            write(archive, "b", "b").ifPresent(parts::add);
            write(archive, "c", "c").ifPresent(parts::add);
            archive.finish().ifPresent(parts::add);

            assertThat(parts).extracting(part -> part.units().size()).containsExactly(2, 1);
            assertThat(ExportArchive.PART_UNITS).as("10000 units, from the change list of the review").isEqualTo(10_000);
            assertThat(ExportArchive.PART_MAXIMUM).as("64 MiB").isEqualTo(67_108_864L);
        } finally {
            archive.discard();
            for (ExportArchive.Part part : parts) {
                Files.deleteIfExists(part.file());
            }
        }
    }

    @Test
    void a_unit_of_sections_is_one_canonical_tree_and_a_writer_stops_it_past_its_bound() throws IOException {
        ExportArchive archive = new ExportArchive(ExportArchive.PART_MAXIMUM, 10,
            ExportArchive.DIRECTORY_MAXIMUM, BEGUN);
        List<ExportArchive.Part> parts = new ArrayList<>();
        try {
            CanonicalUnit unit = archive.unit(1_000, () -> false);
            assertThat(unit.begin("documents://probe/default/x", "default/x.json", Map.of("n", "x"))).isTrue();
            assertThat(unit.proceed()).isTrue();
            assertThat(unit.section(Map.of("b", 2, "a", "1"))).isTrue();
            assertThat(unit.section(Map.of("c", List.of()))).isTrue();
            unit.end();
            archive.written(unit);

            CanonicalUnit small = archive.unit(10, () -> false);
            assertThat(small.begin("documents://probe/default/y", "default/y.json", Map.of("n", "y"))).isTrue();
            assertThat(small.section(Map.of("long", "y".repeat(20)))).as("past 10 bytes").isFalse();
            assertThat(small.oversize()).isTrue();
            assertThat(small.proceed()).isFalse();

            CanonicalUnit late = archive.unit(1_000, () -> true);
            assertThat(late.begin("documents://probe/default/z", "default/z.json", Map.of("n", "z"))).isTrue();
            assertThat(late.proceed()).as("the deadline stops it before a page").isFalse();
            assertThat(late.oversize()).isFalse();

            archive.finish().ifPresent(parts::add);
            assertThat(entries(parts.get(0).file()).get("default/x.json"))
                .isEqualTo("{\"n\":\"x\",\"sections\":[{\"a\":\"1\",\"b\":2},{\"c\":[]}]}");
            assertThat(ExportRunner.UNIT_MAXIMUM).as("1 GiB").isEqualTo(1_073_741_824L);
        } finally {
            archive.discard();
            for (ExportArchive.Part part : parts) {
                Files.deleteIfExists(part.file());
            }
        }
    }

    @Test
    void discard_deletes_the_file_of_a_part_still_open_and_the_directory() throws IOException {
        ExportArchive empty = new ExportArchive(ExportArchive.PART_MAXIMUM, 10,
            ExportArchive.DIRECTORY_MAXIMUM, BEGUN);
        assertThat(empty.finish()).isEmpty();

        ExportArchive archive = new ExportArchive(1_000, 10, ExportArchive.DIRECTORY_MAXIMUM, BEGUN);
        List<Path> before = temporaryFiles();
        ExportArchive.Part stored = write(archive, "first", "x").orElseGet(() -> finish(archive));
        archive.recorded(stored);
        Files.deleteIfExists(stored.file());
        assertThat(write(archive, "open", "x")).isEmpty();
        List<Path> during = temporaryFiles();
        during.removeAll(before);
        assertThat(during).as("the open part and the directory lie in temporary files").hasSize(2);

        archive.discard();

        for (Path file : during) {
            assertThat(Files.exists(file)).as("discard deletes " + file).isFalse();
        }
        assertThat(archive.finish()).as("and no part is open afterwards").isEmpty();
    }

    @Test
    void the_manifest_is_canonical_json_with_the_parts_and_their_units_and_no_count() throws IOException {
        ExportArchive.Part part = new ExportArchive.Part("part-1.zip", Path.of("unused"), 321,
            "1111111111111111111111111111111111111111111111111111111111111111", List.of(
                new ExportArchive.Unit("documents://probe/default/a", "default/a.json",
                    "2222222222222222222222222222222222222222222222222222222222222222")));
        String literal = "{\"created_at\":"
            + "\"2026-12-24T09:00:00.500Z\",\"filter\":\"existence eq 'trashed'\",\"finished_at\":"
            + "\"2026-12-24T09:30:00Z\",\"format\":\"kumbuka-documents-export/1\",\"job\":"
            + "\"0b1c2d3e-4f50-4617-8899-aabbccddeeff\",\"parts\":[{\"name\":\"part-1.zip\",\"sha256\":"
            + "\"1111111111111111111111111111111111111111111111111111111111111111\",\"size\":321,\"units\":["
            + "{\"address\":\"documents://probe/default/a\",\"entry\":\"default/a.json\",\"sha256\":"
            + "\"2222222222222222222222222222222222222222222222222222222222222222\"}]}],\"scope\":\"probe\","
            + "\"trash_included\":true}";

        ExportArchive.ManifestHead head = new ExportArchive.ManifestHead("probe", JOB,
            Optional.of("existence eq 'trashed'"), true, Instant.parse("2026-12-24T09:00:00.5Z"),
            Instant.parse("2026-12-24T09:30:00Z"));
        byte[] manifest = ExportArchive.manifest(head, List.of(part));
        byte[] empty = ExportArchive.manifest(new ExportArchive.ManifestHead("probe", JOB, Optional.empty(), false,
            Instant.parse("2026-12-24T09:00:00Z"), Instant.parse("2026-12-24T09:00:01Z")), List.of());

        assertThat(new String(manifest, StandardCharsets.UTF_8)).isEqualTo(literal);
        assertThat(new String(empty, StandardCharsets.UTF_8)).isEqualTo("{\"created_at\":\"2026-12-24T09:00:00Z\","
            + "\"finished_at\":\"2026-12-24T09:00:01Z\",\"format\":\"kumbuka-documents-export/1\",\"job\":"
            + "\"0b1c2d3e-4f50-4617-8899-aabbccddeeff\",\"parts\":[],\"scope\":\"probe\",\"trash_included\":false}");

        ExportArchive archive = new ExportArchive(1_000, 10, ExportArchive.DIRECTORY_MAXIMUM, BEGUN);
        try {
            archive.recorded(part);
            archive.recorded(part);
            ExportArchive.Manifest written = archive.manifest(head, () -> false).orElseThrow();
            try {
                byte[] bytes = Files.readAllBytes(written.file());
                String member = literal.substring(literal.indexOf("[{\"name\"") + 1, literal.indexOf("],\"scope\""));
                assertThat(new String(bytes, StandardCharsets.UTF_8)).as("two parts from the directory")
                    .isEqualTo(literal.replace("[" + member + "]", "[" + member + "," + member + "]"));
                assertThat(written.sha256()).isEqualTo(sha256(bytes));
                assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(written.file())))
                    .isEqualTo("rw-------");
            } finally {
                Files.deleteIfExists(written.file());
            }
        } finally {
            archive.discard();
        }
    }

    @Test
    void the_directory_takes_lines_up_to_exactly_its_bound_and_not_a_line_one_byte_over() throws IOException {
        ExportArchive.Part part = literalPart();
        String line = "{\"name\":\"part-1.zip\",\"sha256\":"
            + "\"1111111111111111111111111111111111111111111111111111111111111111\",\"size\":321,\"units\":["
            + "{\"address\":\"documents://probe/default/a\",\"entry\":\"default/a.json\",\"sha256\":"
            + "\"2222222222222222222222222222222222222222222222222222222222222222\"}]}\n";
        long bytes = line.getBytes(StandardCharsets.UTF_8).length;
        ExportArchive.ManifestHead head = new ExportArchive.ManifestHead("probe", JOB, Optional.empty(), false,
            Instant.parse("2026-12-24T09:00:00Z"), Instant.parse("2026-12-24T09:00:01Z"));

        ExportArchive exact = new ExportArchive(1_000, 10, 2 * bytes, BEGUN);
        ExportArchive over = new ExportArchive(1_000, 10, 2 * bytes - 1, BEGUN);
        try {
            assertThat(exact.recorded(part)).isTrue();
            assertThat(exact.recorded(part)).as("two lines are exactly the bound").isTrue();
            assertThat(exact.recorded(part)).as("a third passes it").isFalse();
            assertThat(over.recorded(part)).isTrue();
            assertThat(over.recorded(part)).as("the second line passes the bound by one byte").isFalse();

            assertThat(members(exact, head)).as("the line that passed is not written").isEqualTo(2);
            assertThat(members(over, head)).isEqualTo(1);
            assertThat(ExportArchive.DIRECTORY_MAXIMUM).as("256 MiB, from the change list of the review")
                .isEqualTo(268_435_456L);
        } finally {
            exact.discard();
            over.discard();
        }
    }

    @Test
    void a_deadline_that_passes_while_the_manifest_is_written_answers_no_manifest_and_leaves_no_file()
            throws IOException {
        ExportArchive archive = new ExportArchive(1_000, 10, ExportArchive.DIRECTORY_MAXIMUM, BEGUN);
        ExportArchive.ManifestHead head = new ExportArchive.ManifestHead("probe", JOB, Optional.empty(), false,
            Instant.parse("2026-12-24T09:00:00Z"), Instant.parse("2026-12-24T09:00:01Z"));
        try {
            archive.recorded(literalPart());
            archive.recorded(literalPart());
            List<Path> before = temporaryFiles();
            AtomicInteger asked = new AtomicInteger();

            assertThat(archive.manifest(head, () -> asked.incrementAndGet() > 2))
                .as("in time before the file and before the first line, late before the second").isEmpty();
            assertThat(asked.get()).isEqualTo(3);
            assertThat(temporaryFiles()).as("the begun manifest is deleted")
                .containsExactlyInAnyOrderElementsOf(before);

            asked.set(0);
            assertThat(archive.manifest(head, () -> asked.incrementAndGet() > 0)).isEmpty();
            assertThat(asked.get()).as("late before the file is created").isEqualTo(1);
            assertThat(temporaryFiles()).containsExactlyInAnyOrderElementsOf(before);
        } finally {
            archive.discard();
        }
    }

    @Test
    void a_failure_nobody_foresaw_while_the_manifest_is_written_leaves_no_file_and_stays_the_one_thrown()
            throws IOException {
        ExportArchive archive = new ExportArchive(1_000, 10, ExportArchive.DIRECTORY_MAXIMUM, BEGUN);
        ExportArchive.ManifestHead head = new ExportArchive.ManifestHead("probe", JOB, Optional.empty(), false,
            Instant.parse("2026-12-24T09:00:00Z"), Instant.parse("2026-12-24T09:00:01Z"));
        IllegalStateException probe = new IllegalStateException("probe");
        try {
            archive.recorded(literalPart());
            List<Path> before = temporaryFiles();
            AtomicInteger asked = new AtomicInteger();

            assertThatThrownBy(() -> archive.manifest(head, () -> {
                if (asked.incrementAndGet() > 1) {
                    throw probe;
                }
                return false;
            })).isSameAs(probe);
            assertThat(temporaryFiles()).containsExactlyInAnyOrderElementsOf(before);
        } finally {
            archive.discard();
        }
    }

    /** The part of the literal of the manifest: one unit, size 321, both digests written out. */
    private static ExportArchive.Part literalPart() {
        return new ExportArchive.Part("part-1.zip", Path.of("unused"), 321,
            "1111111111111111111111111111111111111111111111111111111111111111", List.of(
                new ExportArchive.Unit("documents://probe/default/a", "default/a.json",
                    "2222222222222222222222222222222222222222222222222222222222222222")));
    }

    /** The number of parts the manifest of {@code archive} names, written into its file and read back. */
    private static int members(ExportArchive archive, ExportArchive.ManifestHead head) throws IOException {
        ExportArchive.Manifest written = archive.manifest(head, () -> false).orElseThrow();
        try {
            String text = Files.readString(written.file(), StandardCharsets.UTF_8);
            return text.split("\"name\":\"part-1.zip\"", -1).length - 1;
        } finally {
            Files.deleteIfExists(written.file());
        }
    }

    /** Writes a unit without sections, {@code {"n": text}}, and answers the part it closed. */
    private static Optional<ExportArchive.Part> write(ExportArchive archive, String slug, String text)
            throws IOException {
        CanonicalUnit unit = archive.unit(1_000, () -> false);
        Map<String, Object> head = new LinkedHashMap<>();
        head.put("n", text);
        unit.begin("documents://probe/default/" + slug, "default/" + slug + ".json", head);
        unit.proceed();
        unit.end();
        return archive.written(unit);
    }

    private static ExportArchive.Part finish(ExportArchive archive) {
        try {
            return archive.finish().orElseThrow();
        } catch (IOException unclosed) {
            throw new IllegalStateException(unclosed);
        }
    }

    private static Map<String, String> entries(Path part) throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(part.toFile())) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                entries.put(entry.getName(), new String(zip.getInputStream(entry).readAllBytes(),
                    StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    private static List<Path> temporaryFiles() throws IOException {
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
