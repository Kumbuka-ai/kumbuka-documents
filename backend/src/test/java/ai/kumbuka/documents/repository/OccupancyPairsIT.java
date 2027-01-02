/*
 * Copyright (c) 2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.domain.DocumentPath;
import ai.kumbuka.documents.domain.Occupancy;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What stands at the addresses a check names ({@link DocumentRepository#occupancy})
 * is read by whole paths in the database: folder and document, then document
 * and section, so that a statement answers only the rows of the paths sent.
 * A stock of fifty documents of one slug in fifty folders, each with the two
 * sections {@code part} and {@code intro}: asked for two documents and one
 * section of each, under the same slugs, the statement of the documents
 * reads two rows and that of the sections two, measured by Hibernate's
 * statistics of the statements against PostgreSQL under the runtime role, not
 * only at the answer; the answer and the number of statements are those of
 * the rule of resolution.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
class OccupancyPairsIT {

    private static final String SCOPE = "occupancy-pairs";
    private static final int FOLDERS = 50;

    @Inject
    DocumentRepository documents;

    @Inject
    SessionFactory factory;

    @Test
    void the_statements_read_only_the_rows_of_the_paths_sent() {
        String scopeId = DatabaseResource.scope(SCOPE);
        List<String> seeds = new ArrayList<>();
        for (int folder = 0; folder < FOLDERS; folder++) {
            seeds.add("INSERT INTO documents.document (id, tenant_id, scope_id, folder, slug, title, purpose, "
                + "language, existence, version, conflict_token, created_at, updated_at) SELECT gen_random_uuid(), '"
                + DatabaseResource.TENANT + "', '" + scopeId + "', 'f" + folder + "', 'same', 't', 'p', 'en', 'live', "
                + "1, now(), now(), now() WHERE NOT EXISTS (SELECT 1 FROM documents.document WHERE scope_id = '"
                + scopeId + "' AND folder = 'f" + folder + "')");
            int ordinal = 0;
            for (String section : List.of("part", "intro")) {
                ordinal++;
                seeds.add("INSERT INTO documents.section (id, tenant_id, scope_id, document_id, slug, ordinal, title, "
                    + "body, language_effective, availability, protected, existence, version, conflict_token, "
                    + "created_at, updated_at) SELECT gen_random_uuid(), d.tenant_id, d.scope_id, d.id, '" + section
                    + "', " + ordinal + ", 't', 'b', 'en', 'active', false, 'live', 1, now(), now(), now() FROM "
                    + "documents.document d WHERE d.scope_id = '" + scopeId + "' AND d.folder = 'f" + folder
                    + "' AND NOT EXISTS (SELECT 1 FROM documents.section s WHERE s.document_id = d.id AND s.slug = '"
                    + section + "')");
            }
        }
        DatabaseResource.execute(seeds.toArray(String[]::new));
        DocumentPath first = new DocumentPath("f0", "same", Optional.empty());
        DocumentPath second = new DocumentPath("f1", "same", Optional.empty());
        DocumentPath part = new DocumentPath("f0", "same", Optional.of("part"));
        DocumentPath intro = new DocumentPath("f1", "same", Optional.of("intro"));
        DocumentPath missing = new DocumentPath("f0", "same", Optional.of("gone"));

        Statistics statistics = factory.getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        Map<DocumentPath, Occupancy> held;
        try {
            held = documents.occupancy(UUID.fromString(scopeId), List.of(first, second, part, intro, missing));
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }

        assertThat(held).as("the answer").isEqualTo(Map.of(first, Occupancy.LIVE, second, Occupancy.LIVE, part,
            Occupancy.LIVE, intro, Occupancy.LIVE, missing, Occupancy.DOCUMENT_ONLY));
        List<String> reads = Arrays.stream(statistics.getQueries()).filter(sql -> sql.toLowerCase()
            .contains(" from document d ") || sql.toLowerCase().contains(" from section s ")).toList();
        assertThat(reads).as("two statements").hasSize(2);
        for (String sql : reads) {
            assertThat(statistics.getQueryStatistics(sql).getExecutionRowCount())
                .as("the rows read of the paths sent alone: " + sql).isEqualTo(2);
        }
    }
}
