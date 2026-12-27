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

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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

    FolderSchemas(FolderRepository folders, SchemaRepository schemas) {
        this.folders = folders;
        this.schemas = schemas;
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
     * declarations of the scope before it reads anything of another folder.
     */
    FolderDeclared declare(UUID scopeId, Folder folder, SchemaDraft draft, Instant at, MetaSchema meta) {
        folders.lockDeclarations(scopeId);
        String selector = renamed(scopeId, folder, draft);
        Map<String, Folder> bySelector = new HashMap<>();
        Map<UUID, String> selectorOf = new HashMap<>();
        for (Folder row : folders.of(scopeId)) {
            String now = row.id().equals(folder.id()) ? selector : row.selector();
            if (!Folders.DEFAULT.equals(now)) {
                bySelector.put(now, row);
                selectorOf.put(row.id(), now);
            }
        }
        List<FieldDeclaration> resolved = targets(draft, bySelector);
        List<FieldDefinition> definitions = schemas.definitions(scopeId);
        Map<String, FieldDefinition> own = definitions.stream()
            .filter(defined -> defined.folderId().equals(folder.id()))
            .collect(Collectors.toMap(FieldDefinition::name, defined -> defined));
        inverses(folder, resolved, definitions, selectorOf, scopeId, meta);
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
     * of {@code bySelector} or {@code default}, none withdrawn.
     */
    private static List<FieldDeclaration> targets(SchemaDraft draft, Map<String, Folder> bySelector) {
        List<String> undeclared = new ArrayList<>();
        List<String> withdrawn = new ArrayList<>();
        List<FieldDeclaration> resolved = new ArrayList<>();
        for (FieldDeclaration field : draft.fields()) {
            List<String> keys = new ArrayList<>();
            for (int index = 0; index < field.target().size(); index++) {
                String named = field.target().get(index);
                String path = field.path(TARGET) + "[" + index + "]";
                Folder row = bySelector.get(named);
                if (Folders.DEFAULT.equals(named)) {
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
            resolved.add(field.withTarget(keys));
        }
        if (!undeclared.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.VALUE_UNDECLARED, undeclared);
        }
        if (!withdrawn.isEmpty()) {
            throw DocumentsException.offenders(DocumentsException.Reason.VALUE_WITHDRAWN, withdrawn);
        }
        return List.copyOf(resolved);
    }

    /** Stage (e): the freedom of the names of the inverses, both ways. */
    private void inverses(Folder folder, List<FieldDeclaration> resolved, List<FieldDefinition> definitions,
                          Map<UUID, String> selectorOf, UUID scopeId, MetaSchema meta) {
        Map<String, Map<String, FieldDefinition>> named = new HashMap<>();
        for (FieldDefinition defined : definitions) {
            named.computeIfAbsent(defined.folderId().toString(), key -> new HashMap<>()).put(defined.name(), defined);
        }
        List<FieldDefinition> paired = definitions.stream().filter(defined -> defined.inverse().isPresent()).toList();
        InverseCheck check = new InverseCheck(folder, resolved, named, paired, pointedInto(scopeId, paired),
            selectorOf);
        Conflicts conflicts = new Conflicts();
        for (FieldDeclaration field : resolved) {
            field.inverse().ifPresent(inverse -> {
                if (meta.reserved(inverse)) {
                    conflicts.add(field.path(INVERSE), Optional.empty());
                }
                new HashSet<>(field.target()).forEach(into -> check.occupying(field, inverse, into, conflicts));
            });
        }
        Map<String, FieldDefinition> own = named.getOrDefault(check.home(), Map.of());
        resolved.stream().filter(field -> !own.containsKey(field.name()))
            .forEach(field -> check.pairedInto(field, conflicts));
        conflicts.refuse();
    }

    /**
     * What stage (e) holds a declaration against: the folder declared, the
     * fields of the declaration with their targets resolved, the field
     * definitions of the scope by the key of their folder and their name, the
     * paired ones among them with the keys of the folders each pointed into,
     * and the selectors of the folders after the declaration.
     */
    private record InverseCheck(Folder folder, List<FieldDeclaration> resolved,
                                Map<String, Map<String, FieldDefinition>> named,
                                List<FieldDefinition> paired, Map<UUID, Set<String>> pointedInto,
                                Map<UUID, String> selectorOf) {

        /** The key of the folder declared. */
        String home() {
            return folder.id().toString();
        }

        /**
         * The conflicts of the name {@code inverse} of {@code field} in the
         * target folder {@code into}: a field defined there under the name,
         * a field name of this declaration where the target is the folder
         * itself, another paired definition or another field of this
         * declaration whose inverse of the name points into it.
         */
        void occupying(FieldDeclaration field, String inverse, String into, Conflicts conflicts) {
            String path = field.path(INVERSE);
            FieldDefinition occupant = named.getOrDefault(into, Map.of()).get(inverse);
            if (occupant != null) {
                conflicts.add(path, fixedBy(occupant, selectorOf));
            }
            if (into.equals(home()) && resolved.stream().anyMatch(other -> other.name().equals(inverse))) {
                conflicts.add(path, Optional.empty());
            }
            paired.stream().filter(other -> !itself(other, field) && pairs(other, inverse, into))
                .forEach(other -> conflicts.add(path, fixedBy(other, selectorOf)));
            if (resolved.stream().anyMatch(sibling -> sibling != field && pairs(sibling, inverse, into))) {
                conflicts.add(path, Optional.empty());
            }
        }

        /**
         * The conflicts of the name of {@code field}, which the folder declares
         * for the first time: an inverse of the name that a paired definition
         * or a field of this declaration points into the folder.
         */
        void pairedInto(FieldDeclaration field, Conflicts conflicts) {
            paired.stream().filter(other -> pairs(other, field.name(), home()))
                .forEach(other -> conflicts.add(field.path(), fixedBy(other, selectorOf)));
            if (resolved.stream().anyMatch(sibling -> pairs(sibling, field.name(), home()))) {
                conflicts.add(field.path(), Optional.empty());
            }
        }

        /** Whether {@code defined} is the definition of {@code field} in the folder declared. */
        private boolean itself(FieldDefinition defined, FieldDeclaration field) {
            return defined.folderId().equals(folder.id()) && defined.name().equals(field.name());
        }

        /** Whether {@code defined} pairs {@code inverse} into {@code into}, in any schema version. */
        private boolean pairs(FieldDefinition defined, String inverse, String into) {
            return defined.inverse().filter(inverse::equals).isPresent()
                && pointedInto.getOrDefault(defined.id(), Set.of()).contains(into);
        }

        /** Whether {@code field} of this declaration pairs {@code inverse} into {@code into}. */
        private static boolean pairs(FieldDeclaration field, String inverse, String into) {
            return field.inverse().filter(inverse::equals).isPresent() && field.target().contains(into);
        }
    }

    /**
     * The keys of the folders each paired definition of {@code paired}
     * pointed into, in any schema version of its folder.
     */
    private Map<UUID, Set<String>> pointedInto(UUID scopeId, List<FieldDefinition> paired) {
        List<SchemaVersionField> members = schemas.membersOf(scopeId, paired.stream().map(FieldDefinition::id)
            .toList());
        Map<UUID, UUID> definitionOf = members.stream()
            .collect(Collectors.toMap(SchemaVersionField::id, SchemaVersionField::fieldDefinitionId));
        Map<UUID, Set<String>> pointed = new HashMap<>();
        for (SchemaTargetFolder target : schemas.targets(scopeId, definitionOf.keySet())) {
            pointed.computeIfAbsent(definitionOf.get(target.schemaVersionFieldId()), key -> new HashSet<>())
                .add(key(target));
        }
        return pointed;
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
        Set<UUID> targeted = stored.stream().flatMap(field -> field.declaration().target().stream())
            .filter(key -> !DEFAULT_KEY.equals(key)).map(UUID::fromString).collect(Collectors.toSet());
        Map<String, String> selectors = new HashMap<>();
        selectors.put(DEFAULT_KEY, Folders.DEFAULT);
        folders.findByIds(scopeId, targeted).forEach(target -> selectors.put(target.id().toString(),
            target.selector()));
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
        List<UUID> memberIds = members.stream().map(SchemaVersionField::id).toList();
        Map<UUID, FieldDefinition> definitions = schemas.definitions(scopeId, members.stream()
            .map(SchemaVersionField::fieldDefinitionId).toList()).stream()
            .collect(Collectors.toMap(FieldDefinition::id, defined -> defined));
        Map<UUID, List<ChoiceValue>> choices = new LinkedHashMap<>();
        schemas.choices(scopeId, memberIds).forEach(choice -> choices
            .computeIfAbsent(choice.schemaVersionFieldId(), key -> new ArrayList<>()).add(choice.value()));
        Map<UUID, List<String>> targets = new LinkedHashMap<>();
        schemas.targets(scopeId, memberIds).forEach(target -> targets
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

    /** The folder, by its selector after the declaration, and the version that laid down {@code defined}. */
    private static Optional<DocumentsException.FixedBy> fixedBy(FieldDefinition defined,
                                                                 Map<UUID, String> selectorOf) {
        return Optional.ofNullable(selectorOf.get(defined.folderId()))
            .map(folder -> new DocumentsException.FixedBy(folder, defined.createdIn()));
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
