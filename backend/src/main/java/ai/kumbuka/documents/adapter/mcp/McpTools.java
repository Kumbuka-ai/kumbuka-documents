/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.mcp;

import ai.kumbuka.documents.adapter.payload.McpPayloads;

import java.util.List;

/**
 * The tools of {@code tools/list}, one per call of the declaration, named by
 * its identity (C4.2). The service declares no call yet, so it serves no tool;
 * the tools arrive with the calls of its first object, generated from the
 * declaration with their arguments as a closed JSON Schema (C4.7).
 */
public final class McpTools {

    private McpTools() {
    }

    /** The tool names, in the order of the declaration. */
    public static List<String> names() {
        return List.of();
    }

    /** The tools of the declaration. */
    public static List<McpPayloads.Tool> list() {
        return List.of();
    }
}
