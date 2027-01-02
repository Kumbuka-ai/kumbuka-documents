/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The cursor of the edges of a document or a section and the order it follows
 * (REA-0001 S8): opaque and versioned, read back as written, a form of its own
 * that no other cursor of the service reads as and that reads as none of them,
 * bound to the tenant, the scope, the folder, the document's address and the
 * section or its absence, and refused as unreadable for every text that is not
 * of its form, version e2, or of the form before the field joined the key,
 * version e1, which reads on as the key of a line without a field and is
 * handed on as e2. The order puts every outgoing edge before every incoming
 * one and compares source, target, origin and field by their code points, the
 * bytes of UTF-8, the field last: of one source and target the lines of the
 * fields before the line of the prose, and two fields two lines.
 */
class EdgeCursorTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_TENANT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID DOCUMENT = UUID.fromString("00000000-0000-4000-8000-0000000000d1");
    private static final Instant TOKEN = Instant.parse("2026-12-14T06:00:00.123456Z");
    private static final EdgeKey LAST = new EdgeKey(EdgeLine.OUTGOING, "default/guide/intro",
        "documents://probe-documents/default/other", "prose");
    private static final EdgeCursor ON_DOCUMENT = new EdgeCursor(TENANT, "probe-documents", "default", "guide",
        DOCUMENT, Optional.empty(), LAST);
    private static final EdgeCursor ON_SECTION = new EdgeCursor(TENANT, "probe-documents", "default", "guide",
        DOCUMENT, Optional.of("intro"), LAST);

    @Test
    void a_written_cursor_reads_back_as_itself_on_a_document_and_on_a_section() {
        assertThat(EdgeCursor.read(ON_DOCUMENT.write())).isEqualTo(ON_DOCUMENT);
        assertThat(EdgeCursor.read(ON_SECTION.write())).isEqualTo(ON_SECTION);
        assertThat(ON_SECTION.write()).doesNotContain("probe-documents").matches("[A-Za-z0-9_-]+");
    }

    @Test
    void a_cursor_belongs_only_to_the_read_of_the_edges_of_the_object_that_handed_it_out() {
        assertThat(ON_SECTION.belongsTo(TENANT, "probe-documents", "default", "guide", Optional.of("intro")))
            .isTrue();
        assertThat(ON_DOCUMENT.belongsTo(TENANT, "probe-documents", "default", "guide", Optional.empty())).isTrue();
        assertThat(ON_SECTION.belongsTo(OTHER_TENANT, "probe-documents", "default", "guide", Optional.of("intro")))
            .as("another tenant").isFalse();
        assertThat(ON_SECTION.belongsTo(TENANT, "locked-documents", "default", "guide", Optional.of("intro")))
            .as("another scope").isFalse();
        assertThat(ON_SECTION.belongsTo(TENANT, "probe-documents", "reports", "guide", Optional.of("intro")))
            .as("another folder").isFalse();
        assertThat(ON_SECTION.belongsTo(TENANT, "probe-documents", "default", "manual", Optional.of("intro")))
            .as("another document").isFalse();
        assertThat(ON_SECTION.belongsTo(TENANT, "probe-documents", "default", "guide", Optional.of("usage")))
            .as("another section").isFalse();
        assertThat(ON_SECTION.belongsTo(TENANT, "probe-documents", "default", "guide", Optional.empty()))
            .as("the document of the section").isFalse();
        assertThat(ON_DOCUMENT.belongsTo(TENANT, "probe-documents", "default", "guide", Optional.of("intro")))
            .as("a section of the document").isFalse();
    }

    @Test
    void the_cursors_of_the_outline_and_of_a_listing_and_the_cursor_of_the_edges_do_not_read_as_each_other() {
        String outline = new OutlineCursor(TENANT, "probe-documents", "default", "guide", DOCUMENT,
            Projection.OUTLINE, TOKEN, 1, "intro").write();
        String listing = new PageCursor(TENANT, "probe-documents", "default", "document", SortKey.SLUG, false,
            PageCursor.UNFILTERED, TOKEN, "default", "guide").write();

        assertThatThrownBy(() -> EdgeCursor.read(outline)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EdgeCursor.read(listing)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OutlineCursor.read(ON_DOCUMENT.write())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PageCursor.read(ON_DOCUMENT.write())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void a_text_outside_the_form_is_no_cursor() {
        for (String text : List.of("marked-cursor", "%%%", encoded("e1|x"), encoded("e2|" + TENANT
                + "|probe-documents|default|guide|" + DOCUMENT + "||outgoing|default/guide|t|prose"),
            encoded("e1|" + TENANT + "|probe-documents|default|guide|" + DOCUMENT + "||sideways|default/guide|t|prose"),
            encoded("e1|" + TENANT + "|probe-documents|default|guide|" + DOCUMENT + "||outgoing||t|prose"),
            encoded("e1|not-a-uuid|probe-documents|default|guide|" + DOCUMENT + "||outgoing|default/guide|t|prose"))) {
            assertThatThrownBy(() -> EdgeCursor.read(text)).as(text).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void outgoing_comes_before_incoming_and_each_runs_by_source_target_and_origin_in_the_order_of_code_points() {
        List<EdgeKey> keys = new ArrayList<>(List.of(
            new EdgeKey(EdgeLine.INCOMING, "a/b", "documents://s/a/b", "prose"),
            new EdgeKey(EdgeLine.OUTGOING, "a/b/c", "z", "prose"),
            new EdgeKey(EdgeLine.OUTGOING, "a/b-c", "z", "prose"),
            new EdgeKey(EdgeLine.OUTGOING, "a/b", "documents://s/x/Y", "prose"),
            new EdgeKey(EdgeLine.OUTGOING, "a/b", "documents://s/x/y", "prose"),
            new EdgeKey(EdgeLine.OUTGOING, "a/b", "documents://s/x/y", "field"),
            new EdgeKey(EdgeLine.OUTGOING, "a/b_c", "z", "prose")));

        keys.sort(null);

        assertThat(keys).containsExactly(
            new EdgeKey(EdgeLine.OUTGOING, "a/b", "documents://s/x/Y", "prose"),
            new EdgeKey(EdgeLine.OUTGOING, "a/b", "documents://s/x/y", "field"),
            new EdgeKey(EdgeLine.OUTGOING, "a/b", "documents://s/x/y", "prose"),
            new EdgeKey(EdgeLine.OUTGOING, "a/b-c", "z", "prose"),
            new EdgeKey(EdgeLine.OUTGOING, "a/b/c", "z", "prose"),
            new EdgeKey(EdgeLine.OUTGOING, "a/b_c", "z", "prose"),
            new EdgeKey(EdgeLine.INCOMING, "a/b", "documents://s/a/b", "prose"));
    }

    @Test
    void a_text_whose_part_holds_u0000_is_unreadable() {
        String[] parts = new String(Base64.getUrlDecoder().decode(ON_SECTION.write()), StandardCharsets.UTF_8)
            .split("\\|", -1);
        for (int text : new int[] {2, 3, 4, 6, 8, 9, 10}) {
            for (String nul : new String[] {"\u0000" + parts[text], parts[text].charAt(0) + "\u0000"
                    + parts[text].substring(1), parts[text] + "\u0000"}) {
                String[] changed = parts.clone();
                changed[text] = nul;
                String spelled = encoded(String.join("|", changed));
                assertThatThrownBy(() -> EdgeCursor.read(spelled)).as("part " + text)
                    .isInstanceOf(IllegalArgumentException.class);
            }
        }
    }

    @Test
    void a_cursor_of_the_form_with_the_field_round_trips_byte_for_byte_and_refuses_a_field_with_u0000() {
        String today = encoded("e2|00000000-0000-4000-8000-000000000001|probe-documents|default|guide|"
            + "00000000-0000-4000-8000-0000000000d1|intro|outgoing|default/guide/intro|"
            + "documents://probe-documents/default/other|field|links");

        assertThat(EdgeCursor.read(today)).isEqualTo(new EdgeCursor(TENANT, "probe-documents", "default", "guide",
            DOCUMENT, Optional.of("intro"), new EdgeKey(EdgeLine.OUTGOING, "default/guide/intro",
            "documents://probe-documents/default/other", "field", "links")));
        assertThat(EdgeCursor.read(today).write()).isEqualTo(today);
        assertThatThrownBy(() -> EdgeCursor.read(encoded("e2|00000000-0000-4000-8000-000000000001|probe-documents|"
            + "default|guide|00000000-0000-4000-8000-0000000000d1|intro|outgoing|default/guide/intro|"
            + "documents://probe-documents/default/other|field|li\u0000nks"))).as("a field that holds U+0000")
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void a_cursor_of_the_form_before_the_field_reads_on_as_a_line_without_a_field() {
        String before = encoded("e1|00000000-0000-4000-8000-000000000001|probe-documents|default|guide|"
            + "00000000-0000-4000-8000-0000000000d1|intro|outgoing|default/guide/intro|"
            + "documents://probe-documents/default/other|prose");

        EdgeCursor read = EdgeCursor.read(before);

        assertThat(read).isEqualTo(new EdgeCursor(TENANT, "probe-documents", "default", "guide", DOCUMENT,
            Optional.of("intro"), new EdgeKey(EdgeLine.OUTGOING, "default/guide/intro",
            "documents://probe-documents/default/other", "prose", "")));
        assertThat(read.write()).as("handed on in the form of today, the field empty").isEqualTo(encoded(
            "e2|00000000-0000-4000-8000-000000000001|probe-documents|default|guide|"
            + "00000000-0000-4000-8000-0000000000d1|intro|outgoing|default/guide/intro|"
            + "documents://probe-documents/default/other|prose|"));
        assertThatThrownBy(() -> EdgeCursor.read(encoded("e1|00000000-0000-4000-8000-000000000001|probe-documents|"
            + "default|guide|00000000-0000-4000-8000-0000000000d1|intro|outgoing|default/guide/intro|"
            + "documents://probe-documents/default/other|prose|links")))
            .as("the form before the field has eleven parts").isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void the_field_orders_last_after_the_origin_and_two_fields_with_one_target_are_two_keys() {
        EdgeKey prose = new EdgeKey(EdgeLine.OUTGOING, "a/b", "documents://s/x/y", "prose");
        EdgeKey links = new EdgeKey(EdgeLine.OUTGOING, "a/b", "documents://s/x/y", "field", "links");
        EdgeKey parent = new EdgeKey(EdgeLine.OUTGOING, "a/b", "documents://s/x/y", "field", "parent");
        EdgeKey later = new EdgeKey(EdgeLine.OUTGOING, "a/b", "documents://s/x/z", "field", "aaa");

        assertThat(new TreeSet<>(List.of(later, prose, parent, links))).as("source and target before origin, "
            + "origin before field: field before prose by their bytes").containsExactly(links, parent, prose, later);
        assertThat(links).as("two fields with one target are two keys").isNotEqualTo(parent);
        assertThat(prose.field()).as("a line of the prose carries the empty field").isEmpty();
    }

    private static String encoded(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
}
