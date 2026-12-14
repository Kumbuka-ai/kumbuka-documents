/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The conflict token the REST adapter reads from {@code If-Match} (C10.3, C7.5). */
class DocumentResourceTest {

    @Test
    void an_absent_empty_or_blank_if_match_carries_no_token() {
        assertThat(DocumentResource.token(null)).isEmpty();
        assertThat(DocumentResource.token("")).isEmpty();
        assertThat(DocumentResource.token("   ")).isEmpty();
    }

    @Test
    void the_token_is_the_entity_tag_without_its_quotes_and_its_weak_mark() {
        assertThat(DocumentResource.token("\"2026-12-14T06:00:00.123456Z\"")).contains("2026-12-14T06:00:00.123456Z");
        assertThat(DocumentResource.token("W/\"2026-12-14T06:00:00Z\"")).contains("2026-12-14T06:00:00Z");
        assertThat(DocumentResource.token(" 2026-12-14T06:00:00Z ")).contains("2026-12-14T06:00:00Z");
    }
}
