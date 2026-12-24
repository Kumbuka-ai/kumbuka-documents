/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.AttachmentKind;
import ai.kumbuka.documents.domain.AttachmentUpload;
import ai.kumbuka.documents.domain.PercentEncoding;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.AttachmentViolation;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.SurfaceException;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Arrays;
import java.util.regex.Pattern;

/**
 * The form of the two calls on the attachment store (C1.2, C1.3), each
 * decided before any scope is looked at.
 *
 * <p><strong>An upload</strong> takes its bytes from the body and two
 * headers. {@code Content-Type} is mandatory, once, a media type
 * {@code type/subtype} of tokens with parameters {@code name=value} of tokens
 * or quoted strings, at most 255 characters, the parameters kept as sent;
 * else {@code HEADER_INVALID}.
 * {@code Content-Disposition} is optional; where it is sent, it is
 * {@code attachment}, alone or with exactly one parameter {@code filename}
 * (RFC 6266), a token or a quoted string whose quoted-pairs stand for the
 * character after the backslash (RFC 9110 section 5.6.4). The name, once
 * decoded, is one segment of 1 to 255 characters, without {@code /},
 * {@code \} and any control character, U+0000 among them; else
 * {@code HEADER_INVALID}. A name sent as the bytes of UTF-8 is read as UTF-8.
 * Then the body: more than {@link AttachmentUpload#MAXIMUM} bytes is
 * {@code BODY_OVERSIZE}, none {@code ARGUMENT_INVALID}, and a declared raster
 * format whose signature the first bytes do not carry {@code ARGUMENT_INVALID}
 * ({@link AttachmentKind}).
 *
 * <p><strong>The path of an object</strong>, as an upload answers it, is the
 * attachment path a section body names it by:
 * {@code /attachments/<scope>/<kind>/<sha256>}, with {@code /<file-name>}
 * where the original name holds nothing but the characters the grammar of a
 * section body admits in a file name, {@code A-Z a-z 0-9 . _ ~ -}, and does
 * not end in a dot, which the reading of a body cuts off; any other name stays
 * in the metadata of the object alone.
 *
 * <p><strong>The path of a delivery</strong>,
 * {@code <scope>/<kind>/<sha256>[/<file-name>]} below {@code /attachments},
 * as the request sent it, percent-encoding unresolved: a path of fewer than
 * three or more than four segments is no route; a scope outside its grammar,
 * a kind other than {@code image} and {@code file} ({@code export} among
 * them), a digest other than 64 lower-case hexadecimal digits, and a file-name
 * segment that is no valid percent-encoding of UTF-8 (unreserved characters
 * and {@code %XX} alone) or decodes to a name an upload would refuse are
 * {@code ADDRESS_MALFORMED}, each naming its part. Any other name is taken,
 * whether or not a section body could name it.
 */
public final class AttachmentForm {

    /** What every path of the attachment store begins with. */
    public static final String ROOT = "/attachments/";

    /** The longest media type and the longest file name an upload takes, in characters. */
    public static final int TEXT_MAXIMUM = 255;

    private static final String ATTACHMENT = "attachment";
    private static final String FILENAME = "filename";
    /** The form of a digest in a path: 64 lower-case hexadecimal digits. */
    static final Pattern DIGEST = Pattern.compile("[0-9a-f]{64}");
    private static final int SEGMENTS = 3;
    private static final int SEGMENTS_WITH_NAME = 4;

    private AttachmentForm() {
    }

    /**
     * The media type of an upload, from the values of {@code Content-Type}:
     * exactly one, in the form of a media type, its type and subtype in lower
     * case, its parameters as sent.
     */
    public static String contentType(List<String> values) {
        if (values.size() != 1 || values.get(0).length() > TEXT_MAXIMUM) {
            throw SurfaceException.upload(AttachmentViolation.CONTENT_TYPE);
        }
        HeaderReader value = new HeaderReader(values.get(0).strip());
        Optional<String> type = value.token();
        Optional<String> subtype = value.take('/') ? value.token() : Optional.empty();
        if (type.isEmpty() || subtype.isEmpty()) {
            throw SurfaceException.upload(AttachmentViolation.CONTENT_TYPE);
        }
        int parameters = value.position();
        while (!value.space().atEnd()) {
            if (!value.take(';') || value.space().token().isEmpty() || !value.take('=')
                    || value.token().or(value::quoted).isEmpty()) {
                throw SurfaceException.upload(AttachmentViolation.CONTENT_TYPE);
            }
        }
        return (type.get() + "/" + subtype.get()).toLowerCase(Locale.ROOT) + value.since(parameters).stripTrailing();
    }

    /** The type and the subtype of the media type {@code contentType}, in lower case, without its parameters. */
    public static String essence(String contentType) {
        int parameters = contentType.indexOf(';');
        return (parameters < 0 ? contentType : contentType.substring(0, parameters)).strip().toLowerCase(Locale.ROOT);
    }

    /**
     * The original file name of an upload, from the values of
     * {@code Content-Disposition}: empty where none is sent, or where it is
     * {@code attachment} without a file name.
     */
    public static Optional<String> fileName(List<String> values) {
        if (values.isEmpty()) {
            return Optional.empty();
        }
        if (values.size() != 1) {
            throw SurfaceException.upload(AttachmentViolation.FILE_NAME);
        }
        HeaderReader value = new HeaderReader(values.get(0).strip());
        if (!value.takeWord(ATTACHMENT)) {
            throw SurfaceException.upload(AttachmentViolation.FILE_NAME);
        }
        if (value.space().atEnd()) {
            return Optional.empty();
        }
        Optional<String> sent = value.take(';') && value.space().takeWord(FILENAME) && value.space().take('=')
            ? value.space().quoted().or(value::token) : Optional.empty();
        if (sent.isEmpty() || !value.space().atEnd()) {
            throw SurfaceException.upload(AttachmentViolation.FILE_NAME);
        }
        String name = utf8(sent.get());
        if (!isFileName(name)) {
            throw SurfaceException.upload(AttachmentViolation.FILE_NAME);
        }
        return Optional.of(name);
    }

