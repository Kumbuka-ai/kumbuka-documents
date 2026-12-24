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
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The query of the unreferenced objects of the attachment store and the
 * erasure of one (REA-0001 S11), against a store that a sorted set of keys
 * stands in for, listed as S3 lists -- at most 1000 keys of a prefix after a
 * key, in the order of the keys -- and a mocked reference index whose calls
 * are counted. The bounds are written here from the order that builds the
 * calls: 1000 keys a listing, ten listings a call, the page size of a listing.
 * The paths through a real store and a real database are the integration
 * tests'.
 */
class AttachmentAdministrationModuleTest {

    private static final UUID TENANT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final String SCOPE = "probe-documents";
    private static final String BUCKET = "scope-00000000-0000-4000-8000-000000000010";
    private static final String WRITER = "probe-writer";
    private static final String PREFIX = "documents://probe-documents/";
    private static final Instant WRITTEN = Instant.parse("2026-12-24T08:00:00Z");
    private static final Optional<CallFacts> DIRECT = Optional.of(new CallFacts(false, true));
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final int LISTING = 1000;
    private static final int LISTINGS = 10;

    private final AttachmentRepository objects = mock(AttachmentRepository.class);
    private final EdgeRepository references = mock(EdgeRepository.class);
    private final ScopeAccessRepository scopes = mock(ScopeAccessRepository.class);
    private final TenantContext tenants = mock(TenantContext.class);
    private final Scope scope = mock(Scope.class);
    private final AttachmentService attachments = new AttachmentService(objects, references, scopes, tenants,
        Clock.fixed(WRITTEN, ZoneOffset.UTC));

    /** The keys of the bucket, in the order of their bytes, which for these keys is the order of the characters. */
    private final TreeSet<String> keys = new TreeSet<>();

    /** The objects a section names. */
    private final Set<AttachmentObject> named = new HashSet<>();

    /** The prefixes of the listings made, one entry per listing. */
    private final List<String> listed = new ArrayList<>();

    /** The calls {@link #followed} made. */
    private int followedCalls;

    /** The keys the cursors {@link #followed} handed on carried, in their order. */
    private final List<String> cursors = new ArrayList<>();

    /** The number of objects each statement of the reference index was asked about, one entry per statement. */
    private final List<Integer> statements = new ArrayList<>();

    @BeforeEach
    void aStoreAndAReferenceIndex() {
        when(tenants.current()).thenReturn(TENANT);
        when(objects.list(eq(BUCKET), anyString(), any())).thenAnswer(call -> {
            String prefix = call.getArgument(1);
            Optional<String> after = call.getArgument(2);
            listed.add(prefix);
            List<String> following = keys.tailSet(after.orElse(prefix), after.isEmpty()).stream()
                .filter(key -> key.startsWith(prefix)).toList();
            List<AttachmentRepository.Listed> page = following.stream().limit(LISTING)
                .map(key -> new AttachmentRepository.Listed(key, key.length(), WRITTEN)).toList();
            return Optional.of(new AttachmentRepository.Listing(page, following.size() > LISTING));
        });
        when(references.referenced(eq(SCOPE_ID), any())).thenAnswer(call -> {
            Collection<AttachmentObject> asked = call.getArgument(1);
            statements.add(asked.size());
            Set<AttachmentObject> found = new HashSet<>(asked);
            found.retainAll(named);
            return found;
        });
        when(scope.id()).thenReturn(SCOPE_ID);
        when(scopes.findAs(WRITER, SCOPE)).thenReturn(Optional.of(scope));
    }

    @Test
    void of_one_referenced_and_two_unreferenced_objects_the_two_are_shown_with_their_listed_values() {
        keys.addAll(List.of("file/" + digest(1), "file/" + digest(2), "image/" + digest(3)));
        named.add(new AttachmentObject("file", digest(2)));

        Page<UnreferencedObject> page = attachments.unreferenced(SCOPE, SCOPE_ID, request(50, Optional.empty()),
            DIRECT);

        assertThat(page.objects()).containsExactly(
            new UnreferencedObject(AttachmentKind.FILE, digest(1), 69, WRITTEN),
            new UnreferencedObject(AttachmentKind.IMAGE, digest(3), 70, WRITTEN));
        assertThat(page.nextCursor()).as("the bucket is read to its end").isEmpty();
        assertThat(listed).containsExactly("file/", "image/");
        assertThat(statements).containsExactly(2, 1);
    }

