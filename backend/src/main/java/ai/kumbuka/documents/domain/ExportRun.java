/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.AttachmentRepository;
import ai.kumbuka.documents.repository.DocumentRepository;
import ai.kumbuka.documents.repository.ExportJobRepository;
import ai.kumbuka.documents.repository.FilterClause;
import ai.kumbuka.documents.repository.MachineFieldRepository;
import ai.kumbuka.documents.repository.SectionRepository;
import ai.kumbuka.documents.repository.TagAttachmentRepository;
import ai.kumbuka.documents.tenancy.TenantContext;
import jakarta.enterprise.context.ApplicationScoped;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The steps of the run of an export job (REA-0001 S13), which the run in the
 * background takes one by one, each read or change of the store a transaction
 * of its own that the caller opens, and none of them across a request to the
 * attachment store or the writing of a file. No call of a person reaches this
 * class: it is no gate, and it checks no permission, since the run carries no
 * identity; the start that laid the job down checked it.
 *
 * <p><strong>The tenant.</strong> Every step that reads or writes a table
 * takes the tenant of the job and fails loudly, before any statement, where
 * the tenant bound on the thread is another ({@link #requireBound}): the run
 * binds the tenant of the job itself, and a step called without that binding
 * reads nothing. Every statement binds the scope of the job besides, which
 * comes from the row of the job; the tenant is bound by the ORM and by the
 * tenant policies.
 *
 * <p><strong>The changes of the job</strong> are conditional on the state
 * they expect ({@link ExportJobRepository#begin}, {@link
 * ExportJobRepository#finish}, {@link ExportJobRepository#fail}) and answer
 * whether they found it so; a change that finds the job in another state
 * changes nothing.
 *
 * <p><strong>The selection.</strong> The documents of the scope that the
 * filter of the job takes, read by the filter of query for the target
 * {@code document} over every folder, by keyset in pages of at most
 * {@value #PAGE_SIZE} heads; without a filter every live document of every folder.
 * A document in the trash is selected only where the filter names
 * {@code existence}, the rule of query ({@link DocumentRepository#page}).
 *
 * <p><strong>A unit</strong> is read in one transaction, the document under a
 * shared lock ({@link DocumentRepository#shareById}), as the full text of a
 * document is read, and its sections, its tags and its machine fields after
 * it: a call that changes the document waits until the unit is read, so that
 * the unit is consistent in itself. The export as a whole is no snapshot:
 * a document laid down, changed or deleted while the run goes on is in the
 * archive or not, and as it stood, by the moment the run reads its page and
 * its unit.
 */
@ApplicationScoped
public class ExportRun {

    /** The most heads of documents one page of the selection reads. */
    public static final int PAGE_SIZE = 50;

    /** The media type a part of the archive is stored under. */
    public static final String ZIP = "application/zip";

    /** The media type the manifest is stored under. */
    public static final String JSON = "application/json";

    private final ExportJobRepository jobs;
    private final DocumentRepository documents;
    private final SectionRepository sections;
    private final TagAttachmentRepository tags;
    private final MachineFieldRepository machineFields;
    private final AttachmentRepository objects;
    private final TenantContext tenants;

    public ExportRun(ExportJobRepository jobs, DocumentRepository documents, SectionRepository sections,
                     TagAttachmentRepository tags, MachineFieldRepository machineFields,
                     AttachmentRepository objects, TenantContext tenants) {
        this.jobs = jobs;
        this.documents = documents;
        this.sections = sections;
        this.tags = tags;
        this.machineFields = machineFields;
        this.objects = objects;
        this.tenants = tenants;
    }

    /** The job {@code id} of the tenant {@code tenant}, as it stands; empty where the tenant has none. */
    public Optional<ExportJobView> job(UUID tenant, UUID id) {
        requireBound(tenant);
        return jobs.find(id).map(ExportJobView::of);
    }

    /** Moves {@code job} from {@code queued} to {@code running} at {@code now}; whether it found it waiting. */
    public boolean begin(UUID tenant, ExportJobView job, Instant now) {
        requireBound(tenant);
        return jobs.begin(job.scopeId(), job.id(), now);
    }

    /**
     * Moves {@code job} from {@code running} to {@code done} at {@code now},
     * with {@code archiveDigest}, the SHA-256 of its manifest; whether it
     * found it running.
     */
    public boolean finish(UUID tenant, ExportJobView job, String archiveDigest, Instant now) {
        requireBound(tenant);
        return jobs.finish(job.scopeId(), job.id(), archiveDigest, now);
    }

    /**
     * Moves {@code job} from {@code from} to {@code failed} at {@code now},
     * with {@code failure}; whether it found it in {@code from}.
     */
    public boolean fail(UUID tenant, ExportJobView job, String from, ExportFailure failure, Instant now) {
        requireBound(tenant);
        return jobs.fail(job.scopeId(), job.id(), from, failure.name(), now);
    }

    /**
     * Whether the filter of {@code job} takes documents in the trash: it names
     * {@code existence}, the rule of query; false without a filter.
     */
    public boolean trashIncluded(ExportJobView job) {
        return clause(job).namesExistence();
    }

    /**
     * The next page of the selection of {@code job} after {@code after}, the
     * head the page before ended with; the first page where it is empty. At
     * most {@value #PAGE_SIZE} heads, by the slug, then the folder, ascending; an
     * empty page ends the selection.
     */
    public List<ExportHead> page(UUID tenant, ExportJobView job, Optional<ExportHead> after) {
        requireBound(tenant);
        FilterClause clause = clause(job);
        String fingerprint = job.filter().map(text -> parsed(text).fingerprint()).orElse(PageCursor.UNFILTERED);
        Optional<PageCursor> cursor = after.map(head -> new PageCursor(tenant, job.scopeId().toString(),
            Folders.EVERY, QueryModel.Target.DOCUMENT.value(), SortKey.SLUG, false, fingerprint, head.createdAt(),
            head.folder(), head.slug()));
        return documents.page(job.scopeId(), Optional.empty(), new PageRequest(PAGE_SIZE, SortKey.SLUG, false, cursor),
                clause).stream().limit(PAGE_SIZE)
            .map(document -> new ExportHead(document.id(), document.folder(), document.slug(),
                document.createdAt()))
            .toList();
    }

    /**
     * The unit of the document of {@code head} in the scope of {@code job},
     * read as the class says, the address beginning with {@code prefix},
     * {@code <scheme>://<scope>/}; empty where the document no longer stands.
     * The caller runs it in one transaction.
     */
    public Optional<ExportUnit> unit(UUID tenant, ExportJobView job, ExportHead head, String prefix) {
        requireBound(tenant);
        Optional<Document> shared = documents.shareById(job.scopeId(), head.id());
        if (shared.isEmpty()) {
            return Optional.empty();
        }
        Document document = shared.get();
        List<Section> outline = sections.ofDocument(job.scopeId(), document.id());
        List<UUID> sectionIds = outline.stream().map(Section::id).toList();
        Map<UUID, List<String>> attached = new HashMap<>(tags.ofDocuments(job.scopeId(), List.of(document.id())));
        if (!sectionIds.isEmpty()) {
            attached.putAll(tags.ofSections(job.scopeId(), sectionIds));
        }
        List<MachineField> fields = new ArrayList<>(machineFields.ofUnit(job.scopeId(), document.id(), sectionIds));
        return Optional.of(ExportUnit.of(prefix, document, outline, attached, fields));
    }

    /** Lays down the bucket of the scope of {@code job} where it is absent. */
    public void bucket(ExportJobView job) {
        objects.createBucket(AttachmentLocation.bucket(job.scopeId()));
    }

    /**
     * Writes the file {@code file} as the object {@code name} of the archive
     * of {@code job}, where no object stands there, with {@code sha256}, its
     * SHA-256 in hexadecimal, as its S3 checksum, which the store checks it
     * against; whether it wrote it.
     */
    public boolean put(ExportJobView job, String name, Path file, String sha256, String contentType) {
        return objects.put(AttachmentLocation.export(job.scopeId(), job.id(), name), file,
            Base64.getEncoder().encodeToString(HexFormat.of().parseHex(sha256)), contentType, Map.of());
    }

    /** Deletes the object {@code name} of the archive of {@code job}. */
    public void delete(ExportJobView job, String name) {
        objects.delete(AttachmentLocation.export(job.scopeId(), job.id(), name));
    }

    /**
     * Fails loudly, before any statement, where the tenant bound on the
     * thread is not {@code tenant}, the tenant of the job: the run binds it
     * itself, and a step without that binding reads nothing.
     */
    private void requireBound(UUID tenant) {
        if (!tenants.current().equals(tenant)) {
            throw new IllegalStateException("the tenant of the export job is not the tenant bound on the thread; the "
                + "run binds it before every step, and reads nothing without it");
        }
    }

    /** The filter of {@code job} resolved for the target {@code document}; none where it has no filter. */
    private static FilterClause clause(ExportJobView job) {
        FilterClause clause = job.filter().map(text -> FilterClause.of(parsed(text))).orElse(FilterClause.none());
        if (clause.refusal().isPresent()) {
            throw new IllegalStateException("the fields of the filter of an export job no longer resolve as the "
                + "start resolved them");
        }
        return clause;
    }

    /**
     * The filter {@code text} as the parser of query reads it, which the start
     * read and resolved before it laid the job down; a text it no longer reads
     * fails loudly.
     */
    private static Filter parsed(String text) {
        if (!(QueryModel.parse(text) instanceof Filter filter) || filter.refusal().isPresent()) {
            throw new IllegalStateException("the filter of an export job no longer reads as the start read it");
        }
        return filter;
    }
}
