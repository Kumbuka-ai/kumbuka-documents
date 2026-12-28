/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.FolderRepository;
import ai.kumbuka.documents.repository.SchemaRepository;
import ai.kumbuka.documents.repository.ScopeAccessRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * The schema versions of the folders of a scope (REA-0002 S1, S2, S7, D10):
 * the version in force of a folder as an answer shows it ({@link #shown}),
 * and the stages of a declaration that read what stands ({@link #declare}),
 * after the stages that depend on no scope ({@link SchemaCompatibility}).
 *
 * <p>In this order, each stage complete before the next:
 * <ol>
 *   <li>the state of the scope, read again once the lock of the folder row
 *       and the lock of the declarations of the scope are held
 *       ({@code SCOPE_LOCKED}, {@code NOT_FOUND});</li>
 *   <li>the rename, where the declaration names another selector: refused
 *       with {@code DECLARATION_CONFLICT} naming {@code selector} once a
 *       document was laid down under the folder, even where it is empty
 *       again ({@code first_document_at}); {@code default} and a selector the
 *       scope carries, withdrawn or not, {@code ADDRESS_OCCUPIED}, decided
 *       under the lock of the new selector;</li>
 *   <li>(d) the target folders: each a declared folder of the scope, by the
 *       selectors as they stand after the rename, {@code default} included
 *       ({@code VALUE_UNDECLARED} naming {@code fields.<name>.target[<i>]}),
 *       and not withdrawn ({@code VALUE_WITHDRAWN});</li>
 *   <li>(e) the freedom of the name of every inverse in each of its target
 *       folders: no name of a field definition there, ever declared; no
 *       inverse of another field of any folder of the scope that pointed
 *       into it in any schema version, or points into it in this
 *       declaration; no platform field; for a target that is the folder
 *       itself, no field name of this declaration. And a name the folder
 *       declares for the first time is no inverse another field pointed into
 *       the folder. Each refused with {@code DECLARATION_CONFLICT};</li>
 *   <li>(f) the invariants across the versions, as the meta-schema names
 *       them ({@link MetaSchema#invariants}): a name keeps its type and its
 *       pairing, fixed when its definition arose; {@code acyclic}, once set,
 *       stays set, even where the field was withdrawn and is declared again
 *       under its name. Each refused with {@code DECLARATION_CONFLICT};</li>
 *   <li>(g) the acceptance: a new schema version, numbered after the one in
 *       force, where the fields differ from it or the folder has none; the
 *       title, the purpose and the selector on the folder row.</li>
 * </ol>
 *
 * <p>The reads of stages (d) to (f) are driven by the declaration: the target
 * folders by the selectors it names, the definitions by its names, the
 * conflicts of an inverse by its name and its target folders
 * ({@link SchemaRepository}); nothing loads the folders, the definitions or
 * the history of the scope as a whole. Stage (g) reads the one version in
 * force of the folder, its memberships, values and target folders (at most
 * 200 fields), to tell whether the fields differ from it.
 *
 * <p>The values of a field that a version declares -- {@code required},
 * {@code many}, the description, {@code maintained}, the values of a
 * choice, the target folders and the resolution obligation -- change freely
 * between versions; nothing of the documents under the folder is read, also
 * not where {@code acyclic} is added (REA-0002 S7).
 */
final class FolderSchemas {

    /** The key of the target folder {@code default}, which has no row; no identity of a row is spelled so. */
    private static final String DEFAULT_KEY = Folders.DEFAULT;

    private static final String INVERSE = "inverse";
    private static final String TARGET = "target";

    private final FolderRepository folders;
    private final SchemaRepository schemas;
    private final ScopeAccessRepository scopes;

    FolderSchemas(FolderRepository folders, SchemaRepository schemas, ScopeAccessRepository scopes) {
        this.folders = folders;
        this.schemas = schemas;
        this.scopes = scopes;
    }

    /** The folder of {@code row}, with what its row stores and its schema version in force where it has one. */
    FolderView shown(UUID scopeId, Folder row) {
        return FolderView.of(row).withSchema(view(scopeId, row));
    }

    /**
     * Declares {@code draft} for the folder {@code folder} of the scope
     * {@code scopeId}, whose row the caller holds under its lock and whose
     * conflict token it has compared; {@code at} is the time its token moves
     * to where the declaration changes anything. Takes the lock of the
     * declarations of the scope before it reads anything of another folder,
     * and, once both locks are held, reads the state of the scope again
     * ({@code SCOPE_LOCKED}, {@code NOT_FOUND}): the read before the locks
     * may have come from a copy this transaction held, and the scope may have
     * been locked while the call waited for them.
     */
    FolderDeclared declare(UUID scopeId, Folder folder, SchemaDraft draft, Instant at, MetaSchema meta) {
        folders.lockDeclarations(scopeId);
        switch (scopes.stateNow(scopeId)) {
            case ABSENT -> throw new DocumentsException(DocumentsException.Reason.NOT_FOUND);
            case LOCKED -> throw new DocumentsException(DocumentsException.Reason.SCOPE_LOCKED);
            case WRITABLE -> {
                // the scope takes the write at its write boundary
            }
        }
        String selector = renamed(scopeId, folder, draft);
        List<FieldDeclaration> resolved = targets(scopeId, folder, selector, draft);
        Map<String, FieldDefinition> own = schemas.definitionsNamed(scopeId, folder.id(), draft.fields().stream()
            .map(FieldDeclaration::name).toList()).stream()
            .collect(Collectors.toMap(FieldDefinition::name, defined -> defined));
        inverses(scopeId, folder, selector, resolved, own, meta);
        invariants(resolved, own, selector, meta);

        Optional<SchemaVersion> inForce = schemas.inForce(scopeId, folder.id());
        boolean newVersion = inForce.map(version -> !stored(scopeId, version).stream().map(StoredField::declaration)
            .toList().equals(resolved)).orElse(true);
        boolean changed = newVersion || !selector.equals(folder.selector()) || !draft.title().equals(folder.title())
            || !draft.purpose().equals(folder.purpose());
        if (!changed) {
            return new FolderDeclared(shown(scopeId, folder), false);
        }
        if (newVersion) {
            lay(scopeId, folder, resolved, own, inForce.map(version -> version.number() + 1).orElse(1L), at, meta);
        }
        folder.declare(draft.title(), draft.purpose(), selector, at);
        folders.save(folder);
        return new FolderDeclared(shown(scopeId, folder), true);
    }

    /**
     * The selector of the folder after the declaration: its own, or the new
     * one the declaration names, where the folder may take it.
     */
    private String renamed(UUID scopeId, Folder folder, SchemaDraft draft) {
        String selector = draft.selector().orElse(folder.selector());
        if (selector.equals(folder.selector())) {
            return selector;
        }
        if (folder.firstDocumentAt().isPresent()) {
            throw DocumentsException.conflict(List.of("selector"), Optional.empty());
        }
        if (Folders.DEFAULT.equals(selector)) {
            throw new DocumentsException(DocumentsException.Reason.ADDRESS_OCCUPIED);
        }
        folders.lockSelector(scopeId, selector);
        if (folders.find(scopeId, selector).isPresent()) {
            throw new DocumentsException(DocumentsException.Reason.ADDRESS_OCCUPIED);
        }
        return selector;
    }

    /**
     * Stage (d): the fields of {@code draft} with their target folders
     * resolved to the keys of their folders, every selector a declared folder
     * of the scope or {@code default}, none withdrawn. The folders are read
     * by the selectors the declaration names, after the locks are held, as
     * values ({@link FolderRepository#keys}); the folder declared carries
     * {@code selector}, its selector after the declaration, and no other.
     */
    private List<FieldDeclaration> targets(UUID scopeId, Folder folder, String selector, SchemaDraft draft) {
        Set<String> named = draft.fields().stream().flatMap(field -> field.target().stream())
            .filter(target -> !Folders.DEFAULT.equals(target)).collect(Collectors.toCollection(LinkedHashSet::new));
        Map<String, FolderKey> bySelector = new HashMap<>();
        for (FolderKey row : folders.keys(scopeId, named)) {
            if (!row.id().equals(folder.id())) {
                bySelector.put(row.selector(), row);
            }
        }
        bySelector.put(selector, new FolderKey(folder.id(), selector, folder.withdrawn()));
        List<String> undeclared = new ArrayList<>();
        List<String> withdrawn = new ArrayList<>();
        List<FieldDeclaration> resolved = new ArrayList<>();
        for (FieldDeclaration field : draft.fields()) {
            resolved.add(field.withTarget(keys(field, bySelector, undeclared, withdrawn)));
        }
        if (!undeclared.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.VALUE_UNDECLARED, undeclared);
        }
        if (!withdrawn.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.VALUE_WITHDRAWN, withdrawn);
        }
        return List.copyOf(resolved);
    }

    /**
     * The keys of the target folders of {@code field}, each selector resolved
     * by {@code bySelector} or as {@code default}; the path of a selector of
     * no folder joins {@code undeclared}, that of a withdrawn folder
     * {@code withdrawn}.
     */
    private static List<String> keys(FieldDeclaration field, Map<String, FolderKey> bySelector,
                                     List<String> undeclared, List<String> withdrawn) {
        List<String> keys = new ArrayList<>();
        for (int index = 0; index < field.target().size(); index++) {
            String target = field.target().get(index);
            String path = field.path(TARGET) + "[" + index + "]";
            FolderKey row = bySelector.get(target);
            if (Folders.DEFAULT.equals(target)) {
                keys.add(DEFAULT_KEY);
            } else if (row == null) {
                undeclared.add(path);
            } else {
                if (row.withdrawn()) {
                    withdrawn.add(path);
                }
                keys.add(row.id().toString());
            }
        }
        return keys;
    }

    /**
     * Stage (e): the freedom of the names of the inverses, both ways, read
     * from the names and the target folders of the declaration alone: for
     * each inverse, the definitions that take its name in its target folders
     * and the pairings of the scope under its name that pointed into them;
     * for the names the folder declares for the first time, the pairings
     * under them that pointed into the folder.
     */
    private void inverses(UUID scopeId, Folder folder, String selector, List<FieldDeclaration> resolved,
                          Map<String, FieldDefinition> own, MetaSchema meta) {
        String home = folder.id().toString();
        Set<String> names = resolved.stream().map(FieldDeclaration::name).collect(Collectors.toSet());
        Conflicts conflicts = new Conflicts();
        for (FieldDeclaration field : resolved) {
            field.inverse().ifPresent(inverse -> {
                if (meta.reserved(inverse)) {
                    conflicts.add(field.path(INVERSE), Optional.empty());
                }
                occupied(scopeId, folder, selector, resolved, field, inverse, conflicts);
                if (field.target().contains(home) && names.contains(inverse)) {
                    conflicts.add(field.path(INVERSE), Optional.empty());
                }
            });
        }
        List<FieldDeclaration> fresh = resolved.stream().filter(field -> !own.containsKey(field.name())).toList();
        Map<String, List<DefinedField>> foreign = schemas.pairingInto(scopeId, fresh.stream()
                .map(FieldDeclaration::name).toList(), folder.id()).stream()
            .collect(Collectors.groupingBy(other -> other.paired().orElseThrow()));
        for (FieldDeclaration field : fresh) {
            foreign.getOrDefault(field.name(), List.of())
                .forEach(other -> conflicts.add(field.path(), fixedBy(other, folder, selector)));
            if (resolved.stream().anyMatch(sibling -> pairs(sibling, field.name(), Set.of(home)))) {
                conflicts.add(field.path(), Optional.empty());
            }
        }
        conflicts.refuse();
    }

    /**
     * The conflicts of the name {@code inverse} of {@code field} in its target
     * folders: a definition there under the name, a pairing of the scope under
     * the name that pointed into one of them -- the definition of the field
     * itself aside --, another field of the declaration that pairs the name
     * into one of them.
     */
    private void occupied(UUID scopeId, Folder folder, String selector, List<FieldDeclaration> resolved,
                          FieldDeclaration field, String inverse, Conflicts conflicts) {
        String path = field.path(INVERSE);
        Set<String> into = new LinkedHashSet<>(field.target());
        List<UUID> intoFolders = into.stream().filter(key -> !DEFAULT_KEY.equals(key)).map(UUID::fromString).toList();
        schemas.named(scopeId, inverse, intoFolders)
            .forEach(occupant -> conflicts.add(path, fixedBy(occupant, folder, selector)));
        schemas.pairing(scopeId, inverse, intoFolders, into.contains(DEFAULT_KEY)).stream()
            .filter(other -> !other.folderId().equals(folder.id()) || !other.name().equals(field.name()))
            .forEach(other -> conflicts.add(path, fixedBy(other, folder, selector)));
        if (resolved.stream().anyMatch(sibling -> sibling != field && pairs(sibling, inverse, into))) {
            conflicts.add(path, Optional.empty());
        }
    }

    /** Whether {@code field} of the declaration pairs {@code inverse} into one of the folders {@code into}. */
    private static boolean pairs(FieldDeclaration field, String inverse, Set<String> into) {
        return field.inverse().filter(inverse::equals).isPresent() && field.target().stream().anyMatch(into::contains);
    }

    /**
     * The folder, by its selector after the declaration, and the version that
     * laid down {@code defined}: the selector read with it, or, for the folder
     * declared, {@code selector}.
     */
    private static Optional<DocumentsException.FixedBy> fixedBy(DefinedField defined, Folder folder,
                                                                 String selector) {
        String named = defined.folderId().equals(folder.id()) ? selector : defined.selector();
        return Optional.of(new DocumentsException.FixedBy(named, defined.createdIn()));
    }

    /** Stage (f): the invariants of the meta-schema for every name the folder declared before. */
    private static void invariants(List<FieldDeclaration> resolved, Map<String, FieldDefinition> own, String selector,
                                   MetaSchema meta) {
        Conflicts conflicts = new Conflicts();
        for (FieldDeclaration field : resolved) {
            FieldDefinition defined = own.get(field.name());
            if (defined == null) {
                continue;
            }
            meta.invariants().forEach((property, kind) -> {
                if (MetaSchema.FIXED.equals(kind) && !fixed(defined, property).equals(declared(field, property))) {
                    conflicts.add(field.path(property),
                        Optional.of(new DocumentsException.FixedBy(selector, defined.createdIn())));
                }
                if (MetaSchema.ADDABLE.equals(kind)) {
                    Optional<Long> from = added(defined, property);
                    if (from.isPresent() && !field.set(property)) {
                        conflicts.add(field.path(property),
                            Optional.of(new DocumentsException.FixedBy(selector, from.get())));
                    }
                }
            });
        }
        conflicts.refuse();
    }

    /** The value a field definition holds of a property the meta-schema fixes. */
    private static Object fixed(FieldDefinition defined, String property) {
        return switch (property) {
            case "type" -> defined.type();
            case INVERSE -> defined.inverse();
            default -> throw new IllegalStateException("the meta-schema fixes a property no field definition holds: "
                + property);
        };
    }

    /** The value a declaration gives a property the meta-schema fixes, comparable with {@link #fixed}. */
    private static Object declared(FieldDeclaration field, String property) {
        return switch (property) {
            case "type" -> field.type();
            case INVERSE -> field.inverse();
            default -> throw new IllegalStateException("the meta-schema fixes a property no declaration gives: "
                + property);
        };
    }

    /** The version from which a property the meta-schema lets be added holds on a field definition. */
    private static Optional<Long> added(FieldDefinition defined, String property) {
        if ("acyclic".equals(property)) {
            return defined.acyclicFrom();
        }
        throw new IllegalStateException("the meta-schema lets a property be added no field definition holds: "
            + property);
    }

    /** Stage (g): lays down the schema version {@code number} with a membership per field. */
    private void lay(UUID scopeId, Folder folder, List<FieldDeclaration> resolved, Map<String, FieldDefinition> own,
                     long number, Instant at, MetaSchema meta) {
        SchemaVersion version = new SchemaVersion(UUID.randomUUID(), scopeId, folder.id(), number, meta.version(), at);
        schemas.insert(version);
        for (int ordinal = 0; ordinal < resolved.size(); ordinal++) {
            FieldDeclaration field = resolved.get(ordinal);
            FieldDefinition defined = own.get(field.name());
            if (defined == null) {
                defined = new FieldDefinition(UUID.randomUUID(), scopeId, folder.id(), field, number);
                schemas.insert(defined);
            } else if (field.acyclic() && defined.acyclicFrom().isEmpty()) {
                defined.acyclicFrom(number);
            }
            SchemaVersionField member = new SchemaVersionField(UUID.randomUUID(), version, defined, ordinal, field);
            schemas.insert(member);
            for (int place = 0; place < field.choices().size(); place++) {
                schemas.insert(new SchemaChoiceValue(UUID.randomUUID(), scopeId, member.id(),
                    field.choices().get(place), place));
            }
            for (int place = 0; place < field.target().size(); place++) {
                String key = field.target().get(place);
                schemas.insert(new SchemaTargetFolder(UUID.randomUUID(), scopeId, member.id(),
                    DEFAULT_KEY.equals(key) ? Optional.empty() : Optional.of(UUID.fromString(key)), place));
            }
        }
        schemas.save();
    }

    /** The schema version in force of the folder of {@code row}, its target folders by their selectors now. */
    private Optional<FolderSchemaView> view(UUID scopeId, Folder row) {
        Optional<SchemaVersion> inForce = schemas.inForce(scopeId, row.id());
        if (inForce.isEmpty()) {
            return Optional.empty();
        }
        List<StoredField> stored = stored(scopeId, inForce.get());
        Map<String, String> selectors = new HashMap<>();
        selectors.put(DEFAULT_KEY, Folders.DEFAULT);
        schemas.targetFolders(scopeId, inForce.get().id())
            .forEach(target -> selectors.put(target.id().toString(), target.selector()));
        List<FolderSchemaView.Field> fields = stored.stream().map(field -> new FolderSchemaView.Field(
            field.declaration().withTarget(field.declaration().target().stream().map(selectors::get).toList()),
            field.definition().acyclicFrom())).toList();
        return Optional.of(new FolderSchemaView(inForce.get().number(), inForce.get().metaSchemaVersion(), fields));
    }

    /**
     * The fields of the schema version {@code version} with their
     * definitions, in the order of the declaration, each as a declaration
     * names it with its target folders by their keys.
     */
    private List<StoredField> stored(UUID scopeId, SchemaVersion version) {
        List<SchemaVersionField> members = schemas.members(scopeId, version.id());
        Map<UUID, FieldDefinition> definitions = schemas.definitionsOf(scopeId, version.id()).stream()
            .collect(Collectors.toMap(FieldDefinition::id, defined -> defined));
        Map<UUID, List<ChoiceValue>> choices = new LinkedHashMap<>();
        schemas.choicesOf(scopeId, version.id()).forEach(choice -> choices
            .computeIfAbsent(choice.schemaVersionFieldId(), key -> new ArrayList<>()).add(choice.value()));
        Map<UUID, List<String>> targets = new LinkedHashMap<>();
        schemas.targetsOf(scopeId, version.id()).forEach(target -> targets
            .computeIfAbsent(target.schemaVersionFieldId(), key -> new ArrayList<>()).add(key(target)));
        List<StoredField> stored = new ArrayList<>();
        for (SchemaVersionField member : members) {
            FieldDefinition defined = definitions.get(member.fieldDefinitionId());
            if (defined == null) {
                throw new IllegalStateException("a membership names a field definition the scope does not hold");
            }
            stored.add(new StoredField(defined, new FieldDeclaration(defined.name(), defined.type(), member.many(),
                member.required(), member.description(), member.maintained(),
                choices.getOrDefault(member.id(), List.of()), targets.getOrDefault(member.id(), List.of()),
                defined.inverse(), defined.acyclicFrom().isPresent(), member.resolutionObligation())));
        }
        return List.copyOf(stored);
    }

    /** The key of a target folder: the identity of its row, or {@code default}. */
    private static String key(SchemaTargetFolder target) {
        return target.folderId().map(UUID::toString).orElse(DEFAULT_KEY);
    }

    /** A field of a stored schema version with its definition. */
    private record StoredField(FieldDefinition definition, FieldDeclaration declaration) {
    }

    /**
     * The conflicts of one stage: the paths in the order found, each once,
     * and what fixed the first conflict a schema version fixed.
     */
    private static final class Conflicts {

        private final Map<String, Optional<DocumentsException.FixedBy>> found = new LinkedHashMap<>();

        void add(String path, Optional<DocumentsException.FixedBy> fixedBy) {
            found.merge(path, fixedBy, (known, added) -> known.isPresent() ? known : added);
        }

        void refuse() {
            if (!found.isEmpty()) {
                throw DocumentsException.conflict(List.copyOf(found.keySet()), found.values().stream()
                    .flatMap(Optional::stream).findFirst());
            }
        }
    }
}
