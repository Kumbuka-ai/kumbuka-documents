/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.MetaSchema;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;

import java.io.UncheckedIOException;

/**
 * Refuses the start where the meta-schema of the folder declarations
 * ({@link MetaSchema}, REA-0002 D9) cannot be read, or names a modifier a
 * field declaration has no place for: the artefact is read once at the start,
 * so that no call of {@code folder_declare} meets it unreadable.
 */
@Singleton
public class MetaSchemaGuard {

    void refuseAnUnreadableMetaSchema(@Observes StartupEvent event) {
        refuseUnreadable(MetaSchema.RESOURCE);
    }

    /** Reads the artefact at {@code resource}, and refuses the start where it cannot. */
    static void refuseUnreadable(String resource) {
        try {
            MetaSchema.read(resource);
        } catch (IllegalStateException | IllegalArgumentException | UncheckedIOException unreadable) {
            PlatformLog.startRefused(PlatformLog.StartProblem.META_SCHEMA_UNREADABLE);
            throw new IllegalStateException("the meta-schema " + resource + " cannot be read");
        }
    }
}