    @Test
    void a_key_of_the_export_and_a_key_outside_the_form_of_an_object_are_never_shown() {
        keys.addAll(List.of("export/" + digest(1), "export/archive.zip", "file/abc", "file/" + digest(2) + "/name",
            "file/" + DIGEST.toUpperCase(java.util.Locale.ROOT), "image/" + digest(4), "other/" + digest(5)));

        Page<UnreferencedObject> page = attachments.unreferenced(SCOPE, SCOPE_ID, request(50, Optional.empty()),
            DIRECT);

        assertThat(page.objects()).extracting(UnreferencedObject::sha256).containsExactly(digest(4));
        assertThat(listed).as("only the two kinds are listed").containsExactly("file/", "image/");
        assertThat(statements).as("the listing of file/ holds no object, so asks the index nothing")
            .containsExactly(1);
    }

    @Test
    void more_than_a_listing_of_referenced_objects_is_read_with_one_statement_per_listing() {
        for (int at = 0; at < 2500; at++) {
            keys.add("file/" + digest(at));
            named.add(new AttachmentObject("file", digest(at)));
        }
        keys.add("image/" + digest(9_000));

        Page<UnreferencedObject> page = attachments.unreferenced(SCOPE, SCOPE_ID, request(50, Optional.empty()),
            DIRECT);

        assertThat(page.objects()).extracting(UnreferencedObject::sha256).containsExactly(digest(9_000));
        assertThat(page.nextCursor()).isEmpty();
        assertThat(listed).containsExactly("file/", "file/", "file/", "image/");
        assertThat(statements).as("one statement per listing, never one per object").containsExactly(1000, 1000, 500,
            1);
    }

    @Test
    void a_call_reads_at_most_ten_listings_and_answers_an_empty_page_with_a_cursor_that_goes_on() {
        for (int at = 0; at < 10_500; at++) {
            keys.add("file/" + digest(at));
            named.add(new AttachmentObject("file", digest(at)));
        }
        keys.add("image/" + digest(20_000));

        Page<UnreferencedObject> first = attachments.unreferenced(SCOPE, SCOPE_ID, request(50, Optional.empty()),
            DIRECT);

        assertThat(listed).hasSize(LISTINGS);
        assertThat(statements).hasSize(LISTINGS);
        assertThat(first.objects()).isEmpty();
        assertThat(first.nextCursor()).isPresent();
        UnreferencedCursor cursor = UnreferencedCursor.read(first.nextCursor().get());
        assertThat(cursor.lastKey()).as("the last key the ten listings considered")
            .isEqualTo("file/" + digest(9_999));
        assertThat(cursor.belongsTo(TENANT, SCOPE)).isTrue();

        listed.clear();
        Page<UnreferencedObject> second = attachments.unreferenced(SCOPE, SCOPE_ID, request(50, Optional.of(cursor)),
            DIRECT);

        assertThat(second.objects()).extracting(UnreferencedObject::sha256).containsExactly(digest(20_000));
        assertThat(second.nextCursor()).isEmpty();
        assertThat(listed).containsExactly("file/", "image/");
    }

    @Test
    void pages_over_both_kinds_hand_out_every_unreferenced_object_once_and_none_twice() {
        List<String> expected = new ArrayList<>();
        for (int at = 0; at < 1_234; at++) {
            keys.add("file/" + digest(at));
            if (at % 7 == 0) {
                named.add(new AttachmentObject("file", digest(at)));
            } else {
                expected.add("file/" + digest(at));
            }
        }
        for (int at = 0; at < 1_111; at++) {
            keys.add("image/" + digest(at));
            expected.add("image/" + digest(at));
        }

        List<String> shown = new ArrayList<>();
        Optional<UnreferencedCursor> after = Optional.empty();
        int calls = 0;
        do {
            Page<UnreferencedObject> page = attachments.unreferenced(SCOPE, SCOPE_ID, request(200, after), DIRECT);
            assertThat(page.objects()).hasSizeLessThanOrEqualTo(200);
            page.objects().forEach(object -> shown.add(object.kind().spelled() + "/" + object.sha256()));
            after = page.nextCursor().map(UnreferencedCursor::read);
            calls++;
        } while (after.isPresent() && calls < 100);

        assertThat(shown).containsExactlyElementsOf(expected);
    }

