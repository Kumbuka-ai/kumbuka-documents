/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import io.quarkus.qute.i18n.Message;
import io.quarkus.qute.i18n.MessageBundle;

/** What each call does, as the declaration and the tool list describe it (C12.1, C12.2): the texts live in {@code messages/tool.properties}. */
@MessageBundle("tool")
public interface ToolDescriptions {

    @Message
    String create();

    @Message
    String read();

    @Message
    String edit();

    @Message
    String query();

    @Message
    String write();

    @Message
    String remove();

    @Message
    String curate();

    @Message
    String protect();

    @Message
    String trash();

    @Message
    String tagAttach();

    @Message
    String tagDetach();

    @Message
    String digest();

    @Message
    String derive();

    @Message
    String raise();
}
