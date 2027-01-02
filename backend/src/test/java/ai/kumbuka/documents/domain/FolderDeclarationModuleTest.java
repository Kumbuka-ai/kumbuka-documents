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
import ai.kumbuka.documents.tenancy.TenantContext;
import ai.kumbuka.documents.repository.IdempotencyRepository;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.SchemaRepository;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import ai.kumbuka.documents.repository.SectionRepository;
import ai.kumbuka.documents.repository.TagAttachmentRepository;
import ai.kumbuka.documents.tenancy.TenantContext;
import jakarta.persistence.EntityManager;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The declaration of a folder in the domain service (REA-0002 S1, S2, S7,
 * D10), its stages after the form and the types -- the rename, the target
 * folders (d), the freedom of the names of the inverses (e), the invariants
 * across the versions (f) and the acceptance (g) --, against the rows of the
 * folders and of the schema versions held in memory in place of the
 * repositories: what the store does is the integration tests' to show
 * ({@code FolderDeclarationIT}); here the decisions of the service are shown
 * one by one. The numbers of the versions, the paths, the codes and the
 * folders and versions that fixed a conflict are written here from the order
 * that builds the declaration.
 */
class FolderDeclarationModuleTest {

    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String WRITER = "probe-writer";
    private static final Instant NOW = Instant.parse("2026-12-27T08:00:00Z");
    private static final Optional<CallFacts> DIRECT = Optional.of(new CallFacts(false, true));

