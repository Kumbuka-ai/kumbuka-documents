/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import org.jspecify.annotations.Nullable;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The archive of one export job as it is written (REA-0001 S13): ZIP parts of
 * units, each unit a document in the canonical form of RFC 8785 written in
 * pieces ({@link CanonicalUnit}), and the manifest that names them.
 *
 * <p><strong>A part</strong> is written into a temporary file of its own and
 * hashed with SHA-256 on the way. It is closed as soon as the units written
 * into it reach the bound in bytes before compression, 64 MiB in the service
 * ({@link #PART_MAXIMUM}), or the bound in units, 10000 ({@link #PART_UNITS});
 * a unit is never split, so a part may end above its bound in bytes by its
 * last unit. The parts are numbered from 1, {@code part-<n>.zip}; the entry
 * of a unit is {@code <folder>/<slug>.json}, and every entry carries the one
 * time the archive was begun, not the time it was written. A part that fails
 * to close deletes its file. No unit is held in memory whole: each is written
 * as its pieces come.
 *
 * <p><strong>The directory.</strong> Only the units of the open part are held
 * in memory. Once a part is stored, its member of the manifest -- its name,
 * its size, its SHA-256 and its units -- is written in canonical form as one
 * line of a temporary file ({@link #recorded}), and the manifest is written
 * from that file into a file of its own ({@link #manifest(String, UUID,
 * Optional, boolean, Instant, Instant)}), its SHA-256 running along.
 *
 * <p><strong>The manifest</strong> is canonical JSON: {@code format}
 * ({@value #FORMAT}), {@code scope} (its name), {@code job}, {@code filter}
 * (as the start was sent it, absent without one), {@code trash_included},
 * {@code created_at} (of the job), {@code finished_at} (of the archive), and
 * {@code parts}, each with its {@code name}, its {@code size} in bytes, its
 * {@code sha256} and its {@code units}, each with the {@code address} of its
 * document, its {@code entry} and the {@code sha256} of its canonical bytes.
 * It carries no sum and no number of documents, sections or parts. An archive
 * without a unit has a manifest without a part. The members before
 * {@code parts} and those after it are each made canonical by
 * {@link CanonicalJson}, and the canonical members of the parts are joined in
 * between, which gives the canonical form of the whole manifest, byte for
 * byte.
 *
 * <p>Every temporary file is readable and writable by its owner alone, since
 * it holds content of a scope. The file of a closed part and of the manifest
 * is the caller's to delete once stored; the file of a part still open and
 * the directory are deleted by {@link #discard}, which the caller calls in
 * every exit.
 */
final class ExportArchive {

    /** The bytes of units before compression at which a part is closed: 64 MiB (REA-0001 A4, provisional). */
    static final long PART_MAXIMUM = 64L * 1024 * 1024;

    /** The units at which a part is closed, so that the units of the open part held in memory stay bounded. */
    static final int PART_UNITS = 10_000;

    /** The format the manifest names. */
    static final String FORMAT = "kumbuka-documents-export/1";

    /** The name of the manifest in the archive, stored last. */
    static final String MANIFEST_NAME = "manifest.json";

    /** The permissions of a temporary file of the run: its owner reads and writes it, nobody else. */
    private static final FileAttribute<Set<PosixFilePermission>> OWNER_ONLY =
        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

    private static final String PARTS = "parts";

    private final long partBytes;
    private final int partUnits;
    private final FileTime begun;
    private int parts;
    private @Nullable Writing open;
    private @Nullable Path directory;

    /**
     * An archive whose parts close at {@code partBytes} bytes of units before
     * compression or at {@code partUnits} units, its entries carrying the time
     * {@code begun}.
     */
    ExportArchive(long partBytes, int partUnits, Instant begun) {
        if (partBytes < 1 || partUnits < 1) {
            throw new IllegalArgumentException("a part closes at a positive number of bytes and of units");
        }
        this.partBytes = partBytes;
        this.partUnits = partUnits;
        this.begun = FileTime.from(begun);
    }

    /**
     * The writer of the next unit into the open part, which opens a part
     * where none is once the unit begins; it stops the unit past
     * {@code unitMaximum} bytes, or once {@code late} answers {@code true}.
     */
    CanonicalUnit unit(long unitMaximum, BooleanSupplier late) {
        return new CanonicalUnit(new Entries(), unitMaximum, late);
    }

    /**
     * Records {@code unit}, written in full into the open part; answers that
     * part, closed, where it has reached a bound with this unit, and nothing
     * otherwise.
     */
    Optional<Part> written(CanonicalUnit unit) throws IOException {
        Writing writing = open;
        if (writing == null) {
            throw new IllegalStateException("a unit written in full lies in the open part");
        }
        writing.units.add(new Unit(unit.address(), unit.entry(), unit.sha256()));
        writing.bytes += unit.bytes();
        if (writing.bytes < partBytes && writing.units.size() < partUnits) {
            return Optional.empty();
        }
        open = null;
        return Optional.of(writing.close());
    }

    /** Closes the part that is open and answers it; nothing where no part is open. */
    Optional<Part> finish() throws IOException {
        Writing writing = open;
        if (writing == null) {
            return Optional.empty();
        }
        open = null;
        return Optional.of(writing.close());
    }

    /**
     * Writes the member of the manifest of {@code part}, which is stored, as
     * one line of the directory, so that its units no longer stand in memory.
     */
    void recorded(Part part) throws IOException {
        Path lines = directory;
        if (lines == null) {
            lines = temporary(".parts");
            directory = lines;
        }
        Files.writeString(lines, CanonicalJson.write(member(part)) + "\n", StandardCharsets.UTF_8,
            StandardOpenOption.APPEND);
    }

    /**
     * Writes the manifest of the archive of the job {@code job} of the scope
     * named {@code scope} into a temporary file, the parts recorded so far in
     * their order, and answers the file and the SHA-256 of its bytes.
     *
     * @param scope         the name of the scope
     * @param job           the job
     * @param filter        the filter as the start was sent it; empty without one
     * @param trashIncluded whether the filter takes documents in the trash
     * @param createdAt     when the job was started
     * @param finishedAt    when the archive was finished
     */
    Manifest manifest(String scope, UUID job, Optional<String> filter, boolean trashIncluded, Instant createdAt,
                      Instant finishedAt) throws IOException {
        Path file = temporary(".json");
        boolean written = false;
        try {
            DigestOutputStream out = new DigestOutputStream(new BufferedOutputStream(Files.newOutputStream(file)),
                digest());
            try (out) {
                Path lines = directory;
                if (lines == null) {
                    writeManifest(out, scope, job, filter, trashIncluded, createdAt, finishedAt,
                        List.<String>of().iterator());
                } else {
                    try (BufferedReader reader = Files.newBufferedReader(lines, StandardCharsets.UTF_8)) {
                        writeManifest(out, scope, job, filter, trashIncluded, createdAt, finishedAt,
                            reader.lines().iterator());
                    }
                }
            }
            written = true;
            return new Manifest(file, HexFormat.of().formatHex(out.getMessageDigest().digest()));
        } finally {
            if (!written) {
                Files.deleteIfExists(file);
            }
        }
    }

    /** Closes the part that is open, where one is, and deletes its file and the directory. */
    void discard() throws IOException {
        Writing writing = open;
        open = null;
        Path lines = directory;
        directory = null;
        try {
            if (writing != null) {
                try {
                    writing.zip.close();
                } finally {
                    Files.deleteIfExists(writing.file);
                }
            }
        } finally {
            if (lines != null) {
                Files.deleteIfExists(lines);
            }
        }
    }

    /**
     * A new temporary file of the run, {@code kumbuka-export-*}, that its
     * owner alone reads and writes: it holds content of a scope.
     */
    static Path temporary(String suffix) throws IOException {
        return Files.createTempFile("kumbuka-export-", suffix, OWNER_ONLY);
    }

    /**
     * The canonical bytes of the manifest of the archive of the job
     * {@code job} of the scope named {@code scope}, with the parts
     * {@code parts} in their order: the manifest
     * {@link #manifest(String, UUID, Optional, boolean, Instant, Instant)}
     * writes into its file, by the same way, held in memory here.
     */
    static byte[] manifest(String scope, UUID job, Optional<String> filter, boolean trashIncluded,
                           Instant createdAt, Instant finishedAt, List<Part> parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeManifest(out, scope, job, filter, trashIncluded, createdAt, finishedAt,
            parts.stream().map(part -> CanonicalJson.write(member(part))).iterator());
        return out.toByteArray();
    }

    /**
     * Writes the manifest into {@code out}: the canonical members before
     * {@code parts} without the closing brace, {@code ,"parts":[}, the
     * canonical members of the parts {@code lines} joined by commas,
     * {@code ]}, and the canonical members after {@code parts} without the
     * opening brace.
     */
    private static void writeManifest(OutputStream out, String scope, UUID job, Optional<String> filter,
                                      boolean trashIncluded, Instant createdAt, Instant finishedAt,
                                      Iterator<String> lines) throws IOException {
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("format", FORMAT);
        before.put("job", job.toString());
        filter.ifPresent(text -> before.put("filter", text));
        before.put("created_at", micros(createdAt));
        before.put("finished_at", micros(finishedAt));
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("scope", scope);
        after.put("trash_included", trashIncluded);
        if (before.keySet().stream().anyMatch(member -> member.compareTo(PARTS) >= 0)
                || after.keySet().stream().anyMatch(member -> member.compareTo(PARTS) <= 0)) {
            throw new IllegalStateException("the members of the manifest lie on the wrong side of its parts");
        }
        String head = CanonicalJson.write(before);
        String tail = CanonicalJson.write(after);
        out.write((head.substring(0, head.length() - 1) + ",\"" + PARTS + "\":[").getBytes(StandardCharsets.UTF_8));
        boolean first = true;
        while (lines.hasNext()) {
            out.write(((first ? "" : ",") + lines.next()).getBytes(StandardCharsets.UTF_8));
            first = false;
        }
        out.write(("]," + tail.substring(1)).getBytes(StandardCharsets.UTF_8));
    }

    /** The member of the manifest of {@code part}: its name, size and SHA-256, and its units. */
    private static Map<String, Object> member(Part part) {
        Map<String, Object> member = new LinkedHashMap<>();
        member.put("name", part.name());
        member.put("size", part.size());
        member.put("sha256", part.sha256());
        member.put("units", part.units().stream().map(unit -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("address", unit.address());
            entry.put("entry", unit.entry());
            entry.put("sha256", unit.sha256());
            return entry;
        }).toList());
        return member;
    }

    private Writing begin() throws IOException {
        parts++;
        Path file = temporary(".zip");
        Writing writing;
        try {
            writing = new Writing("part-" + parts + ".zip", file);
        } catch (IOException unopened) {
            Files.deleteIfExists(file);
            throw unopened;
        }
        open = writing;
        return writing;
    }

    /** The SHA-256 of {@code bytes}, 64 lower-case hexadecimal digits. */
    static String sha256(byte[] bytes) {
        return HexFormat.of().formatHex(digest().digest(bytes));
    }

    private static String micros(Instant at) {
        return at.truncatedTo(ChronoUnit.MICROS).toString();
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("every Java runtime carries SHA-256", absent);
        }
    }

    /** The entries of the units in the open part, a part opened where none is. */
    private final class Entries implements CanonicalUnit.Entries {

        @Override
        public OutputStream open(String entry) throws IOException {
            Writing writing = open;
            if (writing == null) {
                writing = begin();
            }
            ZipEntry zipped = new ZipEntry(entry);
            zipped.setLastModifiedTime(begun);
            writing.zip.putNextEntry(zipped);
            return writing.zip;
        }

        @Override
        public void close() throws IOException {
            Writing writing = open;
            if (writing == null) {
                throw new IllegalStateException("an entry is closed in the part that is open");
            }
            writing.zip.closeEntry();
        }
    }

    /**
     * A closed part of the archive.
     *
     * @param name   {@code part-<n>.zip}
     * @param file   the temporary file that holds it
     * @param size   its bytes
     * @param sha256 the SHA-256 of its bytes, 64 lower-case hexadecimal digits
     * @param units  its units, in the order they were written
     */
    record Part(String name, Path file, long size, String sha256, List<Unit> units) {

        Part {
            units = List.copyOf(units);
        }
    }

    /**
     * A unit as the manifest names it.
     *
     * @param address the complete address of its document
     * @param entry   its entry in the part
     * @param sha256  the SHA-256 of its canonical bytes
     */
    record Unit(String address, String entry, String sha256) {
    }

    /**
     * The manifest written into a file.
     *
     * @param file   the temporary file that holds it
     * @param sha256 the SHA-256 of its bytes, 64 lower-case hexadecimal digits
     */
    record Manifest(Path file, String sha256) {
    }

    /** The part being written: its file, its digest on the way, its units and their bytes before compression. */
    private static final class Writing {

        private final String name;
        private final Path file;
        private final DigestOutputStream hashed;
        private final ZipOutputStream zip;
        private final List<Unit> units = new ArrayList<>();
        private long bytes;

        Writing(String name, Path file) throws IOException {
            this.name = name;
            this.file = file;
            this.hashed = new DigestOutputStream(new BufferedOutputStream(Files.newOutputStream(file)), digest());
            this.zip = new ZipOutputStream(hashed, StandardCharsets.UTF_8);
        }

        /** Closes the part and answers it; a part that fails to close deletes its file before it fails. */
        Part close() throws IOException {
            try {
                zip.close();
                return new Part(name, file, Files.size(file),
                    HexFormat.of().formatHex(hashed.getMessageDigest().digest()), units);
            } catch (IOException unclosed) {
                Files.deleteIfExists(file);
                throw unclosed;
            }
        }
    }
}
