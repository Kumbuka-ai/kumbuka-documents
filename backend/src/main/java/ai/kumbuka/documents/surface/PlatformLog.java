/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.AttachmentObject;
import ai.kumbuka.documents.domain.AttachmentView;
import ai.kumbuka.documents.domain.DocumentRaised;
import ai.kumbuka.documents.domain.DocumentView;
import ai.kumbuka.documents.domain.ExportFile;
import ai.kumbuka.documents.domain.ExportJobView;
import ai.kumbuka.documents.domain.FolderSchemaView;
import ai.kumbuka.documents.domain.FolderView;
import ai.kumbuka.documents.domain.SectionView;
import ai.kumbuka.documents.platform.ScopeDirectory;
import org.jboss.logging.Logger;
import org.jboss.logging.MDC;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Every log line of {@code surface} and {@code adapter}, and the only logger
 * they hold (C13.1; DEC-0051). A line carries the platform's vocabulary alone
 * (C13.2): every parameter is one of the types below, the code catalogue or a
 * declared verb, none of which a value a caller chose can become; every
 * message is a constant, written in the call that logs it. The request id reaches the line through the MDC and
 * the format, the service through the logger's category; the lines that name
 * the acting subject of a fetch or a deletion of an export job, and the
 * attributable line written once the creation, the withdrawal, the restore
 * or the declaration of a folder has committed ({@link #committed},
 * {@link #declared}), are written
 * without it ({@link Unattributed}).
 */
public final class PlatformLog {

    private static final Logger LOG = Logger.getLogger(PlatformLog.class);

    /** The key of the request id in the logging context, as {@code adapter.rest.RestCall} puts it there. */
    private static final String REQUEST_ID = "request_id";

    private PlatformLog() {
    }

    /** INFO: one line per completed write, with the verb, the object's technical address and the scope's id (C13.3). */
    public static void written(VerbName verb, TechnicalAddress object, ScopeId scope) {
        LOG.infof("write completed: %s %s scope %s", verb, object, scope);
    }

    /**
     * INFO: one line per object of the archive of an export job opened for its
     * fetch, with the call, the job's technical address, the name of the
     * object in the archive, the acting subject and the scope's id (C13.3).
     */
    public static void delivered(VerbName call, TechnicalAddress job, TechnicalAddress object, TechnicalAddress actor,
                                 ScopeId scope) {
        Unattributed context = Unattributed.leave();
        try {
            LOG.infof("delivered: %s %s %s by %s scope %s", call, job, object, actor, scope);
        } finally {
            context.restore();
        }
    }

    /**
     * INFO: the deletion of an export job has checked the job and begins to
     * delete the objects of its archive, with the call, the job's technical
     * address, the acting subject and the scope's id (C13.3).
     */
    public static void deletionBegun(VerbName call, TechnicalAddress job, TechnicalAddress actor, ScopeId scope) {
        Unattributed context = Unattributed.leave();
        try {
            LOG.infof("deletion begun: %s %s by %s scope %s", call, job, actor, scope);
        } finally {
            context.restore();
        }
    }

    /**
     * WARN: the deletion of an export job stopped after it began, the row of
     * the job left standing, with the call, the job's technical address, the
     * acting subject, the scope's id and why it stopped, never with the text
     * of an exception; beside it the one line of an unexpected failure (C8.3)
     * where the call is answered so, every reason but a row not found.
     */
    public static void deletionInterrupted(VerbName call, TechnicalAddress job, TechnicalAddress actor,
                                           ScopeId scope, Status outcome) {
        Unattributed context = Unattributed.leave();
        try {
            LOG.warnf("deletion interrupted: %s %s by %s scope %s: %s", call, job, actor, scope, outcome);
        } finally {
            context.restore();
        }
    }

    /**
     * INFO: a change of the administration surface has committed -- the
     * creation, the withdrawal or the restore of a folder --, with the
     * call, the technical address of the object, the acting subject, the
     * scope's id and the outcome {@code committed} (C13.3); written once the
     * transaction of the change has committed, never for a change that rolled
     * back. Like the lines of a fetch and a deletion it carries no request id
     * a caller sent: the time comes from the format.
     */
    public static void committed(VerbName call, TechnicalAddress object, TechnicalAddress actor, ScopeId scope) {
        Unattributed context = Unattributed.leave();
        try {
            LOG.infof("write committed: %s %s by %s scope %s", call, object, actor, scope);
        } finally {
            context.restore();
        }
    }

    /**
     * INFO: a declaration of a folder has committed and changed it, with the
     * call, the technical address of the folder, the number of its schema
     * version in force, the acting subject, the scope's id and the outcome
     * {@code committed} (C13.3); written once the transaction of the
     * declaration has committed, never for one that rolled back or changed
     * nothing. Never the selector, the title, the purpose, a field name, a
     * description or a choice value.
     */
    public static void declared(VerbName call, TechnicalAddress folder, TechnicalAddress version,
                                TechnicalAddress actor, ScopeId scope) {
        Unattributed context = Unattributed.leave();
        try {
            LOG.infof("write committed: %s %s %s by %s scope %s", call, folder, version, actor, scope);
        } finally {
            context.restore();
        }
    }

    /**
     * INFO: a raise of a document has committed and moved its schema version
     * (REA-0002 S4), with the call, the technical address of the document,
     * the schema version it carried before and the one it carries now, the
     * acting subject, the scope's id and the outcome {@code committed}
     * (C13.3), as {@link #declared} writes the declaration of a folder;
     * written once the transaction of the raise has committed, never for one
     * that rolled back and never for the repetition of an idempotency key.
     * Never a request id a caller sent, a field name, a value or a count.
     */
    public static void raised(VerbName call, TechnicalAddress document, TechnicalAddress before,
                              TechnicalAddress after, TechnicalAddress actor, ScopeId scope) {
        Unattributed context = Unattributed.leave();
        try {
            LOG.infof("write committed: %s %s %s %s by %s scope %s", call, document, before, after, actor, scope);
        } finally {
            context.restore();
        }
    }

    /**
     * INFO: the deletion of an export job deleted the objects of its archive
     * and its row, with the call, the job's technical address, the acting
     * subject and the scope's id (C13.3).
     */
    public static void deleted(VerbName call, TechnicalAddress job, TechnicalAddress actor, ScopeId scope) {
        Unattributed context = Unattributed.leave();
        try {
            LOG.infof("deletion completed: %s %s by %s scope %s", call, job, actor, scope);
        } finally {
            context.restore();
        }
    }

    /**
     * The logging context of a line that names the acting subject of a fetch
     * or a deletion of an export job, of a committed change of a folder
     * ({@link #committed}) or of a committed raise ({@link #raised}), without
     * the request id of the call:
     * that id may be the one a caller sent ({@code Kumbuka-Request-Id}), and a
     * line that holds a person to account carries no value a caller chose, not
     * in its context either. The request id leaves the context for the one
     * line ({@link #leave}) and is put back after it ({@link #restore}), so
     * that every other line of the call carries it as before.
     */
    private static final class Unattributed {

        private final @Nullable Object requestId;

        private Unattributed(@Nullable Object requestId) {
            this.requestId = requestId;
        }

        /** Takes the request id out of the context of the thread, and keeps it. */
        static Unattributed leave() {
            Object requestId = MDC.get(REQUEST_ID);
            MDC.remove(REQUEST_ID);
            return new Unattributed(requestId);
        }

        /** Puts the request id it keeps back into the context, where there was one. */
        void restore() {
            if (requestId != null) {
                MDC.put(REQUEST_ID, requestId);
            }
        }
    }

    /** DEBUG: every refusal, by its code (C13.3). */
    public static void refused(RefusalCode code) {
        LOG.debugf("refused: %s", code);
    }

    /** ERROR: an unexpected failure, with its reference and the class names of its causes (C8.3). */
    static void unexpected(FailureReference reference, FailureCause cause) {
        LOG.errorf("unexpected failure %s: %s", reference, cause);
    }

    /** WARN, on a line of its own before the start fails: the format prints no exception (C13.1). */
    static void startRefused(StartProblem problem) {
        LOG.warnf("start refused: %s", problem);
    }

    /**
     * The technical address of an object (C5.3): its kind and its internal
     * identity, never its scope's name, its folder or its slug, all of which a
     * caller chose (DEC-0051 C7).
     */
    public static final class TechnicalAddress {

        /** The prefix of the technical address of a schema version. */
        private static final String SCHEMA_VERSION = "schema_version/";

        private final String text;

        private TechnicalAddress(String text) {
            this.text = text;
        }

        /** The technical address of a document. */
        public static TechnicalAddress of(DocumentView document) {
            return new TechnicalAddress("document/" + document.id());
        }

        /** The technical address of a section. */
        public static TechnicalAddress of(SectionView section) {
            return new TechnicalAddress("section/" + section.id());
        }

        /**
         * The technical address of an object of the attachment store: its kind
         * and its digest, which the service computed over the bytes.
         */
        public static TechnicalAddress of(AttachmentView attachment) {
            return new TechnicalAddress("attachment/" + attachment.kind().spelled() + "/" + attachment.sha256());
        }

        /** The technical address of an export job: {@code export_job/<id>}. */
        public static TechnicalAddress of(ExportJobView job) {
            return new TechnicalAddress("export_job/" + job.id());
        }

        /**
         * The technical address of an object of the archive of an export job:
         * its name in the archive, {@code manifest.json} or
         * {@code part-<n>.zip}, as the service forms it ({@link ExportFile}),
         * never as a caller sent it; beside the address of its job.
         */
        public static TechnicalAddress of(ExportFile file) {
            return new TechnicalAddress(file.name());
        }

        /**
         * The technical address of the acting subject of a call:
         * {@code subject/<sub>}, the principal of its verified token -- the
         * same principal whose name the service stores raw in
         * {@code export_job.requested_by} for who started an export job --,
         * shown marked by {@code subject/} and cleaned: a character outside
         * printable ASCII, and a blank, stands as {@code _}, so that no subject
         * breaks a line. The cleaning is not reversible: two different
         * subjects that differ only in such characters look alike here, and the
         * line alone does not tell them apart. Never a name, an address or a
         * value of the request.
         */
        public static TechnicalAddress of(Caller actor) {
            StringBuilder subject = new StringBuilder("subject/");
            actor.subject().codePoints().forEach(point -> subject.append(point > ' ' && point < 0x7F
                ? (char) point : '_'));
            return new TechnicalAddress(subject.toString());
        }

        /**
         * The technical address of the schema version in force of a folder,
         * beside the address of the folder: {@code schema_version/<number>},
         * the number the service gave it.
         */
        public static TechnicalAddress of(FolderSchemaView version) {
            return new TechnicalAddress(SCHEMA_VERSION + version.number());
        }

        /**
         * The technical address of the schema version a raised document
         * carried before the raise, beside the address of the document:
         * {@code schema_version/<number>}, the number the service gave it in
         * the folder of the document, or {@code schema_version/none} for a
         * document that carried none.
         */
        public static TechnicalAddress before(DocumentRaised.Transition raise) {
            return new TechnicalAddress(SCHEMA_VERSION + raise.from().map(String::valueOf).orElse("none"));
        }

        /** The technical address of the schema version a raised document carries after the raise. */
        public static TechnicalAddress after(DocumentRaised.Transition raise) {
            return new TechnicalAddress(SCHEMA_VERSION + raise.to());
        }

        /** The technical address of the row of a folder: {@code folder/<id>}, never its selector. */
        public static TechnicalAddress of(FolderView.Stored folder) {
            return new TechnicalAddress("folder/" + folder.id());
        }

        /** The technical address of an object of the attachment store named by its kind and its digest. */
        public static TechnicalAddress of(AttachmentObject attachment) {
            return new TechnicalAddress("attachment/" + attachment.kind() + "/" + attachment.sha256());
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** The technical identity of a resolved scope, never its name (DEC-0051 C7). */
    public static final class ScopeId {

        private final UUID id;

        private ScopeId(UUID id) {
            this.id = id;
        }

        /** The id of a scope the directory resolved. */
        public static ScopeId of(ScopeDirectory.VisibleScope scope) {
            return new ScopeId(scope.id());
        }

        @Override
        public String toString() {
            return id.toString();
        }
    }

    /** The reference of an unexpected failure, minted by {@link UnexpectedFailures} alone. */
    public static final class FailureReference {

        private final UUID reference;

        private FailureReference(UUID reference) {
            this.reference = reference;
        }

        static FailureReference of(UUID minted) {
            return new FailureReference(minted);
        }

        @Override
        public String toString() {
            return reference.toString();
        }
    }

    /** The class names of a failure and its causes, never their messages. */
    public static final class FailureCause {

        private final List<String> chain;

        private FailureCause(List<String> chain) {
            this.chain = List.copyOf(chain);
        }

        static FailureCause of(Throwable failure) {
            List<String> chain = new ArrayList<>();
            for (Throwable cause = failure; cause != null && chain.size() < 8; cause = cause.getCause()) {
                chain.add(cause.getClass().getName());
            }
            return new FailureCause(chain);
        }

        @Override
        public String toString() {
            return String.join(" <- ", chain);
        }
    }

    /** Why the deletion of an export job stopped after it began, the row of the job left standing. */
    public enum Status {
        /** A request to the store failed, or the store answered what it must not. */
        STORE_FAILED,
        /** The time of the deletion of the objects ran out before every object was deleted. */
        DEADLINE_PASSED,
        /** The statement that deletes the row found no such row. */
        ROW_NOT_FOUND,
        /** The statement that deletes the row failed. */
        ROW_FAILED
    }

    /** What a start was refused for, without the value that was wrong. */
    public enum StartProblem {
        /** The client of the console, which the reserved path admits alone, is not set. */
        CONSOLE_CLIENT_NOT_SET,
        /** The audience of the bearer tenant is not set. */
        AUDIENCE_NOT_SET,
        /** The principal claim is another than the token's subject. */
        PRINCIPAL_CLAIM_NOT_SUBJECT,
        /** A code of the catalogue lacks its message or its remedy. */
        REFUSAL_TEXT_MISSING,
        /** A verb is declared incompletely. */
        DECLARATION_INCOMPLETE,
        /** The meta-schema of the folder declarations cannot be read, or names a modifier without a place. */
        META_SCHEMA_UNREADABLE
    }
}
