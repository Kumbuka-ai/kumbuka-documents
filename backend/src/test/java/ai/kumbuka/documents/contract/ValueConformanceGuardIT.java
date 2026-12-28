/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.SwitchableTypeCheck;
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
import io.restassured.response.Response;
import org.jboss.logmanager.ExtLogRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The conformance probe of the documents service against the type catalogue
 * (DEC-0060 C10): a probe of this service alone, no shared code. A folder
 * declares one field of every type of the catalogue of the build, once single
 * and once many, beside a required text, a required list of a choice and a
 * field maintained by machine. Every one of these 20 fields takes a valid
 * value through create and through edit and answers it in its answer form, on
 * REST and on MCP, and a field sent as {@code null} on an edit loses its
 * value. The write path of a section is held the same way (REA-0002 S3): every
 * type takes a valid value through write on a section and answers it in its
 * answer form, and every refusal but those of a required field, which binds
 * the document alone, is observed with its code and its path on a write of a
 * section, on both surfaces, each with its red state on a write over REST,
 * the check of that one case switched off. Every refusal of the order of the values is observed with its code
 * and its path, on create and on edit, on both surfaces, each with its red
 * state on a create over REST: the check of that one case switched off by the
 * test double of the type check ({@link SwitchableTypeCheck}, a replaceable
 * part, DEC-0060 C11), the same create is laid down, or fails where the value
 * cannot take its stored form, and switched on again, it is refused as
 * before. The bounds against overload are observed on create and on edit, on
 * both surfaces: a number whose plain notation would hold a billion
 * characters, a component of a duration of 100000 digits, a list of 1001
 * elements, a list nested 990-fold, an object in a list and as a value, each
 * {@code ARGUMENT_INVALID} with its path; a list nested 1000-fold is refused
 * by the JSON reader before the adapter sees it, as {@code PAYLOAD_MALFORMED}
 * on REST and the JSON-RPC parse error on MCP; a JSON-RPC identifier that is
 * no string of at most 255 characters and no integer of the range of a long
 * is answered with the refusal of an invalid request and the identifier
 * {@code null}. The round trips of C12 and C13 and the cases of C4 are read
 * back on both surfaces. A record and a versioned_ref, which the community
 * build does not carry, are planted by SQL as a schema version past the
 * declaration and refused on create and on edit, on both surfaces, with a
 * value and, on an edit, with {@code null}; the red state of each switches
 * the refusal of its type off on a create over REST, a record sent as a text,
 * since an object is refused by its shape before the type check sees it. The
 * log lines of the refused calls of the order are caught and hold no value
 * sent, nor does any refusal, checked for every case whose value is distinct
 * enough to be found in a text -- a truth value, a duration such as {@code P}
 * or {@code P1M} and the name of a choice are not, and the refusal of a
 * missing field sends no value. The expected forms are literals of DEC-0060
 * C6, C12 and C13 and of the order that builds the values. And C9: a listing
 * filters a field that is {@code many} by whether its list contains a value,
 * for a choice, a number and a text, on every way in of query, and refuses a
 * sort by such a field with {@code SORT_UNDECLARED} naming it.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithTestParts.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ValueConformanceGuardIT {

    private static final String SCOPE = "values-conformance";
    private static final String FOLDER = "catalogue";
    private static final String CHOICES = "\"choices\":[{\"name\":\"low\"},{\"name\":\"high\"}]";
    private static final String DECLARATION = "{"
        + "\"flag\":{\"type\":\"boolean\"},\"flags\":{\"type\":\"boolean\",\"many\":true},"
        + "\"amount\":{\"type\":\"number\"},\"amounts\":{\"type\":\"number\",\"many\":true},"
        + "\"day\":{\"type\":\"date\"},\"days\":{\"type\":\"date\",\"many\":true},"
        + "\"at\":{\"type\":\"datetime\"},\"ats\":{\"type\":\"datetime\",\"many\":true},"
        + "\"clock\":{\"type\":\"time\"},\"clocks\":{\"type\":\"time\",\"many\":true},"
        + "\"span\":{\"type\":\"duration\"},\"spans\":{\"type\":\"duration\",\"many\":true},"
        + "\"note\":{\"type\":\"text\"},\"notes\":{\"type\":\"text\",\"many\":true},"
        + "\"level\":{\"type\":\"choice\"," + CHOICES + "},\"levels\":{\"type\":\"choice\",\"many\":true," + CHOICES
        + "},\"link\":{\"type\":\"ref\"},\"links\":{\"type\":\"ref\",\"many\":true},"
        + "\"secret\":{\"type\":\"secret_ref\"},\"secrets\":{\"type\":\"secret_ref\",\"many\":true},"
        + "\"needed\":{\"type\":\"text\",\"required\":true},"
        + "\"needed_many\":{\"type\":\"choice\",\"many\":true,\"required\":true," + CHOICES + "},"
        + "\"score\":{\"type\":\"number\",\"maintained\":\"machine\"}}";
    private static final String REQUIRED = "\"needed\":\"present\",\"needed_many\":[\"low\"]";
    private static final String LINK = "documents://values-conformance/catalogue/target";
    private static final String OTHER_LINK = "documents://values-conformance/catalogue/other/part";
    private static final String INVALID = "ARGUMENT_INVALID";
    private static final String MISSING = "ARGUMENT_MISSING";
    private static final String UNKNOWN = "ARGUMENT_UNKNOWN";
    private static final String UNDECLARED = "VALUE_UNDECLARED";
    /** The name of the field no schema version declares, which no refusal may repeat. */
    private static final String UNDECLARED_NAME = "undeclared_mark";
    /** The paths the schema version of the folder declares, as a refusal of an undeclared field names them. */
    private static final List<String> DECLARED = List.of("values.flag", "values.flags", "values.amount",
        "values.amounts", "values.day", "values.days", "values.at", "values.ats", "values.clock", "values.clocks",
        "values.span", "values.spans", "values.note", "values.notes", "values.level", "values.levels",
        "values.link", "values.links", "values.secret", "values.secrets", "values.needed", "values.needed_many",
        "values.score");

    private static int counter;

    /** One refusal of the order: the member sent, the code and the path it names, the value never to travel. */
    private record Case(String member, String reason, String path, String sent) {

        int status() {
            return UNDECLARED.equals(reason) ? 422 : 400;
        }
    }

    /** Every refusal of the values but those of a document without schema version and of a planted type. */
    private static final List<Case> CASES = List.of(
        new Case("\"undeclared_mark\":\"undeclared-value-sent\"", UNKNOWN, "values.undeclared_mark",
            "undeclared-value-sent"),
        new Case("\"needed\":null", MISSING, "values.needed", ""),
        new Case("\"needed_many\":[]", MISSING, "values.needed_many", ""),
        new Case("\"level\":\"medium\"", UNDECLARED, "values.level", "medium"),
        new Case("\"levels\":[\"low\",\"medium-level\"]", UNDECLARED, "values.levels.1", "medium-level"),
        new Case("\"flag\":\"true\"", INVALID, "values.flag", ""),
        new Case("\"amount\":\"98765.4321\"", INVALID, "values.amount", "98765.4321"),
        new Case("\"note\":9876543210123", INVALID, "values.note", "9876543210123"),
        new Case("\"notes\":\"one-scalar-sent\"", INVALID, "values.notes", "one-scalar-sent"),
        new Case("\"note\":[\"listed-text-sent\"]", INVALID, "values.note", "listed-text-sent"),
        new Case("\"link\":\"not-an-address-sent\"", INVALID, "values.link", "not-an-address-sent"),
        new Case("\"secret\":\"" + "s".repeat(256) + "\"", INVALID, "values.secret", "s".repeat(256)),
        new Case("\"secret\":\"vault name sent\"", INVALID, "values.secret", "vault name sent"),
        new Case("\"clock\":\"24:00:00\"", INVALID, "values.clock", "24:00:00"),
        new Case("\"clock\":\"12:00:00+01:00\"", INVALID, "values.clock", "12:00:00+01:00"),
        new Case("\"at\":\"10000-01-01T00:00:00Z\"", INVALID, "values.at", "10000-01-01T00:00:00Z"),
        new Case("\"at\":\"2026-12-20T23:59:60Z\"", INVALID, "values.at", "2026-12-20T23:59:60Z"),
        new Case("\"at\":\"2026-12-20T09:18:00.1234Z\"", INVALID, "values.at", "2026-12-20T09:18:00.1234Z"),
        new Case("\"span\":\"P1M\"", INVALID, "values.span", ""),
        new Case("\"span\":\"-PT1S\"", INVALID, "values.span", "-PT1S"),
        new Case("\"span\":\"PT1.5M\"", INVALID, "values.span", "PT1.5M"),
        new Case("\"span\":\"P\"", INVALID, "values.span", ""),
        new Case("\"span\":\"PT9223372036854775.808S\"", INVALID, "values.span", "PT9223372036854775.808S"),
        new Case("\"day\":\"2026-02-30\"", INVALID, "values.day", "2026-02-30"),
        new Case("\"note\":\"" + "x".repeat(4097) + "\"", INVALID, "values.note", "x".repeat(4097)),
        new Case("\"levels\":[\"low\",\"low\"]", INVALID, "values.levels.1", ""),
        new Case("\"links\":[\"" + LINK + "\",\"" + LINK + "\"]", INVALID, "values.links.1", LINK),
        new Case("\"score\":314159265", INVALID, "values.score", "314159265"));

    private final List<String> lines = new CopyOnWriteArrayList<>();
    private final Handler catcher = new Handler() {
        private final SimpleFormatter format = new SimpleFormatter();

        @Override
        public void publish(LogRecord line) {
            String message = line instanceof ExtLogRecord formatted ? formatted.getFormattedMessage()
                : format.formatMessage(line);
            lines.add(message + " " + Arrays.toString(line.getParameters()) + (line.getThrown() == null ? ""
                : " " + line.getThrown()));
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
    void restore() {
        SwitchableTypeCheck.restore();
        Logger.getLogger("").removeHandler(catcher);
    }

    private static synchronized String slug(String stem) {
        counter++;
        return stem + "-" + counter;
    }

    private static void ready() {
        DatabaseResource.scope(SCOPE);
        if (FolderCalls.read(SCOPE, FOLDER).statusCode() == 404) {
            ValueCalls.declared(SCOPE, FOLDER, DECLARATION);
        }
    }

    @Test
    void a_listing_filters_a_many_field_by_containment_and_refuses_a_sort_by_it_naming_the_field() {
        ready();
        String slug = slug("containment");
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, slug, "{" + REQUIRED + ",\"levels\":[\"high\",\"low\"],"
            + "\"amounts\":[1000,0.0025],\"notes\":[\"b\",\"a\"]}");
        String own = " and slug eq '" + slug + "'";
        for (QueryCalls.Way way : QueryCalls.Way.values()) {
            for (String filter : List.of("values/levels/any(v: v eq 'high')", "values/amounts/any(v: v eq 2.5E-3)",
                "values/amounts/any(v: v in (1e3, 7))", "values/notes/any(v: v eq 'a')",
                "values/levels/all(v: v in ('high', 'low'))")) {
                assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, FOLDER, Map.of("filter", filter + own))))
                    .as(way + ": the list contains it: " + filter).containsExactly(FOLDER + "/" + slug);
            }
            for (String filter : List.of("values/levels/any(v: v eq 'medium')", "values/amounts/any(v: v eq 1001)",
                "values/levels/all(v: v eq 'high')")) {
                assertThat(QueryCalls.paths(QueryCalls.page(way, SCOPE, FOLDER, Map.of("filter", filter + own))))
                    .as(way + ": the list does not: " + filter).isEmpty();
            }
            for (String field : List.of("levels", "amounts")) {
                MoveCalls.Answer refused = QueryCalls.query(way, SCOPE, FOLDER, Map.of("sort", "values/" + field));
                MoveCalls.refused(way == QueryCalls.Way.MCP ? Surface.MCP : Surface.REST, refused, "SORT_UNDECLARED",
                    400);
                assertThat(refused.body().getList("data.offenders")).as(way + ": the refusal names the field")
                    .containsExactly("sort.values." + field);
            }
        }
    }

    @Test
    void every_type_of_the_catalogue_takes_its_value_through_create_and_edit_in_its_answer_form() {
        ready();
        for (Surface surface : Surface.values()) {
            String slug = slug("valid-" + surface.name().toLowerCase());
            MoveCalls.Answer created = ValueCalls.created(surface, SCOPE, FOLDER, slug, "{" + REQUIRED
                + ",\"flag\":true,\"flags\":[true,false],\"amount\":1.50,\"amounts\":[1e3,2.5E-3],"
                + "\"day\":\"2026-12-10\",\"days\":[\"2024-02-29\"],\"at\":\"2026-12-20T10:18:00+01:00\","
                + "\"ats\":[\"2026-12-20t10:18:00z\",\"2025-12-31T23:59:59.999-01:00\"],\"clock\":\"12:00:00.5\","
                + "\"clocks\":[\"00:00:00\",\"23:59:59.999\"],\"span\":\"PT90M\",\"spans\":[\"PT0.500S\",\"PT0S\"],"
                + "\"note\":\"e\\u0301 stays\",\"notes\":[\"b\",\"a\",\"b\"],\"level\":\"high\",\"levels\":[\"high\","
                + "\"low\"],\"link\":\"" + LINK + "\",\"links\":[\"" + LINK + "\"],"
                + "\"secret\":\"vault:prod/db.password\","
                + "\"secrets\":[]}");
            String raw = created.raw();
            assertThat(created.body().getLong("fields.schema_version")).as(raw).isEqualTo(1);
            assertThat(created.body().getBoolean("fields.values.flag")).as(raw).isTrue();
            assertThat(created.body().getList("fields.values.flags")).containsExactly(true, false);
            assertThat(raw).as("1.50 keeps its scale, 1e3 and 2.5E-3 come in plain notation")
                .contains("\"amount\":1.50").contains("\"amounts\":[1000,0.0025]");
            assertThat(created.body().getString("fields.values.day")).isEqualTo("2026-12-10");
            assertThat(created.body().getList("fields.values.days")).containsExactly("2024-02-29");
            assertThat(created.body().getString("fields.values.at")).isEqualTo("2026-12-20T09:18:00.000Z");
            assertThat(created.body().getList("fields.values.ats"))
                .containsExactly("2026-12-20T10:18:00.000Z", "2026-01-01T00:59:59.999Z");
            assertThat(created.body().getString("fields.values.clock")).isEqualTo("12:00:00.500");
            assertThat(created.body().getList("fields.values.clocks")).containsExactly("00:00:00.000", "23:59:59.999");
            assertThat(created.body().getString("fields.values.span")).isEqualTo("PT1H30M");
            assertThat(created.body().getList("fields.values.spans")).containsExactly("PT0.5S", "PT0S");
            assertThat(created.body().getString("fields.values.note")).as("the text stays as sent, not normalised")
                .isEqualTo("e\u0301 stays");
            assertThat(created.body().getList("fields.values.notes")).containsExactly("b", "a", "b");
            assertThat(created.body().getString("fields.values.level")).isEqualTo("high");
            assertThat(created.body().getList("fields.values.levels")).containsExactly("high", "low");
            assertThat(created.body().getString("fields.values.link")).isEqualTo(LINK);
            assertThat(created.body().getList("fields.values.links")).containsExactly(LINK);
            assertThat(created.body().getString("fields.values.secret")).isEqualTo("vault:prod/db.password");
            assertThat(created.body().getList("fields.values.secrets")).as("the empty list reads as []").isEmpty();
            assertThat(created.body().getMap("fields.values")).as("a field never written is absent")
                .doesNotContainKey("score");
            assertThat(ValueCalls.read(surface, SCOPE, FOLDER, slug).body().getMap("fields.values"))
                .as("read answers what create answered").isEqualTo(created.body().getMap("fields.values"));

            MoveCalls.Answer edited = ValueCalls.edit(surface, SCOPE, FOLDER, slug, ValueCalls.token(created), null,
                "{\"flag\":false,\"flags\":[false],\"amount\":-0,\"amounts\":[12.300,-7],"
                    + "\"day\":\"2027-01-01\",\"days\":[\"2028-02-29\"],\"at\":\"2026-12-20t10:18:00z\","
                    + "\"ats\":[\"2026-06-01T02:00:00+02:00\"],\"clock\":\"00:00:00\",\"clocks\":[\"13:14:15.016\"],"
                    + "\"span\":\"P1DT0.5S\",\"spans\":[\"P2D\",\"PT1M0.250S\"],\"note\":\"edited text\","
                    + "\"notes\":[],\"level\":\"low\",\"levels\":[\"low\"],\"link\":\"" + OTHER_LINK + "\","
                    + "\"links\":[\"" + OTHER_LINK + "\",\"" + LINK + "\"],\"secret\":\"a\","
                    + "\"secrets\":[\"vault:other/key\"]}");
            String rawEdit = edited.raw();
            assertThat(edited.refused()).as(rawEdit).isFalse();
            assertThat(edited.body().getBoolean("fields.values.flag")).as(rawEdit).isFalse();
            assertThat(edited.body().getList("fields.values.flags")).containsExactly(false);
            assertThat(rawEdit).as("-0 is answered as 0, 12.300 keeps its scale")
                .contains("\"amount\":0").contains("\"amounts\":[12.300,-7]");
            assertThat(edited.body().getString("fields.values.day")).isEqualTo("2027-01-01");
            assertThat(edited.body().getList("fields.values.days")).containsExactly("2028-02-29");
            assertThat(edited.body().getString("fields.values.at")).isEqualTo("2026-12-20T10:18:00.000Z");
            assertThat(edited.body().getList("fields.values.ats")).containsExactly("2026-06-01T00:00:00.000Z");
            assertThat(edited.body().getString("fields.values.clock")).isEqualTo("00:00:00.000");
            assertThat(edited.body().getList("fields.values.clocks")).containsExactly("13:14:15.016");
            assertThat(edited.body().getString("fields.values.span")).isEqualTo("P1DT0.5S");
            assertThat(edited.body().getList("fields.values.spans")).containsExactly("P2D", "PT1M0.25S");
            assertThat(edited.body().getString("fields.values.note")).isEqualTo("edited text");
            assertThat(edited.body().getList("fields.values.notes")).isEmpty();
            assertThat(edited.body().getString("fields.values.level")).isEqualTo("low");
            assertThat(edited.body().getList("fields.values.levels")).containsExactly("low");
            assertThat(edited.body().getString("fields.values.link")).isEqualTo(OTHER_LINK);
            assertThat(edited.body().getList("fields.values.links")).containsExactly(OTHER_LINK, LINK);
            assertThat(edited.body().getString("fields.values.secret")).isEqualTo("a");
            assertThat(edited.body().getList("fields.values.secrets")).containsExactly("vault:other/key");

            MoveCalls.Answer removed = ValueCalls.edit(surface, SCOPE, FOLDER, slug, ValueCalls.token(edited), null,
                "{\"days\":null}");
            assertThat(removed.refused()).as(removed.raw()).isFalse();
            assertThat(removed.body().getMap("fields.values")).as("null removed days, the fields left out stay")
                .doesNotContainKey("days").containsEntry("level", "low").containsEntry("note", "edited text");
        }
    }

    @Test
    void every_type_takes_its_value_through_write_on_a_section_and_every_refusal_holds_there_with_its_red_state() {
        ready();
        String document = slug("sectioned");
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, document, "{" + REQUIRED + "}");
        for (Surface surface : Surface.values()) {
            String section = "valid-" + surface.name().toLowerCase();
            MoveCalls.Answer laid = ValueCalls.written(surface, SCOPE, FOLDER, document, section, null,
                "{\"title\":\"S\",\"body\":\"B\"}", "{\"flag\":true,\"flags\":[false],\"amount\":1.50,"
                    + "\"amounts\":[1e3],\"day\":\"2026-12-10\",\"days\":[\"2024-02-29\"],"
                    + "\"at\":\"2026-12-20T10:18:00+01:00\",\"ats\":[\"2026-12-20t10:18:00z\"],"
                    + "\"clock\":\"12:00:00.5\",\"clocks\":[\"23:59:59.999\"],\"span\":\"PT90M\","
                    + "\"spans\":[\"PT0.500S\"],\"note\":\"e\\u0301 stays\",\"notes\":[\"b\",\"a\"],"
                    + "\"level\":\"high\",\"levels\":[\"low\"],\"link\":\"" + LINK + "\",\"links\":[\""
                    + LINK + "\"],\"secret\":\"vault:prod/db.password\",\"secrets\":[],"
                    + "\"needed_many\":[]}");
            String raw = laid.raw();
            assertThat(laid.body().getBoolean("fields.values.flag")).as(raw).isTrue();
            assertThat(laid.body().getList("fields.values.flags")).containsExactly(false);
            assertThat(raw).contains("\"amount\":1.50").contains("\"amounts\":[1000]");
            assertThat(laid.body().getString("fields.values.day")).isEqualTo("2026-12-10");
            assertThat(laid.body().getList("fields.values.days")).containsExactly("2024-02-29");
            assertThat(laid.body().getString("fields.values.at")).isEqualTo("2026-12-20T09:18:00.000Z");
            assertThat(laid.body().getList("fields.values.ats")).containsExactly("2026-12-20T10:18:00.000Z");
            assertThat(laid.body().getString("fields.values.clock")).isEqualTo("12:00:00.500");
            assertThat(laid.body().getList("fields.values.clocks")).containsExactly("23:59:59.999");
            assertThat(laid.body().getString("fields.values.span")).isEqualTo("PT1H30M");
            assertThat(laid.body().getList("fields.values.spans")).containsExactly("PT0.5S");
            assertThat(laid.body().getString("fields.values.note")).isEqualTo("e\u0301 stays");
            assertThat(laid.body().getList("fields.values.notes")).containsExactly("b", "a");
            assertThat(laid.body().getString("fields.values.level")).isEqualTo("high");
            assertThat(laid.body().getList("fields.values.levels")).containsExactly("low");
            assertThat(laid.body().getString("fields.values.link")).isEqualTo(LINK);
            assertThat(laid.body().getList("fields.values.links")).containsExactly(LINK);
            assertThat(laid.body().getString("fields.values.secret")).isEqualTo("vault:prod/db.password");
            assertThat(laid.body().getList("fields.values.secrets")).isEmpty();
            assertThat(laid.body().getList("fields.values.needed_many"))
                .as("a required list takes the empty list on a section").isEmpty();
            assertThat(laid.body().getMap("fields.values")).as("a required field is not asked of a section")
                .doesNotContainKey("needed");
            MoveCalls.Answer read = ValueCalls.readSection(surface, SCOPE, FOLDER, document, section);
            assertThat(read.body().getMap("fields.values")).as("read answers what write answered")
                .isEqualTo(laid.body().getMap("fields.values"));
        }

        MoveCalls.Answer standing = ValueCalls.written(Surface.REST, SCOPE, FOLDER, document, "refused", null,
            "{\"title\":\"S\",\"body\":\"B\"}", null);
        String token = ValueCalls.token(standing);
        for (Case refusal : CASES) {
            if (MISSING.equals(refusal.reason())) {
                continue;
            }
            for (Surface surface : Surface.values()) {
                refused(surface, ValueCalls.write(surface, SCOPE, FOLDER, document, "refused", token, null,
                    "{" + refusal.member() + "}", null), refusal);
            }
            SwitchableTypeCheck.bypass(refusal.path());
            MoveCalls.Answer bypassed = ValueCalls.write(Surface.REST, SCOPE, FOLDER, document, slug("bypassed"),
                null, "{\"title\":\"S\",\"body\":\"B\"}", "{" + refusal.member() + "}", null);
            assertThat(!bypassed.refused() || "UNEXPECTED_FAILURE".equals(bypassed.reason()))
                .as("RED STATE, observed: the check of " + refusal.path() + " switched off, the same write of a "
                    + "section is no longer refused with " + refusal.reason() + ": " + bypassed.raw()).isTrue();
            SwitchableTypeCheck.restore();
            refused(Surface.REST, ValueCalls.write(Surface.REST, SCOPE, FOLDER, document, "refused", token, null,
                "{" + refusal.member() + "}", null), refusal);
        }
        for (Surface surface : Surface.values()) {
            MoveCalls.Answer optional = ValueCalls.write(surface, SCOPE, FOLDER, document, "refused", token, null,
                "{\"needed\":null,\"needed_many\":[]}", null);
            assertThat(optional.refused()).as("the refusals of a required field do not hold on a section: "
                + optional.raw()).isFalse();
            token = ValueCalls.token(optional);
        }
    }

    @Test
    void a_value_beyond_its_bounds_is_refused_on_both_surfaces_before_it_is_expanded_or_copied() {
        ready();
        MoveCalls.Answer standing = ValueCalls.created(Surface.REST, SCOPE, FOLDER, slug("bounded"), "{" + REQUIRED
            + "}");
        String edited = standing.body().getString("address").substring(standing.body().getString("address")
            .lastIndexOf('/') + 1);
        String token = ValueCalls.token(standing);
        String thousandAndOne = "[" + String.join(",", Collections.nCopies(1001, "\"e\"")) + "]";
        String nested = "[".repeat(990) + "\"e\"" + "]".repeat(990);
        List<Case> bounds = List.of(
            new Case("\"amount\":1e999999999", INVALID, "values.amount", ""),
            new Case("\"amount\":1e-999999999", INVALID, "values.amount", ""),
            new Case("\"amounts\":[1e999999999]", INVALID, "values.amounts.0", ""),
            new Case("\"span\":\"PT" + "9".repeat(100_000) + "S\"", INVALID, "values.span", ""),
            new Case("\"notes\":" + thousandAndOne, INVALID, "values.notes", ""),
            new Case("\"notes\":" + nested, INVALID, "values.notes", ""),
            new Case("\"notes\":[{\"a\":\"b\"}]", INVALID, "values.notes", ""),
            new Case("\"note\":{\"a\":\"b\"}", INVALID, "values.note", ""));
        for (Case bound : bounds) {
            for (Surface surface : Surface.values()) {
                refused(surface, ValueCalls.create(surface, SCOPE, FOLDER, slug("bounded"),
                    createValues(bound.member())), bound);
                refused(surface, ValueCalls.edit(surface, SCOPE, FOLDER, edited, token, null,
                    "{" + bound.member() + "}"), bound);
            }
        }
        assertThat(ValueCalls.read(Surface.REST, SCOPE, FOLDER, edited).body().getString("conflict_token"))
            .as("no refused edit changed the document").isEqualTo(token);

        String deeper = "[".repeat(1000) + "\"e\"" + "]".repeat(1000);
        MoveCalls.Answer rest = ValueCalls.create(Surface.REST, SCOPE, FOLDER, slug("bounded"),
            "{" + REQUIRED + ",\"notes\":" + deeper + "}");
        MoveCalls.refused(Surface.REST, rest, "PAYLOAD_MALFORMED", 400);
        Response mcp = given().contentType("application/json").body("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":"
            + "\"tools/call\",\"params\":{\"name\":\"documents_create\",\"arguments\":{\"scope\":\"" + SCOPE
            + "\",\"folder\":\"" + FOLDER + "\",\"slug\":\"" + slug("bounded") + "\",\"fields\":" + ValueCalls.FIELDS
            + ",\"values\":{" + REQUIRED + ",\"notes\":" + deeper + "}}}}").post("/mcp");
        assertThat(mcp.jsonPath().getInt("error.code"))
            .as("a list nested 1000-fold lies deeper than the JSON reader admits: the parse error of JSON-RPC, "
                + "before the adapter sees it: " + mcp.asString()).isEqualTo(-32700);
    }

    @Test
    void a_request_whose_identifier_is_no_bounded_string_or_integer_is_refused_without_its_identifier() {
        for (String id : List.of("1e999999999", "\"" + "i".repeat(256) + "\"", "1.5", "{}")) {
            Response answer = given().contentType("application/json").body("{\"jsonrpc\":\"2.0\",\"id\":" + id
                + ",\"method\":\"ping\"}").post("/mcp");
            assertThat(answer.statusCode()).as(answer.asString()).isEqualTo(200);
            assertThat(answer.jsonPath().getInt("error.code")).as("the identifier " + id.substring(0,
                Math.min(id.length(), 20)) + ": " + answer.asString().substring(0, Math.min(answer.asString().length(),
                300))).isEqualTo(-32600);
            assertThat(answer.asString()).as("the identifier is answered as null").contains("\"id\":null")
                .hasSizeLessThan(1000);
        }
        Response kept = given().contentType("application/json").body("{\"jsonrpc\":\"2.0\",\"id\":\""
            + "i".repeat(255) + "\",\"method\":\"ping\"}").post("/mcp");
        assertThat(kept.jsonPath().getString("id")).as("an identifier of 255 characters is echoed")
            .isEqualTo("i".repeat(255));
        Response large = given().contentType("application/json").body("{\"jsonrpc\":\"2.0\",\"id\":"
            + "9223372036854775807,\"method\":\"ping\"}").post("/mcp");
        assertThat(large.asString()).as("an integer of the range of a long is echoed")
            .contains("\"id\":9223372036854775807");
    }

    @Test
    void the_numbers_and_the_times_of_dec_0060_come_back_on_rest_and_mcp_as_the_decision_names_them() {
        ready();
        for (Surface surface : Surface.values()) {
            String slug = slug("round-" + surface.name().toLowerCase());
            MoveCalls.Answer created = ValueCalls.created(surface, SCOPE, FOLDER, slug, "{" + REQUIRED
                + ",\"amounts\":[0.1,0.2,0.123456789012345678901234567890,0.12345678901234567890],"
                + "\"at\":\"2026-12-20T10:18:00+01:00\",\"span\":\"PT90M\",\"spans\":[\"PT0.500S\",\"PT0S\"]}");
            MoveCalls.Answer read = ValueCalls.read(surface, SCOPE, FOLDER, slug);
            for (MoveCalls.Answer answer : List.of(created, read)) {
                assertThat(answer.raw()).as(surface + ": the decimals unchanged, C12")
                    .contains("\"amounts\":[0.1,0.2,0.123456789012345678901234567890,0.12345678901234567890]");
                assertThat(answer.body().getString("fields.values.at")).isEqualTo("2026-12-20T09:18:00.000Z");
                assertThat(answer.body().getString("fields.values.span")).isEqualTo("PT1H30M");
                assertThat(answer.body().getList("fields.values.spans")).containsExactly("PT0.5S", "PT0S");
            }
            MoveCalls.Answer edited = ValueCalls.edit(surface, SCOPE, FOLDER, slug, ValueCalls.token(created), null,
                "{\"at\":\"2026-12-20t10:18:00z\"}");
            assertThat(edited.body().getString("fields.values.at")).as(edited.raw())
                .isEqualTo("2026-12-20T10:18:00.000Z");
        }
    }

    @Test
    void every_refusal_names_its_path_on_create_and_on_edit_and_turns_red_with_its_check_switched_off() {
        ready();
        MoveCalls.Answer standing = ValueCalls.created(Surface.REST, SCOPE, FOLDER, slug("edited"), "{" + REQUIRED
            + "}");
        String edited = standing.body().getString("address").substring(standing.body().getString("address")
            .lastIndexOf('/') + 1);
        String token = ValueCalls.token(standing);
        List<String> refusals = new ArrayList<>();
        Logger service = Logger.getLogger("ai.kumbuka.documents");
        Level before = service.getLevel();
        service.setLevel(Level.ALL);
        catcher.setLevel(Level.ALL);
        Logger.getLogger("").addHandler(catcher);
        for (Case refusal : CASES) {
            String values = createValues(refusal.member());
            for (Surface surface : Surface.values()) {
                MoveCalls.Answer created = ValueCalls.create(surface, SCOPE, FOLDER, slug("refused"), values);
                refused(surface, created, refusal);
                refusals.add(created.raw());
                MoveCalls.Answer edit = ValueCalls.edit(surface, SCOPE, FOLDER, edited, token, null,
                    "{" + refusal.member() + "}");
                refused(surface, edit, refusal);
                refusals.add(edit.raw());
            }
            Logger.getLogger("").removeHandler(catcher);
            SwitchableTypeCheck.bypass(refusal.path());
            MoveCalls.Answer bypassed = ValueCalls.create(Surface.REST, SCOPE, FOLDER, slug("bypassed"), values);
            assertThat(!bypassed.refused() || "UNEXPECTED_FAILURE".equals(bypassed.reason()))
                .as("RED STATE, observed: the check of " + refusal.path() + " switched off, the same create is no "
                    + "longer refused with " + refusal.reason() + ": it is laid down, or it fails where the value "
                    + "cannot take its stored form: " + bypassed.raw()).isTrue();
            SwitchableTypeCheck.restore();
            Logger.getLogger("").addHandler(catcher);
            refused(Surface.REST, ValueCalls.create(Surface.REST, SCOPE, FOLDER, slug("restored"), values), refusal);
        }
        Logger.getLogger("").removeHandler(catcher);
        service.setLevel(before);
        assertThat(ValueCalls.read(Surface.REST, SCOPE, FOLDER, edited).body().getString("conflict_token"))
            .as("no refused edit changed the document").isEqualTo(token);
        for (Case refusal : CASES) {
            if (refusal.sent().isEmpty()) {
                continue;
            }
            assertThat(refusals).as("no refusal carries the value sent for " + refusal.path())
                .noneMatch(raw -> raw.contains(refusal.sent()));
            assertThat(lines).as("no log line of a refused call carries the value sent for " + refusal.path())
                .noneMatch(line -> line.contains(refusal.sent()));
        }
        assertThat(lines).as("the log lines of the refused calls were caught, the refusals among them")
            .anyMatch(line -> line.contains("refused: ARGUMENT_INVALID"));
    }

    @Test
    void a_document_without_a_schema_version_takes_the_empty_object_alone_and_refuses_a_field_as_unknown() {
        ready();
        DatabaseResource.scope(SCOPE);
        for (Surface surface : Surface.values()) {
            MoveCalls.Answer plain = ValueCalls.created(surface, SCOPE, "default", slug("plain"), "{}");
            assertThat(plain.body().getMap("fields")).as(plain.raw()).doesNotContainKey("schema_version");
            assertThat(plain.body().getMap("fields.values")).isEmpty();
            MoveCalls.Answer refused = ValueCalls.create(surface, SCOPE, "default", slug("plain"),
                "{\"" + UNDECLARED_NAME + "\":\"x\"}");
            ValueCalls.unknown(surface, refused, List.of(), UNDECLARED_NAME);
            MoveCalls.Answer edit = ValueCalls.edit(surface, SCOPE, "default", plain.body().getString("address")
                .substring(plain.body().getString("address").lastIndexOf('/') + 1), ValueCalls.token(plain), null,
                "{\"" + UNDECLARED_NAME + "\":\"x\"}");
            ValueCalls.unknown(surface, edit, List.of(), UNDECLARED_NAME);
        }
        SwitchableTypeCheck.bypass("values." + UNDECLARED_NAME);
        MoveCalls.Answer bypassed = ValueCalls.create(Surface.REST, SCOPE, "default", slug("plain"),
            "{\"" + UNDECLARED_NAME + "\":\"x\"}");
        assertThat(bypassed.refused()).as("RED STATE, observed: the check of the undeclared field switched off, the "
            + "create of a document of default is no longer refused, and the value goes nowhere: " + bypassed.raw())
            .isFalse();
        assertThat(bypassed.body().getMap("fields.values")).isEmpty();
        SwitchableTypeCheck.restore();
    }

    @Test
    void a_record_and_a_versioned_ref_planted_past_the_declaration_are_refused_on_every_write() {
        ready();
        String scopeId = DatabaseResource.scope(SCOPE);
        String folder = "planted";
        if (FolderCalls.read(SCOPE, folder).statusCode() == 404) {
            FolderCalls.declared(SCOPE, folder);
            String row = "(SELECT id FROM documents.folder WHERE scope_id = '" + scopeId + "' AND selector = '"
                + folder + "')";
            String version = "(SELECT id FROM documents.schema_version WHERE folder_id = " + row + ")";
            DatabaseResource.executeInOne(
                "INSERT INTO documents.schema_version (id, tenant_id, scope_id, folder_id, number, "
                    + "meta_schema_version, created_at) SELECT gen_random_uuid(), '" + DatabaseResource.TENANT
                    + "', '" + scopeId + "', " + row + ", 1, 1, now()",
                definition(scopeId, row, "rec", "record"), definition(scopeId, row, "vref", "versioned_ref"),
                member(scopeId, version, row, "rec", 0), member(scopeId, version, row, "vref", 1));
        }
        String vref = "\"vref\":\"" + ValueCalls.address(SCOPE, folder, "x") + "@1\"";
        List<String> planted = List.of("\"rec\":\"not-an-object\"", "\"rec\":null", vref, "\"vref\":null");
        MoveCalls.Answer standing = ValueCalls.created(Surface.MCP, SCOPE, folder, slug("planted"), null);
        assertThat(standing.body().getLong("fields.schema_version")).as("the planted version is in force")
            .isEqualTo(1);
        String edited = standing.body().getString("address").substring(standing.body().getString("address")
            .lastIndexOf('/') + 1);
        String token = ValueCalls.token(standing);
        for (Surface surface : Surface.values()) {
            for (String member : planted) {
                List<String> path = List.of(member.startsWith("\"rec\"") ? "values.rec" : "values.vref");
                if (!member.endsWith(":null")) {
                    ValueCalls.refused(surface, ValueCalls.create(surface, SCOPE, folder, slug("planted"),
                        "{" + member + "}"), INVALID, 400, path);
                }
                ValueCalls.refused(surface, ValueCalls.edit(surface, SCOPE, folder, edited, token, null,
                    "{" + member + "}"), INVALID, 400, path);
            }
            ValueCalls.refused(surface, ValueCalls.create(surface, SCOPE, folder, slug("planted"),
                "{\"rec\":{\"a\":1}}"), INVALID, 400, List.of("values.rec"));
        }
        for (String member : List.of("\"rec\":\"not-an-object\"", vref)) {
            String path = member.startsWith("\"rec\"") ? "values.rec" : "values.vref";
            SwitchableTypeCheck.bypass(path);
            MoveCalls.Answer bypassed = ValueCalls.create(Surface.REST, SCOPE, folder, slug("planted"),
                "{" + member + "}");
            assertThat(bypassed.refused() && INVALID.equals(bypassed.reason()))
                .as("RED STATE, observed: the refusal of " + path + ", a type the build does not carry, switched "
                    + "off, the create is no longer refused with ARGUMENT_INVALID: " + bypassed.raw()).isFalse();
            SwitchableTypeCheck.restore();
            ValueCalls.refused(Surface.REST, ValueCalls.create(Surface.REST, SCOPE, folder, slug("planted"),
                "{" + member + "}"), INVALID, 400, List.of(path));
        }
    }

    /**
     * That {@code answer} is the refusal of {@code refusal}: its code, and
     * its path under {@code offenders}, or, for a field the version does not
     * declare, the declared paths under {@code accepts} and the undeclared
     * name nowhere.
     */
    private static void refused(Surface surface, MoveCalls.Answer answer, Case refusal) {
        if (UNKNOWN.equals(refusal.reason())) {
            ValueCalls.unknown(surface, answer, DECLARED, UNDECLARED_NAME);
        } else {
            ValueCalls.refused(surface, answer, refusal.reason(), refusal.status(), List.of(refusal.path()));
        }
    }

    /** The values of a create that meets {@code member} alone: the required fields beside it, unless it is one. */
    private static String createValues(String member) {
        if (member.startsWith("\"needed\":")) {
            return "{\"needed_many\":[\"low\"]," + member + "}";
        }
        if (member.startsWith("\"needed_many\":")) {
            return "{\"needed\":\"present\"," + member + "}";
        }
        return "{" + REQUIRED + "," + member + "}";
    }

    private static String definition(String scopeId, String folder, String name, String type) {
        return "INSERT INTO documents.field_definition (id, tenant_id, scope_id, folder_id, name, type, inverse, "
            + "created_in, acyclic_from_version) SELECT gen_random_uuid(), '" + DatabaseResource.TENANT + "', '"
            + scopeId + "', " + folder + ", '" + name + "', '" + type + "', NULL, 1, NULL";
    }

    private static String member(String scopeId, String version, String folder, String name, int ordinal) {
        return "INSERT INTO documents.schema_version_field (id, tenant_id, scope_id, schema_version_id, "
            + "field_definition_id, ordinal, required, many, description, maintained, resolution_obligation, laid_in) "
            + "SELECT gen_random_uuid(), '" + DatabaseResource.TENANT + "', '" + scopeId + "', " + version
            + ", (SELECT id FROM documents.field_definition WHERE folder_id = " + folder + " AND name = '" + name
            + "'), " + ordinal + ", false, false, NULL, 'caller', false, '0'";
    }
}
