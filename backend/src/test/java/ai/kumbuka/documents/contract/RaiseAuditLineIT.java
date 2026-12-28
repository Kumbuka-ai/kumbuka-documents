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
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.response.Response;
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The attributable line of a raise (REA-0002 S4; C13.3): a raise changes the
 * rules every later write of the document is held to, so once its transaction
 * has committed one INFO line names the call, the technical address of the
 * document, the schema version it carried before and the one it carries after,
 * the acting subject and the scope's id -- {@code write committed: raise
 * document/<id> schema_version/1 schema_version/2 by subject/<sub> scope <id>}
 * --, as the declaration of a folder writes its line. No line for a raise that
 * is refused and rolls back, and none for the repetition of an idempotency key,
 * which changes nothing. The line carries no request id a caller sent, in its
 * text or in its logging context, no field name, no value and no count.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class RaiseAuditLineIT {

    private static final String FOLDER = "reports";
    private static final String REQUEST = "00000000-0000-4000-8000-0000000a0d17";

    /** One caught line: its text and the request id of its logging context, empty where it carries none. */
    private record Line(String text, String requestId) {
    }

    private final List<Line> lines = new CopyOnWriteArrayList<>();
    private final Handler catcher = new Handler() {
        private final SimpleFormatter format = new SimpleFormatter();

        @Override
        public void publish(LogRecord line) {
            if (line instanceof ExtLogRecord formatted) {
                Object requestId = formatted.getMdc("request_id");
                lines.add(new Line(formatted.getFormattedMessage(), requestId == null ? "" : requestId.toString()));
            } else {
                lines.add(new Line(format.formatMessage(line), ""));
            }
        }

        @Override
        public void flush() {
            // every line is held as it comes
        }

        @Override
        public void close() {
            // nothing to release
        }
    };

    @AfterEach
    void release() {
        Logger.getLogger("").removeHandler(catcher);
    }

    @Test
    void a_committed_raise_writes_one_attributable_line_and_a_refused_one_and_a_repetition_none() {
        String scope = "raise-audit";
        String scopeId = DatabaseResource.scope(scope);
        ValueCalls.declared(scope, FOLDER, "{\"note\":{\"type\":\"text\"}}");
        ValueCalls.created(Surface.REST, scope, FOLDER, "audited", "{\"note\":\"value-mark-audit\"}");
        ValueCalls.declared(scope, FOLDER, "{\"note\":{\"type\":\"text\"},\"size\":{\"type\":\"number\"}}");
        String token = ValueCalls.token(ValueCalls.read(Surface.REST, scope, FOLDER, "audited"));
        String document = DatabaseResource.textAsRuntime(DatabaseResource.TENANT, DatabaseResource.WRITER,
            "SELECT id::text FROM document WHERE scope_id = '" + scopeId + "' AND slug = 'audited'");
        catcher.setLevel(Level.ALL);
        Logger.getLogger("").addHandler(catcher);

        Response refused = raise(scope, "2000-01-01T00:00:00Z", "audit-key-refused");
        assertThat(refused.statusCode()).as(refused.asString()).isEqualTo(412);
        assertThat(raiseLines()).as("a refused raise rolls back and writes no line").isEmpty();

        Response raised = raise(scope, token, "audit-key");
        assertThat(raised.statusCode()).as(raised.asString()).isEqualTo(200);
        List<Line> written = raiseLines();
        assertThat(written).as("one line for the committed raise").hasSize(1);
        assertThat(written.get(0).text()).isEqualTo("write committed: raise document/" + document
            + " schema_version/1 schema_version/2 by subject/" + DatabaseResource.WRITER + " scope " + scopeId);
        assertThat(written.get(0).requestId()).as("no request id a caller sent, in the context of the line")
            .isEmpty();
        assertThat(written.get(0).text()).as("no request id, no field name, no value").doesNotContain(REQUEST)
            .doesNotContain("note").doesNotContain("size").doesNotContain("value-mark-audit");

        Response repeated = raise(scope, token, "audit-key");
        assertThat(repeated.statusCode()).as(repeated.asString()).isEqualTo(200);
        assertThat(raiseLines()).as("the repetition of the key changes nothing and writes no line").hasSize(1);
    }

    private static Response raise(String scope, String token, String key) {
        return given().contentType("application/json").header("If-Match", "\"" + token + "\"")
            .header("Idempotency-Key", key).header("Kumbuka-Request-Id", REQUEST)
            .body("{\"values\":{\"size\":2}}").post("/api/" + scope + "/" + FOLDER + "/audited:raise");
    }

    /** The caught lines of a committed raise. */
    private List<Line> raiseLines() {
        return lines.stream().filter(line -> line.text().startsWith("write committed: raise ")).toList();
    }
}
