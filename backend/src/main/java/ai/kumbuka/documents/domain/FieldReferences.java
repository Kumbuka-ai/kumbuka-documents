/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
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
import jakarta.enterprise.context.ApplicationScoped;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The edges of the declared fields of type {@code ref} (the concept of
 * sections, declarations and edges, section 5): every element of a value of
 * such a field is an edge of origin {@code field} that names the field
 * definition of its field, laid down by the write that lays the value down
 * ({@link #replace}), and checked before anything is written
 * ({@link #checked}). {@link FieldValues} calls it from {@code create},
 * {@code edit}, {@code write} and {@code raise}, within their transactions,
 * after the type check; it checks no permission and is no gate.
 *
 * <p><strong>The check</strong> of each element, in this order, the first
 * breach in the order of the elements deciding the call, refused with the
 * path of that element under {@code offenders} and never its value:
 * <ol>
 *   <li>(a) an address of this service in another scope than the owner's is
 *       {@code REFERENCE_UNRESOLVED}, decided from the address alone: the
 *       other scope is never read, so the answer says nothing about what
 *       stands there or whether the caller sees it;</li>
 *   <li>(b) an address of another service is admitted only where the field
 *       binds no target to this service -- no target folder and no resolution
 *       obligation in the schema version of the owner, neither a pairing nor
 *       {@code acyclic} in the field definition, {@code acyclic} counting
 *       from the version the definition records it for --, else
 *       {@code REFERENCE_UNRESOLVED}; admitted, it is stored
 *       {@code cross-service-unchecked} and never resolved, and (c) to (e) do
 *       not concern it;</li>
 *   <li>(c) where the schema version of the owner names target folders for
 *       the field, the folder of the target must be one of them, compared by
 *       the identity of the folder rows with the selectors they carry at the
 *       read; the folder of the current address where a redirect at the
 *       address leads to an object; else {@code REFERENCE_UNRESOLVED};</li>
 *   <li>(d) an address that names the owner itself, directly or through one
 *       redirect, is {@code RELATION_CYCLE}, at every field of type
 *       {@code ref}, {@code acyclic} or not: a document is not its section,
 *       a section neither its document nor another section of it; for a
 *       document a create lays down, its own new address is the owner;</li>
 *   <li>(e) where the schema version of the owner carries the resolution
 *       obligation for the field, a live object -- a live document, or a live
 *       section of a live document -- must stand at the address, or at the
 *       current address of its redirect, one hop; else
 *       {@code REFERENCE_UNRESOLVED}. Without it, a target where none stands
 *       is admitted.</li>
 * </ol>
 * The state an edge is stored in is computed as for an edge of the prose:
 * {@code resolved} where a live object stands at the address now,
 * {@code unresolved} where none does.
 *
 * <p><strong>The reads.</strong> The check reads only objects of the scope of
 * the owner, every statement bound to that scope and, by the ORM and the
 * tenant policy, to the tenant, with at most eight statements per call,
 * whatever the number of elements, never one per element, and none where
 * there is no element: what stands at the addresses
 * ({@link DocumentRepository#occupancy}, at most two), the redirects of those
 * where none does ({@link DocumentRepository#redirects}, at most one), what
 * stands at their current addresses (at most two), and the folders of the
 * targets by their selectors ({@link FolderRepository#keys}, at most one),
 * each only where an element needs it; the target folders of the version are
 * read once ({@link SchemaRepository#targetsOf}), and its number once where
 * a field records the version from which {@code acyclic} holds
 * ({@link SchemaRepository#version}). Which of these run depends
 * on what the elements name, not on how many they are.
 * The cycle check of a field with {@code acyclic} beyond the self-reference
 * is no part of this step.
 */
@ApplicationScoped
public class FieldReferences {

    /** The name of the type whose values are edges. */
    static final String REF = "ref";

    private final SchemaRepository schemas;
    private final DocumentRepository documents;
    private final FolderRepository folders;
    private final EdgeRepository edges;
    private final AddressForm addresses;

    public FieldReferences(SchemaRepository schemas, DocumentRepository documents, FolderRepository folders,
                           EdgeRepository edges, AddressForm addresses) {
        this.schemas = schemas;
        this.documents = documents;
        this.folders = folders;
        this.edges = edges;
        this.addresses = addresses;
    }

    /**
     * The owner of the values a call checks: the slug and the identity of its
     * scope, and its path in the scope, which a document a create lays down
     * holds before it stands.
     *
     * @param scope   the slug of the scope
     * @param scopeId its technical identity
     * @param path    the path of the document or the section in the scope
     */
    public record Owner(String scope, UUID scopeId, DocumentPath path) {

        /** The section {@code slug} of this owner, a document. */
        Owner section(String slug) {
            return new Owner(scope, scopeId, new DocumentPath(path.folder(), path.slug(), Optional.of(slug)));
        }
    }

    /**
     * What a schema version declares of a field of type {@code ref} and its
     * definition fixes, which its elements are checked against.
     *
     * @param paired      whether the definition pairs the field with an inverse
     * @param acyclic     whether {@code acyclic} binds the owner: the definition records the schema version from
     *                    which it holds, and the version the owner is checked against is that one or a later one;
     *                    under an earlier version the field is not acyclic
     * @param obligation  whether the version carries the resolution obligation for the field
     * @param targets     the folder rows the version names as target folders of the field
     * @param intoDefault whether the version names {@code default} as a target folder of the field
     */
    record Rule(boolean paired, boolean acyclic, boolean obligation, Set<UUID> targets, boolean intoDefault) {

        /** Whether the version restricts the targets of the field to folders. */
        boolean restricted() {
            return !targets.isEmpty() || intoDefault;
        }

        /** Whether a target of the field must lie in this service: (b). */
        boolean withinService() {
            return paired || acyclic || obligation || restricted();
        }
    }

    /**
     * One element the check reads: the path a refusal names, the owner that
     * carries it, its field definition, and the address as stored.
     */
    record Element(String path, DocumentPath owner, UUID definition, String address) {
    }

    /**
     * An element the check admitted: its address in parts and the state its
     * edge is stored in.
     */
    record Target(ProseReference reference, String state) {
    }

    /**
     * The rules of the fields of type {@code ref} of the schema version
     * {@code versionId}, by field definition, from its memberships and their
     * definitions, read before; its target folders with one statement, none
     * where the version declares no field of type {@code ref}; and the number
     * of the version with one statement more, only where a definition of a
     * field of type {@code ref} records the version from which
     * {@code acyclic} holds: {@code acyclic} binds where the number of the
     * version is that one or greater ({@link FieldDefinition#acyclicFrom()}).
     */
    Map<UUID, Rule> rules(UUID scopeId, UUID versionId, List<SchemaVersionField> memberships,
                          Map<UUID, FieldDefinition> definitions) {
        List<SchemaVersionField> referencing = memberships.stream()
            .filter(member -> REF.equals(defined(definitions, member).type())).toList();
        if (referencing.isEmpty()) {
            return Map.of();
        }
        Map<UUID, Set<UUID>> targets = new HashMap<>();
        Set<UUID> intoDefault = new HashSet<>();
        for (SchemaTargetFolder target : schemas.targetsOf(scopeId, versionId)) {
            target.folderId().ifPresentOrElse(folder -> targets.computeIfAbsent(target.schemaVersionFieldId(),
                key -> new HashSet<>()).add(folder), () -> intoDefault.add(target.schemaVersionFieldId()));
        }
        boolean versioned = referencing.stream().anyMatch(member -> defined(definitions, member).acyclicFrom()
            .isPresent());
        long number = versioned ? schemas.version(scopeId, versionId).map(SchemaVersion::number)
            .orElseThrow(() -> new IllegalStateException("the schema version an owner carries stands")) : 0L;
        Map<UUID, Rule> rules = new HashMap<>();
        for (SchemaVersionField member : referencing) {
            FieldDefinition definition = defined(definitions, member);
            boolean acyclic = definition.acyclicFrom().filter(from -> number >= from).isPresent();
            rules.put(definition.id(), new Rule(definition.inverse().isPresent(), acyclic,
                member.resolutionObligation(), Set.copyOf(targets.getOrDefault(member.id(), Set.of())),
                intoDefault.contains(member.id())));
        }
        return rules;
    }

    /** The definition of {@code member} among {@code definitions}, which hold it. */
    private static FieldDefinition defined(Map<UUID, FieldDefinition> definitions, SchemaVersionField member) {
        return Objects.requireNonNull(definitions.get(member.fieldDefinitionId()),
            "the field definition a membership names");
    }

    /**
     * The check of {@code elements}, values of fields of type {@code ref} of
     * owners in the scope {@code scope}, against {@code rules}, as the class
     * describes it: the target of each element in the order of
     * {@code elements}, or the refusal of the first breach. Reads nothing
     * where there is no element.
     *
     * @throws DocumentsException {@code REFERENCE_UNRESOLVED} or {@code RELATION_CYCLE} naming the path of the
     *                            first element in breach
     */
    List<Target> checked(String scope, UUID scopeId, Map<UUID, Rule> rules, List<Element> elements) {
        if (elements.isEmpty()) {
            return List.of();
        }
        List<ProseReference> read = elements.stream().map(element -> addresses.read(element.address())
            .orElseThrow(() -> new IllegalStateException("a value of a field of type ref the type check admitted "
                + "is an address in its form"))).toList();
        Set<DocumentPath> own = new LinkedHashSet<>();
        read.forEach(reference -> reference.within(scope).ifPresent(own::add));
        Map<DocumentPath, Occupancy> held = documents.occupancy(scopeId, own);
        Set<String> candidates = new LinkedHashSet<>();
        own.forEach(path -> candidates.addAll(Moved.candidates(path, Optional.ofNullable(held.get(path)))));
        Map<String, String> redirects = documents.redirects(scopeId, candidates);
        Map<DocumentPath, DocumentPath> moved = new HashMap<>();
        own.forEach(path -> Moved.current(path, Optional.ofNullable(held.get(path)), redirects)
            .ifPresent(current -> moved.put(path, current)));
        Map<DocumentPath, Occupancy> there = documents.occupancy(scopeId, new LinkedHashSet<>(moved.values()));
        Set<String> selectors = new HashSet<>();
        for (int at = 0; at < elements.size(); at++) {
            Rule rule = rule(rules, elements.get(at));
            read.get(at).within(scope).filter(path -> rule.restricted())
                .map(path -> located(path, held, moved, there).folder())
                .filter(folder -> !Folders.DEFAULT.equals(folder)).ifPresent(selectors::add);
        }
        Map<String, UUID> folderIds = new HashMap<>();
        folders.keys(scopeId, selectors).forEach(key -> folderIds.put(key.selector(), key.id()));
        Stood stood = new Stood(held, moved, there, folderIds);
        List<Target> targets = new ArrayList<>();
        for (int at = 0; at < elements.size(); at++) {
            targets.add(target(scope, rule(rules, elements.get(at)), elements.get(at), read.get(at), stood));
        }
        return targets;
    }

    /**
     * What the check read of the scope, once for every element: what stands
     * at the addresses, the current address of each redirect found, what
     * stands there, and the identities of the folders by their selectors.
     */
    private record Stood(Map<DocumentPath, Occupancy> held, Map<DocumentPath, DocumentPath> moved,
                         Map<DocumentPath, Occupancy> there, Map<String, UUID> folderIds) {
    }

    /** The target of one element, or the refusal of its breach, by (a) to (e) of the class. */
    private static Target target(String scope, Rule rule, Element element, ProseReference reference, Stood stood) {
        Map<DocumentPath, Occupancy> held = stood.held();
        Map<DocumentPath, DocumentPath> moved = stood.moved();
        Map<DocumentPath, Occupancy> there = stood.there();
        if (reference.path().isEmpty()) {
            if (rule.withinService()) {
                throw unresolved(element);
            }
            return new Target(reference, Edge.CROSS_SERVICE_UNCHECKED);
        }
        DocumentPath path = reference.within(scope).orElseThrow(() -> unresolved(element));
        DocumentPath located = located(path, held, moved, there);
        if (rule.restricted() && !admitted(rule, located.folder(), stood.folderIds())) {
            throw unresolved(element);
        }
        Optional<DocumentPath> current = Optional.ofNullable(moved.get(path));
        if (path.equals(element.owner()) || current.filter(element.owner()::equals).isPresent()) {
            throw DocumentsException.offenders(DocumentsException.Reason.RELATION_CYCLE, List.of(element.path()));
        }
        Occupancy at = held.get(path);
        boolean live = at == Occupancy.LIVE || (!standing(at) && current.map(there::get).orElse(null)
            == Occupancy.LIVE);
        if (rule.obligation() && !live) {
            throw unresolved(element);
        }
        return new Target(reference, at == Occupancy.LIVE ? Edge.RESOLVED : Edge.UNRESOLVED);
    }

    /**
     * Where {@code path} leads: the current address of its redirect where no
     * object stands at it and the redirect leads to one, live or in the
     * trash; else the path itself.
     */
    private static DocumentPath located(DocumentPath path, Map<DocumentPath, Occupancy> held,
                                        Map<DocumentPath, DocumentPath> moved, Map<DocumentPath, Occupancy> there) {
        DocumentPath current = moved.get(path);
        if (standing(held.get(path)) || current == null || !standing(there.get(current))) {
            return path;
        }
        return current;
    }

    /** Whether an object stands where {@code held} was read: a document or a section, live or in the trash. */
    private static boolean standing(@Nullable Occupancy held) {
        return held == Occupancy.LIVE || held == Occupancy.TRASHED;
    }

    /** Whether {@code folder}, by the identity of its row now, is a target folder of {@code rule}. */
    private static boolean admitted(Rule rule, String folder, Map<String, UUID> folderIds) {
        if (Folders.DEFAULT.equals(folder)) {
            return rule.intoDefault();
        }
        UUID id = folderIds.get(folder);
        return id != null && rule.targets().contains(id);
    }

    private static Rule rule(Map<UUID, Rule> rules, Element element) {
        Rule rule = rules.get(element.definition());
        if (rule == null) {
            throw new IllegalStateException("an element of a field of type ref has the rule of its field");
        }
        return rule;
    }

    private static DocumentsException unresolved(Element element) {
        return DocumentsException.offenders(DocumentsException.Reason.REFERENCE_UNRESOLVED, List.of(element.path()));
    }

    /**
     * Replaces the edges of the fields {@code definitions} of {@code document},
     * or of its section {@code section}, by one edge per target of
     * {@code targets}, its field definition named, stored at {@code now}: the
     * edges of each field the write laid down anew or removed, a field
     * removed or written as the empty list keeping none. The edges of the
     * prose and of every other field stay. Nothing is read or written where
     * {@code definitions} is empty.
     */
    void replace(Document document, Optional<Section> section, Collection<UUID> definitions,
                 Map<UUID, List<Target>> targets, Instant now) {
        if (definitions.isEmpty()) {
            return;
        }
        List<Edge> laid = new ArrayList<>();
        for (UUID definition : definitions) {
            for (Target target : targets.getOrDefault(definition, List.of())) {
                laid.add(section.map(owner -> new Edge(owner, definition, target.reference(), target.state(), now))
                    .orElseGet(() -> new Edge(document, definition, target.reference(), target.state(), now)));
            }
        }
        edges.replaceFields(document.scopeId(), section.isPresent() ? Optional.empty() : Optional.of(document.id()),
            section.map(Section::id), definitions, laid);
    }
}
