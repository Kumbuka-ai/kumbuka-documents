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

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The steps of the run of an export job (REA-0001 S13), which the run in the
 * background takes one by one, each read or change of the store a transaction
 * of its own that the caller opens, and none of them across a request to the
 * attachment store, and none across the writing of a file but the one a unit
 * is written into while it is read (see below). No call of a person reaches this
 * class: it is no gate, and it checks no permission, since the run carries no
 * identity; the start that laid the job down checked it.
 *
 * <p><strong>The tenant.</strong> Every step that reads or writes a table
 * takes the tenant of the job and fails loudly, before any statement, where
 * the tenant bound on the thread is another ({@link #requireBound}): the run
 * binds the tenant of the job itself. Where nothing is bound, the thread
 * answers the tenant the deployment is configured for, so the check refuses a
 * step on a thread bound to, or falling back to, another tenant than the
 * job's. Every statement binds the scope of the job besides, which comes from
 * the row of the job, but the reads of the job by its identity
 * ({@link #job}), which learn the scope from that row; the tenant
 * is bound by the ORM and by the tenant policies.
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
 * document is read, and its sections after it in pages of at most
 * {@value #SECTION_PAGE} in the order of the outline, the tags and the machine
 * fields of each page read with it: a call that changes the document waits
 * until the unit is read, so that the unit is consistent in itself. The
 * pieces of the unit are handed to an {@link ExportUnitWriter} as they are
 * read -- the head, then each section -- and the sections of a page are
 * detached from the persistence context once read, so that no more than one
 * page of sections is held at a time, whatever the length of the document.
 * The tags are read cut at {@value #TAG_MAXIMUM} + 1 rows, never more: those
 * of the document with one statement, those of a page of sections with one,
 * and, where that one answers more than {@value #TAG_MAXIMUM}, section by
 * section, so that at most {@value #TAG_MAXIMUM} + 1 tags of the document
 * and, beside them, at most {@value #TAG_MAXIMUM} + 1 of a page or of one
 * section are held at a time; a document or a section that carries more
 * ends its unit as {@link UnitOutcome#OVERSIZE}. The tags are put in the order
 * of their bytes by {@link ExportUnit}, not by the statement, whose collation
 * is not that order. The schema version and the values of the declared fields
 * of the document are read with the head, by the statements a read of the
 * document makes ({@link FieldValues#shown(Document)}), and the values of the
 * sections of a page with the page, by the statements of a page of the
 * outline ({@link FieldValues#shown(Document, List)}).
 * The writer of the run writes them into the local temporary file of the open
 * part of the archive, within the transaction of the unit; it sends nothing
 * to the store there. The export as a whole is no snapshot:
 * a document laid down, changed or deleted while the run goes on is in the
 * archive or not, and as it stood, by the moment the run reads its page and
 * its unit.
 */
@ApplicationScoped
public class ExportRun {

    /** The most sections one page of a unit reads. */
    public static final int SECTION_PAGE = 50;

    /**
     * The most tags of one document or one section an export writes: one that
     * carries more ends its unit as {@link UnitOutcome#OVERSIZE}.
     */
    public static final int TAG_MAXIMUM = 10_000;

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
    private final FieldValues values;
    private final TenantContext tenants;

    public ExportRun(ExportJobRepository jobs, DocumentRepository documents, SectionRepository sections,
                     TagAttachmentRepository tags, MachineFieldRepository machineFields,
                     AttachmentRepository objects, FieldValues values, TenantContext tenants) {
        this.jobs = jobs;
        this.documents = documents;
        this.sections = sections;
        this.tags = tags;
        this.machineFields = machineFields;
        this.objects = objects;
        this.values = values;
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
     * Reads the unit of the document of {@code head} in the scope of
     * {@code job} as the class says, its address beginning with
     * {@code prefix}, {@code <scheme>://<scope>/}, and hands its pieces to
     * {@code writer} as they are read; answers whether it wrote the unit,
     * found the document gone, found the document or one of its sections
     * carrying more than {@value #TAG_MAXIMUM} tags, or the writer stopped it,
     * before its end or at its end, where the closing bytes passed the bound.
     * The caller runs it in one transaction.
     */
    public UnitOutcome unit(UUID tenant, ExportJobView job, ExportHead head, String prefix, ExportUnitWriter writer)
            throws IOException {
        requireBound(tenant);
        UUID scopeId = job.scopeId();
        Optional<Document> shared = documents.shareById(scopeId, head.id());
        if (shared.isEmpty()) {
            return UnitOutcome.GONE;
        }
        Document document = shared.get();
        String address = ExportUnit.address(prefix, document);
        List<String> documentTags = tags.ofDocumentUpTo(scopeId, document.id(), TAG_MAXIMUM + 1);
        if (documentTags.size() > TAG_MAXIMUM) {
            return UnitOutcome.OVERSIZE;
        }
        if (!writer.begin(address, ExportUnit.entry(document), ExportUnit.head(prefix, document, documentTags,
                machineFields.ofDocumentIn(scopeId, document.id()), values.shown(document)))) {
            return UnitOutcome.STOPPED;
        }
        long after = 0;
        boolean more = true;
        while (more) {
            if (!writer.proceed()) {
                return UnitOutcome.STOPPED;
            }
            List<Section> page = sections.pageOfDocument(scopeId, document.id(), after, SECTION_PAGE);
            List<UUID> ids = page.stream().map(Section::id).toList();
            List<MachineField> fields = machineFields.ofSectionsIn(scopeId, ids);
            Map<UUID, Map<String, Object>> valued = values.shown(document, ids);
            Optional<UnitOutcome> stopped = sectionsWritten(scopeId, address, page, fields, valued, writer);
            if (stopped.isPresent()) {
                return stopped.get();
            }
            more = page.size() == SECTION_PAGE;
            after = page.isEmpty() ? after : page.get(page.size() - 1).ordinal();
        }
        return writer.end() ? UnitOutcome.WRITTEN : UnitOutcome.STOPPED;
    }

    /**
     * Writes the sections of {@code page} into {@code writer}, their tags read
     * for the page with one statement cut at {@value #TAG_MAXIMUM} + 1 rows;
     * where it answers more than {@value #TAG_MAXIMUM}, they are dropped and
     * read section by section, each cut so, {@code writer} asked before every
     * section whether the unit may go on, so that the tags of no more than one
     * section are held at a time. Answers what stopped the unit, and nothing
     * where every section was written.
     */
    private Optional<UnitOutcome> sectionsWritten(UUID scopeId, String address, List<Section> page,
                                                  List<MachineField> fields, Map<UUID, Map<String, Object>> valued,
                                                  ExportUnitWriter writer)
            throws IOException {
        if (page.isEmpty()) {
            return Optional.empty();
        }
        Optional<Map<UUID, List<String>>> attached = pageTags(scopeId, page);
        if (attached.isPresent()) {
            for (Section section : page) {
                if (!writer.section(ExportUnit.section(address, section, attached.get(), fields,
                        valued.getOrDefault(section.id(), Map.of())))) {
                    return Optional.of(UnitOutcome.STOPPED);
                }
            }
            return Optional.empty();
        }
        for (Section section : page) {
            if (!writer.proceed()) {
                return Optional.of(UnitOutcome.STOPPED);
            }
            List<String> sectionTags = tags.ofSectionUpTo(scopeId, section.id(), TAG_MAXIMUM + 1);
            if (sectionTags.size() > TAG_MAXIMUM) {
                return Optional.of(UnitOutcome.OVERSIZE);
            }
            if (!writer.section(ExportUnit.section(address, section, Map.of(section.id(), sectionTags), fields,
                    valued.getOrDefault(section.id(), Map.of())))) {
                return Optional.of(UnitOutcome.STOPPED);
            }
        }
        return Optional.empty();
    }

    /**
     * The tags of the sections of {@code page}, by section, read with one
     * statement cut at {@value #TAG_MAXIMUM} + 1 rows; nothing where it
     * answers more than {@value #TAG_MAXIMUM}, which are then dropped.
     */
    private Optional<Map<UUID, List<String>>> pageTags(UUID scopeId, List<Section> page) {
        Map<UUID, List<String>> attached = tags.ofSectionsUpTo(scopeId, page.stream().map(Section::id).toList(),
            TAG_MAXIMUM + 1);
        return attached.values().stream().mapToInt(List::size).sum() <= TAG_MAXIMUM ? Optional.of(attached)
            : Optional.empty();
    }

    /** What became of a unit. */
    public enum UnitOutcome {
        /** The unit was written in full. */
        WRITTEN,
        /** The document no longer stands; nothing was written. */
        GONE,
        /** The writer stopped the unit: before its end, or at its end where its closing bytes passed the bound. */
        STOPPED,
        /** The document or one of its sections carries more than {@value ExportRun#TAG_MAXIMUM} tags. */
        OVERSIZE
    }

    /**
     * Lays down the bucket of the scope of {@code job} where it is absent, its
     * requests cut off together once {@code within} has passed; whether the
     * bucket stands, false where they were cut off or none was sent.
     */
    public boolean bucket(ExportJobView job, Duration within) {
        return objects.createBucket(AttachmentLocation.bucket(job.scopeId()), within)
            == AttachmentRepository.Bounded.WRITTEN;
    }

    /**
     * Writes the file {@code file} as the object {@code name} of the archive
     * of {@code job}, where no object stands there, with {@code sha256}, its
     * SHA-256 in hexadecimal, as its S3 checksum, which the store checks it
     * against, the whole request cut off once {@code within} has passed;
     * answers whether it wrote it, found an object standing there, or was cut
     * off, which leaves open whether the store wrote it.
     */
    public Stored put(ExportJobView job, String name, Path file, String sha256, String contentType,
                      Duration within) {
        return switch (objects.put(AttachmentLocation.export(job.scopeId(), job.id(), name), file,
                Base64.getEncoder().encodeToString(HexFormat.of().parseHex(sha256)), contentType, within)) {
            case WRITTEN -> Stored.WRITTEN;
            case STANDING -> Stored.STANDING;
            case OVERDUE -> Stored.OVERDUE;
        };
    }

    /** What became of the request that writes an object of the archive. */
    public enum Stored {
        /** The store wrote the object. */
        WRITTEN,
        /** An object stood at its key already. */
        STANDING,
        /** The request was cut off at its bound: whether the store wrote the object is open. */
        OVERDUE
    }

    /**
     * Deletes the object {@code name} of the archive of {@code job}, the whole
     * request cut off once {@code within} has passed, which fails it.
     */
    public void delete(ExportJobView job, String name, Duration within) {
        objects.delete(AttachmentLocation.export(job.scopeId(), job.id(), name), within);
    }

    /**
     * Fails loudly, before any statement, where the tenant bound on the
     * thread is not {@code tenant}, the tenant of the job: the run binds it
     * itself before every step.
     */
    private void requireBound(UUID tenant) {
        if (!tenants.current().equals(tenant)) {
            throw new IllegalStateException("the tenant of the export job is not the tenant bound on the thread; the "
                + "run binds it before every step");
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
