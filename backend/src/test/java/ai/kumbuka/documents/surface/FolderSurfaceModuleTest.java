/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.CallFacts;
import ai.kumbuka.documents.domain.CommunityTypeCatalogue;
import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.FieldDeclaration;
import ai.kumbuka.documents.domain.FolderDeclaration;
import ai.kumbuka.documents.domain.FolderDeclared;
import ai.kumbuka.documents.domain.FolderDraft;
import ai.kumbuka.documents.domain.FolderSchemaView;
import ai.kumbuka.documents.domain.FolderView;
import ai.kumbuka.documents.domain.SchemaDraft;
import ai.kumbuka.documents.platform.CallFactsSource;
import ai.kumbuka.documents.platform.ScopeDirectory;
import ai.kumbuka.documents.tenancy.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The attributable line of a change of a folder on the administration
 * surface (REA-0002 S1; C13.3), against a mocked domain service, a mocked
 * directory and transactions the test watches: a declaration that laid a row
 * down, a withdrawal and a restore each write exactly one line -- the call,
 * the technical address of the folder, the acting subject, the scope's id and
 * {@code committed} -- and write it only once their transaction has ended; a
 * change refused inside its transaction (the refusal observed as raised from
 * within the work of the transaction), a change whose transaction fails to
 * commit, and a repeated declaration write none.
 */
class FolderSurfaceModuleTest {

    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final UUID FOLDER_ID = UUID.fromString("00000000-0000-4000-8000-0000000000f7");
    private static final String SCOPE = "probe-documents";
    private static final Caller CALLER = new Caller("probe-writer", Set.of("owner"), false);
    private static final Instant AT = Instant.parse("2026-12-27T08:00:00Z");
    private static final FolderView REPORTS = new FolderView("reports", Optional.of("Reports"),
        Optional.of("The monthly reports."), true, Optional.of(new FolderView.Stored(FOLDER_ID, AT, AT, AT)),
        Optional.empty());
    private static final FolderAddressing ADDRESSED = new FolderAddressing(SCOPE, "reports", Optional.of("t"));
    private static final FolderCreation CREATION = new FolderCreation(SCOPE,
        new FolderDraft("reports", "Reports", "The monthly reports."), Optional.of("key-1"));
    private static final FolderDeclaring DECLARING = new FolderDeclaring(SCOPE, "reports", new SchemaDraft("Reports",
        "The monthly reports.", Optional.empty(), List.of()), Optional.of("t"));
    private static final String LINE = " folder/" + FOLDER_ID + " by subject/probe-writer scope " + SCOPE_ID;

    private DocumentService documents;
    private Watched transactions;
    private AdministrationSurface administration;

    @BeforeEach
    void setUp() {
        documents = mock(DocumentService.class);
        ScopeDirectory directory = mock(ScopeDirectory.class);
        when(directory.visible(anyString(), any(), anyString()))
            .thenReturn(Optional.of(new ScopeDirectory.VisibleScope(SCOPE_ID, SCOPE, false)));
        CallFactsSource facts = mock(CallFactsSource.class);
        when(facts.facts()).thenReturn(Optional.of(new CallFacts(false, true)));
        Watched watched = new Watched();
        transactions = watched;
        administration = new AdministrationSurface(documents, directory, mock(AnswerShape.class), facts,
            mock(ai.kumbuka.documents.domain.AttachmentService.class), mock(TenantContext.class),
            mock(ai.kumbuka.documents.domain.ExportService.class), mock(ExportRunner.class),
            new CommunityTypeCatalogue()) {
            @Override
            Transactions transactions() {
                return watched;
            }
        };
        when(documents.folderRead(anyString(), any(), anyString())).thenReturn(REPORTS);
    }

