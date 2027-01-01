/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static ai.kumbuka.documents.contract.ReferenceCalls.PEOPLE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A write of a field of type {@code ref} takes the same number of statements
 * for a value of ten elements as for a value of one, on {@code create},
 * {@code edit}, {@code write} and {@code raise}, at a field with
 * {@code acyclic} whose targets stand, so that the cycle check searches: the
 * check reads the targets with statements whose number depends on what the
 * elements name, not on how many they are, and the elements of the value and
 * the edges are written in JDBC batches of at most 500 rows, one batch each
 * for one element and for ten, never a statement per element; and the cycle
 * check takes the same number for a way back to the owner of twenty steps as
 * for one of two, admitted, and for a ring of twenty-one objects as for one
 * of three, refused. Measured and not claimed, by Hibernate's statistics,
 * enabled for the call alone, against the running service and PostgreSQL
 * under the real roles; and the SQL of the check of a create, read as the
 * ORM sends it ({@link StatementRecorder}) -- the documents and the sections
 * at the addresses, the redirects, the folders by their selectors, the
 * target folders of the schema version, at a field with {@code acyclic} the
 * version itself and the search of the cycle check --, binds the tenant and
 * the scope in every statement, and the search binds both at every table it
 * reads. The first document of the folder is laid down before the measure,
 * since that create alone also records the time of the first document of
 * its folder.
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

        List<String> reads = sent.stream().map(String::toLowerCase).filter(sql -> (sql.startsWith("select")
            && ((sql.contains(" from document ") && sql.contains(" unnest(")) || sql.contains(" from section ")
            || sql.contains(" from redirect ") || (sql.contains(" from folder ") && sql.contains(".selector = any("))
            || sql.contains(" from schema_target_folder ") || sql.contains(" from schema_version ")))
            || sql.startsWith("with recursive")).toList();
        for (String table : List.of(" from document ", " from section ", " from redirect ", " from folder ",
                " from schema_target_folder ", " from schema_version ", " from edge ")) {
            assertThat(reads).as("the check read" + table + ": " + sent).anyMatch(sql -> sql.contains(table));
        }
        assertThat(reads).as("each binds the scope in its own statement").allMatch(sql -> sql.contains("scope_id=?")
            || sql.contains("scope_id = ?"));
        assertThat(reads).as("and the tenant").allMatch(sql -> sql.contains("tenant_id=?")
            || sql.contains("tenant_id = ?"));
        List<String> searched = reads.stream().filter(sql -> sql.startsWith("with recursive")).toList();
        assertThat(searched).as("the search of the cycle check: " + sent).hasSize(1);
        String search = searched.get(0);
        Matcher tables = Pattern.compile("(?:from|join) (edge|section|document|redirect|folder) ([a-z]+)\\b")
            .matcher(search);
        Map<String, Integer> read = new LinkedHashMap<>();
        while (tables.find()) {
            read.merge(tables.group(1) + " " + tables.group(2), 1, Integer::sum);
        }
        assertThat(read).as("every table the search reads: edge, section and document of the edges, the "
            + "documents and sections that stand, each four times, and the redirects of a target and of its "
            + "document").isEqualTo(Map.of("edge e", 1, "section s", 1, "document d", 1, "document sd", 4,
            "section ss", 4, "redirect r", 1, "redirect rd", 1));
        read.forEach((table, times) -> {
            String alias = table.substring(table.indexOf(' ') + 1);
            assertThat(occurrences(search, alias + ".scope_id = ?")).as("the search binds " + table
                + " to the scope at each reference").isEqualTo((long) times);
            assertThat(occurrences(search, alias + ".tenant_id = ?")).as("and to the tenant").isEqualTo((long) times);
        });
    }

    @Test
    void a_path_of_twenty_steps_takes_the_statements_of_a_path_of_two_admitted_and_refused() {
        String scopeId = ReferenceCalls.ready(SCOPE + "-paths", "chains", "{\"chain\":{\"type\":\"ref\","
            + "\"many\":true,\"acyclic\":true}}");
        String scope = SCOPE + "-paths";
        ValueCalls.created(Surface.REST, scope, "chains", "first", null);
        long[] admitted = new long[2];
        long[] refused = new long[2];
        int[] lengths = {2, 20};
        for (int at = 0; at < lengths.length; at++) {
            String owner = "owner-" + lengths[at];
            ValueCalls.created(Surface.REST, scope, "chains", owner, null);
            ValueCalls.created(Surface.REST, scope, "chains", "aside-" + lengths[at], null);
            for (int step = 0; step < lengths[at]; step++) {
                ValueCalls.created(Surface.REST, scope, "chains", "step-" + lengths[at] + "-" + step, null);
            }
            for (int step = 0; step < lengths[at]; step++) {
                String next = step + 1 < lengths[at] ? "step-" + lengths[at] + "-" + (step + 1) : owner;
                CycleCalls.edited(scope, "chains", "step-" + lengths[at] + "-" + step, "{\"chain\":[\""
                    + ReferenceCalls.address(scope, "chains/" + next) + "\"]}");
            }
            String aside = "{\"chain\":[\"" + ReferenceCalls.address(scope, "chains/aside-" + lengths[at]) + "\"]}";
            String closing = "{\"chain\":[\"" + ReferenceCalls.address(scope, "chains/step-" + lengths[at] + "-0")
                + "\"]}";
            String token = ValueCalls.token(ValueCalls.read(Surface.REST, scope, "chains", owner));
            admitted[at] = counted(() -> ValueCalls.edit(Surface.REST, scope, "chains", owner, token, null, aside));
            String after = ValueCalls.token(ValueCalls.read(Surface.REST, scope, "chains", owner));
            refused[at] = prepared(() -> ValueCalls.edit(Surface.REST, scope, "chains", owner, after, null, closing),
                true);
        }
        assertThat(admitted[1]).as("a search back over twenty steps and over two, admitted").isEqualTo(admitted[0]);
        assertThat(refused[1]).as("a ring of twenty-one objects and of three, refused").isEqualTo(refused[0]);
        assertThat(ReferenceCalls.stored(scopeId, "chains", "owner-20", null)).as("the refused ring wrote nothing")
            .containsExactly(ReferenceCalls.address(scope, "chains/aside-20") + " field chain resolved");
    }

    /** How often {@code binding} stands in {@code sql} after a character that is no letter, digit or underscore. */
    private static long occurrences(String sql, String binding) {
        return Pattern.compile("(?<![a-z0-9_])" + Pattern.quote(binding)).matcher(sql).results().count();
    }

    /** The statements the service prepares for {@code call}, which must not be refused. */
    private long counted(Supplier<MoveCalls.Answer> call) {
        return prepared(call, false);
    }

    /** The statements the service prepares for {@code call}, which is refused exactly where {@code refusal}. */
    private long prepared(Supplier<MoveCalls.Answer> call, boolean refusal) {
        Statistics statistics = factory.getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            MoveCalls.Answer answer = call.get();
            assertThat(answer.refused()).as(answer.raw()).isEqualTo(refusal);
            long prepared = statistics.getPrepareStatementCount();
            assertThat(prepared).as("the statistics measured the call; zero would mean they did not").isPositive();
            return prepared;
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }
}
