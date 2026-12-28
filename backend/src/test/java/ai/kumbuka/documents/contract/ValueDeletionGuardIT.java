/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.SwitchableFieldValueRepository;
import ai.kumbuka.documents.WithTestParts;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A field written anew or removed on an edit deletes the value that stands,
 * and that deletion must take exactly the row the call read: where it takes
 * none, the call fails as a failure of the service and rolls back as a whole,
 * against PostgreSQL under the runtime role. A document of a folder that
 * declares two texts, {@code first} before {@code second}, holds a value of
 * each; a restrictive policy planted by the migrator hides the row of
 * {@code second} from a DELETE of the runtime role; an edit then writes
 * {@code first} anew -- its value deleted and laid down again -- and removes
 * {@code second}, whose deletion takes no row. The edit is refused with
 * {@code UNEXPECTED_FAILURE} (500), and afterwards both values, the version,
 * the conflict token and the schema version of the document stand as before
 * the call, the value written first among them. Its red state switches the
 * check of the count off through the test double of the repository
 * ({@link SwitchableFieldValueRepository}): the same edit succeeds, writes
 * {@code first} and leaves {@code second} standing although the call removed
 * it; switched on again, the next such edit fails and rolls back once more.
 * The policy is dropped in a {@code finally}. The expected values are the
 * literals the test writes.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithTestParts.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ValueDeletionGuardIT {

    private static final String SCOPE = "values-deletion";
    private static final String FOLDER = "paired";
    private static final String SLUG = "pair";
    private static final String POLICY = "probe_hide_one_value";

    @AfterEach
    void restore() {
        SwitchableFieldValueRepository.restore();
    }

    @Test
    void a_deletion_that_takes_no_row_fails_the_edit_and_rolls_back_every_value_written_before_it()
            throws SQLException {
        String scopeId = DatabaseResource.scope(SCOPE);
        assertThat(ValueCalls.declared(SCOPE, FOLDER, "{\"first\":{\"type\":\"text\"},\"second\":{\"type\":\"text\"}}"))
            .isEqualTo(1);
        assertThat(text("SELECT string_agg(d.name, ',' ORDER BY m.ordinal) FROM documents.schema_version_field m "
            + "JOIN documents.field_definition d ON d.id = m.field_definition_id JOIN documents.schema_version v ON "
            + "v.id = m.schema_version_id JOIN documents.folder f ON f.id = v.folder_id WHERE f.scope_id = '" + scopeId
            + "' AND f.selector = '" + FOLDER + "'"))
            .as("first is written before second, so the deletion of second fails after first was replaced")
            .isEqualTo("first,second");
        MoveCalls.Answer created = ValueCalls.created(Surface.REST, SCOPE, FOLDER, SLUG,
            "{\"first\":\"one\",\"second\":\"two\"}");
        String token = ValueCalls.token(created);
        String hidden = text("SELECT v.id::text FROM documents.field_value v JOIN documents.field_definition d ON "
            + "d.id = v.field_definition_id JOIN documents.document o ON o.id = v.document_id WHERE o.scope_id = '"
            + scopeId + "' AND o.slug = '" + SLUG + "' AND d.name = 'second'");

        DatabaseResource.asMigrator("CREATE POLICY " + POLICY + " ON documents.field_value AS RESTRICTIVE FOR DELETE "
            + "USING (id <> '" + hidden + "')");
        try {
            refusedAndRolledBack(token, "one", 1L);

            SwitchableFieldValueRepository.bypass();
            MoveCalls.Answer bypassed = edit(token, "changed");
            assertThat(bypassed.refused())
                .as("RED STATE, observed: the check of the count switched off, the edit succeeds although the "
                    + "deletion of second took no row: " + bypassed.raw()).isFalse();
            assertThat(bypassed.body().getMap("fields.values"))
                .as("first is written, second stands although the call removed it")
                .isEqualTo(Map.of("first", "changed", "second", "two"));
            SwitchableFieldValueRepository.restore();

            refusedAndRolledBack(ValueCalls.token(bypassed), "changed", 2L);
        } finally {
            DatabaseResource.asMigrator("DROP POLICY IF EXISTS " + POLICY + " ON documents.field_value");
        }
    }

    /**
     * An edit under {@code token} that writes {@code first} anew and removes
     * {@code second} is refused as a failure of the service, and the document
     * stands as before it: {@code first} as {@code standing}, {@code second}
     * as {@code two}, its version {@code version}, its token and its schema
     * version 1.
     */
    private static void refusedAndRolledBack(String token, String standing, long version) {
        MoveCalls.Answer edited = edit(token, "rolled-back");
        MoveCalls.refused(Surface.REST, edited, "UNEXPECTED_FAILURE", 500);
        MoveCalls.Answer read = ValueCalls.read(Surface.REST, SCOPE, FOLDER, SLUG);
        assertThat(read.body().getMap("fields.values")).as("every value as before the call, the one written first "
            + "among them: " + read.raw()).isEqualTo(Map.of("first", standing, "second", "two"));
        assertThat(read.body().getString("conflict_token")).as("the token as before").isEqualTo(token);
        assertThat(read.body().getLong("fields.version")).as("the version as before").isEqualTo(version);
        assertThat(read.body().getLong("fields.schema_version")).as("the schema version as before").isEqualTo(1L);
    }

    private static MoveCalls.Answer edit(String token, String first) {
        return ValueCalls.edit(Surface.REST, SCOPE, FOLDER, SLUG, token, null,
            "{\"first\":\"" + first + "\",\"second\":null}");
    }

    /** The first column of the first row of {@code query}, as the superuser reads it past every policy. */
    private static String text(String query) throws SQLException {
        try (Connection connection = DatabaseResource.openAsSuperuser();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(query)) {
            try {
                assertThat(rows.next()).as(query).isTrue();
                return rows.getString(1);
            } finally {
                connection.rollback();
            }
        }
    }
}
