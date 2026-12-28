/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.SchemaRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.when;

/**
 * Two schema versions of the folder {@code reports}, answered by a mocked
 * repository of the schema, as the module tests of the values of sections and
 * of the raise read them. Version 1: {@code status}, a required choice of
 * {@code open}, {@code done} and {@code parked}; {@code labels}, a text that
 * is many; {@code note}, a text; {@code old}, a text; {@code auto}, a text
 * maintained by machine. Version 2 withdraws {@code parked} from the choice,
 * takes {@code labels} as a single text, withdraws {@code old}, keeps
 * {@code note} and {@code auto}, and adds {@code extra}, a required text.
 * Version 3 takes {@code status} with all three values and not required,
 * {@code labels} as a required text that is many, and {@code note} as a text
 * that is many. A field of every version is one field definition, as the
 * declaration keeps it by its name. It holds no test.
 */
final class TwoVersions {

    static final UUID SCOPE = UUID.fromString("00000000-0000-4000-8000-000000000010");
    static final UUID FOLDER = UUID.fromString("00000000-0000-4000-8000-0000000000f1");
    static final Instant AT = Instant.parse("2026-12-28T06:00:00Z");

    final SchemaVersion first = new SchemaVersion(UUID.randomUUID(), SCOPE, FOLDER, 1, 1, AT);
    final SchemaVersion second = new SchemaVersion(UUID.randomUUID(), SCOPE, FOLDER, 2, 1, AT);
    final SchemaVersion third = new SchemaVersion(UUID.randomUUID(), SCOPE, FOLDER, 3, 1, AT);
    final FieldDefinition status;
    final FieldDefinition labels;
    final FieldDefinition note;
    final FieldDefinition old;
    final FieldDefinition auto;
    final FieldDefinition extra;

    TwoVersions(SchemaRepository schemas) {
        status = definition("status", "choice");
        labels = definition("labels", "text");
        note = definition("note", "text");
        old = definition("old", "text");
        auto = definition("auto", "text");
        extra = definition("extra", "text");
        declare(schemas, first, List.of(
            new Declared(status, declaration("status", "choice", false, true, FieldDeclaration.CALLER,
                List.of("open", "done", "parked"))),
            new Declared(labels, declaration("labels", "text", true, false, FieldDeclaration.CALLER, List.of())),
            new Declared(note, declaration("note", "text", false, false, FieldDeclaration.CALLER, List.of())),
            new Declared(old, declaration("old", "text", false, false, FieldDeclaration.CALLER, List.of())),
            new Declared(auto, declaration("auto", "text", false, false, FieldDeclaration.MACHINE, List.of()))));
        declare(schemas, second, List.of(
            new Declared(status, declaration("status", "choice", false, true, FieldDeclaration.CALLER,
                List.of("open", "done"))),
            new Declared(labels, declaration("labels", "text", false, false, FieldDeclaration.CALLER, List.of())),
            new Declared(note, declaration("note", "text", false, false, FieldDeclaration.CALLER, List.of())),
            new Declared(auto, declaration("auto", "text", false, false, FieldDeclaration.MACHINE, List.of())),
            new Declared(extra, declaration("extra", "text", false, true, FieldDeclaration.CALLER, List.of()))));
        declare(schemas, third, List.of(
            new Declared(status, declaration("status", "choice", false, false, FieldDeclaration.CALLER,
                List.of("open", "done", "parked"))),
            new Declared(labels, declaration("labels", "text", true, true, FieldDeclaration.CALLER, List.of())),
            new Declared(note, declaration("note", "text", true, false, FieldDeclaration.CALLER, List.of()))));
    }

    /** A document of the folder laid down carrying {@code version}, or none. */
    Document document(Optional<SchemaVersion> version) {
        return new Document(UUID.randomUUID(), SCOPE, new DocumentDraft("reports", "q4", "Q4", "p", "en"),
            new Stamp("probe-writer", AT), version.map(SchemaVersion::id));
    }

    /** A stored value of {@code definition} with {@code elements}. */
    static StoredValue stored(FieldDefinition definition, String... elements) {
        return new StoredValue(UUID.randomUUID(), definition.id(), List.of(elements));
    }

    private record Declared(FieldDefinition definition, FieldDeclaration field) {
    }

    private static FieldDefinition definition(String name, String type) {
        return new FieldDefinition(UUID.randomUUID(), SCOPE, FOLDER, declaration(name, type, false, false,
            FieldDeclaration.CALLER, List.of()), 1);
    }

    private static FieldDeclaration declaration(String name, String type, boolean many, boolean required,
                                                String maintained, List<String> choices) {
        return new FieldDeclaration(name, type, many, required, Optional.empty(), maintained,
            choices.stream().map(choice -> new ChoiceValue(choice, Optional.empty())).toList(), List.of(),
            Optional.empty(), false, false);
    }

    private static void declare(SchemaRepository schemas, SchemaVersion version, List<Declared> fields) {
        List<SchemaVersionField> members = new ArrayList<>();
        List<SchemaChoiceValue> choices = new ArrayList<>();
        for (int place = 0; place < fields.size(); place++) {
            Declared declared = fields.get(place);
            SchemaVersionField member = new SchemaVersionField(UUID.randomUUID(), version, declared.definition(),
                place, declared.field());
            members.add(member);
            List<ChoiceValue> values = declared.field().choices();
            for (int choice = 0; choice < values.size(); choice++) {
                choices.add(new SchemaChoiceValue(UUID.randomUUID(), SCOPE, member.id(), values.get(choice),
                    choice));
            }
        }
        when(schemas.members(SCOPE, version.id())).thenReturn(members);
        when(schemas.definitionsOf(SCOPE, version.id())).thenReturn(fields.stream().map(Declared::definition)
            .toList());
        when(schemas.choicesOf(SCOPE, version.id())).thenReturn(choices);
        when(schemas.version(SCOPE, version.id())).thenReturn(Optional.of(version));
    }
}
