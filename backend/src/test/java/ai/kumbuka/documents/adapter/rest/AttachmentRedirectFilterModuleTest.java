/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.core.MultivaluedMap;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The guard of the internal redirect header against a mocked answer: the
 * header named {@code Kumbuka-Attachment-Redirect} in the README stays on the
 * answer {@code 200} of a call marked as a granted delivery and is removed
 * from every other answer -- one of a call not so marked, whatever its status,
 * and a {@code 304} or a refusal of a marked one.
 */
class AttachmentRedirectFilterModuleTest {

    private static final String REDIRECT = "Kumbuka-Attachment-Redirect";
    private static final String TARGET = "http://store.internal:8333/scope-x/image/abc";

    @Test
    void the_header_stays_on_the_200_of_a_granted_delivery_alone() {
        RestCall granted = new RestCall();
        granted.delivered();

        assertThat(filtered(granted, 200)).as("a granted delivery").containsExactly(TARGET);
        assertThat(filtered(granted, 304)).as("a 304 of a delivery").isNull();
        assertThat(filtered(granted, 404)).as("a refusal after the mark").isNull();
        assertThat(filtered(new RestCall(), 200)).as("an answer 200 of any other call").isNull();
        assertThat(filtered(new RestCall(), 400)).as("a refusal of any other call").isNull();
    }

    /** The values of the header on an answer of {@code status} that carried it, once the filter ran for {@code call}. */
    private static List<Object> filtered(RestCall call, int status) {
        MultivaluedMap<String, Object> headers = new MultivaluedHashMap<>();
        headers.putSingle(REDIRECT, TARGET);
        ContainerResponseContext response = mock(ContainerResponseContext.class);
        when(response.getStatus()).thenReturn(status);
        when(response.getHeaders()).thenReturn(headers);

        new AttachmentRedirectFilter(call).filter(mock(ContainerRequestContext.class), response);

        return headers.get(REDIRECT);
    }
}
