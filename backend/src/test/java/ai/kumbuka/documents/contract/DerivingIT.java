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
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static ai.kumbuka.documents.contract.LifecycleCalls.documentRow;
import static ai.kumbuka.documents.contract.LifecycleCalls.sectionRow;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code derive} on REST and on MCP, against the running service and
 * PostgreSQL under the real roles (C22.3; REA-0001 A2; the concept of the
 * documents, section 4): a summary and tag suggestions written on a document
 * and on a section, each for itself, both at once or one; {@code null}
 * deletes a field, and deleting one the object lacks writes nothing; a repeat
 * with the same value, model, node and input version writes nothing, its
 * time included, while a new model or a new input version writes the field
 * anew; neither the version, nor the time, nor the conflict token of the
 * object moves, measured on the row, and no idempotency key is spent; the
 * answer is the object as a read with {@code include=meta} shows it, with
 * {@code derived}; a read shows each field with its value, {@code stale} and
 * its provenance, the node absent where none was sent, and no
 * {@code derived} where the object carries no field; a field is stale after a
 * write of its section, after an edit of its document and at once under a
 * smaller input version, and a write of a section leaves the fields of its
 * document as they are; a tag suggestion the scope does not declare is taken
 * and attaches nothing; and the remove of a section and the emptying of the
 * trash take the fields with them.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class DerivingIT {

    private static final String SUMMARY = "A guide to begin with, in two sentences. It names the first steps.";

    @Test
    void derive_on_a_document_and_a_section_on_both_surfaces() {
        for (Surface surface : Surface.values()) {
            String document = "deriving-" + surface.name().toLowerCase();
            SectionCalls.document(document);
            SectionCalls.laid(document, "intro", "Intro", "Body.");
            String documentBefore = documentRow(document);
            String sectionBefore = sectionRow(document, "intro");
            long keys = TagCalls.keys();

            Map<String, Object> both = new LinkedHashMap<>();
            both.put("summary", SUMMARY);
            both.put("tag_suggestions", List.of("deriving-zeta", "deriving-alpha", "deriving-zeta"));
            Map<String, Object> sent = DeriveCalls.sent(both, 1);
            sent.put("node", "probe-node");
            JsonPath answer = DeriveCalls.derived(surface, DeriveCalls.call(surface, SectionCalls.SCOPE, document,
                sent));
            assertThat(answer.getString("address")).isEqualTo(MoveCalls.address(document));
            assertThat(answer.getMap("fields.derived").keySet()).containsExactly("summary", "tag_suggestions");
            assertThat(answer.getString("fields.derived.summary.value")).isEqualTo(SUMMARY);
            assertThat(answer.getBoolean("fields.derived.summary.stale")).isFalse();
            assertThat(answer.getMap("fields.derived.summary.provenance").keySet()).containsExactly("written_by",
                "model", "node", "witnessed", "written_at", "input_version");
            assertThat(answer.getString("fields.derived.summary.provenance.written_by"))
                .isEqualTo(DatabaseResource.WRITER);
            assertThat(answer.getString("fields.derived.summary.provenance.model")).isEqualTo(DeriveCalls.MODEL);
            assertThat(answer.getString("fields.derived.summary.provenance.node")).isEqualTo("probe-node");
            assertThat(answer.getBoolean("fields.derived.summary.provenance.witnessed")).isFalse();
            assertThat(answer.getLong("fields.derived.summary.provenance.input_version")).isEqualTo(1);
            assertThat(answer.getString("fields.derived.summary.provenance.written_at")).isNotBlank();
            assertThat(answer.getList("fields.derived.tag_suggestions.value"))
                .as("the suggestions kept once each, in byte order").containsExactly("deriving-alpha", "deriving-zeta");
            assertThat(answer.getString("fields.summary")).as("the authored summary is another member").isNull();
            assertThat(answer.getMap("fields")).as("the answer is the document as a read with meta shows it")
                .isEqualTo(MoveCalls.read(surface, document, "meta", Optional.empty()).body().getMap("fields"));

            JsonPath onSection = DeriveCalls.derived(surface, DeriveCalls.derive(surface, document + "/intro",
                DeriveCalls.fields("summary", "The intro."), 1));
            assertThat(onSection.getString("address")).isEqualTo(MoveCalls.address(document + "/intro"));
            assertThat(onSection.getMap("fields.derived").keySet()).as("one field, the section's own")
                .containsExactly("summary");
            assertThat(onSection.getMap("fields.derived.summary.provenance")).as("no node sent, none read")
                .doesNotContainKey("node");
            assertThat(SectionCalls.section(document, "intro").getString("fields.derived.summary.value"))
                .isEqualTo("The intro.");
            assertThat(SectionCalls.head(document).getString("fields.derived.summary.value"))
                .as("the document keeps its own summary").isEqualTo(SUMMARY);

            JsonPath deleted = DeriveCalls.derived(surface, DeriveCalls.derive(surface, document,
                DeriveCalls.fields("tag_suggestions", null), 1));
            assertThat(deleted.getMap("fields.derived").keySet()).as("null deletes the suggestions")
                .containsExactly("summary");
            String afterDelete = DeriveCalls.rows();
            DeriveCalls.derived(surface, DeriveCalls.derive(surface, document + "/intro",
                DeriveCalls.fields("tag_suggestions", null), 1));
            assertThat(DeriveCalls.rows()).as("deleting a field the section lacks writes nothing")
                .isEqualTo(afterDelete);
            DeriveCalls.derived(surface, DeriveCalls.derive(surface, document + "/intro",
                DeriveCalls.fields("summary", null), 1));
            DeriveCalls.underived(SectionCalls.section(document, "intro"));

            assertThat(documentRow(document)).as("version, time and token of the document stay")
                .isEqualTo(documentBefore);
            assertThat(sectionRow(document, "intro")).as("version, time and token of the section stay")
                .isEqualTo(sectionBefore);
            assertThat(TagCalls.keys()).as("no row of the idempotency register").isEqualTo(keys);
        }
    }

    @Test
    void a_repeat_writes_nothing_and_a_new_model_or_input_version_writes_anew() {
        for (Surface surface : Surface.values()) {
            String document = "deriving-repeat-" + surface.name().toLowerCase();
            SectionCalls.document(document);
            String token = SectionCalls.laid(document, "intro", "Intro", "Body.").getString("conflict_token");
            Map<String, Object> summary = DeriveCalls.fields("summary", SUMMARY);
            for (String path : List.of(document, document + "/intro")) {
                DeriveCalls.derived(surface, DeriveCalls.derive(surface, path, summary, 1));
            }
            String first = DeriveCalls.rows();
            for (String path : List.of(document, document + "/intro")) {
                DeriveCalls.derived(surface, DeriveCalls.derive(surface, path, summary, 1));
            }
            assertThat(DeriveCalls.rows()).as("a repeat writes nothing, written_at included").isEqualTo(first);

            Map<String, Object> otherModel = DeriveCalls.sent(summary, 1);
            otherModel.put("model", "probe-model-2");
            JsonPath rewritten = DeriveCalls.derived(surface, DeriveCalls.call(surface, SectionCalls.SCOPE, document,
                otherModel));
            assertThat(rewritten.getString("fields.derived.summary.provenance.model")).isEqualTo("probe-model-2");
            assertThat(DeriveCalls.onDocument(document)).as("a new model writes the field anew")
                .contains("probe-model-2");

            Response written = SectionCalls.write(document, "intro", token, Map.of("body", "Body, written again."));
            assertThat(written.statusCode()).as(written.asString()).isEqualTo(200);
            String stale = DeriveCalls.onSection(document, "intro");
            JsonPath current = DeriveCalls.derived(surface, DeriveCalls.derive(surface, document + "/intro", summary,
                2));
            assertThat(current.getBoolean("fields.derived.summary.stale")).isFalse();
            assertThat(current.getLong("fields.derived.summary.provenance.input_version")).isEqualTo(2);
            assertThat(DeriveCalls.onSection(document, "intro")).as("a new input version writes the field anew")
                .isNotEqualTo(stale);
        }
    }

    @Test
    void a_field_is_stale_once_the_version_of_its_object_moves_and_at_once_under_a_smaller_input_version() {
        String document = "deriving-stale";
        SectionCalls.document(document);
        String token = SectionCalls.laid(document, "intro", "Intro", "Body.").getString("conflict_token");
        DeriveCalls.underived(SectionCalls.head(document));
        DeriveCalls.underived(SectionCalls.section(document, "intro"));
        for (String path : List.of(document, document + "/intro")) {
            assertThat(DeriveCalls.derived(Surface.REST, DeriveCalls.derive(Surface.REST, path,
                DeriveCalls.fields("summary", SUMMARY), 1)).getBoolean("fields.derived.summary.stale")).isFalse();
        }

        Response written = SectionCalls.write(document, "intro", token, Map.of("body", "Another body."));
        assertThat(written.statusCode()).as(written.asString()).isEqualTo(200);
        assertThat(SectionCalls.section(document, "intro").getBoolean("fields.derived.summary.stale"))
            .as("a write of the section makes its field stale").isTrue();
        assertThat(SectionCalls.head(document).getBoolean("fields.derived.summary.stale"))
            .as("the input of a field of the document is the version of the document").isFalse();

        Response edited = SectionCalls.edit(document, SectionCalls.head(document).getString("conflict_token"),
            Map.of("title", "Another title"));
        assertThat(edited.statusCode()).as(edited.asString()).isEqualTo(200);
        JsonPath head = SectionCalls.head(document);
        assertThat(head.getLong("fields.version")).isEqualTo(2);
        assertThat(head.getBoolean("fields.derived.summary.stale")).as("an edit of the document makes its field "
            + "stale").isTrue();

        JsonPath smaller = DeriveCalls.derived(Surface.MCP, DeriveCalls.derive(Surface.MCP, document,
            DeriveCalls.fields("tag_suggestions", List.of("deriving-older")), 1));
        assertThat(smaller.getBoolean("fields.derived.tag_suggestions.stale"))
            .as("a smaller input version is taken, and the field is stale at once").isTrue();
        assertThat(smaller.getBoolean("fields.derived.summary.stale")).isTrue();
        JsonPath current = DeriveCalls.derived(Surface.MCP, DeriveCalls.derive(Surface.MCP, document,
            DeriveCalls.fields("summary", SUMMARY), 2));
        assertThat(current.getBoolean("fields.derived.summary.stale")).isFalse();
    }

    @Test
    void a_suggestion_the_scope_does_not_declare_is_taken_and_attaches_nothing() {
        SectionCalls.document("deriving-undeclared");
        for (Surface surface : Surface.values()) {
            JsonPath answer = DeriveCalls.derived(surface, DeriveCalls.derive(surface, "deriving-undeclared",
                DeriveCalls.fields("tag_suggestions", List.of("deriving-never-declared")), 1));
            assertThat(answer.getList("fields.derived.tag_suggestions.value"))
                .containsExactly("deriving-never-declared");
            assertThat(answer.getList("fields.tags")).as("a suggestion is no attachment").isEmpty();
        }
        assertThat(TagCalls.onDocument("deriving-undeclared")).isZero();
    }

    @Test
    void the_rest_call_reads_no_header_of_a_write() {
        SectionCalls.document("deriving-headers");
        String token = SectionCalls.head("deriving-headers").getString("conflict_token");
        Response derived = SectionCalls.json().header("If-Match", "\"2020-01-01T00:00:00Z\"")
            .header("Idempotency-Key", "deriving-headers-key")
            .body(SectionCalls.text(DeriveCalls.sent(DeriveCalls.fields("summary", SUMMARY), 1)))
            .post(SectionCalls.FOLDER + "/deriving-headers:derive");

        assertThat(derived.statusCode()).as("a stale If-Match is not read: " + derived.asString()).isEqualTo(200);
        assertThat(derived.header("ETag")).as("the token of the document stays").isEqualTo("\"" + token + "\"");
        assertThat(SectionCalls.count("SELECT count(*) FROM idempotency_key WHERE key = 'deriving-headers-key'"))
            .as("an Idempotency-Key sent along is not spent").isZero();
    }

    @Test
    void the_remove_of_a_section_takes_its_fields_with_it() {
        SectionCalls.document("deriving-removed");
        String token = SectionCalls.laid("deriving-removed", "intro", "Intro", "Body.").getString("conflict_token");
        for (String path : List.of("deriving-removed", "deriving-removed/intro")) {
            DeriveCalls.derived(Surface.REST, DeriveCalls.derive(Surface.REST, path,
                DeriveCalls.fields("summary", SUMMARY), 1));
        }
        assertThat(DeriveCalls.onSection("deriving-removed", "intro")).startsWith("1:");

        Response removed = SectionCalls.remove("deriving-removed", "intro", token);

        assertThat(removed.statusCode()).as(removed.asString()).isEqualTo(200);
        String id = AdministrationCalls.id("deriving-removed");
        assertThat(SectionCalls.count("SELECT count(*) FROM machine_field WHERE section_id IS NOT NULL AND "
            + "section_id NOT IN (SELECT id FROM section)")).as("no field outlives its section").isZero();
        assertThat(SectionCalls.count("SELECT count(*) FROM machine_field WHERE document_id = '" + id + "'"))
            .as("the document keeps its own").isEqualTo(1);
        DeriveCalls.underived(SectionCalls.laid("deriving-removed", "intro", "Intro", "Again."));
        DeriveCalls.underived(SectionCalls.section("deriving-removed", "intro"));
    }

    @Test
    @TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER,
        augmentors = CallerPermissions.class)
    @OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
    void the_emptying_of_the_trash_takes_the_fields_with_the_document() {
        SectionCalls.document("deriving-emptied");
        SectionCalls.laid("deriving-emptied", "intro", "Intro", "Body.");
        for (String path : List.of("deriving-emptied", "deriving-emptied/intro")) {
            DeriveCalls.derived(Surface.MCP, DeriveCalls.derive(Surface.MCP, path,
                DeriveCalls.fields("summary", SUMMARY), 1));
        }
        String id = AdministrationCalls.id("deriving-emptied");
        String hanging = "SELECT count(*) FROM machine_field WHERE document_id = '" + id + "' OR section_id IN "
            + "(SELECT s.id FROM section s WHERE s.document_id = '" + id + "')";
        assertThat(SectionCalls.count(hanging)).as("a field on the document and one on its section").isEqualTo(2);
        LifecycleCalls.answered(Surface.REST, LifecycleCalls.trash(Surface.REST, "deriving-emptied",
            SectionCalls.head("deriving-emptied").getString("conflict_token")));
        assertThat(SectionCalls.head("deriving-emptied").getString("fields.derived.summary.value"))
            .as("a document in the trash reads its fields").isEqualTo(SUMMARY);

        MoveCalls.Answer emptied = AdministrationCalls.empty(List.of("deriving-emptied"));

        assertThat(emptied.status()).as(emptied.raw()).isEqualTo(200);
        assertThat(SectionCalls.count(hanging)).as("the emptying takes both fields with the document").isZero();
        assertThat(SectionCalls.count("SELECT count(*) FROM machine_field WHERE document_id IS NOT NULL AND "
            + "document_id NOT IN (SELECT id FROM document)")).as("no field outlives its document").isZero();
    }
}
