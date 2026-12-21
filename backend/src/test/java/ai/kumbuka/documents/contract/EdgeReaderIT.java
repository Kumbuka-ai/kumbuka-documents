/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static ai.kumbuka.documents.contract.EdgeCalls.OWN;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The edges and the reader, who holds {@code documents.content.read} alone
 * (REA-0001 S8, S9), on REST and on MCP, against the running service and
 * PostgreSQL under the real roles: the reader reads the edges of a section,
 * their state computed on the read, and a write of a body that names an
 * address is refused with {@code SCOPE_READ_ONLY} and lays down no edge. A
 * reader writes nothing, so the documents, the sections and the edge are laid
 * down by the container's superuser before the tests, the edge stored
 * {@code unresolved} while its target stands.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.READER, augmentors = CallerPermissions.class)
class EdgeReaderIT {

    private static final String TOKEN = "2026-12-14T06:00:00Z";
    private static final String TARGET = "refs-reader";
    private static final String SOURCE = "refs-reader-src";

    @BeforeAll
    static void layDownTwoDocumentsAndAnEdge() {
        for (String slug : new String[] {TARGET, SOURCE}) {
            DatabaseResource.execute("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, "
                + "purpose, language, existence, version, conflict_token, created_at, updated_at) SELECT "
                + "gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + DatabaseResource.VISIBLE_ID + "', "
                + "'default', '" + slug + "', 't', 'p', 'en', 'live', 1, '" + TOKEN + "', '" + TOKEN + "', '" + TOKEN
                + "' WHERE NOT EXISTS (SELECT 1 FROM documents.document WHERE slug = '" + slug + "')");
            DatabaseResource.execute("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, "
                + "ordinal, title, body, language_effective, availability, protected, existence, version, "
                + "conflict_token, created_at, updated_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, "
                + "'intro', 1, 't', 'b', 'en', 'active', false, 'live', 1, '" + TOKEN + "', '" + TOKEN + "', '"
                + TOKEN + "' FROM documents.document d WHERE d.slug = '" + slug + "' AND NOT EXISTS (SELECT 1 FROM "
                + "documents.section s WHERE s.document_id = d.id)");
        }
        DatabaseResource.execute("INSERT INTO documents.edge (id, tenant_id, scope_id, section_id, origin, "
            + "target_address, target_scope, state, created_at) SELECT gen_random_uuid(), s.tenant_id, s.scope_id, "
            + "s.id, 'prose', '" + OWN + TARGET + "/intro', '" + DatabaseResource.VISIBLE + "', 'unresolved', '" + TOKEN
            + "' FROM documents.section s JOIN documents.document d ON d.id = s.document_id WHERE d.slug = '"
            + SOURCE + "' AND NOT EXISTS (SELECT 1 FROM documents.edge e WHERE e.section_id = s.id)");
    }

    @Test
    void the_reader_reads_the_edges_of_a_section_on_rest() {
        reads(Surface.REST);
    }

    @Test
    void the_reader_reads_the_edges_of_a_section_on_mcp() {
        reads(Surface.MCP);
    }

    private static void reads(Surface surface) {
        assertThat(EdgeCalls.walk(surface, TARGET, Optional.of("intro"))).containsExactly("incoming " + OWN + SOURCE
            + "/intro " + OWN + TARGET + "/intro prose resolved");
    }

    @Test
    void the_reader_writes_no_body_and_lays_down_no_edge_on_rest() {
        writesNothing(Surface.REST);
    }

    @Test
    void the_reader_writes_no_body_and_lays_down_no_edge_on_mcp() {
        writesNothing(Surface.MCP);
    }

    private static void writesNothing(Surface surface) {
        String target = OWN + TARGET + "/reader-" + surface.name().toLowerCase(java.util.Locale.ROOT);

        OutlineCalls.Answer refused = EdgeCalls.write(surface, SOURCE, "intro", TOKEN, Map.of("body", "To "
            + target + "."));

        assertThat(refused.refused()).as(refused.raw()).isTrue();
        assertThat(refused.reason()).as(refused.raw()).isEqualTo("SCOPE_READ_ONLY");
        if (surface == Surface.REST) {
            assertThat(refused.status()).isEqualTo(403);
        }
        assertThat(EdgeCalls.count("edge", "target_address", target)).isZero();
        assertThat(EdgeCalls.stored(SOURCE, "intro")).containsExactly(OWN + TARGET + "/intro unresolved prose");
    }
}
