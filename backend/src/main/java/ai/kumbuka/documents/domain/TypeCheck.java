/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import java.util.List;
import java.util.Set;

/**
 * The type check of the values of the declared fields (DEC-0060 C5, C11;
 * REA-0002 S3): a part replaceable at build time. The community edition's
 * implementation, {@link CommunityTypeCheck}, is the default bean and checks
 * the community part of the catalogue; another edition replaces it with its
 * own, which knows its own types. The service calls it on every create, edit
 * and write that sends {@code values} and on every raise, before anything is
 * written -- on a section with the fields of the version of its document as a
 * section carries them ({@link Membership#ofSection}), on a raise for the
 * values the call sends and, in their answer form, for the values that stand --,
 * and calls it again for the stored form of each value it writes and for the
 * answer form of each value it reads.
 */
public interface TypeCheck {

    /**
     * The refusals of {@code sent} against {@code members}, the fields of the
     * schema version of the document, each naming the path it refuses and no
     * value; empty where every field the call names is declared, writable by
     * the caller and of its form. A required field the call leaves out is
     * judged by {@link #missing}, against the state after the call, which the
     * service holds.
     *
     * @param members the fields of the schema version the document carries
     * @param sent    the member {@code values} of the call, as read from the wire
     */
    List<ValueRefusal> check(List<Membership> members, SentValues sent);

    /**
     * The refusals of the required fields of {@code members} the document
     * holds no value of after the call: {@code held} names the fields that
     * hold one then -- on a create those the call sends, on an edit and a
     * raise those that stand with those the call writes, less those it
     * removes. Never asked for a section, which no field is required of.
     *
     * @param members the fields of the schema version the document carries
     * @param held    the names of the fields that hold a value after the call
     */
    List<ValueRefusal> missing(List<Membership> members, Set<String> held);

    /**
     * The elements of {@code value} as the service stores them, one text per
     * element, in the order of the list for a field that is many; called only
     * for a value {@link #check} refused nothing of.
     *
     * @param member the field the value is of
     * @param value  its JSON tree from the wire
     */
    List<String> stored(Membership member, Object value);

    /**
     * The value of {@code member} as an answer carries it, from its stored
     * elements: one JSON value for a field that is not many, a list in the
     * stored order, the empty list included, for a field that is many.
     *
     * @param member the field the value is of
     * @param stored its elements as stored, in their order
     */
    Object answered(Membership member, List<String> stored);
}
