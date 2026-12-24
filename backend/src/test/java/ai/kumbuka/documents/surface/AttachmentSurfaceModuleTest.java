/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.AttachmentKind;
import ai.kumbuka.documents.domain.AttachmentService;
import ai.kumbuka.documents.domain.AttachmentUpload;
import ai.kumbuka.documents.domain.AttachmentView;
import ai.kumbuka.documents.domain.DocumentService;
import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.Uploaded;
import ai.kumbuka.documents.platform.CallFactsSource;
import ai.kumbuka.documents.platform.ScopeDirectory;
import ai.kumbuka.documents.tenancy.TenantContext;
import io.quarkus.security.ForbiddenException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The check order of the two calls on the attachment store in the entry
 * classes, against a mocked directory and a mocked gate (C1.3, C8.7): an
 * upload decides the visibility of the scope, then its lock -- before the
 * gate is asked, so that a reader's upload into a locked scope is
 * {@code SCOPE_LOCKED} --, then the permission ({@code SCOPE_READ_ONLY}); a
 * delivery answers {@code NOT_FOUND} for a scope the caller does not see, for
 * a refusal of the read permission by the gate and for an absent object
 * alike. The refusal of the gate is what the security layer raises in the
 * running service; no role of the community edition sees a scope without the
 * read permission, so this is where that branch is shown.
 */
class AttachmentSurfaceModuleTest {

    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final Caller CALLER = new Caller("probe-writer", Set.of("documents-reader"), false);
    private static final AttachmentUpload UPLOAD = new AttachmentUpload(AttachmentKind.FILE, DIGEST, 3, "text/plain",
        Optional.empty(), Path.of("spooled.part"));
    private static final AttachmentView VIEW = new AttachmentView(AttachmentKind.FILE, DIGEST, 3, "text/plain",
        Optional.empty(), URI.create("http://store.internal:8333/scope-x/file/" + DIGEST));

    private ScopeDirectory directory;
    private AttachmentService attachments;
    private AdministrationSurface administration;
    private VerbSurface verbs;

    @BeforeEach
    void setUp() {
        directory = mock(ScopeDirectory.class);
        attachments = mock(AttachmentService.class);
        DocumentService documents = mock(DocumentService.class);
        AnswerShape shape = mock(AnswerShape.class);
        administration = new AdministrationSurface(documents, directory, shape, mock(CallFactsSource.class),
            attachments);
        verbs = new VerbSurface(documents, directory, shape, mock(TenantContext.class), attachments);
    }

    @Test
    void an_upload_decides_the_lock_of_the_scope_before_the_permission() {
        seen(true);

        refused(() -> administration.upload(SCOPE, UPLOAD, CALLER), DocumentsException.Reason.SCOPE_LOCKED);
        verifyNoInteractions(attachments);
    }

    @Test
    void an_upload_the_gate_refuses_in_a_scope_the_caller_sees_is_read_only_and_one_into_an_unseen_scope_absent() {
        seen(false);
        when(attachments.upload(anyString(), any(), anyString(), any())).thenThrow(new ForbiddenException());

        refused(() -> administration.upload(SCOPE, UPLOAD, CALLER), DocumentsException.Reason.SCOPE_READ_ONLY);

        when(directory.visible(anyString(), any(), anyString())).thenReturn(Optional.empty());
        refused(() -> administration.upload(SCOPE, UPLOAD, CALLER), DocumentsException.Reason.NOT_FOUND);
    }

    @Test
    void an_admitted_upload_answers_what_the_gate_answers() {
        seen(false);
        when(attachments.upload(SCOPE, SCOPE_ID, "probe-writer", UPLOAD)).thenReturn(new Uploaded(VIEW, true));

        assertThat(administration.upload(SCOPE, UPLOAD, CALLER)).isEqualTo(new Uploaded(VIEW, true));
    }

    @Test
    void a_delivery_is_not_found_for_an_unseen_scope_a_refused_read_and_an_absent_object_alike() {
        when(directory.visible(anyString(), any(), anyString())).thenReturn(Optional.empty());
        refused(() -> verbs.deliver(SCOPE, AttachmentKind.FILE, DIGEST, CALLER), DocumentsException.Reason.NOT_FOUND);
        verifyNoInteractions(attachments);

        seen(false);
        when(attachments.locate(SCOPE, SCOPE_ID, AttachmentKind.FILE, DIGEST)).thenThrow(new ForbiddenException());
        refused(() -> verbs.deliver(SCOPE, AttachmentKind.FILE, DIGEST, CALLER), DocumentsException.Reason.NOT_FOUND);
    }

    @Test
    void a_delivery_answers_the_object_the_gate_finds_and_nothing_where_it_finds_none() {
        seen(false);
        when(attachments.locate(SCOPE, SCOPE_ID, AttachmentKind.FILE, DIGEST)).thenReturn(Optional.of(VIEW));
        assertThat(verbs.deliver(SCOPE, AttachmentKind.FILE, DIGEST, CALLER)).isEqualTo(VIEW);

        when(attachments.locate(SCOPE, SCOPE_ID, AttachmentKind.FILE, DIGEST)).thenReturn(Optional.empty());
        refused(() -> verbs.deliver(SCOPE, AttachmentKind.FILE, DIGEST, CALLER), DocumentsException.Reason.NOT_FOUND);
    }

    /** The directory answers the scope as seen, locked or retired where {@code frozen}. */
    private void seen(boolean frozen) {
        when(directory.visible(anyString(), any(), anyString()))
            .thenReturn(Optional.of(new ScopeDirectory.VisibleScope(SCOPE_ID, SCOPE, frozen)));
    }

    private static void refused(ThrowingCallable call, DocumentsException.Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class,
            refusal -> assertThat(refusal.reason()).isEqualTo(reason));
    }
}
