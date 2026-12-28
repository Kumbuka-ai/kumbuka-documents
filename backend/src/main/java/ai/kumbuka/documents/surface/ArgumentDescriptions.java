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

/** What each argument of a call is (C12.1, C12.2): the texts live in {@code messages/argument.properties}. */
@MessageBundle("argument")
public interface ArgumentDescriptions {

    @Message
    String scope();

    @Message
    String folder();

    @Message
    String slug(Bound maximum);

    @Message
    String idempotencyKey();

    @Message
    String values(Bound fields, Bound elements);

    @Message
    String sectionValues(Bound fields, Bound elements);

    @Message
    String raiseValues(Bound fields, Bound elements);

    @Message
    String fields();

    @Message
    String title(Bound maximum);

    @Message
    String purpose(Bound maximum);

    @Message
    String language();

    @Message
    String address();

    @Message
    String readAddress();

    @Message
    String sectionAddress();

    @Message
    String sectionConflictToken();

    @Message
    String sectionTitle(Bound maximum);

    @Message
    String sectionBody(Bound maximum, Bound guidance);

    @Message
    String order();

    @Message
    String include();

    @Message
    String conflictToken();

    @Message
    String titleChange(Bound maximum);

    @Message
    String purposeChange(Bound maximum);

    @Message
    String summaryChange(Bound maximum);

    @Message
    String listedFolder();

    @Message
    String target();

    @Message
    String filter(Bound maximum, Bound brackets, Bound comparisons, Bound nesting, Bound list);

    @Message
    String select(Bound maximum, Bound names);

    @Message
    String expand(Bound levels, Bound standard, Bound budget, Bound maximum);

    @Message
    String count();

    @Message
    String pageSize(Bound minimum, Bound maximum, Bound standard);

    @Message
    String after();

    @Message
    String readAfter();

    @Message
    String sort();

    @Message
    String direction();

    @Message
    String documentConflictToken();

    @Message
    String availability();

    @Message
    String validFrom();

    @Message
    String validUntil();

    @Message
    String taggedAddress();

    @Message
    String tag(Bound maximum);

    @Message
    String derivedAddress();

    @Message
    String model(Bound maximum);

    @Message
    String node(Bound maximum);

    @Message
    String inputVersion();

    @Message
    String derivedSummary(Bound maximum);

    @Message
    String tagSuggestions(Bound most, Bound maximum);
}
