/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The form of the object a fetch of an archive names (REA-0001 S13): exactly
 * {@code manifest.json}, or {@code part-<n>.zip} with {@code n} a decimal
 * number without a leading zero from 1 to 2147483647; the names and the media
 * types are written here from the order that builds the fetch.
 */
class ExportFileTest {

    @Test
    void the_manifest_and_a_part_from_the_first_to_the_last_number_an_int_holds_are_objects_of_an_archive() {
        assertThat(ExportFile.parse("manifest.json")).hasValueSatisfying(file -> {
            assertThat(file.name()).isEqualTo("manifest.json");
            assertThat(file.manifest()).isTrue();
            assertThat(file.mediaType()).isEqualTo("application/json");
        });
        for (String part : List.of("part-1.zip", "part-10.zip", "part-2147483647.zip")) {
            assertThat(ExportFile.parse(part)).as(part).hasValueSatisfying(file -> {
                assertThat(file.name()).isEqualTo(part);
                assertThat(file.manifest()).isFalse();
                assertThat(file.mediaType()).isEqualTo("application/zip");
            });
        }
    }

    @Test
    void every_other_name_is_no_object_of_an_archive() {
        for (String name : List.of("part-0.zip", "part-01.zip", "part-2147483648.zip", "part-99999999999.zip",
                "PART-1.zip", "part-1.ZIP", "manifest.JSON", "part-1.zip/", "", "part-.zip", "part--1.zip",
                "part-+1.zip", "part-1.zip.zip", " part-1.zip", "manifest.json ", "../manifest.json",
                "part-\u0661.zip", "manifest")) {
            assertThat(ExportFile.parse(name)).as("'" + name + "'").isEmpty();
        }
    }
}
