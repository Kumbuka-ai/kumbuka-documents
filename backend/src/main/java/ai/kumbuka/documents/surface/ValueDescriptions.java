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

/** What each fixed value of an argument means (C12.1, C12.2): the texts live in {@code messages/value.properties}. */
@MessageBundle("value")
public interface ValueDescriptions {

    @Message
    String includeMeta();

    @Message
    String includeBody();

    @Message
    String includeOutline(Bound sections);

    @Message
    String includeFulldocument(Bound sections, Bound bytes);

    @Message
    String includeRefs(Bound edges);

    @Message
    String targetDocument();

    @Message
    String targetSection();

    @Message
    String sortSlug();

    @Message
    String sortCreatedAt();

    @Message
    String directionAscending();

    @Message
    String directionDescending();

    @Message
    String availabilityActive();

    @Message
    String availabilityInactive();

    @Message
    String availabilityArchived();
}