    @Test
    void a_committed_withdrawal_and_restore_each_write_one_line_after_their_transaction() {
        when(documents.folderWithdraw(anyString(), anyString(), anyString(), any(), any())).thenReturn(REPORTS);
        when(documents.folderRestore(anyString(), anyString(), anyString(), any(), any())).thenReturn(REPORTS);

        List<String> withdrawn = logged(() -> administration.folderWithdraw(ADDRESSED, CALLER));
        List<String> restored = logged(() -> administration.folderRestore(ADDRESSED, CALLER));

        assertThat(withdrawn).as("one line, written once the transaction has ended")
            .containsExactly("closed INFO write committed: folder_withdraw" + LINE);
        assertThat(restored).containsExactly("closed INFO write committed: folder_restore" + LINE);
        assertThat(String.join(" ", withdrawn)).as("no title, purpose, token or key a caller sent")
            .doesNotContain("Reports", "monthly", "key-1", AT.toString());
    }

    @Test
    void a_declaration_writes_its_line_where_it_laid_the_row_down_and_a_repeat_writes_none() {
        when(documents.folderCreate(anyString(), anyString(), any(), any(), any()))
            .thenReturn(new FolderDeclaration(REPORTS, true), new FolderDeclaration(REPORTS, false));

        assertThat(logged(() -> administration.folderCreate(CREATION, CALLER)))
            .containsExactly("closed INFO write committed: folder_create" + LINE);
        assertThat(logged(() -> administration.folderCreate(CREATION, CALLER))).as("a repeated key writes nothing")
            .isEmpty();
    }

    @Test
    void a_declaration_that_changed_the_folder_writes_one_line_with_the_number_of_its_version_and_one_without_none() {
        FolderView declared = new FolderView("reports", Optional.of("Reports"), Optional.of("The monthly reports."),
            false, Optional.of(new FolderView.Stored(FOLDER_ID, AT, AT, AT)),
            Optional.of(new FolderSchemaView(3, 1, List.of(new FolderSchemaView.Field(new FieldDeclaration(
                "status_line", "text", false, false, Optional.of("Secret description"), "caller", List.of(),
                List.of(), Optional.empty(), false, false), Optional.empty())))));
        when(documents.folderDeclare(anyString(), anyString(), anyString(), any(), any(), any()))
            .thenReturn(new FolderDeclared(declared, true), new FolderDeclared(declared, false));

        List<String> lines = logged(() -> administration.folderDeclare(DECLARING, CALLER));

        assertThat(lines).as("one line, written once the transaction has ended").containsExactly(
            "closed INFO write committed: folder_declare folder/" + FOLDER_ID + " schema_version/3 by "
                + "subject/probe-writer scope " + SCOPE_ID);
        assertThat(String.join(" ", lines)).as("no title, purpose, field name, description or selector")
            .doesNotContain("Reports", "monthly", "status_line", "Secret", "reports");
        assertThat(logged(() -> administration.folderDeclare(DECLARING, CALLER)))
            .as("a declaration that changed nothing writes none").isEmpty();
    }