    private final MemoryFolders folders = new MemoryFolders();
    private final MemorySchemas schemas = new MemorySchemas(folders);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final Scope scope = mock(Scope.class);
    private final DocumentService service = new DocumentService(mock(DocumentRepository.class),
        mock(SectionRepository.class), mock(EdgeRepository.class), mock(IdempotencyRepository.class), scopes,
        mock(TagAttachmentRepository.class), mock(MachineFieldRepository.class), folders, schemas,
        CommunityFieldValues.of(), mock(TenantContext.class), Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void anOpenScopeWithFolders() {
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.find(SCOPE)).thenReturn(Optional.of(scope));
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.WRITABLE);
        folders.declare("reports");
        folders.declare("people");
        folders.declare("teams");
    }

    @Test
    void the_first_declaration_lays_down_version_one_also_without_a_field() {
        FolderDeclared declared = declare("reports", draft());

        assertThat(declared.changed()).isTrue();
        assertThat(declared.folder().schema()).hasValueSatisfying(version -> {
            assertThat(version.number()).isEqualTo(1);
            assertThat(version.metaSchemaVersion()).isEqualTo(1);
            assertThat(version.fields()).isEmpty();
        });
        assertThat(schemas.versions).hasSize(1);
    }

    @Test
    void a_new_field_lays_down_the_next_version_and_the_same_declaration_none_and_keeps_the_token() {
        declare("reports", draft());
        FolderDeclared second = declare("reports", draft(text("summary_line")));
        assertThat(second.folder().schema().orElseThrow().number()).isEqualTo(2);
        String token = token(second);

        FolderDeclared again = declare("reports", draft(text("summary_line")));

        assertThat(again.changed()).as("the same declaration changes nothing").isFalse();
        assertThat(token(again)).as("and keeps the token").isEqualTo(token);
        assertThat(schemas.versions).as("no version 3").hasSize(2);
    }

    @Test
    void a_change_of_the_title_alone_lays_down_no_version_and_moves_the_token() {
        FolderDeclared first = declare("reports", draft(text("note")));

        FolderDeclared retitled = declare("reports", new SchemaDraft("Another title", "The reports.",
            Optional.empty(), List.of(text("note"))));

        assertThat(retitled.changed()).isTrue();
        assertThat(retitled.folder().title()).contains("Another title");
        assertThat(retitled.folder().schema().orElseThrow().number()).isEqualTo(1);
        assertThat(Instant.parse(token(retitled))).isAfter(Instant.parse(token(first)));
        assertThat(schemas.versions).hasSize(1);
    }

    @Test
    void a_field_left_out_and_a_successor_with_other_modifiers_are_one_version() {
        declare("reports", draft(choice("status", "open", "done")));

        FolderDeclared replaced = declare("reports", draft(new FieldDeclaration("state", "choice", false, true,
            Optional.of("The state."), "caller", List.of(value("draft"), value("final")), List.of(),
            Optional.empty(), false, false)));

        assertThat(replaced.folder().schema().orElseThrow().number()).as("no intermediate version").isEqualTo(2);
        assertThat(replaced.folder().schema().orElseThrow().fields()).extracting(field -> field.declaration().name())
            .containsExactly("state");
        assertThat(schemas.definitions).as("the definition of status stays").extracting(FieldDefinition::name)
            .containsExactlyInAnyOrder("status", "state");
    }

    @Test
    void a_name_keeps_its_type_and_the_refusal_names_the_version_that_fixed_it() {
        declare("reports", draft());
        declare("reports", draft(text("note")));

        conflict(() -> declare("reports", draft(new FieldDeclaration("note", "number", false, false, Optional.empty(),
            "caller", List.of(), List.of(), Optional.empty(), false, false))), "fields.note.type", "reports", 2);
        declare("reports", draft());
        conflict(() -> declare("reports", draft(new FieldDeclaration("note", "number", false, false, Optional.empty(),
            "caller", List.of(), List.of(), Optional.empty(), false, false))), "fields.note.type", "reports", 2);
    }

    @Test
    void a_withdrawn_name_declared_again_with_its_type_takes_its_definition_again() {
        declare("reports", draft(text("note")));
        declare("reports", draft());
        FolderDeclared again = declare("reports", draft(text("note")));

        assertThat(again.folder().schema().orElseThrow().number()).isEqualTo(3);
        assertThat(schemas.definitions).as("one definition of note").hasSize(1);
        assertThat(schemas.members.stream().map(SchemaVersionField::fieldDefinitionId).distinct()).hasSize(1);
    }

    @Test
    void acyclic_is_added_from_its_version_and_never_removed() {
        declare("reports", draft(ref("parent", List.of("reports"), Optional.empty(), false)));

        FolderDeclared acyclic = declare("reports", draft(ref("parent", List.of("reports"), Optional.empty(), true)));

        assertThat(acyclic.folder().schema().orElseThrow().fields().get(0).acyclicFrom()).contains(2L);
        conflict(() -> declare("reports", draft(ref("parent", List.of("reports"), Optional.empty(), false))),
            "fields.parent.acyclic", "reports", 2);
        declare("reports", draft());
        conflict(() -> declare("reports", draft(ref("parent", List.of("reports"), Optional.empty(), false))),
            "fields.parent.acyclic", "reports", 2);
    }

    @Test
    void a_pairing_is_neither_added_nor_changed_nor_removed() {
        declare("reports", draft(ref("owner", List.of("people"), Optional.empty(), false)));
        conflict(() -> declare("reports", draft(ref("owner", List.of("people"), Optional.of("owned"), false))),
            "fields.owner.inverse", "reports", 1);

        declare("reports", draft(ref("author", List.of("people"), Optional.of("written"), false)));
        conflict(() -> declare("reports", draft(ref("author", List.of("people"), Optional.of("authored"), false))),
            "fields.author.inverse", "reports", 2);
        conflict(() -> declare("reports", draft(ref("author", List.of("people"), Optional.empty(), false))),
            "fields.author.inverse", "reports", 2);
    }

    @Test
    void the_value_checking_properties_change_freely() {
        declare("reports", draft(choice("status", "open", "done"), ref("owner", List.of("people"), Optional.empty(),
            false)));

        FolderDeclared changed = declare("reports", draft(new FieldDeclaration("status", "choice", true, true,
            Optional.of("Now required."), "caller", List.of(value("open")), List.of(), Optional.empty(), false,
            false), ref("owner", List.of("teams", "default"), Optional.empty(), false)));

        assertThat(changed.folder().schema().orElseThrow().number()).isEqualTo(2);
        FieldDeclaration status = changed.folder().schema().orElseThrow().fields().get(0).declaration();
        assertThat(status.required()).isTrue();
        assertThat(status.choices()).containsExactly(value("open"));
        assertThat(changed.folder().schema().orElseThrow().fields().get(1).declaration().target())
            .containsExactly("teams", "default");
    }

    @Test
    void two_folders_that_pair_each_other_are_declared_one_call_each() {
        declare("people", draft(ref("team", List.of("teams"), Optional.of("members"), false)));

        FolderDeclared teams = declare("teams", draft(ref("lead", List.of("people"), Optional.of("leads"), false)));

        assertThat(teams.folder().schema().orElseThrow().number()).isEqualTo(1);
    }

    @Test
    void an_inverse_whose_name_a_field_of_the_target_takes_is_a_conflict() {
        declare("people", draft(text("reports_written")));

        conflict(() -> declare("reports", draft(ref("author", List.of("people"), Optional.of("reports_written"),
            false))), "fields.author.inverse", "people", 1);
    }

    @Test
    void an_inverse_another_field_paired_into_the_target_is_a_conflict() {
        declare("teams", draft(ref("lead", List.of("people"), Optional.of("leads"), false)));

        conflict(() -> declare("reports", draft(ref("author", List.of("people"), Optional.of("leads"), false))),
            "fields.author.inverse", "teams", 1);
        assertThatThrownBy(() -> declare("reports", draft(ref("a", List.of("people"), Optional.of("both"), false),
            ref("b", List.of("people"), Optional.of("both"), false)))).as("two fields of one declaration")
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.DECLARATION_CONFLICT);
                assertThat(refused.offenders()).containsExactly("fields.a.inverse", "fields.b.inverse");
            });
    }

    @Test
    void an_inverse_into_the_own_folder_named_as_a_field_of_the_declaration_is_a_conflict() {
        assertThatThrownBy(() -> declare("reports", draft(ref("parent", List.of("reports"), Optional.of("note"),
            false), text("note")))).isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.DECLARATION_CONFLICT);
                assertThat(refused.offenders()).containsExactly("fields.parent.inverse", "fields.note");
                assertThat(refused.fixedBy()).isEmpty();
            });
    }

    @Test
    void a_new_field_name_that_a_foreign_inverse_occupies_is_a_conflict() {
        declare("reports", draft(ref("author", List.of("people"), Optional.of("written"), false)));

        conflict(() -> declare("people", draft(text("written"))), "fields.written", "reports", 1);
    }

    @Test
    void an_inverse_named_as_a_platform_field_is_a_conflict() {
        assertThatThrownBy(() -> declare("reports", draft(ref("author", List.of("people"), Optional.of("title"),
            false)))).isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.DECLARATION_CONFLICT);
                assertThat(refused.offenders()).containsExactly("fields.author.inverse");
            });
    }

    @Test
    void a_target_folder_not_declared_or_withdrawn_is_refused_with_its_path() {
        refusal(() -> declare("reports", draft(ref("link", List.of("people", "absent"), Optional.empty(), false))),
            DocumentsException.Reason.VALUE_UNDECLARED, "fields.link.target[1]");
        folders.row("teams").withdraw(NOW);
        refusal(() -> declare("reports", draft(ref("link", List.of("teams"), Optional.empty(), false))),
            DocumentsException.Reason.VALUE_WITHDRAWN, "fields.link.target[0]");
        assertThat(schemas.versions).isEmpty();
    }

    @Test
    void a_folder_is_renamed_before_its_first_document_and_a_declaration_pointing_to_it_names_the_new_selector() {
        declare("teams", draft(ref("archive", List.of("reports"), Optional.empty(), false)));

        FolderDeclared renamed = declare("reports", new SchemaDraft("Reports", "The reports.", Optional.of("papers"),
            List.of()));

        assertThat(renamed.folder().folder()).isEqualTo("papers");
        assertThat(service.folderRead(SCOPE, SCOPE_ID, "teams").schema().orElseThrow().fields().get(0).declaration()
            .target()).containsExactly("papers");
        refusal(() -> service.folderRead(SCOPE, SCOPE_ID, "reports"), DocumentsException.Reason.NOT_FOUND);
    }

    @Test
    void a_rename_after_the_first_document_or_onto_an_occupied_selector_is_refused() {
        refusal(() -> rename("reports", "default"), DocumentsException.Reason.ADDRESS_OCCUPIED);
        refusal(() -> rename("reports", "people"), DocumentsException.Reason.ADDRESS_OCCUPIED);
        folders.row("teams").withdraw(NOW);
        refusal(() -> rename("reports", "teams"), DocumentsException.Reason.ADDRESS_OCCUPIED);

        folders.row("reports").firstDocument(NOW);
        assertThatThrownBy(() -> rename("reports", "papers")).isInstanceOfSatisfying(DocumentsException.class,
            refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.DECLARATION_CONFLICT);
                assertThat(refused.offenders()).containsExactly("selector");
            });
        assertThat(rename("reports", "reports").folder().folder()).as("the same selector changes nothing")
            .isEqualTo("reports");
    }

    @Test
    void default_and_a_withdrawn_folder_take_no_declaration_and_the_token_is_required_and_current() {
        refusal(() -> service.folderDeclare(SCOPE, WRITER, "default", draft(), Optional.of("t"), DIRECT),
            DocumentsException.Reason.TRANSITION_REFUSED);
        refusal(() -> service.folderDeclare(SCOPE, WRITER, "reports", draft(), Optional.empty(), DIRECT),
            DocumentsException.Reason.CONFLICT_TOKEN_MISSING);
        declare("reports", draft());
        assertThatThrownBy(() -> service.folderDeclare(SCOPE, WRITER, "reports", draft(text("x")),
            Optional.of("2026-01-01T00:00:00Z"), DIRECT)).isInstanceOfSatisfying(DocumentsException.class,
                refused -> {
                    assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.CONFLICT_TOKEN_STALE);
                    assertThat(refused.currentFolder().orElseThrow().folder().fields())
                        .containsEntry("schema_version", 1L);
                });
        folders.row("people").withdraw(NOW);
        refusal(() -> declare("people", draft()), DocumentsException.Reason.TRANSITION_REFUSED);
        refusal(() -> service.folderDeclare(SCOPE, WRITER, "reports", draft(), Optional.of(token("reports")),
            Optional.of(new CallFacts(true, true))), DocumentsException.Reason.ACTOR_DELEGATED);
    }

    @Test
    void a_scope_locked_or_gone_when_the_locks_are_held_takes_no_declaration() {
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.LOCKED);
        refusal(() -> declare("reports", draft(text("note"))), DocumentsException.Reason.SCOPE_LOCKED);
        when(scopes.stateNow(SCOPE_ID)).thenReturn(ScopeState.ABSENT);
        refusal(() -> declare("reports", draft(text("note"))), DocumentsException.Reason.NOT_FOUND);

        assertThat(schemas.versions).as("no version, although the read before the locks found the scope open")
            .isEmpty();
        assertThat(folders.row("reports").updatedAt()).isEqualTo(Instant.parse("2026-12-20T08:00:00Z"));
    }

    private FolderDeclared declare(String folder, SchemaDraft draft) {
        return service.folderDeclare(SCOPE, WRITER, folder, draft, Optional.of(token(folder)), DIRECT);
    }

    private FolderDeclared rename(String folder, String selector) {
        return declare(folder, new SchemaDraft("Reports", "The reports.", Optional.of(selector), List.of()));
    }

    private String token(String folder) {
        return FolderView.of(folders.row(folder)).stored().orElseThrow().token();
    }

    private static String token(FolderDeclared declared) {
        return declared.folder().stored().orElseThrow().token();
    }

    private static SchemaDraft draft(FieldDeclaration... fields) {
        return new SchemaDraft("Reports", "The reports.", Optional.empty(), List.of(fields));
    }

    private static FieldDeclaration text(String name) {
        return new FieldDeclaration(name, "text", false, false, Optional.empty(), "caller", List.of(), List.of(),
            Optional.empty(), false, false);
    }

    private static FieldDeclaration choice(String name, String... values) {
        return new FieldDeclaration(name, "choice", false, false, Optional.empty(), "caller",
            List.of(values).stream().map(FolderDeclarationModuleTest::value).toList(), List.of(), Optional.empty(),
            false, false);
    }

    private static FieldDeclaration ref(String name, List<String> target, Optional<String> inverse,
                                        boolean acyclic) {
        return new FieldDeclaration(name, "ref", false, false, Optional.empty(), "caller", List.of(), target, inverse,
            acyclic, false);
    }

    private static ChoiceValue value(String name) {
        return new ChoiceValue(name, Optional.empty());
    }

    private static void conflict(ThrowingCallable call, String offender, String folder, long version) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.DECLARATION_CONFLICT);
            assertThat(refused.offenders()).containsExactly(offender);
            assertThat(refused.fixedBy()).contains(new DocumentsException.FixedBy(folder, version));
        });
    }

    private static void refusal(ThrowingCallable call, DocumentsException.Reason reason, String... offenders) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class, refused -> {
            assertThat(refused.reason()).isEqualTo(reason);
            assertThat(refused.offenders()).containsExactly(offenders);
        });
    }

    /** The folder rows of one scope, held in memory. */
    private static final class MemoryFolders extends FolderRepository {

        private final Map<UUID, Folder> rows = new LinkedHashMap<>();

        MemoryFolders() {
            super(mock(EntityManager.class), mock(TenantContext.class));
        }

        void declare(String selector) {
            Folder folder = new Folder(UUID.randomUUID(), SCOPE_ID, new FolderDraft(selector, "Title of " + selector,
                "What " + selector + " holds."), Instant.parse("2026-12-20T08:00:00Z"));
            rows.put(folder.id(), folder);
        }

        Folder row(String selector) {
            return find(SCOPE_ID, selector).orElseThrow();
        }

        @Override
        public List<Folder> of(UUID scopeId) {
            return List.copyOf(rows.values());
        }

        @Override
        public Optional<Folder> find(UUID scopeId, String selector) {
            return rows.values().stream().filter(row -> row.selector().equals(selector)).findFirst();
        }

        @Override
        public Optional<Folder> lock(UUID scopeId, String selector) {
            return find(scopeId, selector);
        }

        @Override
        public List<FolderKey> keys(UUID scopeId, Collection<String> selectors) {
            return rows.values().stream().filter(row -> selectors.contains(row.selector()))
                .map(row -> new FolderKey(row.id(), row.selector(), row.withdrawn())).toList();
        }

        String selectorOf(UUID id) {
            return rows.get(id).selector();
        }

        @Override
        public void lockSelector(UUID scopeId, String selector) {
            // one caller: nothing to wait for
        }

        @Override
        public void lockDeclarations(UUID scopeId) {
            // one caller: nothing to wait for
        }

        @Override
        public void save(Folder folder) {
            // the row is the object in memory
        }
    }

    /** The schema versions of one scope, held in memory. */
    private static final class MemorySchemas extends SchemaRepository {

        private final List<SchemaVersion> versions = new ArrayList<>();
        private final List<FieldDefinition> definitions = new ArrayList<>();
        private final List<SchemaVersionField> members = new ArrayList<>();
        private final List<SchemaChoiceValue> choices = new ArrayList<>();
        private final List<SchemaTargetFolder> targets = new ArrayList<>();

        private final MemoryFolders folderRows;

        MemorySchemas(MemoryFolders folderRows) {
            super(mock(EntityManager.class));
            this.folderRows = folderRows;
        }

        @Override
        public Optional<SchemaVersion> inForce(UUID scopeId, UUID folderId) {
            return versions.stream().filter(version -> version.folderId().equals(folderId))
                .max(Comparator.comparingLong(SchemaVersion::number));
        }

        @Override
        public List<FieldDefinition> definitionsNamed(UUID scopeId, UUID folderId, Collection<String> names) {
            return definitions.stream().filter(defined -> defined.folderId().equals(folderId)
                && names.contains(defined.name())).toList();
        }

        @Override
        public List<DefinedField> named(UUID scopeId, String name, Collection<UUID> folderIds) {
            return definitions.stream().filter(defined -> defined.name().equals(name)
                && folderIds.contains(defined.folderId())).map(this::defined).toList();
        }

        @Override
        public List<DefinedField> pairing(UUID scopeId, String inverse, Collection<UUID> folderIds,
                                          boolean intoDefault) {
            return definitions.stream().filter(defined -> defined.inverse().filter(inverse::equals).isPresent()
                && pointsInto(defined, folderIds, intoDefault)).map(this::defined).toList();
        }

        @Override
        public List<DefinedField> pairingInto(UUID scopeId, Collection<String> inverses, UUID folderId) {
            return definitions.stream().filter(defined -> defined.inverse().filter(inverses::contains).isPresent()
                && pointsInto(defined, List.of(folderId), false)).map(this::defined).toList();
        }

        @Override
        public List<SchemaVersionField> members(UUID scopeId, UUID versionId) {
            return members.stream().filter(member -> member.schemaVersionId().equals(versionId))
                .sorted(Comparator.comparingInt(SchemaVersionField::ordinal)).toList();
        }

        @Override
        public List<FieldDefinition> definitionsOf(UUID scopeId, UUID versionId) {
            List<UUID> named = members(scopeId, versionId).stream().map(SchemaVersionField::fieldDefinitionId)
                .toList();
            return definitions.stream().filter(defined -> named.contains(defined.id())).toList();
        }

        @Override
        public List<SchemaChoiceValue> choicesOf(UUID scopeId, UUID versionId) {
            List<UUID> ids = memberIds(versionId);
            return choices.stream().filter(choice -> ids.contains(choice.schemaVersionFieldId()))
                .sorted(Comparator.comparingInt(SchemaChoiceValue::ordinal)).toList();
        }

        @Override
        public List<SchemaTargetFolder> targetsOf(UUID scopeId, UUID versionId) {
            List<UUID> ids = memberIds(versionId);
            return targets.stream().filter(target -> ids.contains(target.schemaVersionFieldId()))
                .sorted(Comparator.comparingInt(SchemaTargetFolder::ordinal)).toList();
        }

        @Override
        public List<FolderKey> targetFolders(UUID scopeId, UUID versionId) {
            return targetsOf(scopeId, versionId).stream().flatMap(target -> target.folderId().stream()).distinct()
                .map(id -> new FolderKey(id, folderRows.selectorOf(id), false)).toList();
        }

        private List<UUID> memberIds(UUID versionId) {
            return members.stream().filter(member -> member.schemaVersionId().equals(versionId))
                .map(SchemaVersionField::id).toList();
        }

        private boolean pointsInto(FieldDefinition defined, Collection<UUID> folderIds, boolean intoDefault) {
            List<UUID> ids = members.stream().filter(member -> member.fieldDefinitionId().equals(defined.id()))
                .map(SchemaVersionField::id).toList();
            return targets.stream().filter(target -> ids.contains(target.schemaVersionFieldId()))
                .anyMatch(target -> target.folderId().map(folderIds::contains).orElse(intoDefault));
        }

        private DefinedField defined(FieldDefinition defined) {
            return new DefinedField(defined.id(), defined.folderId(), defined.name(), defined.inverse().orElse(null),
                defined.createdIn(), folderRows.selectorOf(defined.folderId()));
        }

        @Override
        public void insert(Object row) {
            switch (row) {
                case SchemaVersion version -> versions.add(version);
                case FieldDefinition defined -> definitions.add(defined);
                case SchemaVersionField member -> members.add(member);
                case SchemaChoiceValue choice -> choices.add(choice);
                case SchemaTargetFolder target -> targets.add(target);
                default -> throw new IllegalArgumentException("no row of a schema version: " + row);
            }
        }

        @Override
        public void save() {
            // the rows are the objects in memory
        }
    }
}
