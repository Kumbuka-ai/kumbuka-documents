/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.RecordingReadFilter;
import ai.kumbuka.documents.StatementRecorder;
import ai.kumbuka.documents.WithTestParts;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.contract.QueryCalls.Way;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The read filter (DEC-0060 C11) decides, before the statement, whether the
 * caller may filter query by a declared field, against the running service and
 * PostgreSQL: with a test implementation that refuses the field {@code note}
 * -- as an edition that keeps a field out of the filter does --, a filter that
 * names it, under {@code values/} or {@code document/values/}, is refused with
 * the refusal the read filter raises, naming the path of the field and no
 * value, on every way in, and no statement reads a value; the same filter on
 * another field is read, its value in the statement of the page.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithTestParts.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class QueryValueReadFilterIT {

    private static final String SCOPE = "query-values-read-filter";
    private static final String FOLDER = "ledger";
    private static final String SENT = "sent2c8a";

    private static boolean laid;

    private static synchronized void ready() {
        if (laid) {
            return;
        }
        DatabaseResource.scope(SCOPE);
        ValueCalls.declared(SCOPE, FOLDER, "{\"note\":{\"type\":\"text\"},\"amount\":{\"type\":\"number\"}}");
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, "one", "{\"note\":\"" + SENT + "\",\"amount\":3}");
        ValueCalls.written(Surface.REST, SCOPE, FOLDER, "one", "intro", null, "{\"title\":\"S\",\"body\":\"B\"}",
            "{\"amount\":3}");
        laid = true;
    }

    @AfterEach
    void reset() {
        RecordingReadFilter.reset();
    }

    @Test
    void a_field_the_read_filter_refuses_is_refused_before_the_statement_naming_its_path_and_no_value() {
        ready();
        RecordingReadFilter.unfilterable("note");
        for (Way way : Way.values()) {
            List<MoveCalls.Answer> answers = new ArrayList<>();
            List<String> statements = StatementRecorder.during(() -> {
                answers.add(QueryCalls.query(way, SCOPE, FOLDER, Map.of("filter", "values/note eq '" + SENT + "'",
                    "count", true)));
                answers.add(QueryCalls.query(way, SCOPE, FOLDER, Map.of("target", "section", "filter",
                    "values/amount eq 3 and document/values/note eq '" + SENT + "'")));
            });
            List<String> paths = List.of("filter.values.note", "filter.document.values.note");
            for (int i = 0; i < answers.size(); i++) {
                MoveCalls.Answer answer = answers.get(i);
                MoveCalls.refused(way == Way.MCP ? Surface.MCP : Surface.REST, answer, "ARGUMENT_INVALID", 400);
                assertThat(answer.body().getList("data.offenders")).as(way + ": " + answer.raw())
                    .containsExactly(paths.get(i));
                assertThat(answer.raw()).as(way + ": no value in the refusal").doesNotContain(SENT);
            }
            assertThat(statements).as(way + ": the fields of the folder are read: " + statements)
                .anyMatch(sql -> sql.contains("field_definition"));
            assertThat(statements).as(way + ": no value is read: " + statements)
                .noneMatch(sql -> sql.contains("field_value"));
            assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, FOLDER, Map.of("filter", "values/amount eq 3"))))
                .as(way + ": a field the read filter admits is read").containsExactly("ledger/one");
        }
        RecordingReadFilter.reset();
        for (Way way : Way.values()) {
            assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, FOLDER, Map.of("filter", "values/note eq '" + SENT
                + "'")))).as(way + ": admitted again, the field filters").containsExactly("ledger/one");
        }
    }
}
