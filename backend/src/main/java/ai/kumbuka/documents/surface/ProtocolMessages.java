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

/** The messages of the MCP adapter's protocol errors (C4.3) (C12.1, C12.2): the texts live in {@code messages/protocol.properties}. */
@MessageBundle("protocol")
public interface ProtocolMessages {

    @Message
    String parseError();

    @Message
    String invalidRequest();

    @Message
    String methodUnknown();

    @Message
    String toolUnknown();
}
