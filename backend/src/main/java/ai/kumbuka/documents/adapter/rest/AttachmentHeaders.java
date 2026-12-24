/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import ai.kumbuka.documents.adapter.payload.AttachmentForm;
import ai.kumbuka.documents.domain.PercentEncoding;
import ai.kumbuka.documents.domain.RasterFormat;
import org.jspecify.annotations.Nullable;

import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * The headers of a delivery from the attachment store (the sections concept,
 * section 21), each computed from the object the lookup found -- its digest,
 * which is its key in the store, its media type and its file name from the
 * store's metadata, or the file name of the path -- and none copied from a
 * header of the request.
 */
final class AttachmentHeaders {

    /**
     * The internal redirect header of this service: its value is where the
     * read access of the store serves the object, which the proxy fetches and
     * serves in place of the empty body. It stands on a granted delivery and on
     * no other answer of the service.
     */
    static final String REDIRECT = "Kumbuka-Attachment-Redirect";

    /** The cache of the browser may keep the object, and asks again before each use. */
    static final String CACHE_CONTROL = "private, no-cache";

    /** Nothing the object names is loaded, and it runs in a sandbox, should it be opened as a document. */
    static final String CONTENT_SECURITY_POLICY = String.join("; ", "default-src 'none'", "sandbox");

    /** The browser takes the media type as given. */
    static final String NO_SNIFF = "nosniff";

    private static final String PDF = "application/pdf";

    private AttachmentHeaders() {
    }

    /** {@code Repr-Digest} of the object of digest {@code sha256} (RFC 9530): {@code sha-256=:<Base64>:}. */
    static String reprDigest(String sha256) {
        return "sha-256=:" + Base64.getEncoder().encodeToString(HexFormat.of().parseHex(sha256)) + ":";
    }

    /** The entity tag of the object of digest {@code sha256}: the digest in quotes. */
    static String etag(String sha256) {
        return "\"" + sha256 + "\"";
    }

    /**
     * Whether {@code ifNoneMatch}, the header of a request, matches
     * {@code etag}: {@code *}, or a list holding it, weak or strong
     * (RFC 9110 section 13.1.2).
     */
    static boolean matches(@Nullable String ifNoneMatch, String etag) {
        if (ifNoneMatch == null) {
            return false;
        }
        for (String tag : ifNoneMatch.split(",")) {
            String candidate = tag.strip();
            if (candidate.equals("*") || (candidate.startsWith("W/") ? candidate.substring(2) : candidate)
                    .equals(etag)) {
                return true;
            }
        }
        return false;
    }

    /**
     * {@code Content-Disposition} of an object of {@code contentType} (RFC 6266,
     * RFC 8187): {@code inline} for the five raster formats and PDF,
     * {@code attachment} for every other type, SVG among them; with the
     * download's {@code fileName} where there is one, as {@code filename} in
     * ASCII and as {@code filename*} in percent-encoded UTF-8.
     */
    static String disposition(String contentType, Optional<String> fileName) {
        String essence = AttachmentForm.essence(contentType);
        String disposition = RasterFormat.of(essence).isPresent() || essence.equals(PDF) ? "inline" : "attachment";
        return fileName.map(name -> disposition + "; filename=\"" + ascii(name) + "\"; filename*=UTF-8''"
            + PercentEncoding.encode(name)).orElse(disposition);
    }

    /** {@code name} with every character outside printable ASCII, every quote and every backslash as {@code _}. */
    private static String ascii(String name) {
        StringBuilder ascii = new StringBuilder();
        name.codePoints().forEach(point -> ascii.append(point >= ' ' && point < 0x7F && point != '"'
            && point != '\\' ? (char) point : '_'));
        return ascii.toString();
    }
}
