/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.contract;

import ai.kumbuka.documents.DatabaseResource;
import ai.kumbuka.documents.RecordingAdditionalStorage;
import ai.kumbuka.documents.RecordingReadFilter;
import ai.kumbuka.documents.SwitchableTypeCheck;
import ai.kumbuka.documents.WithTestParts;
import ai.kumbuka.documents.WithoutRealm;
import ai.kumbuka.documents.contract.OutlineCalls.Surface;
import ai.kumbuka.documents.domain.AdditionalStorage;
import ai.kumbuka.documents.domain.ReadFilter;
import ai.kumbuka.documents.domain.TypeCheck;
import ai.kumbuka.documents.platform.CallerPermissions;
import io.quarkus.arc.Arc;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The three parts replaceable at build time (DEC-0060 C11) replaced by test
 * doubles, as an edition replaces them ({@link WithTestParts}): the container
 * hands the service the doubles in place of the community defaults, and a
 * create, an edit and a read call each where the order says -- the type check
 * on every write that names a field, the additional storage on every write
 * that changes a value, the read filter on every read of the values, whose
 * verdict the answer then shows --, and a write of a section and its read
 * call them as well, the section named to the storage and to the filter.
 */
@QuarkusTest
@WithTestResource(DatabaseResource.class)
@TestProfile(WithTestParts.class)
@TestSecurity(user = DatabaseResource.WRITER, roles = DatabaseResource.OWNER, augmentors = CallerPermissions.class)
@OidcSecurity(claims = @Claim(key = "azp", value = WithoutRealm.CONSOLE))
class ReplaceablePartsIT {

    private static final String SCOPE = "values-parts";
    private static final String FOLDER = "parts";

    @AfterEach
    void reset() {
        RecordingReadFilter.reset();
    }

    @Test
    void the_container_hands_the_service_the_doubles_in_place_of_the_community_defaults() {
        assertThat(Arc.container().instance(TypeCheck.class).get()).isInstanceOf(SwitchableTypeCheck.class);
        assertThat(Arc.container().instance(ReadFilter.class).get()).isInstanceOf(RecordingReadFilter.class);
        assertThat(Arc.container().instance(AdditionalStorage.class).get())
            .isInstanceOf(RecordingAdditionalStorage.class);
    }

    @Test
    void a_write_asks_the_type_check_and_hands_the_storage_what_it_wrote_and_a_read_passes_the_filter() {
        DatabaseResource.scope(SCOPE);
        if (FolderCalls.read(SCOPE, FOLDER).statusCode() == 404) {
            ValueCalls.declared(SCOPE, FOLDER, "{\"note\":{\"type\":\"text\"},\"size\":{\"type\":\"number\"}}");
        }
        int checks = SwitchableTypeCheck.calls();
        int filtered = RecordingReadFilter.calls();
        int taken = RecordingAdditionalStorage.taken().size();

        MoveCalls.Answer created = ValueCalls.created(Surface.REST, SCOPE, FOLDER, "parts-doc",
            "{\"note\":\"kept\",\"size\":7}");
        assertThat(SwitchableTypeCheck.calls()).as("the create asked the type check").isGreaterThan(checks);
        assertThat(RecordingAdditionalStorage.taken()).as("the create handed the storage what it wrote")
            .hasSize(taken + 1).last().satisfies(write -> assertThat(write.written()).isEqualTo(Map.of(
                "note", Optional.of(List.of("kept")), "size", Optional.of(List.of("7")))));
        assertThat(RecordingReadFilter.calls()).as("the answer of the create passed the filter")
            .isGreaterThan(filtered);

        int checked = SwitchableTypeCheck.calls();
        MoveCalls.Answer edited = ValueCalls.edit(Surface.MCP, SCOPE, FOLDER, "parts-doc", ValueCalls.token(created),
            null, "{\"note\":null}");
        assertThat(edited.refused()).as(edited.raw()).isFalse();
        assertThat(SwitchableTypeCheck.calls()).as("the edit asked the type check").isGreaterThan(checked);
        assertThat(RecordingAdditionalStorage.taken()).last().satisfies(write -> assertThat(write.written())
            .isEqualTo(Map.of("note", Optional.empty())));

        int before = RecordingAdditionalStorage.taken().size();
        MoveCalls.Answer same = ValueCalls.edit(Surface.REST, SCOPE, FOLDER, "parts-doc", ValueCalls.token(edited),
            null, "{\"size\":7}");
        assertThat(same.refused()).as(same.raw()).isFalse();
        assertThat(RecordingAdditionalStorage.taken()).as("a write that changes no value hands the storage nothing")
            .hasSize(before);

        RecordingReadFilter.hide("size");
        int reads = RecordingReadFilter.calls();
        MoveCalls.Answer read = ValueCalls.read(Surface.REST, SCOPE, FOLDER, "parts-doc");
        assertThat(RecordingReadFilter.calls()).as("the read passed the filter").isGreaterThan(reads);
        assertThat(read.body().getMap("fields.values")).as("the read shows what the filter lets through: "
            + read.raw()).isEmpty();
    }

    @Test
    void a_write_of_a_section_asks_the_type_check_hands_the_storage_its_section_and_its_read_passes_the_filter() {
        DatabaseResource.scope(SCOPE);
        if (FolderCalls.read(SCOPE, FOLDER).statusCode() == 404) {
            ValueCalls.declared(SCOPE, FOLDER, "{\"note\":{\"type\":\"text\"},\"size\":{\"type\":\"number\"}}");
        }
        ValueCalls.created(Surface.REST, SCOPE, FOLDER, "parts-sectioned", null);
        int checks = SwitchableTypeCheck.calls();
        int taken = RecordingAdditionalStorage.taken().size();

        MoveCalls.Answer written = ValueCalls.written(Surface.MCP, SCOPE, FOLDER, "parts-sectioned", "intro", null,
            "{\"title\":\"Intro\",\"body\":\"Text.\"}", "{\"note\":\"on the section\"}");
        assertThat(SwitchableTypeCheck.calls()).as("the write asked the type check").isGreaterThan(checks);
        assertThat(RecordingAdditionalStorage.taken()).as("the write handed the storage what it wrote, with its "
            + "section").hasSize(taken + 1).last().satisfies(write -> {
                assertThat(write.section()).isPresent();
                assertThat(write.written()).isEqualTo(Map.of("note", Optional.of(List.of("on the section"))));
            });
        assertThat(written.body().getString("fields.values.note")).isEqualTo("on the section");

        RecordingReadFilter.hide("note");
        int reads = RecordingReadFilter.calls();
        MoveCalls.Answer read = ValueCalls.readSection(Surface.REST, SCOPE, FOLDER, "parts-sectioned", "intro");
        assertThat(RecordingReadFilter.calls()).as("the read of the section passed the filter").isGreaterThan(reads);
        assertThat(read.body().getMap("fields.values")).as("the read shows what the filter lets through: "
            + read.raw()).isEmpty();
    }
}