    @Test
    void a_page_that_fills_on_the_last_key_of_the_bucket_has_no_cursor_and_one_that_fills_before_has_one() {
        keys.addAll(List.of("file/" + digest(1), "image/" + digest(2)));

        Page<UnreferencedObject> before = attachments.unreferenced(SCOPE, SCOPE_ID, request(1, Optional.empty()),
            DIRECT);
        assertThat(before.objects()).extracting(UnreferencedObject::sha256).containsExactly(digest(1));
        assertThat(before.nextCursor().map(UnreferencedCursor::read).map(UnreferencedCursor::lastKey))
            .contains("file/" + digest(1));

        Page<UnreferencedObject> last = attachments.unreferenced(SCOPE, SCOPE_ID,
            request(1, before.nextCursor().map(UnreferencedCursor::read)), DIRECT);
        assertThat(last.objects()).extracting(UnreferencedObject::sha256).containsExactly(digest(2));
        assertThat(last.nextCursor()).isEmpty();
    }

    @Test
    void an_absent_bucket_is_an_empty_last_page_and_is_not_laid_down() {
        when(objects.list(eq(BUCKET), anyString(), any())).thenReturn(Optional.empty());

        Page<UnreferencedObject> page = attachments.unreferenced(SCOPE, SCOPE_ID, request(50, Optional.empty()),
            DIRECT);

        assertThat(page.objects()).isEmpty();
        assertThat(page.nextCursor()).isEmpty();
        verify(objects, never()).createBucket(anyString());
        verifyNoInteractions(references);
    }

    @Test
    void the_query_is_reserved_for_a_person_acting_directly_before_the_store_is_read() {
        for (Optional<CallFacts> delegated : List.of(Optional.of(new CallFacts(true, true)),
                Optional.of(new CallFacts(false, false)), Optional.<CallFacts>empty())) {
            refused(() -> attachments.unreferenced(SCOPE, SCOPE_ID, request(50, Optional.empty()), delegated),
                DocumentsException.Reason.ACTOR_DELEGATED);
        }
        verifyNoInteractions(objects, references);
    }

    @Test
    void keys_outside_the_form_after_every_digest_of_file_hold_no_call_back_and_the_image_after_them_is_seen_once() {
        for (int at = 0; at < 10_500; at++) {
            keys.add(String.format("file/z%05d", at));
        }
        keys.add("image/" + digest(1));

        List<String> shown = followed();

        assertThat(shown).containsExactly("image/" + digest(1));
        assertThat(followedCalls).as("ten listings of file/z..., then the last 500 and the image").isEqualTo(2);
        assertThat(cursors).containsExactly("file/z09999");
    }

    @Test
    void keys_outside_the_form_before_the_first_object_hold_no_call_back_and_every_object_after_them_is_seen_once() {
        for (int at = 0; at < 10_500; at++) {
            keys.add(String.format("file/!%05d", at));
        }
        keys.add("file/" + digest(2));
        keys.add("image/" + digest(3));

        List<String> shown = followed();

        assertThat(shown).containsExactly("file/" + digest(2), "image/" + digest(3));
        assertThat(cursors).containsExactly("file/!09999");
    }

    @Test
    void ten_listings_whose_last_key_holds_u0000_end_the_call_with_an_illegal_argument_exception_and_no_page() {
        for (int at = 0; at < 9_999; at++) {
            keys.add(String.format("file/!%05d", at));
        }
        keys.add("file/!09999\u0000");
        for (int at = 0; at < 500; at++) {
            keys.add(String.format("file/!1%04d", at));
        }
        keys.add("image/" + digest(4));

        assertThatThrownBy(() -> attachments.unreferenced(SCOPE, SCOPE_ID, request(50, Optional.empty()), DIRECT))
            .as("the tenth listing ends on the key with U+0000, which no cursor carries")
            .isExactlyInstanceOf(IllegalArgumentException.class);
        assertThat(listed).as("the ten listings were read before the cursor was to be written").hasSize(10);
    }

    @Test
    void an_erasure_is_reserved_before_the_lock_the_object_and_the_references_are_read() {
        for (Optional<CallFacts> delegated : List.of(Optional.of(new CallFacts(true, true)),
                Optional.of(new CallFacts(false, false)), Optional.<CallFacts>empty())) {
            refused(() -> erase(delegated), DocumentsException.Reason.ACTOR_DELEGATED);
        }
        verifyNoInteractions(scopes, objects, references);
    }

    @Test
    void an_erasure_in_a_locked_or_retired_scope_is_refused_before_the_object_is_looked_at() {
        when(scope.locked()).thenReturn(true);
        refused(() -> erase(DIRECT), DocumentsException.Reason.SCOPE_LOCKED);

        when(scope.locked()).thenReturn(false);
        when(scope.archived()).thenReturn(true);
        refused(() -> erase(DIRECT), DocumentsException.Reason.SCOPE_LOCKED);
        verifyNoInteractions(objects, references);
    }

