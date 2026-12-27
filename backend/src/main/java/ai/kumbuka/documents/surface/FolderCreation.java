/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.FolderDraft;

import java.util.Optional;

/**
 * The arguments of {@code folder_create}, in their form (REA-0002 S1): the
 * scope of the path, the selector, the title and the purpose of the body, and
 * the idempotency key of the header {@code Idempotency-Key} (C10.4).
 *
 * @param scope          the name of the scope, in its grammar
 * @param draft          the selector, the title and the purpose
 * @param idempotencyKey the idempotency key, where the call sends one, in its form
 */
public record FolderCreation(String scope, FolderDraft draft, Optional<String> idempotencyKey) {
}
