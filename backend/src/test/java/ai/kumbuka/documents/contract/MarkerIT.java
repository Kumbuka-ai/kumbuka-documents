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
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static ai.kumbuka.documents.contract.EdgeCalls.OWN;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The markers of the trash and of the redirect (REA-0001 S8, A5; the concept
 * of sections, declarations and edges, sections 3 and 13), on REST and on MCP,
 * against the running service and PostgreSQL under the real roles, with the
 * platform's read contract staged (C22.3): an edge onto a document in the
 * trash, or onto a live section of one, reads {@code trashed}; an edge onto a
 * former address reads {@code moved} with {@code current} where a live object
 * stands at the current address, {@code trashed} with {@code current} where
 * one in the trash does, and {@code unresolved} where nothing does; an edge
 * onto a removed section, or onto a section of a document in the trash that
 * does not stand, reads {@code unresolved}; the state stored by the write is
 * not changed. A section of a document in the trash reports the state of its
 * document as its existence, and the document reports its own. No call of
 * this step moves a document, so the tests lay the redirect down as the
 * superuser, and the trash as the migrator, past the verb trash.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithoutRealm.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
class MarkerIT {

    @Test
    void the_edges_resolve_onto_the_markers_of_the_trash_and_of_the_redirect_on_rest() {
        markers(Surface.REST);
    }

    @Test
    void the_edges_resolve_onto_the_markers_of_the_trash_and_of_the_redirect_on_mcp() {
        markers(Surface.MCP);
    }

    private static void markers(Surface surface) {
        String source = "marker-src-" + name(surface);
        String trashed = "marker-trashed-" + name(surface);
        String live = "marker-live-" + name(surface);
        String movedLive = "marker-moved-" + name(surface);
        String movedTrashed = "marker-moved-trashed-" + name(surface);
        String movedNowhere = "marker-moved-nowhere-" + name(surface);
        for (String slug : List.of(source, trashed, live)) {
            SectionCalls.document(slug);
        }
        SectionCalls.laid(trashed, "kept", "Kept", "Body");
        String removedToken = SectionCalls.laid(live, "removed", "Removed", "Body").getString("conflict_token");
        MoveCalls.redirect(movedLive, live);
        MoveCalls.redirect(movedTrashed, trashed + "/kept");
        MoveCalls.redirect(movedNowhere, "marker-nowhere-" + name(surface));
        List<String> targets = List.of(OWN + trashed, OWN + trashed + "/kept", OWN + trashed + "/absent",
            OWN + movedLive, OWN + movedLive + "/intro", OWN + movedTrashed, OWN + movedNowhere,
            OWN + live + "/removed");
        SectionCalls.laid(live, "intro", "Intro", "Body");
        SectionCalls.laid(source, "s", "S", String.join(" ", targets));
        List<String> stored = EdgeCalls.stored(source, "s");
        Response removed = SectionCalls.remove(live, "removed", removedToken);
        assertThat(removed.statusCode()).as(removed.asString()).isEqualTo(200);
        SectionCalls.trash(trashed);

        JsonPath page = EdgeCalls.page(surface, source, Optional.of("s"), Optional.empty());

        String from = "outgoing " + OWN + source + "/s ";
        assertThat(marked(page)).as("the order of the lines is DocumentRefsIT's").containsExactlyInAnyOrder(
            from + OWN + movedLive + " moved " + OWN + live,
            from + OWN + movedLive + "/intro moved " + OWN + live + "/intro",
            from + OWN + movedNowhere + " unresolved -",
            from + OWN + movedTrashed + " trashed " + OWN + trashed + "/kept",
            from + OWN + live + "/removed unresolved -",
            from + OWN + trashed + " trashed -",
            from + OWN + trashed + "/absent unresolved -",
            from + OWN + trashed + "/kept trashed -");
        assertThat(EdgeCalls.stored(source, "s")).as("the read changes no stored state").isEqualTo(stored);
    }

    @Test
    void a_section_of_a_document_in_the_trash_reports_the_state_of_its_document_on_rest() {
        existence(Surface.REST);
    }

    @Test
    void a_section_of_a_document_in_the_trash_reports_the_state_of_its_document_on_mcp() {
        existence(Surface.MCP);
    }

    private static void existence(Surface surface) {
        String trashed = "marker-existence-" + name(surface);
        String live = "marker-existence-live-" + name(surface);
        SectionCalls.document(trashed);
        SectionCalls.document(live);
        SectionCalls.laid(trashed, "intro", "Intro", "Body");
        SectionCalls.laid(live, "intro", "Intro", "Body");
        SectionCalls.trash(trashed);

        for (String include : List.of("meta", "body")) {
            assertThat(read(surface, trashed + "/intro", include).getString("fields.existence"))
                .as("the section of a document in the trash, include=" + include).isEqualTo("trashed");
            assertThat(read(surface, live + "/intro", include).getString("fields.existence"))
                .as("the section of a live document, include=" + include).isEqualTo("live");
        }
        assertThat(read(surface, trashed, "meta").getString("fields.existence")).as("the document in the trash")
            .isEqualTo("trashed");
        assertThat(SectionCalls.count("SELECT count(*) FROM section s JOIN document d ON d.id = s.document_id "
            + "WHERE d.slug = '" + trashed + "' AND s.existence = 'live'")).as("the row of the section stays live")
            .isEqualTo(1L);
    }

    /** A read that is answered 200, or not refused on MCP. */
    private static JsonPath read(Surface surface, String path, String include) {
        MoveCalls.Answer answer = MoveCalls.read(surface, path, include, Optional.empty());
        assertThat(answer.refused()).as(answer.raw()).isFalse();
        if (surface == Surface.REST) {
            assertThat(answer.status()).as(answer.raw()).isEqualTo(200);
        }
        return answer.body();
    }

    /** The edges of one page, each as {@code direction source target state current}, {@code -} where it has none. */
    private static List<String> marked(JsonPath page) {
        List<Map<String, Object>> edges = page.getList("fields.edges");
        return edges.stream().map(edge -> edge.get("direction") + " " + edge.get("source") + " " + edge.get("target")
            + " " + edge.get("state") + " " + (edge.containsKey("current") ? edge.get("current") : "-")).toList();
    }

    private static String name(Surface surface) {
        return surface.name().toLowerCase(Locale.ROOT);
    }
}
