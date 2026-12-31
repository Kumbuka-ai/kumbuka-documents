/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.FieldValueRepository;
import ai.kumbuka.documents.repository.SchemaRepository;

import java.util.Optional;

import static org.mockito.Mockito.mock;

/**
 * The values of the declared fields as the module tests of the domain service
 * build them: the community parts -- the type check, the read filter, the
 * additional storage -- over the repositories a test hands in or over mocks,
 * which answer no schema version and no value. A document a test lays down
 * without a schema version reads no value and writes none, as in the running
 * service. It holds no test.
 */
public final class CommunityFieldValues {

    private CommunityFieldValues() {
    }

    /** The values over mocked repositories, for a test whose documents carry no schema version. */
    public static FieldValues of() {
        return of(mock(SchemaRepository.class), mock(FieldValueRepository.class));
    }

    /** The values over {@code schemas} and {@code values}, the community parts, and no platform address. */
    public static FieldValues of(SchemaRepository schemas, FieldValueRepository values) {
        return new FieldValues(schemas, values, new CommunityTypeCheck(new CommunityTypeCatalogue(), text -> Optional.empty()),
            new CommunityReadFilter(), new CommunityAdditionalStorage(),
            mock(FieldReferences.class));
    }
}
