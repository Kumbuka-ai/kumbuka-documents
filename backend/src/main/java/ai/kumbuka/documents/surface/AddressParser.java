/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The grammar of an address, {@code documents://<scope>/<folder>/<document>}
 * (ADR-0009, REA-0001 S4), and of its parts. The scope is a domain label of at
 * most 63 characters; the folder and the slug of a document follow the
 * selector grammar -- a lower-case letter, then lower-case letters, digits,
 * hyphens and underscores -- and the slug holds at most 63 characters
 * (REA-0001 A4). An upper-case part is refused, never folded. The literal paths
 * {@code declaration} and {@code whoami} are reserved and never the name of a
 * scope (C3.2).
 *
 * <p>A section address is one segment more, the slug of the section in the
 * grammar of a document slug. An address that names a scope or a folder and no
 * document is truncated (REA-0001 S4); so is a document address for a call on
 * a section, which the call decides.
 */
public final class AddressParser {

    /** The form of an address, as the declaration states it. */
    public static final String FORM = SurfaceDeclaration.SERVICE + "://<scope>/<folder>/<document>[/<section>]";

    /** The most characters a slug holds (REA-0001 A4). */
    public static final int SLUG_MAXIMUM = 63;

    private static final String PREFIX = SurfaceDeclaration.SERVICE + "://";
    private static final Pattern SCOPE = Pattern.compile("[a-z0-9]++(?:-[a-z0-9]++)*+");
    private static final Pattern SELECTOR = Pattern.compile("[a-z][a-z0-9_-]*+");
    private static final int SCOPE_MAXIMUM = 63;
    private static final int FOLDER_MAXIMUM = 63;
    private static final List<String> RESERVED = List.of("declaration", "whoami");

    private AddressParser() {
    }

    /**
     * The address of one document, or of one of its sections.
     *
     * @param scope   the slug of its scope
     * @param folder  its folder
     * @param slug    its slug
     * @param section the slug of a section, where the address names one
     */
    public record Address(String scope, String folder, String slug, Optional<String> section) {

        @Override
        public String toString() {
            return render(scope, folder, slug) + section.map(name -> "/" + name).orElse("");
        }
    }

    /**
     * The address {@code text} spells, of a document or of a section, or the
     * refusal {@code ADDRESS_MALFORMED} naming {@code address}: fewer than
     * three or more than four segments, or a segment outside its grammar.
     */
    public static Address read(String text) {
        return parse(text).orElseThrow(AddressParser::malformed);
    }

    /**
     * The address {@code text} spells, of a document or of a section, as
     * {@link #read} reads it; empty where {@link #read} refuses it. The check
     * of a reference in a section body asks it, which refuses nothing of its
     * own accord.
     */
    public static Optional<Address> parse(String text) {
        Optional<List<String>> split = parts(text);
        if (split.isEmpty()) {
            return Optional.empty();
        }
        List<String> parts = split.get();
        if (parts.size() < 3 || parts.size() > 4 || !isScope(parts.get(0)) || !isFolder(parts.get(1))
                || !isSlug(parts.get(2)) || (parts.size() == 4 && !isSlug(parts.get(3)))) {
            return Optional.empty();
        }
        return Optional.of(new Address(parts.get(0), parts.get(1), parts.get(2),
            parts.size() == 4 ? Optional.of(parts.get(3)) : Optional.empty()));
    }

    /**
     * The verbs carried at {@code text} where it names a scope, or a scope and a
     * folder, and no document: a truncated address. A folder carries the create
     * and the query call; a scope alone carries the digest. Empty where
     * {@code text} is no truncated address.
     */
    public static Optional<List<Verb>> truncated(String text) {
        Optional<List<String>> parts = parts(text.endsWith("/") ? text.substring(0, text.length() - 1) : text);
        if (parts.isEmpty() || parts.get().isEmpty() || parts.get().size() > 2 || !isScope(parts.get().get(0))) {
            return Optional.empty();
        }
        if (parts.get().size() == 1) {
            return Optional.of(List.of(Verb.DIGEST));
        }
        return isFolder(parts.get().get(1)) ? Optional.of(List.of(Verb.CREATE, Verb.QUERY)) : Optional.empty();
    }

    /** The name of a scope, or the refusal {@code ADDRESS_MALFORMED} naming {@code scope}. */
    public static String scope(String slug) {
        return part(slug, isScope(slug), "scope");
    }

    /** The name of a folder, or the refusal {@code ADDRESS_MALFORMED} naming {@code folder}. */
    public static String folder(String folder) {
        return part(folder, isFolder(folder), "folder");
    }

    /** The slug of a document, or the refusal {@code ADDRESS_MALFORMED} naming {@code slug}. */
    public static String slug(String slug) {
        return part(slug, isSlug(slug), "slug");
    }

    /** Whether {@code slug} is the name of a scope: a domain label of words joined by hyphens, none reserved. */
    public static boolean isScope(String slug) {
        return slug.length() <= SCOPE_MAXIMUM && SCOPE.matcher(slug).matches() && !RESERVED.contains(slug);
    }

    /** Whether {@code folder} is in the selector grammar. */
    public static boolean isFolder(String folder) {
        return folder.length() <= FOLDER_MAXIMUM && SELECTOR.matcher(folder).matches();
    }

    /** Whether {@code slug} is the slug of a document: the selector grammar, at most 63 characters. */
    public static boolean isSlug(String slug) {
        return slug.length() <= SLUG_MAXIMUM && SELECTOR.matcher(slug).matches();
    }

    /** Whether {@code segment} is one of the reserved literal paths. */
    public static boolean reserved(String segment) {
        return RESERVED.contains(segment);
    }

    /**
     * The address of {@code scope}, {@code <scheme>://<scope>/}, which the
     * address of each of its objects begins with.
     */
    public static String prefix(String scope) {
        return PREFIX + scope + "/";
    }

    /** The address of the document {@code slug} in {@code folder} of {@code scope}. */
    public static String render(String scope, String folder, String slug) {
        return PREFIX + scope + "/" + folder + "/" + slug;
    }

    /** The segments after the scheme, split at every slash; empty where {@code text} has another scheme. */
    private static Optional<List<String>> parts(String text) {
        if (!text.startsWith(PREFIX)) {
            return Optional.empty();
        }
        String rest = text.substring(PREFIX.length());
        return rest.isEmpty() ? Optional.of(List.of()) : Optional.of(List.of(rest.split("/", -1)));
    }

    private static String part(String value, boolean valid, String name) {
        if (!valid) {
            throw SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of(name));
        }
        return value;
    }

    private static SurfaceException malformed() {
        return SurfaceException.offenders(RefusalCode.ADDRESS_MALFORMED, List.of("address"));
    }
}
