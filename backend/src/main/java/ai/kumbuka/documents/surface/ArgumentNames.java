/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

/**
 * The names of the arguments that more than one verb takes, as the
 * declaration names them: once here for {@link Verb}, which closes the
 * arguments of a call, and {@link SurfaceDeclaration}, which describes them.
 */
public final class ArgumentNames {

    /** The address of the object a call names. */
    public static final String ADDRESS = "address";

    /** The conflict token of the object a call writes. */
    public static final String CONFLICT_TOKEN = "conflict_token";

    /** The idempotency key of a write. */
    public static final String IDEMPOTENCY_KEY = "idempotency_key";

    /** The object that carries the fields of a write. */
    public static final String FIELDS = "fields";

    /** The field title, of a document and of a section. */
    public static final String TITLE = "title";

    /** The token of a tag, of a tag attach and a tag detach. */
    public static final String TAG = "tag";

    private ArgumentNames() {
    }
}
