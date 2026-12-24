/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.rest;

import io.vertx.core.http.HttpMethod;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which request keeps the bound of the configuration: {@code POST} on the
 * path of the upload into the attachment store, its scope segment the name
 * of a scope, and nothing else -- another method on that path, another path
 * below it, a reserved literal path or a name outside the grammar in place of
 * the scope, and every other route among the rest, which take 10 MiB. The
 * paths are written here.
 */
class BodyLimitFilterTest {

    @Test
    void the_upload_alone_keeps_the_bound_of_the_configuration() {
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/api/probe-documents/admin/attachments")).isTrue();

        assertThat(BodyLimitFilter.isUpload(HttpMethod.PUT, "/api/probe-documents/admin/attachments")).isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/api/probe-documents/admin/attachments:unreferenced"))
            .isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/api/probe-documents/admin/attachments/file/x:erase"))
            .isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/api/probe-documents/admin/trash:empty")).isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/api/probe-documents/attachments")).isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/mcp")).isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/api/a/b/admin/attachments")).isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/api/declaration/admin/attachments"))
            .as("a reserved literal path is no scope").isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/api/whoami/admin/attachments")).isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/api/Probe/admin/attachments"))
            .as("a name outside the grammar of a scope").isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/api//admin/attachments")).isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "/api/probe-documents/admin/attachments/")).isFalse();
        assertThat(BodyLimitFilter.isUpload(HttpMethod.POST, "api/probe-documents/admin/attachments")).isFalse();
    }

    @Test
    void the_bound_the_filter_sets_is_ten_mib_the_default_of_quarkus() {
        assertThat(BodyLimitFilter.MAXIMUM).isEqualTo(10_485_760L);
    }
}
