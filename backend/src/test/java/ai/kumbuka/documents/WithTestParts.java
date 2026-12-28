/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import java.util.Set;

/**
 * The test profile of {@link WithoutRealm} with the three parts replaceable at
 * build time (DEC-0060 C11) replaced by test doubles, as an edition replaces
 * them: {@link SwitchableTypeCheck}, {@link RecordingReadFilter} and
 * {@link RecordingAdditionalStorage}, each an alternative this profile alone
 * enables, so that every other test runs against the community defaults;
 * beside them the repository of the values whose check of a deletion's count
 * a test can switch off ({@link SwitchableFieldValueRepository}), the
 * repository as it stands while the check is on.
 */
public class WithTestParts extends WithoutRealm {

    @Override
    public Set<Class<?>> getEnabledAlternatives() {
        return Set.of(SwitchableTypeCheck.class, RecordingReadFilter.class, RecordingAdditionalStorage.class,
            SwitchableFieldValueRepository.class);
    }
}
