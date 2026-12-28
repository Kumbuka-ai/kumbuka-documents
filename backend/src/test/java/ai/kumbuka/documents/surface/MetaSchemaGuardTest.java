/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The start guard of the meta-schema (REA-0002 D9): the artefact of the
 * service is read and admits the start; an absent artefact and a planted one
 * that names a modifier a field declaration has no place for refuse it, each
 * observed on every build.
 */
class MetaSchemaGuardTest {

    @Test
    void the_artefact_of_the_service_admits_the_start() {
        assertThatCode(() -> MetaSchemaGuard.refuseUnreadable("/meta-schema.json")).doesNotThrowAnyException();
    }

    @Test
    void an_absent_artefact_and_one_that_names_a_modifier_without_a_place_refuse_the_start() {
        assertThatThrownBy(() -> MetaSchemaGuard.refuseUnreadable("/meta-schema/absent.json"))
            .as("RED STATE, observed: an artefact that is not on the class path refuses the start")
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("the meta-schema /meta-schema/absent.json cannot be read");
        assertThatThrownBy(() -> MetaSchemaGuard.refuseUnreadable("/meta-schema/without-place.json"))
            .as("RED STATE, observed: a planted artefact that names the modifier colour refuses the start")
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("the meta-schema /meta-schema/without-place.json cannot be read");
    }
}
