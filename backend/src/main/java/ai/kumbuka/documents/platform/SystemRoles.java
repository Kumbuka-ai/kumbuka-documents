/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.platform;

import ai.kumbuka.documents.domain.DocumentService;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The community edition's mapping from the platform's system roles to this
 * service's permissions: code, not configuration, as kumbuka-memory keeps it.
 *
 * <p>The community edition knows the fixed system roles of the token and
 * nothing else: no role of a tenant's own, no role per scope. A role this
 * mapping names grants its permissions tenant-wide; which scopes a call may
 * address is the other half, read from the platform's read contract
 * ({@link ScopeDirectory}). Every role this mapping does not name grants
 * nothing here -- the roles of the other services and the administration role
 * among them.
 *
 * <p>{@code owner} holds every permission of the platform's registry, so it
 * holds the nineteen this service declares (REA-0001 A2, REA-0002 S14, A3): reading, creating and
 * editing a document, writing, curating and protecting a section, moving a
 * document into the trash, attaching a tag to a document or a section and
 * detaching it, writing the machine-maintained fields of a document or a
 * section ({@code derive}), and the ten of the administration surface,
 * restoring a document, lifting the protection of a section, emptying the
 * trash, uploading an object into the attachment store of a scope,
 * querying the objects of that store no section names and erasing one of
 * them ({@code documents.attachment.erase}, of the class destroy), and
 * starting the export of a scope, listing and reading its export jobs,
 * fetching the objects of the archive of one and deleting it with its archive
 * ({@code documents.scope.export}, of the class export, REA-0001 S13), and
 * creating, withdrawing, restoring and declaring a folder of a scope
 * ({@code documents.folder.create}, {@code documents.folder.withdraw},
 * {@code documents.folder.restore} and {@code documents.folder.declare},
 * REA-0002 S1, S2, S14), the read of a folder being a read under
 * {@code documents.content.read};
 * restore, unprotect, empty, the query of the unreferenced objects, the
 * erasure, the start, the listing, the read, the fetch and the deletion of
 * an export, and the creation, the withdrawal, the restore and the
 * declaration of a folder
 * admit a call only on the reserved path besides, which no role grants
 * (REA-0001 S9), and the upload,
 * a write, admits a delegated call as every write of the content surface
 * does. {@code documents-reader} holds
 * {@code documents.content.read} alone: it reads, lists and reads the
 * catalogue of a scope, and a call beyond reading it
 * attempts in a scope it sees is refused with {@code SCOPE_READ_ONLY}
 * (REA-0001 S9, C8.7) -- the query of the unreferenced objects of the
 * attachment store and an erasure among them, whatever the object, the
 * start of an export and the listing, the read, the fetch and the deletion of
 * export jobs, whatever the job, the creation of a folder, and the
 * withdrawal, the restore and the declaration of a folder that stands, and an
 * upload into it, which decides the lock of the scope first and so answers a
 * locked or archived scope with {@code SCOPE_LOCKED} --,
 * except where the target of the write is absent: the
 * target is resolved before the permission, so an edit, a write or a trash of
 * an absent document, a remove, a curate or a protect of an absent section and
 * a tag attach, a tag detach or a derive of either answer {@code NOT_FOUND}; the
 * vocabulary of the scope is decided before that (a tag attach or a tag
 * detach of a token the scope does not declare answers
 * {@code VALUE_UNDECLARED} to a reader too, and a create in a folder the scope
 * has not declared or has withdrawn {@code SELECTOR_UNDECLARED} or
 * {@code SELECTOR_WITHDRAWN}). The rules of the object -- the
 * lock of the scope, the trash, the archive, the protection and the conflict
 * token -- are decided after the permission.
 * Its name follows the reader roles of the other
 * services ({@code memory-reader}, {@code worklist-reader},
 * {@code dispatch-reader}); the platform's catalogue does not name it yet, and
 * its registration there is a later step. Every further role of documents
 * comes with the catalogue first, then here and in the profile's table
 * together ({@code PermissionConformanceProbe}).
 */
public final class SystemRoles {

    /** The role that reads the documents of a scope and writes none. */
    public static final String READER = "documents-reader";

    private static final Map<String, Set<String>> PERMISSIONS = mapping();

    private SystemRoles() {
    }

    private static Map<String, Set<String>> mapping() {
        Map<String, Set<String>> roles = new LinkedHashMap<>();
        roles.put("owner", Set.of(DocumentService.PERMISSION_READ, DocumentService.PERMISSION_CREATE,
            DocumentService.PERMISSION_EDIT, DocumentService.PERMISSION_SECTION_WRITE,
            DocumentService.PERMISSION_SECTION_CURATE, DocumentService.PERMISSION_SECTION_PROTECT,
            DocumentService.PERMISSION_DOCUMENT_TRASH, DocumentService.PERMISSION_DOCUMENT_RESTORE,
            DocumentService.PERMISSION_SECTION_UNPROTECT, DocumentService.PERMISSION_TRASH_EMPTY,
            DocumentService.PERMISSION_TAG, DocumentService.PERMISSION_DERIVE,
            DocumentService.PERMISSION_ATTACHMENT_UPLOAD, DocumentService.PERMISSION_ATTACHMENT_ERASE,
            DocumentService.PERMISSION_SCOPE_EXPORT, DocumentService.PERMISSION_FOLDER_CREATE,
            DocumentService.PERMISSION_FOLDER_WITHDRAW, DocumentService.PERMISSION_FOLDER_RESTORE,
            DocumentService.PERMISSION_FOLDER_DECLARE));
        roles.put(READER, Set.of(DocumentService.PERMISSION_READ));
        return Map.copyOf(roles);
    }

    /** The roles this mapping grants a permission for. */
    public static Set<String> mapped() {
        return PERMISSIONS.keySet();
    }

    /** The permissions a set of roles grants: the union over the roles this mapping names. */
    public static Set<String> permissionsOf(Collection<String> roles) {
        Set<String> granted = new TreeSet<>();
        roles.forEach(role -> granted.addAll(PERMISSIONS.getOrDefault(role, Set.of())));
        return Set.copyOf(granted);
    }
}
