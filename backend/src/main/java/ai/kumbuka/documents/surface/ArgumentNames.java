/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.SentValues;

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

    /** The scope a create, a query and a digest name. */
    public static final String SCOPE = "scope";

    /** The cursor of the page before, of a paged read, a query and a digest. */
    public static final String AFTER = "after";

    /** The size of a page of a query and of a digest. */
    public static final String PAGE_SIZE = "page_size";

    /** The values of the declared fields a create, an edit, a write and a raise write (REA-0002 S3, S4). */
    public static final String VALUES = SentValues.ARGUMENT;

    private ArgumentNames() {
    }
}
