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
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The values a call sends that the store cannot hold, refused before they are
 * bound, on REST and on MCP, against the running service and PostgreSQL under
 * the real roles (C22.3, C8.8): a text field of create, edit, write and derive
 * that holds U+0000 is {@code ARGUMENT_INVALID} naming the field, and the
 * object stays as it was or is not laid down; a limit of the window of curate
 * outside the years 1 to 9999 in UTC is {@code ARGUMENT_INVALID} naming the
 * limit, and a curate with the first time of the range succeeds and sets
 * the limit; a cursor of a view, of the edges or of the catalogue whose part
 * holds U+0000, and a cursor of a view whose token lies outside that range,
 * is {@code CURSOR_MALFORMED} naming {@code after}. A text field with U+0000
 * and a limit outside the range are refused so in a scope the caller does
 * not see and on an object that does not stand, before either is looked at
 * (C1.3). No call ends as {@code UNEXPECTED_FAILURE}. Every cursor here
 * is built from one the service handed out: decoded, one part replaced, encoded
 * again.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class InputRangeRefusalIT {

    /** A text with U+0000 inside it. */
    private static final String NUL = "ti\u0000tle";
    private static final int EDGE_PAGE = 200;

    @Test
    void a_create_with_u0000_in_a_field_is_invalid_naming_it_and_lays_nothing_down() {
        for (Surface surface : Surface.values()) {
            for (String field : List.of("title", "purpose", "language")) {
                String slug = "nul-create-" + name(surface) + "-" + field;
                Map<String, Object> fields = new LinkedHashMap<>(Map.of("title", "The guide", "purpose",
                    "A guide to begin with.", "language", "en"));
                fields.put(field, NUL);
                invalid(surface, create(surface, slug, fields), "fields." + field);
                assertThat(SectionCalls.count("SELECT count(*) FROM document WHERE slug = '" + slug + "'"))
                    .as(surface + ": no document " + slug).isZero();
            }
        }
    }

    @Test
    void u0000_in_a_field_is_refused_before_the_scope_and_the_stock_are_looked_at() {
        for (Surface surface : Surface.values()) {
            invalid(surface, createIn(surface, DatabaseResource.PRIVATE, "nul-unseen-" + name(surface),
                Map.of("title", NUL, "purpose", "A guide to begin with.", "language", "en")), "fields.title");
            invalid(surface, MoveCalls.edit(surface, "nul-nowhere-" + name(surface), "2026-12-24T00:00:00Z",
                Map.of("title", NUL)), "fields.title");
            invalid(surface, LifecycleCalls.curate(surface, "nul-nowhere-" + name(surface) + "/intro",
                "2026-12-24T00:00:00Z", Map.of("valid_from", "-9999-01-01T00:00:00Z")), "fields.valid_from");
        }
    }

    @Test
    void an_edit_with_u0000_in_a_field_is_invalid_naming_it_and_leaves_the_document_as_it_was() {
        for (Surface surface : Surface.values()) {
            String document = "nul-edit-" + name(surface);
            SectionCalls.document(document);
            String token = SectionCalls.head(document).getString("conflict_token");
            String before = SectionCalls.storedDocument(document);
            for (String field : List.of("title", "purpose", "summary")) {
                invalid(surface, MoveCalls.edit(surface, document, token, Map.of(field, NUL)), "fields." + field);
            }
            assertThat(SectionCalls.storedDocument(document)).as(surface + ": the document unchanged")
                .isEqualTo(before);
        }
    }

    @Test
    void a_write_with_u0000_in_its_title_is_invalid_naming_it_and_writes_nothing() {
        for (Surface surface : Surface.values()) {
            String document = "nul-write-" + name(surface);
            SectionCalls.document(document);
            String token = SectionCalls.laid(document, "intro", "Intro", "Body.").getString("conflict_token");
            String before = SectionCalls.storedSection(document, "intro");
            invalid(surface, MoveCalls.write(surface, document + "/intro", token, Map.of("title", NUL)),
                "fields.title");
            invalid(surface, MoveCalls.write(surface, document + "/fresh", null, Map.of("title", NUL, "body",
                "Body.")), "fields.title");
            assertThat(SectionCalls.storedSection(document, "intro")).as(surface + ": the section unchanged")
                .isEqualTo(before);
            assertThat(SectionCalls.count("SELECT count(*) FROM section s JOIN document d ON d.id = s.document_id "
                + "WHERE d.slug = '" + document + "' AND s.slug = 'fresh'")).as(surface + ": no section laid down")
                .isZero();
        }
    }

    @Test
    void a_derive_with_u0000_in_the_summary_the_model_or_the_node_is_invalid_naming_it_and_derives_nothing() {
        for (Surface surface : Surface.values()) {
            String document = "nul-derive-" + name(surface);
            SectionCalls.document(document);
            String before = DeriveCalls.onDocument(document);
            invalid(surface, DeriveCalls.derive(surface, document, DeriveCalls.fields("summary", NUL), 1),
                "fields.summary");
            Map<String, Object> model = DeriveCalls.sent(DeriveCalls.fields("summary", "A summary."), 1);
            model.put("model", NUL);
            invalid(surface, DeriveCalls.call(surface, SectionCalls.SCOPE, document, model), "model");
            Map<String, Object> node = DeriveCalls.sent(DeriveCalls.fields("summary", "A summary."), 1);
            node.put("node", NUL);
            invalid(surface, DeriveCalls.call(surface, SectionCalls.SCOPE, document, node), "node");
            assertThat(DeriveCalls.onDocument(document)).as(surface + ": no machine field written")
                .isEqualTo(before);
        }
    }

    @Test
    void a_limit_of_curate_outside_the_years_1_to_9999_is_invalid_naming_it_and_the_first_time_of_the_range_is_taken() {
        for (Surface surface : Surface.values()) {
            String document = "range-curate-" + name(surface);
            SectionCalls.document(document);
            String token = SectionCalls.laid(document, "intro", "Intro", "Body.").getString("conflict_token");
            String before = LifecycleCalls.sectionRow(document, "intro");
            invalid(surface, LifecycleCalls.curate(surface, document + "/intro", token,
                Map.of("valid_from", "-9999-01-01T00:00:00Z")), "fields.valid_from");
            invalid(surface, LifecycleCalls.curate(surface, document + "/intro", token,
                Map.of("valid_until", "+10000-01-01T00:00:00Z")), "fields.valid_until");
            assertThat(LifecycleCalls.sectionRow(document, "intro")).as(surface + ": the section unchanged")
                .isEqualTo(before);
            LifecycleCalls.answered(surface, LifecycleCalls.curate(surface, document + "/intro", token,
                Map.of("valid_from", "0001-01-01T00:00:00Z")));
            assertThat(SectionCalls.storedRow("SELECT (s.valid_from IS NOT NULL)::text FROM section s JOIN document d "
                + "ON d.id = s.document_id WHERE d.slug = '" + document + "' AND d.folder = 'default' AND s.slug = "
                + "'intro'", "the start of the window")).as(surface + ": the start of the window is set")
                .isEqualTo("true");
        }
    }

    @Test
    void a_cursor_of_a_view_with_u0000_or_a_token_outside_the_range_is_malformed() {
        for (Surface surface : Surface.values()) {
            String document = "nul-outline-" + name(surface);
            SectionCalls.document(document);
            for (int i = 0; i < 5; i++) {
                SectionCalls.laid(document, "big-" + i, "Big " + i, String.valueOf((char) ('a' + i)).repeat(65_536));
            }
            String cursor = cursorOf(OutlineCalls.page(surface, document, "fulldocument", Optional.empty())
                .getString("fields.next_cursor"));
            for (String changed : List.of(replaced(cursor, 9, part -> part + "\u0000"),
                    replaced(cursor, 4, part -> "\u0000" + part),
                    replaced(cursor, 7, part -> "-9999-01-01T00:00:00Z"),
                    replaced(cursor, 7, part -> "+10000-01-01T00:00:00Z"))) {
                malformed(surface, OutlineCalls.read(surface, document, "fulldocument", Optional.of(changed)), changed);
            }
        }
    }

    @Test
    void a_cursor_of_the_edges_with_u0000_is_malformed() {
        for (Surface surface : Surface.values()) {
            String document = "nul-refs-" + name(surface);
            String source = "nul-refs-src-" + name(surface);
            SectionCalls.document(document);
            SectionCalls.document(source);
            SectionCalls.laid(source, "many", "Many", IntStream.range(0, EDGE_PAGE + 1)
                .mapToObj(i -> EdgeCalls.OWN + document + "/s" + i).collect(Collectors.joining(" ")));
            String cursor = cursorOf(EdgeCalls.page(surface, document, Optional.empty(), Optional.empty())
                .getString("fields.next_cursor"));
            for (String changed : List.of(replaced(cursor, 8, part -> part + "\u0000"),
                    replaced(cursor, 10, part -> "\u0000" + part))) {
                malformed(surface, EdgeCalls.refs(surface, document, Optional.empty(), Optional.of(changed)), changed);
            }
        }
    }

    @Test
    void a_cursor_of_the_catalogue_with_u0000_is_malformed() {
        String scope = "nul-digest";
        DatabaseResource.scope(scope);
        DigestCalls.created(scope, List.of("entry-a", "entry-b"));
        String cursor = cursorOf(DigestCalls.page(Surface.REST, scope, Optional.of(1), Optional.empty())
            .getString("next_cursor"));
        for (Surface surface : Surface.values()) {
            for (String changed : List.of(replaced(cursor, 4, part -> part + "\u0000"),
                    replaced(cursor, 3, part -> "\u0000" + part))) {
                MoveCalls.Answer answer = DigestCalls.digest(surface, scope, Optional.empty(), Optional.of(changed));
                MoveCalls.refused(surface, answer, "CURSOR_MALFORMED", 400);
                assertThat(answer.body().getList("data.offenders")).as(answer.raw()).containsExactly("after");
                assertThat(answer.raw()).as("the cursor is never given back").doesNotContain(changed);
            }
        }
    }

    /** A create of the document {@code slug} in the folder default of the scope every member sees. */
    private static MoveCalls.Answer create(Surface surface, String slug, Map<String, Object> fields) {
        return createIn(surface, SectionCalls.SCOPE, slug, fields);
    }

    /** A create of the document {@code slug} in the folder default of {@code scope}. */
    private static MoveCalls.Answer createIn(Surface surface, String scope, String slug, Map<String, Object> fields) {
        if (surface == Surface.REST) {
            return MoveCalls.rest(SectionCalls.json().redirects().follow(false)
                .body(SectionCalls.text(Map.of("slug", slug, "fields", fields))).post("/api/" + scope + "/default"));
        }
        return MoveCalls.mcp("documents_create", Map.of("scope", scope, "folder", "default", "slug", slug, "fields",
            fields));
    }

    /** That {@code answer} is {@code ARGUMENT_INVALID} naming {@code offender} alone, and repeats no U+0000. */
    private static void invalid(Surface surface, MoveCalls.Answer answer, String offender) {
        MoveCalls.refused(surface, answer, "ARGUMENT_INVALID", 400);
        assertThat(answer.body().getList("data.offenders")).as(answer.raw()).containsExactly(offender);
        assertThat(answer.raw()).as("no refusal repeats the text sent").doesNotContain("\\u0000")
            .doesNotContain("\u0000");
    }

    /** That {@code answer} is {@code CURSOR_MALFORMED} naming {@code after}, and never gives the cursor back. */
    private static void malformed(Surface surface, OutlineCalls.Answer answer, String cursor) {
        assertThat(answer.refused()).as(answer.raw()).isTrue();
        assertThat(answer.reason()).as(answer.raw()).isEqualTo("CURSOR_MALFORMED");
        assertThat(answer.offenders()).as(answer.raw()).containsExactly("after");
        assertThat(answer.raw()).as("the cursor is never given back").doesNotContain(cursor);
        if (surface == Surface.REST) {
            assertThat(answer.status()).as(answer.raw()).isEqualTo(400);
        }
    }

    /** The cursor of a second page, which must stand. */
    private static String cursorOf(String cursor) {
        assertThat(cursor).as("a second page follows").isNotBlank();
        return cursor;
    }

    /** The cursor {@code cursor} with its part {@code index} replaced as {@code change} makes it, encoded again. */
    private static String replaced(String cursor, int index, UnaryOperator<String> change) {
        String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", -1);
        parts[index] = change.apply(parts[index]);
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(String.join("|", parts).getBytes(StandardCharsets.UTF_8));
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
