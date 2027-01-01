/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.EdgeRepository;
import ai.kumbuka.documents.repository.FolderRepository;
import ai.kumbuka.documents.repository.SchemaRepository;
import ai.kumbuka.documents.surface.AddressProduction;
import ai.kumbuka.documents.surface.PlatformAddressForm;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The check of the targets of a field of type {@code ref} before a write, as
 * the order that builds the edges of the reference fields states it, in its
 * order (a) to (e): an address of another scope refused from the address
 * alone, nothing of that scope read; an address of another service admitted
 * {@code cross-service-unchecked} at a field that binds no target to this
 * service and refused at one with target folders, the resolution obligation,
 * a pairing or {@code acyclic}; a target outside the target folders refused,
 * the folder of the current address deciding where a redirect leads to an
 * object; the owner itself refused with {@code RELATION_CYCLE}, directly and
 * through a redirect, a document naming its section and a section naming its
 * document or a sibling admitted; under the resolution obligation a target
 * where no live object stands refused, without it admitted
 * {@code unresolved}; at a field with {@code acyclic}, a target whose edges
 * of the field lead back to the owner refused with {@code RELATION_CYCLE}
 * naming the ring under {@code addresses}, the shortest ring and of those the
 * first in the order of the paths, and no search where {@code acyclic} does
 * not bind or nothing stands at the target; the first breach in the order of
 * the elements deciding, and the number of reads the same for one element
 * and for ten. The codes,
 * paths and states are the order's literals; the repositories are mocks, and
 * the same rules against the real database are the contract tests'.
 */
class FieldReferencesModuleTest {

    private static final String SCOPE = "probe";
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final UUID DEFINITION = UUID.fromString("00000000-0000-4000-8000-0000000000f1");
    private static final UUID TARGET_FOLDER = UUID.fromString("00000000-0000-4000-8000-0000000000c1");
    private static final DocumentPath OWNER = new DocumentPath("ledger", "owner", Optional.empty());
    private static final FieldReferences.Owner OWNER_OF_CALL = new FieldReferences.Owner(SCOPE, SCOPE_ID, OWNER);
    private static final String OWN = "documents://probe/";
    private static final String OTHER_SERVICE = AddressProduction.MEMORY + "://example/thing/1";

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final FolderRepository folders = mock(FolderRepository.class);
    private final SchemaRepository schemas = mock(SchemaRepository.class);
    private final EdgeRepository edges = mock(EdgeRepository.class);
    private final FieldReferences references = new FieldReferences(schemas, documents, folders, edges,
        new PlatformAddressForm());

    private static final FieldReferences.Rule PLAIN = new FieldReferences.Rule(false, false, false, Set.of(), false);
    private static final FieldReferences.Rule OBLIGED = new FieldReferences.Rule(false, false, true, Set.of(), false);
    private static final FieldReferences.Rule RESTRICTED = new FieldReferences.Rule(false, false, false,
        Set.of(TARGET_FOLDER), false);
    private static final FieldReferences.Rule ACYCLIC = new FieldReferences.Rule(false, true, false, Set.of(),
        false);

    @Test
    void an_address_of_another_scope_is_refused_from_the_address_alone() {
        refused(() -> checked(PLAIN, OWNER, "documents://elsewhere/ledger/other"), "REFERENCE_UNRESOLVED",
            "values.link");

        verify(documents, times(2)).occupancy(eq(SCOPE_ID), argThat(Collection::isEmpty));
        verify(documents, never()).occupancy(any(), argThat(paths -> !paths.isEmpty()));
    }

    @Test
    void an_address_of_another_service_is_admitted_unchecked_only_where_the_field_binds_no_target_here() {
        assertThat(checked(PLAIN, OWNER, OTHER_SERVICE)).extracting(FieldReferences.Target::state)
            .containsExactly("cross-service-unchecked");
        for (FieldReferences.Rule rule : List.of(RESTRICTED, OBLIGED,
                new FieldReferences.Rule(true, false, false, Set.of(TARGET_FOLDER), false),
                new FieldReferences.Rule(false, true, false, Set.of(), false),
                new FieldReferences.Rule(false, false, false, Set.of(), true))) {
            refused(() -> checked(rule, OWNER, OTHER_SERVICE), "REFERENCE_UNRESOLVED", "values.link");
        }
    }