    @Test
    void a_type_outside_the_catalogue_and_an_incompatible_modifier_are_refused_before_the_scope_is_looked_at() {
        ScopeDirectory directory = mock(ScopeDirectory.class);
        AdministrationSurface surface = new AdministrationSurface(documents, directory, mock(AnswerShape.class),
            mock(CallFactsSource.class), mock(ai.kumbuka.documents.domain.AttachmentService.class),
            mock(TenantContext.class), mock(ai.kumbuka.documents.domain.ExportService.class), mock(ExportRunner.class),
            new CommunityTypeCatalogue());
        FieldDeclaration integer = new FieldDeclaration("count", "integer", false, false, Optional.empty(), "caller",
            List.of(), List.of(), Optional.empty(), false, false);
        FieldDeclaration machineRequired = new FieldDeclaration("note", "text", false, true, Optional.empty(),
            "machine", List.of(), List.of(), Optional.empty(), false, false);

        assertThatThrownBy(() -> surface.folderDeclare(new FolderDeclaring(SCOPE, "reports", new SchemaDraft("t", "p",
            Optional.empty(), List.of(integer, machineRequired)), Optional.of("t")), CALLER))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
                assertThat(refused.offenders()).as("stage (b) is complete before stage (c)")
                    .containsExactly("fields.count.type");
            });
        assertThatThrownBy(() -> surface.folderDeclare(new FolderDeclaring(SCOPE, "reports", new SchemaDraft("t", "p",
            Optional.empty(), List.of(machineRequired)), Optional.of("t")), CALLER))
            .isInstanceOfSatisfying(DocumentsException.class, refused -> assertThat(refused.offenders())
                .containsExactly("fields.note.maintained", "fields.note.required"));
        verifyNoInteractions(directory);
    }

    @Test
    void a_change_refused_in_its_transaction_writes_no_line() {
        when(documents.folderWithdraw(anyString(), anyString(), anyString(), any(), any()))
            .thenThrow(new DocumentsException(DocumentsException.Reason.CONFLICT_TOKEN_STALE));

        List<String> lines = logged(() -> assertThatThrownBy(() -> administration.folderWithdraw(ADDRESSED, CALLER))
            .isInstanceOf(DocumentsException.class));

        assertThat(lines).isEmpty();
        assertThat(transactions.raisedInside).as("the refusal was raised inside the transaction")
            .containsExactly(DocumentsException.class);
    }

    @Test
    void a_change_whose_transaction_fails_to_commit_writes_no_line() {
        when(documents.folderRestore(anyString(), anyString(), anyString(), any(), any())).thenReturn(REPORTS);
        when(documents.folderCreate(anyString(), anyString(), any(), any(), any()))
            .thenReturn(new FolderDeclaration(REPORTS, true));
        transactions.failCommit = true;

        List<String> lines = logged(() -> {
            assertThatThrownBy(() -> administration.folderRestore(ADDRESSED, CALLER))
                .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> administration.folderCreate(CREATION, CALLER))
                .isInstanceOf(IllegalStateException.class);
        });

        assertThat(lines).as("a change that never committed is held to nobody's account").isEmpty();
    }

    /**
     * The lines of {@link PlatformLog} written while {@code work} runs, each
     * with whether a transaction of the surface was open at that moment, its
     * level and its formatted message.
     */
    private List<String> logged(Runnable work) {
        Logger logger = Logger.getLogger(PlatformLog.class.getName());
        List<String> lines = new CopyOnWriteArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord entry) {
                Object[] parameters = entry.getParameters();
                String message = parameters == null || parameters.length == 0 ? entry.getMessage()
                    : String.format(entry.getMessage(), parameters);
                if (entry.getLevel().intValue() >= java.util.logging.Level.INFO.intValue()) {
                    lines.add((transactions.open ? "open " : "closed ") + "INFO " + message);
                }
            }

            @Override
            public void flush() {
                // Every line is taken as it is published; nothing is held back to flush.
            }

            @Override
            public void close() {
                // The handler holds nothing to release; it is removed from the logger after the work.
            }
        };
        logger.addHandler(handler);
        try {
            work.run();
        } finally {
            logger.removeHandler(handler);
        }
        return lines;
    }

    /**
     * Transactions the test watches: whether one is open, the class of every
     * exception the work handed to it raised from within ({@code work.get()}),
     * and, where {@code failCommit} is set, a commit that fails after the work
     * returned, as a broken connection at the commit would. It records where
     * an exception came from and decides nothing about a rollback.
     */
    private static final class Watched extends Transactions {

        private boolean open;
        private final List<Class<?>> raisedInside = new ArrayList<>();
        private boolean failCommit;

        @Override
        <T> T inOne(Supplier<T> work) {
            open = true;
            try {
                T result;
                try {
                    result = work.get();
                } catch (RuntimeException raised) {
                    raisedInside.add(raised.getClass());
                    throw raised;
                }
                if (failCommit) {
                    throw new IllegalStateException("the commit failed");
                }
                return result;
            } finally {
                open = false;
            }
        }
    }
}
