/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import ai.kumbuka.documents.repository.AttachmentRepository;
import ai.kumbuka.documents.repository.EdgeRepository;
import ai.kumbuka.documents.repository.ScopeAccessRepository;
import ai.kumbuka.documents.tenancy.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The rules of the attachment store against a mocked store, with the clock
 * standing still (REA-0001 S11; the sections concept, section 21): an object
 * that stands is found and nothing is written, its metadata those of the first
 * upload; an absent one is written into the bucket of its scope, laid down
 * first where it is absent, with the Base64 of its digest as its checksum and
 * its metadata, on the condition that no object stands at its key; and where
 * an upload at the same moment wrote first, the object answers as it stands.
 * The paths through a real store are the integration tests'.
 */
class AttachmentServiceModuleTest {

    private static final Instant NOW = Instant.parse("2026-12-24T09:00:00Z");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final AttachmentLocation LOCATION = new AttachmentLocation(
        "scope-00000000-0000-4000-8000-000000000010", "file/" + DIGEST);
    private static final URI TARGET = URI.create("http://store.internal:8333/" + LOCATION.bucket() + "/"
        + LOCATION.key());
    private static final Path SPOOLED = Path.of("spooled.part");

    private AttachmentRepository objects;
    private AttachmentService attachments;

    @BeforeEach
    void setUp() {
        objects = mock(AttachmentRepository.class);
        when(objects.target(LOCATION)).thenReturn(TARGET);
        attachments = new AttachmentService(objects, mock(EdgeRepository.class), mock(ScopeAccessRepository.class),
            mock(TenantContext.class), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void an_object_that_stands_is_found_and_nothing_is_written() {
        when(objects.head(LOCATION)).thenReturn(Optional.of(new AttachmentRepository.Head("text/plain", 3,
            Map.of("file-name", "first%20name.txt", "uploaded-by", "probe-second"))));

        Uploaded uploaded = attachments.upload(SCOPE, SCOPE_ID, "probe-writer", upload(Optional.of("second.txt")));

        assertThat(uploaded.created()).isFalse();
        assertThat(uploaded.attachment()).isEqualTo(new AttachmentView(AttachmentKind.FILE, DIGEST, 3, "text/plain",
            Optional.of("first name.txt"), TARGET));
        verify(objects, never()).createBucket(anyString());
        verify(objects, never()).put(any(), any(), anyString(), anyString(), anyMap());
    }

    @Test
    void an_absent_object_is_written_into_the_bucket_of_its_scope_with_its_checksum_and_its_metadata() {
        when(objects.head(LOCATION)).thenReturn(Optional.empty());
        when(objects.put(eq(LOCATION), eq(SPOOLED), anyString(), anyString(), anyMap())).thenReturn(true);

        Uploaded uploaded = attachments.upload(SCOPE, SCOPE_ID, "probe-writer", upload(Optional.of("résumé.txt"),
            "text/plain; charset=utf-8"));

        assertThat(uploaded.created()).isTrue();
        assertThat(uploaded.attachment()).isEqualTo(new AttachmentView(AttachmentKind.FILE, DIGEST, 3,
            "text/plain; charset=utf-8", Optional.of("résumé.txt"), TARGET));
        InOrder order = inOrder(objects);
        order.verify(objects).head(LOCATION);
        order.verify(objects).createBucket("scope-00000000-0000-4000-8000-000000000010");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        order.verify(objects).put(eq(LOCATION), eq(SPOOLED), eq("ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0="),
            eq("text/plain; charset=utf-8"), metadata.capture());
        assertThat(metadata.getValue()).containsExactlyInAnyOrderEntriesOf(Map.of("file-name", "r%C3%A9sum%C3%A9.txt",
            "size", "3", "uploaded-by", "probe-writer", "uploaded-at", "2026-12-24T09:00:00Z"));
    }

    @Test
    void an_upload_without_a_file_name_keeps_none() {
        when(objects.head(LOCATION)).thenReturn(Optional.empty());
        when(objects.put(eq(LOCATION), eq(SPOOLED), anyString(), anyString(), anyMap())).thenReturn(true);

        attachments.upload(SCOPE, SCOPE_ID, "probe-writer", upload(Optional.empty()));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> metadata = ArgumentCaptor.forClass(Map.class);
        verify(objects).put(eq(LOCATION), eq(SPOOLED), anyString(), anyString(), metadata.capture());
        assertThat(metadata.getValue()).doesNotContainKey("file-name").containsKeys("size", "uploaded-by",
            "uploaded-at");
    }

    @Test
    void where_an_upload_at_the_same_moment_wrote_first_the_object_answers_as_it_stands() {
        when(objects.head(LOCATION)).thenReturn(Optional.empty(), Optional.of(new AttachmentRepository.Head(
            "text/plain", 3, Map.of())));
        when(objects.put(eq(LOCATION), eq(SPOOLED), anyString(), anyString(), anyMap())).thenReturn(false);

        Uploaded uploaded = attachments.upload(SCOPE, SCOPE_ID, "probe-writer", upload(Optional.of("late.txt")));

        assertThat(uploaded.created()).isFalse();
        assertThat(uploaded.attachment().contentType()).isEqualTo("text/plain");
        assertThat(uploaded.attachment().fileName()).as("the metadata of the first upload, which named none")
            .isEmpty();
    }

    @Test
    void a_store_that_refuses_the_write_and_answers_no_object_is_a_failure_nobody_foresaw() {
        when(objects.head(LOCATION)).thenReturn(Optional.empty());
        when(objects.put(eq(LOCATION), eq(SPOOLED), anyString(), anyString(), anyMap())).thenReturn(false);

        assertThatThrownBy(() -> attachments.upload(SCOPE, SCOPE_ID, "probe-writer", upload(Optional.empty())))
            .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void a_lookup_answers_the_object_as_it_stands_and_nothing_where_it_is_absent() {
        when(objects.head(LOCATION)).thenReturn(Optional.of(new AttachmentRepository.Head(null, 3, Map.of(
            "file-name", "%ZZ"))));

        Optional<AttachmentView> found = attachments.locate(SCOPE, SCOPE_ID, AttachmentKind.FILE, DIGEST);

        assertThat(found).isPresent();
        assertThat(found.get().contentType()).as("a store that keeps no media type: the type of unknown bytes")
            .isEqualTo("application/octet-stream");
        assertThat(found.get().fileName()).as("a name in the metadata that is no percent-encoding").isEmpty();
        when(objects.head(LOCATION)).thenReturn(Optional.empty());
        assertThat(attachments.locate(SCOPE, SCOPE_ID, AttachmentKind.FILE, DIGEST)).isEmpty();
    }

    private static AttachmentUpload upload(Optional<String> fileName) {
        return upload(fileName, "text/plain");
    }

    private static AttachmentUpload upload(Optional<String> fileName, String contentType) {
        return new AttachmentUpload(AttachmentKind.FILE, DIGEST, 3, contentType, fileName, SPOOLED);
    }
}
