/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.CounterProbe;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A counter-probe of the catalogue: the codes the service answers with and
 * their statuses, written here from the contract (C8.7; SELECTOR_WITHDRAWN its
 * row of the shared table, 422, carried since folders are withdrawn) and, for the ten codes
 * of the service's own, from REA-0001 A1 and A3, for VALUE_WITHDRAWN from the
 * class of the vocabulary refusals of C8.7 (422), for ATTACHMENT_REFERENCED
 * from the order that builds the erasure (409), for EXPORT_RUNNING from the
 * order that builds the start of an export (409), for DECLARATION_CONFLICT
 * from the order that builds the declaration of a folder (409), and for
 * REFERENCE_UNRESOLVED (422) and RELATION_CYCLE (409) from the order that
 * builds the edges of the reference fields, and compared by name,
 * so that the expectation does not come from the class it checks.
 */
@CounterProbe
class RefusalCatalogueTest {

    private static final List<String> CODES = List.of("PAYLOAD_MALFORMED=400", "ADDRESS_MALFORMED=400",
        "ADDRESS_TRUNCATED=405", "ARGUMENT_UNKNOWN=400", "ARGUMENT_MISSING=400", "ARGUMENT_INVALID=400",
        "BODY_OVERSIZE=400", "BODY_MALFORMED=400", "REFERENCE_MALFORMED=400",
        "HEADER_INVALID=400", "SELECTOR_UNDECLARED=422", "SELECTOR_WITHDRAWN=422",
        "VERB_NOT_CARRIED=405", "CONFLICT_TOKEN_MISSING=428", "CONFLICT_TOKEN_STALE=412", "ADDRESS_OCCUPIED=409",
        "ADDRESS_MOVED=409", "IDEMPOTENCY_KEY_REUSED=409", "TRANSITION_REFUSED=409", "ATTACHMENT_REFERENCED=409",
        "EXPORT_RUNNING=409", "DECLARATION_CONFLICT=409", "REFERENCE_UNRESOLVED=422", "RELATION_CYCLE=409",
        "SCOPE_READ_ONLY=403",
        "ACTOR_DELEGATED=403", "SCOPE_LOCKED=409", "VALUE_UNDECLARED=422", "VALUE_WITHDRAWN=422",
        "PREDICATE_UNKNOWN=422",
        "PAGE_SIZE_REJECTED=400",
        "CURSOR_FOREIGN=400", "CURSOR_MALFORMED=400", "SORT_UNDECLARED=400", "NOT_FOUND=404",
        "UNEXPECTED_FAILURE=500");

    @Test
    void the_catalogue_carries_the_codes_of_the_contract_with_their_statuses() throws ReflectiveOperationException {
        Class<?> catalogue = Class.forName(getClass().getPackageName() + ".RefusalCode");
        List<String> carried = Arrays.stream(catalogue.getEnumConstants())
            .map(code -> code + "=" + status(catalogue, code)).toList();

        assertThat(carried).as("the codes of the catalogue and their statuses").containsExactlyElementsOf(CODES);
    }

    private static Object status(Class<?> catalogue, Object code) {
        try {
            return catalogue.getMethod("status").invoke(code);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("the catalogue answers no status", e);
        }
    }
}
