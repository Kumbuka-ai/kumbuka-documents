/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The page of a listing (C9.2), the copy of the kit's canonical source. */
class PageTest {

    @Test
    void a_page_holds_a_copy_of_its_objects_and_requires_its_cursor() {
        List<String> objects = new ArrayList<>(List.of("a"));
        Page<String> page = new Page<>(objects, Optional.empty());
        objects.add("b");

        assertThat(page.objects()).containsExactly("a");
        assertThatThrownBy(() -> new Page<>(List.of(), null)).isInstanceOf(NullPointerException.class);
    }
}