    /**
     * Whether {@code name} is a file name an upload takes: one segment of 1 to
     * 255 characters, without {@code /}, {@code \} and any control character.
     */
    public static boolean isFileName(String name) {
        if (name.isEmpty() || name.codePointCount(0, name.length()) > TEXT_MAXIMUM) {
            return false;
        }
        return name.codePoints().noneMatch(point -> point == '/' || point == '\\' || Character.isISOControl(point));
    }

    /**
     * The upload of the spooled bytes: {@code BODY_OVERSIZE} where they
     * exceeded the bound, {@code ARGUMENT_INVALID} where there are none, and
     * the kind the service decides from the media type and the first bytes,
     * {@code ARGUMENT_INVALID} where a raster format is declared and its
     * signature is absent.
     */
    public static AttachmentUpload upload(Spooled spooled, String contentType, Optional<String> fileName) {
        if (spooled.oversize()) {
            throw SurfaceException.upload(AttachmentViolation.OVERSIZE);
        }
        if (spooled.size() == 0) {
            throw SurfaceException.upload(AttachmentViolation.EMPTY);
        }
        AttachmentKind kind = AttachmentKind.of(essence(contentType), spooled.head())
            .orElseThrow(() -> SurfaceException.upload(AttachmentViolation.SIGNATURE));
        return new AttachmentUpload(kind, spooled.sha256(), spooled.size(), contentType, fileName, spooled.file());
    }

    /**
     * The path of the object of {@code kind} and digest {@code sha256} in the
     * scope named {@code scope}, with the segment of {@code fileName} where
     * the grammar of a section body takes the name unchanged.
     */
    public static String path(String scope, AttachmentKind kind, String sha256, Optional<String> fileName) {
        String path = ROOT + scope + "/" + kind.spelled() + "/" + sha256;
        return fileName.filter(AttachmentForm::isPathName).map(name -> path + "/" + name).orElse(path);
    }

    /** Whether {@code name} stands in a path unchanged: the characters a body admits there, no dot at its end. */
    static boolean isPathName(String name) {
        return !name.isEmpty() && !name.endsWith(".") && name.chars().allMatch(PercentEncoding::unreserved);
    }

    /**
     * The delivery the path {@code path} below {@code /attachments/} names,
     * percent-encoding unresolved; empty where it has fewer than three or more
     * than four segments, which is no route.
     */
    public static Optional<Delivery> delivery(String path) {
        String[] segments = path.split("/", -1);
        if (segments.length != SEGMENTS && segments.length != SEGMENTS_WITH_NAME) {
            return Optional.empty();
        }
        String scope = AddressParser.scope(segments[0]);
        AttachmentKind kind = AttachmentKind.parse(segments[1]).orElseThrow(() -> malformed("kind"));
        if (!DIGEST.matcher(segments[2]).matches()) {
            throw malformed("sha256");
        }
        Optional<String> name = Optional.empty();
        if (segments.length == SEGMENTS_WITH_NAME) {
            name = Optional.of(PercentEncoding.decode(segments[3]).filter(AttachmentForm::isFileName)
                .orElseThrow(() -> malformed("file_name")));
        }
        return Optional.of(new Delivery(scope, kind, segments[2], name));
    }

    /** {@code sent}, the text of a header read as ISO-8859-1, as UTF-8 where its bytes are UTF-8. */
    private static String utf8(String sent) {
        byte[] bytes = sent.getBytes(StandardCharsets.ISO_8859_1);
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException notUtf8) {
            return sent;
        }
    }

    private static SurfaceException malformed(String part) {
        return SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of(part));
    }

    /**
     * The bytes of an upload, spooled into a file of the service.
     *
     * @param file     the file the bytes are spooled into, up to the bound; whoever spooled them deletes it
     * @param size     the number of bytes spooled, up to the bound
     * @param sha256   their SHA-256, 64 lower-case hexadecimal digits
     * @param head     their first bytes, up to {@code RasterFormat.HEAD}
     * @param oversize whether the body held more bytes than the bound
     */
    public record Spooled(Path file, long size, String sha256, byte[] head, boolean oversize) {

        public Spooled {
            head = head.clone();
        }

        @Override
        public byte[] head() {
            return head.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Spooled that && file.equals(that.file) && size == that.size
                && sha256.equals(that.sha256) && Arrays.equals(head, that.head) && oversize == that.oversize;
        }

        @Override
        public int hashCode() {
            return 31 * Objects.hash(file, size, sha256, oversize) + Arrays.hashCode(head);
        }

        @Override
        public String toString() {
            return "Spooled[file=" + file + ", size=" + size + ", sha256=" + sha256 + ", head=" + head.length
                + " bytes, oversize=" + oversize + "]";
        }
    }

    /**
     * A delivery, as its path names it.
     *
     * @param scope    the name of the scope
     * @param kind     the kind of the object
     * @param sha256   its digest
     * @param fileName the name of the download, decoded, where the path names one
     */
    public record Delivery(String scope, AttachmentKind kind, String sha256, Optional<String> fileName) {
    }
}