    @Test
    void a_target_outside_the_target_folders_is_refused_and_a_redirect_into_one_is_admitted() {
        DocumentPath outside = new DocumentPath("elsewhere", "page", Optional.empty());
        DocumentPath former = new DocumentPath("elsewhere", "old", Optional.empty());
        DocumentPath current = new DocumentPath("targets", "page", Optional.empty());
        when(documents.occupancy(eq(SCOPE_ID), any())).thenAnswer(call -> {
            Collection<?> paths = call.getArgument(1);
            return Map.of(paths.contains(current) ? current : outside, Occupancy.LIVE);
        });
        when(documents.redirects(eq(SCOPE_ID), any())).thenReturn(Map.of("elsewhere/old", "targets/page"));
        when(folders.keys(eq(SCOPE_ID), any())).thenReturn(List.of(new FolderKey(TARGET_FOLDER, "targets", false),
            new FolderKey(UUID.randomUUID(), "elsewhere", false)));

        refused(() -> checked(RESTRICTED, OWNER, OWN + outside.text()), "REFERENCE_UNRESOLVED", "values.link");
        assertThat(checked(RESTRICTED, OWNER, OWN + former.text())).extracting(FieldReferences.Target::state)
            .as("the folder of the current address decides; the state is computed at the address as written")
            .containsExactly("unresolved");
        refused(() -> checked(new FieldReferences.Rule(false, false, false, Set.of(), true), OWNER,
            OWN + outside.text()), "REFERENCE_UNRESOLVED", "values.link");
    }

    @Test
    void the_owner_itself_is_a_cycle_directly_and_through_a_redirect_and_its_section_or_document_is_not() {
        DocumentPath section = new DocumentPath("ledger", "owner", Optional.of("part"));
        DocumentPath sibling = new DocumentPath("ledger", "owner", Optional.of("other"));
        when(documents.occupancy(eq(SCOPE_ID), any())).thenReturn(Map.of(OWNER, Occupancy.LIVE, section,
            Occupancy.LIVE, sibling, Occupancy.LIVE));
        when(documents.redirects(eq(SCOPE_ID), any())).thenReturn(Map.of("ledger/before", "ledger/owner"));

        refused(() -> checked(PLAIN, OWNER, OWN + "ledger/owner"), "RELATION_CYCLE", "values.link");
        refused(() -> checked(PLAIN, OWNER, OWN + "ledger/before"), "RELATION_CYCLE", "values.link");
        refused(() -> checked(PLAIN, section, OWN + "ledger/owner/part"), "RELATION_CYCLE", "values.link");
        assertThat(checked(PLAIN, OWNER, OWN + "ledger/owner/part")).extracting(FieldReferences.Target::state)
            .as("a document names its own section").containsExactly("resolved");
        assertThat(checked(PLAIN, section, OWN + "ledger/owner")).extracting(FieldReferences.Target::state)
            .as("a section names its document").containsExactly("resolved");
        assertThat(checked(PLAIN, section, OWN + "ledger/owner/other")).extracting(FieldReferences.Target::state)
            .as("a section names another section of its document").containsExactly("resolved");
    }

    @Test
    void the_new_address_of_a_create_is_the_owner_where_nothing_stands_yet() {
        DocumentPath laid = new DocumentPath("ledger", "new", Optional.empty());

        refused(() -> checked(PLAIN, laid, OWN + "ledger/new"), "RELATION_CYCLE", "values.link");
    }

