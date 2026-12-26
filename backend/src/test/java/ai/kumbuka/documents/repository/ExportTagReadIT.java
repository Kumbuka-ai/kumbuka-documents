/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The reads of tags of the export (REA-0001 S13) against PostgreSQL under the
 * runtime role (C22.3): each statement is bound to the scope it is given, so
 * that the same document or section asked under another scope of the tenant
 * answers no tag; and each is cut at the number of rows it is given, never
 * more. A document of three tags and two sections, of two tags and of one,
 * are laid down here; the expectations are the tokens written out beside them.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class ExportTagReadIT {

    private static final UUID DOCUMENT = UUID.fromString("00000000-0000-4000-8000-0000000e7d01");
    private static final UUID FIRST = UUID.fromString("00000000-0000-4000-8000-0000000e7501");
    private static final UUID SECOND = UUID.fromString("00000000-0000-4000-8000-0000000e7502");

    private static UUID scope = new UUID(0, 0);
    private static UUID otherScope = new UUID(0, 0);

    @Inject
    TagAttachmentRepository tags;

    @BeforeAll
    static void layDownTheTags() {
        scope = UUID.fromString(DatabaseResource.scope("export-tags"));
        otherScope = UUID.fromString(DatabaseResource.scope("export-tags-other"));
        DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
            + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT '" + DOCUMENT
            + "', '" + DatabaseResource.TENANT + "', '" + scope + "', 'default', 'tagged', 't', 'p', 'en', 'live', 1, "
            + "now(), now(), now() WHERE NOT EXISTS (SELECT 1 FROM documents.document WHERE id = '" + DOCUMENT
            + "')");
        for (UUID section : List.of(FIRST, SECOND)) {
            DatabaseResource.execute("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, "
                + "ordinal, title, body, language_effective, availability, protected, existence, version, "
                + "conflict_token, created_at, updated_at) SELECT '" + section + "', '" + DatabaseResource.TENANT
                + "', '" + scope + "', '" + DOCUMENT + "', 's" + (section.equals(FIRST) ? 1 : 2) + "', "
                + (section.equals(FIRST) ? 1 : 2) + ", 't', 'b', 'en', 'active', false, 'live', 1, now(), now(), "
                + "now() WHERE NOT EXISTS (SELECT 1 FROM documents.section WHERE id = '" + section + "')");
        }
        attach("document_id", DOCUMENT, "d-one", "d-two", "d-three");
        attach("section_id", FIRST, "s-one", "s-two");
        attach("section_id", SECOND, "s-three");
    }

    @Test
    void the_tags_of_a_document_are_read_under_its_scope_alone_and_cut_at_the_rows_asked() {
        assertThat(tags.ofDocumentUpTo(scope, DOCUMENT, 10)).containsExactlyInAnyOrder("d-one", "d-two", "d-three");
        assertThat(tags.ofDocumentUpTo(scope, DOCUMENT, 2)).as("cut at two rows").hasSize(2)
            .isSubsetOf("d-one", "d-two", "d-three");
        assertThat(tags.ofDocumentUpTo(otherScope, DOCUMENT, 10)).as("the same document under another scope")
            .isEmpty();
    }

    @Test
    void the_tags_of_a_section_are_read_under_its_scope_alone_and_cut_at_the_rows_asked() {
        assertThat(tags.ofSectionUpTo(scope, FIRST, 10)).containsExactlyInAnyOrder("s-one", "s-two");
        assertThat(tags.ofSectionUpTo(scope, FIRST, 1)).as("cut at one row").hasSize(1);
        assertThat(tags.ofSectionUpTo(otherScope, FIRST, 10)).as("the same section under another scope").isEmpty();
    }

    @Test
    void the_tags_of_a_page_of_sections_are_read_under_its_scope_alone_and_cut_at_the_rows_asked() {
        Map<UUID, List<String>> all = tags.ofSectionsUpTo(scope, List.of(FIRST, SECOND), 10);
        assertThat(all.get(FIRST)).containsExactlyInAnyOrder("s-one", "s-two");
        assertThat(all.get(SECOND)).containsExactly("s-three");
        assertThat(tags.ofSectionsUpTo(scope, List.of(FIRST, SECOND), 2).values().stream().mapToInt(List::size)
            .sum()).as("cut at two rows over both sections").isEqualTo(2);
        assertThat(tags.ofSectionsUpTo(otherScope, List.of(FIRST, SECOND), 10)).as("under another scope").isEmpty();
        assertThat(tags.ofSectionsUpTo(scope, List.of(), 10)).as("no section, no statement").isEmpty();
    }

    /** Attaches {@code tokens} to the owner {@code owner} in its column {@code column}, where not attached yet. */
    private static void attach(String column, UUID owner, String... tokens) {
        for (String token : tokens) {
            DatabaseResource.execute("INSERT INTO documents.tag_attachment (id, tenant_id, scope_id, " + column
                + ", token, created_at) SELECT gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scope
                + "', '" + owner + "', '" + token + "', now() WHERE NOT EXISTS (SELECT 1 FROM documents.tag_attachment"
                + " WHERE " + column + " = '" + owner + "' AND token = '" + token + "')");
        }
    }
}
