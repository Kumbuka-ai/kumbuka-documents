/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.ExportUnitWriter;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * One unit of an export written in its canonical form of RFC 8785 while it is
 * read, piece by piece, into its entry (REA-0001 S13): the head
 * {@code {address, conflict_token, fields}} first, then the sections, then the
 * end. Each piece is made canonical by {@link CanonicalJson}, and the pieces
 * are joined into the one text the whole unit has in that form: every member
 * of the head sorts before {@code sections}, so the head is written without
 * its closing brace, then {@code ,"sections":[}, the sections joined by
 * commas, and {@code ]}}. The pieces hold no white space, so the text is the
 * canonical form of the whole tree, byte for byte. The SHA-256 of the unit and
 * the number of its bytes run along.
 *
 * <p>The writer stops the unit -- answers {@code false} -- once the unit has
 * passed {@code maximum} bytes, the closing bytes of {@link #end} counted, or
 * where it is asked whether the unit may go on ({@link #proceed}), before a
 * page of sections or a section, once the deadline of the run has passed
 * ({@code late}); {@link #oversize} tells the two apart. A unit of exactly
 * {@code maximum} bytes stays within its bound. A unit is held in memory no larger than its largest piece.
 */
public final class CanonicalUnit implements ExportUnitWriter {

    /** Where the entries of the units are opened and closed. */
    public interface Entries {

        /** Opens the entry {@code entry} and answers the stream its bytes are written to, which the writer never closes. */
        OutputStream open(String entry) throws IOException;

        /** Closes the entry opened last. */
        void close() throws IOException;
    }

    private static final String MEMBER = "sections";
    private static final byte[] FIRST = ",\"sections\":[".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NEXT = ",".getBytes(StandardCharsets.UTF_8);
    private static final byte[] CLOSE = "]}".getBytes(StandardCharsets.UTF_8);
    private static final byte[] NONE = ",\"sections\":[]}".getBytes(StandardCharsets.UTF_8);

    private final Entries entries;
    private final long maximum;
    private final BooleanSupplier late;
    private final DigestOutputStream hashed;
    private @Nullable OutputStream out;
    private String address = "";
    private String entry = "";
    private long bytes;
    private long sections;
    private boolean oversize;

    /**
     * A writer into {@code entries} that stops a unit once it has passed
     * {@code maximum} bytes, or once {@code late} answers {@code true} where
     * it is asked whether the unit may go on.
     */
    public CanonicalUnit(Entries entries, long maximum, BooleanSupplier late) {
        this.entries = entries;
        this.maximum = maximum;
        this.late = late;
        this.hashed = new DigestOutputStream(OutputStream.nullOutputStream(), digest());
    }

    @Override
    public boolean begin(String address, String entry, Map<String, Object> head) throws IOException {
        if (head.keySet().stream().anyMatch(member -> member.compareTo(MEMBER) >= 0)) {
            throw new IllegalArgumentException("a member of the head of a unit sorts after its sections");
        }
        this.address = address;
        this.entry = entry;
        this.out = entries.open(entry);
        String text = CanonicalJson.write(head);
        write(text.substring(0, text.length() - 1).getBytes(StandardCharsets.UTF_8));
        return !oversize;
    }

    @Override
    public boolean proceed() {
        return !oversize && !late.getAsBoolean();
    }

    @Override
    public boolean section(Map<String, Object> section) throws IOException {
        write(sections == 0 ? FIRST : NEXT);
        write(CanonicalJson.write(section).getBytes(StandardCharsets.UTF_8));
        sections++;
        return !oversize;
    }

    @Override
    public boolean end() throws IOException {
        write(sections == 0 ? NONE : CLOSE);
        entries.close();
        return !oversize;
    }

    /** The complete address of the document of the unit. */
    public String address() {
        return address;
    }

    /** The entry of the unit. */
    public String entry() {
        return entry;
    }

    /** The bytes written so far. */
    public long bytes() {
        return bytes;
    }

    /** Whether the unit passed its bound; false where only the deadline stopped it. */
    public boolean oversize() {
        return oversize;
    }

    /** The SHA-256 of the bytes written, 64 lower-case hexadecimal digits; read once the unit has ended. */
    public String sha256() {
        return HexFormat.of().formatHex(hashed.getMessageDigest().digest());
    }

    private void write(byte[] piece) throws IOException {
        if (out == null) {
            throw new IllegalStateException("a unit is written once it has begun");
        }
        out.write(piece);
        hashed.write(piece);
        bytes += piece.length;
        if (bytes > maximum) {
            oversize = true;
        }
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("every Java runtime carries SHA-256", absent);
        }
    }
}
