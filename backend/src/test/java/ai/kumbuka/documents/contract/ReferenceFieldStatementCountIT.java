/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.StatementRecorder;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static ai.kumbuka.documents.contract.ReferenceCalls.PEOPLE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A write of a field of type {@code ref} takes the same number of statements
 * for a value of ten elements as for a value of one, on {@code create},
 * {@code edit}, {@code write} and {@code raise}: the check reads the targets
 * with statements whose number depends on what the elements name, not on how
 * many they are, and the elements of the value and the edges are written in
 * JDBC batches of at most 500 rows, one batch each for one element and for
 * ten, never a statement per element. Measured and not
 * claimed, by Hibernate's statistics, enabled for the call alone, against the
 * running service and PostgreSQL under the real roles; and the SQL of the
 * check of a create, read as the ORM sends it ({@link StatementRecorder}) --
 * the documents and the sections at the addresses, the redirects, the
 * folders by their selectors, the target folders of the schema version and,
 * at a field with {@code acyclic}, the version itself --
 * binds the tenant and the scope in every statement. The first document of
 * the folder is laid down before the measure, since that create alone also
 * records the time of the first document of its folder.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ReferenceFieldStatementCountIT {

    private static final String SCOPE = "ref-statements";
    private static final String LINKS = "\"links\":{\"type\":\"ref\",\"many\":true,\"target\":[\"people\"],"
        + "\"resolution\":true,\"acyclic\":true}";
    private static final String FIELDS = "{" + LINKS + "}";

    @Inject
    SessionFactory factory;

    @Test
    void ten_elements_take_the_statements_of_one_on_create_edit_write_and_raise() {
        String scopeId = ReferenceCalls.ready(SCOPE, "reports", FIELDS);
        ValueCalls.declared(SCOPE, "drafts", "{\"note\":{\"type\":\"text\"}}");
        List<String> targets = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ValueCalls.created(Surface.REST, SCOPE, PEOPLE, "p" + i, null);
            targets.add("\"" + ReferenceCalls.address(SCOPE, "people/p" + i) + "\"");
        }
        String one = "{\"links\":[" + targets.get(0) + "]}";
        String ten = "{\"links\":[" + String.join(",", targets) + "]}";
        ValueCalls.created(Surface.REST, SCOPE, "reports", "first", null);

        long createOne = counted(() -> ValueCalls.create(Surface.REST, SCOPE, "reports", "one", one));
        long createTen = counted(() -> ValueCalls.create(Surface.REST, SCOPE, "reports", "ten", ten));
        assertThat(createTen).as("create: ten elements and one").isEqualTo(createOne);
        assertThat(ReferenceCalls.stored(scopeId, "reports", "ten", null)).as("the ten edges stand").hasSize(10);

        ValueCalls.created(Surface.REST, SCOPE, "reports", "edit-one", null);
        ValueCalls.created(Surface.REST, SCOPE, "reports", "edit-ten", null);
        String oneToken = ValueCalls.token(ValueCalls.read(Surface.REST, SCOPE, "reports", "edit-one"));
        String tenToken = ValueCalls.token(ValueCalls.read(Surface.REST, SCOPE, "reports", "edit-ten"));
        long editOne = counted(() -> ValueCalls.edit(Surface.REST, SCOPE, "reports", "edit-one", oneToken, null, one));
        long editTen = counted(() -> ValueCalls.edit(Surface.REST, SCOPE, "reports", "edit-ten", tenToken, null, ten));
        assertThat(editTen).as("edit: ten elements and one").isEqualTo(editOne);

        String body = "{\"title\":\"Part\",\"body\":\"Text.\"}";
        long writeOne = counted(() -> ValueCalls.write(Surface.REST, SCOPE, "reports", "edit-one", "part", null, body,
            one, null));
        long writeTen = counted(() -> ValueCalls.write(Surface.REST, SCOPE, "reports", "edit-ten", "part", null, body,
            ten, null));
        assertThat(writeTen).as("write: ten elements and one").isEqualTo(writeOne);

        ValueCalls.created(Surface.REST, SCOPE, "drafts", "raise-one", null);
        ValueCalls.created(Surface.REST, SCOPE, "drafts", "raise-ten", null);
        assertThat(ValueCalls.declared(SCOPE, "drafts", "{\"note\":{\"type\":\"text\"}," + LINKS + "}"))
            .isEqualTo(2);
        String raiseOne = ValueCalls.token(ValueCalls.read(Surface.REST, SCOPE, "drafts", "raise-one"));
        String raiseTen = ValueCalls.token(ValueCalls.read(Surface.REST, SCOPE, "drafts", "raise-ten"));
        long raisedOne = counted(() -> ValueCalls.raise(Surface.REST, SCOPE, "drafts", "raise-one", raiseOne, one,
            null));
        long raisedTen = counted(() -> ValueCalls.raise(Surface.REST, SCOPE, "drafts", "raise-ten", raiseTen, ten,
            null));
        assertThat(raisedTen).as("raise: ten elements and one").isEqualTo(raisedOne);
    }

    @Test
    void every_statement_of_the_check_that_reads_a_target_binds_the_scope() {
        ReferenceCalls.ready(SCOPE, "reports", FIELDS);
        ValueCalls.created(Surface.REST, SCOPE, PEOPLE, "bound", null);
        String value = "{\"links\":[\"" + ReferenceCalls.address(SCOPE, "people/bound") + "\",\""
            + ReferenceCalls.address(SCOPE, "people/bound/part") + "\",\"" + ReferenceCalls.address(SCOPE,
            "people/gone") + "\"]}";

        List<String> sent = StatementRecorder.during(() -> assertThat(ValueCalls.create(Surface.REST, SCOPE,
            "reports", "recorded", value).refused()).isTrue());

        List<String> reads = sent.stream().map(String::toLowerCase).filter(sql -> sql.startsWith("select")
            && ((sql.contains(" from document ") && sql.contains(".slug in ")) || sql.contains(" from section ")
            || sql.contains(" from redirect ") || (sql.contains(" from folder ") && sql.contains(".selector in "))
            || sql.contains(" from schema_target_folder ") || sql.contains(" from schema_version "))).toList();
        for (String table : List.of(" from document ", " from section ", " from redirect ", " from folder ",
                " from schema_target_folder ", " from schema_version ")) {
            assertThat(reads).as("the check read" + table + ": " + sent).anyMatch(sql -> sql.contains(table));
        }
        assertThat(reads).as("each binds the scope in its own statement").allMatch(sql -> sql.contains("scope_id=?")
            || sql.contains("scope_id = ?"));
        assertThat(reads).as("and the tenant").allMatch(sql -> sql.contains("tenant_id=?")
            || sql.contains("tenant_id = ?"));
    }

    /** The statements the service prepares for {@code call}, which must not be refused. */
    private long counted(Supplier<MoveCalls.Answer> call) {
        Statistics statistics = factory.getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            MoveCalls.Answer answer = call.get();
            assertThat(answer.refused()).as(answer.raw()).isFalse();
            long prepared = statistics.getPrepareStatementCount();
            assertThat(prepared).as("the statistics measured the call; zero would mean they did not").isPositive();
            return prepared;
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }
}
