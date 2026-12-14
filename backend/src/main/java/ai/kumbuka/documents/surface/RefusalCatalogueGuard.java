/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;

/**
 * Refuses the start where a code of the catalogue lacks its message or its
 * remedy (C8.5): every code is rendered through the bundles at the start, and
 * a blank text stops it.
 */
@Singleton
public class RefusalCatalogueGuard {

    private final RefusalTexts texts;

    public RefusalCatalogueGuard(RefusalTexts texts) {
        this.texts = texts;
    }

    void refuseAnIncompleteCatalogue(@Observes StartupEvent event) {
        for (RefusalCode code : RefusalCode.values()) {
            if (texts.message(code).isBlank() || texts.remedy(code).isBlank()) {
                PlatformLog.startRefused(PlatformLog.StartProblem.REFUSAL_TEXT_MISSING);
                throw new IllegalStateException("the code " + code + " lacks its message or its remedy in the "
                    + "bundles RefusalMessages and RefusalRemedies");
            }
        }
    }
}