    @Test
    void an_erasure_of_an_absent_object_is_not_found_before_the_references_are_read() {
        when(objects.head(location())).thenReturn(Optional.empty());

        refused(() -> erase(DIRECT), DocumentsException.Reason.NOT_FOUND);
        verifyNoInteractions(references);
        verify(objects, never()).delete(any());
    }

    @Test
    void an_erasure_of_a_named_object_names_every_section_once_in_the_order_of_code_points_and_deletes_nothing() {
        when(objects.head(location())).thenReturn(Optional.of(new AttachmentRepository.Head("text/plain", 3,
            java.util.Map.of())));
        when(references.naming(SCOPE_ID, new AttachmentObject("file", DIGEST))).thenReturn(List.of(
            "default/b/x", "default/b-c/x", "default/é/x", "default/b/x", "default/a/x"));

        assertThatThrownBy(() -> erase(DIRECT)).isInstanceOfSatisfying(DocumentsException.class, refusal -> {
            assertThat(refusal.reason()).isEqualTo(DocumentsException.Reason.ATTACHMENT_REFERENCED);
            assertThat(refusal.addresses()).containsExactly("documents://probe-documents/default/a/x",
                "documents://probe-documents/default/b-c/x", "documents://probe-documents/default/b/x",
                "documents://probe-documents/default/é/x");
        });
        verify(objects, never()).delete(any());
    }

    @Test
    void an_erasure_of_an_object_no_section_names_deletes_it_after_the_references_are_read() {
        when(objects.head(location())).thenReturn(Optional.of(new AttachmentRepository.Head("text/plain", 3,
            java.util.Map.of())));
        when(references.naming(SCOPE_ID, new AttachmentObject("file", DIGEST))).thenReturn(List.of());

        assertThat(erase(DIRECT)).isEqualTo(new AttachmentObject("file", DIGEST));

        InOrder order = inOrder(scopes, objects, references);
        order.verify(scopes).findAs(WRITER, SCOPE);
        order.verify(objects).head(location());
        order.verify(references).naming(SCOPE_ID, new AttachmentObject("file", DIGEST));
        order.verify(objects).delete(location());
        verify(objects, never()).createBucket(anyString());
    }

    @Test
    void an_erasure_whose_scope_read_again_is_another_than_the_one_resolved_is_not_found_and_erases_nothing() {
        when(scope.id()).thenReturn(UUID.fromString("00000000-0000-4000-8000-000000000099"));

        refused(() -> erase(DIRECT), DocumentsException.Reason.NOT_FOUND);
        verifyNoInteractions(objects, references);
    }

    /** The keys of the objects the query hands out, following its cursors from the first page to the last. */
    private List<String> followed() {
        List<String> shown = new ArrayList<>();
        Optional<UnreferencedCursor> after = Optional.empty();
        String last = "";
        do {
            Page<UnreferencedObject> page = attachments.unreferenced(SCOPE, SCOPE_ID, request(50, after), DIRECT);
            page.objects().forEach(object -> shown.add(object.kind().spelled() + "/" + object.sha256()));
            after = page.nextCursor().map(UnreferencedCursor::read);
            followedCalls++;
            if (after.isPresent()) {
                String key = after.get().lastKey();
                assertThat(key).as("every cursor lies strictly after the one before").isGreaterThan(last);
                cursors.add(key);
                last = key;
            }
        } while (after.isPresent() && followedCalls < 20);
        assertThat(after).as("the cursors reach the end of the bucket").isEmpty();
        return shown;
    }

    private AttachmentObject erase(Optional<CallFacts> facts) {
        return attachments.erase(SCOPE, SCOPE_ID, WRITER, new AttachmentObject("file", DIGEST), PREFIX, facts);
    }

    private static AttachmentLocation location() {
        return new AttachmentLocation(BUCKET, "file/" + DIGEST);
    }

    private static UnreferencedRequest request(int size, Optional<UnreferencedCursor> after) {
        return new UnreferencedRequest(size, after);
    }

    /** A digest of 64 lower-case hexadecimal digits that orders as {@code number} does. */
    private static String digest(int number) {
        return String.format("%064x", number);
    }

    private static void refused(ThrowingCallable call, DocumentsException.Reason reason) {
        assertThatThrownBy(call).isInstanceOfSatisfying(DocumentsException.class,
            refusal -> assertThat(refusal.reason()).isEqualTo(reason));
    }
}