    @Test
    void under_the_obligation_a_target_where_no_live_object_stands_is_refused_and_without_it_admitted() {
        DocumentPath trashed = new DocumentPath("ledger", "binned", Optional.empty());
        DocumentPath live = new DocumentPath("ledger", "live", Optional.empty());
        DocumentPath moved = new DocumentPath("ledger", "live-now", Optional.empty());
        when(documents.occupancy(eq(SCOPE_ID), any())).thenReturn(Map.of(trashed, Occupancy.TRASHED, live,
            Occupancy.LIVE, moved, Occupancy.LIVE, new DocumentPath("ledger", "live", Optional.of("gone")),
            Occupancy.DOCUMENT_ONLY));
        when(documents.redirects(eq(SCOPE_ID), any())).thenReturn(Map.of("ledger/before", "ledger/live-now"));

        for (String target : List.of("ledger/never", "ledger/binned", "ledger/live/gone")) {
            refused(() -> checked(OBLIGED, OWNER, OWN + target), "REFERENCE_UNRESOLVED", "values.link");
            assertThat(checked(PLAIN, OWNER, OWN + target)).extracting(FieldReferences.Target::state)
                .as(target + " without the obligation").containsExactly("unresolved");
        }
        assertThat(checked(OBLIGED, OWNER, OWN + "ledger/live")).extracting(FieldReferences.Target::state)
            .containsExactly("resolved");
        assertThat(checked(OBLIGED, OWNER, OWN + "ledger/before")).extracting(FieldReferences.Target::state)
            .as("a live object at the current address of a redirect").containsExactly("unresolved");
    }

    @Test
    void the_first_breach_in_the_order_of_the_elements_decides_and_names_the_path_of_its_element() {
        List<FieldReferences.Element> elements = List.of(
            new FieldReferences.Element("values.links.0", OWNER, DEFINITION, OWN + "ledger/fine"),
            new FieldReferences.Element("values.links.1", OWNER, DEFINITION, OWN + "ledger/owner"),
            new FieldReferences.Element("values.links.2", OWNER, DEFINITION, "documents://elsewhere/ledger/x"));

        refused(() -> references.checked(OWNER_OF_CALL, Map.of(DEFINITION, PLAIN), elements), "RELATION_CYCLE",
            "values.links.1");
    }

    @Test
    void ten_elements_take_the_reads_one_element_takes() {
        when(documents.occupancy(eq(SCOPE_ID), any())).thenReturn(Map.of());
        when(documents.redirects(eq(SCOPE_ID), any())).thenReturn(Map.of());
        when(folders.keys(eq(SCOPE_ID), any())).thenReturn(List.of(new FolderKey(TARGET_FOLDER, "targets", false)));
        List<FieldReferences.Element> ten = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ten.add(new FieldReferences.Element("values.links." + i, OWNER, DEFINITION, OWN + "targets/t" + i));
        }

        references.checked(OWNER_OF_CALL, Map.of(DEFINITION, RESTRICTED), ten.subList(0, 1));
        verify(documents, times(2)).occupancy(eq(SCOPE_ID), any());
        verify(documents, times(1)).redirects(eq(SCOPE_ID), any());
        verify(folders, times(1)).keys(eq(SCOPE_ID), any());

