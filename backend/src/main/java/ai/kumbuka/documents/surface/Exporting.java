/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.ExportSelection;

import java.util.Optional;

/**
 * The arguments of the start of an export (REA-0001 S13), as the adapter
 * closed their form: the scope, in its grammar, and the filter, as sent and
 * as the parser of query read it, where the call sent one.
 *
 * @param scope     the name of the scope
 * @param selection the filter; empty for the whole scope
 */
public record Exporting(String scope, Optional<ExportSelection> selection) {
}