        assertThat(references.checked(OWNER_OF_CALL, Map.of(DEFINITION, RESTRICTED), ten)).hasSize(10);
        verify(documents, times(4)).occupancy(eq(SCOPE_ID), any());
        verify(documents, times(2)).redirects(eq(SCOPE_ID), any());
        verify(folders, times(2)).keys(eq(SCOPE_ID), any());
    }

    @Test
    void an_element_of_a_field_with_acyclic_whose_target_leads_back_to_the_owner_is_refused_naming_the_ring() {
        DocumentPath first = new DocumentPath("ledger", "first", Optional.empty());
        DocumentPath second = new DocumentPath("ledger", "second", Optional.empty());
        when(documents.occupancy(eq(SCOPE_ID), any())).thenReturn(Map.of(first, Occupancy.LIVE, second,
            Occupancy.TRASHED));
        when(edges.reaching(eq(SCOPE_ID), eq(OWN), any(), any(), any())).thenReturn(List.of(
            new FieldLink(DEFINITION, "ledger/first", "ledger/second"),
            new FieldLink(DEFINITION, "ledger/second", "ledger/owner")));

        assertThatThrownBy(() -> checked(ACYCLIC, OWNER, OWN + "ledger/first"))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason().name()).isEqualTo("RELATION_CYCLE");
                assertThat(refused.offenders()).containsExactly("values.link");
                assertThat(refused.addresses()).containsExactly(OWN + "ledger/owner", OWN + "ledger/first",
                    OWN + "ledger/second");
            });
        verify(edges, times(1)).reaching(SCOPE_ID, OWN, Set.of(DEFINITION), Set.of("ledger/owner"),
            List.of(new FieldLink(DEFINITION, "ledger/owner", "ledger/first")));
    }

    @Test
    void no_search_runs_where_acyclic_does_not_bind_or_nothing_stands_at_the_target() {
        DocumentPath first = new DocumentPath("ledger", "first", Optional.empty());
        when(documents.occupancy(eq(SCOPE_ID), any())).thenReturn(Map.of(first, Occupancy.LIVE));
        when(documents.redirects(eq(SCOPE_ID), any())).thenReturn(Map.of());

        assertThat(checked(PLAIN, OWNER, OWN + "ledger/first")).extracting(FieldReferences.Target::state)
            .containsExactly("resolved");
        assertThat(checked(ACYCLIC, OWNER, OWN + "ledger/nothing")).extracting(FieldReferences.Target::state)
            .containsExactly("unresolved");
        verify(edges, never()).reaching(any(), any(), any(), any(), any());
    }

    @Test
    void a_ring_through_two_thousand_sections_is_searched_once_for_the_first_element_in_breach_alone() {
        int sections = 2000;
        List<FieldReferences.Element> elements = new ArrayList<>();
        List<FieldLink> ring = new ArrayList<>();
        List<String> expected = new ArrayList<>(List.of(OWN + "ledger/owner"));
        elements.add(new FieldReferences.Element("values.next.0", OWNER, DEFINITION, OWN + "ledger/owner/s0"));
        ring.add(new FieldLink(DEFINITION, "ledger/owner", "ledger/owner/s0"));
        for (int at = 0; at < sections; at++) {
            String next = at + 1 < sections ? "ledger/owner/s" + (at + 1) : "ledger/owner";
            elements.add(new FieldReferences.Element("sections.s" + at + ".values.next.0", new DocumentPath("ledger",
                "owner", Optional.of("s" + at)), DEFINITION, OWN + next));
            ring.add(new FieldLink(DEFINITION, "ledger/owner/s" + at, next));
            expected.add(OWN + "ledger/owner/s" + at);
        }
        when(documents.occupancy(eq(SCOPE_ID), any())).thenAnswer(call -> {
            Map<DocumentPath, Occupancy> held = new HashMap<>();
            Collection<DocumentPath> paths = call.getArgument(1);
            paths.forEach(path -> held.put(path, Occupancy.LIVE));
            return held;
        });
        when(edges.reaching(eq(SCOPE_ID), eq(OWN), any(), any(), any())).thenReturn(ring);
        int[] searched = {0};
        FieldReferences counting = new FieldReferences(schemas, documents, folders, edges, new PlatformAddressForm()) {
            @Override
            Optional<List<String>> ringFrom(Map<String, List<String>> out, String goal, String start) {
                searched[0]++;
                return super.ringFrom(out, goal, start);
            }
        };

        Throwable thrown = catchThrowable(() -> counting.checked(OWNER_OF_CALL, Map.of(DEFINITION, ACYCLIC),
            elements));

        assertThat(thrown).isInstanceOf(DocumentsException.class);
        DocumentsException refused = (DocumentsException) thrown;
        assertThat(refused.reason().name()).isEqualTo("RELATION_CYCLE");
        assertThat(refused.offenders()).containsExactly("values.next.0");
        assertThat(refused.addresses()).as("the ring of the first element, the owner first")
            .hasSize(sections + 1).containsExactlyElementsOf(expected);
        assertThat(searched[0]).as("one ring searched, for the first element in breach, of " + elements.size())
            .isEqualTo(1);
        verify(edges, times(1)).reaching(any(), any(), any(), any(), any());
    }

    @Test
    void a_chain_of_a_hundred_thousand_sections_without_a_ring_is_decided_in_work_linear_in_the_graph() {
        int sections = 100_000;
        List<FieldReferences.Element> elements = new ArrayList<>();
        List<FieldLink> chain = new ArrayList<>();
        for (int at = 0; at < sections; at++) {
            String next = at + 1 < sections ? "ledger/owner/s" + (at + 1) : "ledger/owner";
            elements.add(new FieldReferences.Element("sections.s" + at + ".values.next.0", new DocumentPath("ledger",
                "owner", Optional.of("s" + at)), DEFINITION, OWN + next));
            chain.add(new FieldLink(DEFINITION, "ledger/owner/s" + at, next));
        }
        when(documents.occupancy(eq(SCOPE_ID), any())).thenAnswer(call -> {
            Map<DocumentPath, Occupancy> held = new HashMap<>();
            Collection<DocumentPath> paths = call.getArgument(1);
            paths.forEach(path -> held.put(path, Occupancy.LIVE));
            return held;
        });
        when(edges.reaching(eq(SCOPE_ID), eq(OWN), any(), any(), any())).thenReturn(chain);
        long[] steps = {0};
        int[] searched = {0};
        FieldReferences counting = new FieldReferences(schemas, documents, folders, edges, new PlatformAddressForm()) {
            @Override
            Components components(Map<String, List<String>> out) {
                Components parts = super.components(out);
                steps[0] += parts.steps();
                return parts;
            }

            @Override
            Optional<List<String>> ringFrom(Map<String, List<String>> out, String goal, String start) {
                searched[0]++;
                return super.ringFrom(out, goal, start);
            }
        };

        List<FieldReferences.Target> targets = assertTimeoutPreemptively(Duration.ofSeconds(10),
            () -> counting.checked(OWNER_OF_CALL, Map.of(DEFINITION, ACYCLIC), elements));

        assertThat(targets).as("every element admitted, no ring").hasSize(sections);
        long graph = (sections + 1) + sections;
        assertThat(steps[0]).as("objects entered and edges followed, against objects and edges read")
            .isPositive().isLessThanOrEqualTo(2 * graph);
        assertThat(searched[0]).as("no shortest ring searched without a breach").isZero();
    }

    @Test
    void the_components_of_a_way_of_a_million_objects_take_no_frame_of_the_call_stack_per_object() {
        int length = 1_000_000;
        Map<String, List<String>> out = new HashMap<>();
        for (int at = 0; at < length; at++) {
            out.put("n" + at, List.of(at + 1 < length ? "n" + (at + 1) : "n0"));
        }
        out.put("tail", List.of("n0"));

        FieldReferences.Components parts = assertTimeoutPreemptively(Duration.ofSeconds(10),
            () -> FieldReferences.Components.of(out));

        assertThat(parts.together("n0", "n" + (length - 1))).as("the ring of a million objects, one component")
            .isTrue();
        assertThat(parts.together("tail", "n0")).as("an object that leads into the ring lies outside it").isFalse();
        assertThat(parts.steps()).isEqualTo((length + 1) + (length + 1L));
    }

    @Test
    void the_way_of_a_long_ring_is_laid_out_in_time_linear_in_its_length() {
        int length = 1_000_000;
        Map<String, List<String>> out = new HashMap<>();
        for (int at = 0; at < length; at++) {
            out.put("n" + at, List.of(at + 1 < length ? "n" + (at + 1) : "o"));
        }

        Optional<List<String>> ring = assertTimeoutPreemptively(Duration.ofSeconds(10),
            () -> FieldReferences.ring(out, "o", "n0"));

        assertThat(ring).hasValueSatisfying(way -> {
            assertThat(way).hasSize(length + 1);
            assertThat(way.subList(0, 3)).containsExactly("o", "n0", "n1");
            assertThat(way.get(length)).isEqualTo("n" + (length - 1));
        });
    }

    @Test
    void of_several_rings_the_shortest_is_named_and_of_those_the_first_in_the_order_of_the_paths() {
        Map<String, List<String>> out = Map.of(
            "t", List.of("u", "v", "w"),
            "u", List.of("o"),
            "v", List.of("o"),
            "w", List.of("x"),
            "x", List.of("o"));

        assertThat(FieldReferences.ring(out, "o", "t")).contains(List.of("o", "t", "u"));
        assertThat(FieldReferences.ring(Map.of("t", List.of("a", "b"), "a", List.of("c"), "c", List.of("o"),
            "b", List.of("o")), "o", "t")).as("a longer ring first in the order of the paths yields to a shorter")
            .contains(List.of("o", "t", "b"));
        assertThat(FieldReferences.ring(Map.of("t", List.of("w"), "w", List.of("x", "t"), "x", List.of("o")), "o",
            "t")).as("a ring that does not touch the owner is passed once").contains(List.of("o", "t", "w", "x"));
        assertThat(FieldReferences.ring(Map.of("t", List.of("u"), "u", List.of("t")), "o", "t"))
            .as("a ring that never leads back to the owner ends").isEmpty();
    }

    @Test
    void acyclic_binds_an_owner_from_the_version_its_definition_records_and_not_before() {
        UUID versionId = UUID.randomUUID();
        FieldDefinition definition = mock(FieldDefinition.class);
        when(definition.id()).thenReturn(DEFINITION);
        when(definition.type()).thenReturn("ref");
        when(definition.inverse()).thenReturn(Optional.empty());
        when(definition.acyclicFrom()).thenReturn(Optional.of(2L));
        SchemaVersionField member = mock(SchemaVersionField.class);
        when(member.id()).thenReturn(UUID.randomUUID());
        when(member.fieldDefinitionId()).thenReturn(DEFINITION);

        for (long number : new long[] {1, 2, 3}) {
            when(schemas.version(SCOPE_ID, versionId)).thenReturn(Optional.of(new SchemaVersion(versionId, SCOPE_ID,
                UUID.randomUUID(), number, 1, Instant.EPOCH)));
            FieldReferences.Rule rule = references.rules(SCOPE_ID, versionId, List.of(member),
                Map.of(DEFINITION, definition)).get(DEFINITION);
            assertThat(rule.acyclic()).as("acyclic from version 2, the owner at version " + number)
                .isEqualTo(number >= 2);
            if (number == 1) {
                assertThat(references.checked(OWNER_OF_CALL, Map.of(DEFINITION, rule), List.of(
                    new FieldReferences.Element("values.link", OWNER, DEFINITION, OTHER_SERVICE))))
                    .extracting(FieldReferences.Target::state).containsExactly("cross-service-unchecked");
            } else {
                refused(() -> references.checked(OWNER_OF_CALL, Map.of(DEFINITION, rule), List.of(
                    new FieldReferences.Element("values.link", OWNER, DEFINITION, OTHER_SERVICE))),
                    "REFERENCE_UNRESOLVED", "values.link");
            }
        }
    }

    private List<FieldReferences.Target> checked(FieldReferences.Rule rule, DocumentPath owner, String address) {
        return references.checked(new FieldReferences.Owner(SCOPE, SCOPE_ID, owner), Map.of(DEFINITION, rule),
            List.of(new FieldReferences.Element("values.link", owner, DEFINITION, address)));
    }

    private static void refused(ThrowingCallable call, String code, String path) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class, refused -> {
            assertThat(refused.reason().name()).isEqualTo(code);
            assertThat(refused.offenders()).containsExactly(path);
        });
    }
}
