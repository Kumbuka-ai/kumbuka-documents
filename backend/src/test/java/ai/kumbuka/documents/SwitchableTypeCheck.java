/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import ai.kumbuka.documents.domain.AddressForm;
import ai.kumbuka.documents.domain.CommunityTypeCheck;
import ai.kumbuka.documents.domain.Membership;
import ai.kumbuka.documents.domain.SentValues;
import ai.kumbuka.documents.domain.TypeCatalogue;
import ai.kumbuka.documents.domain.TypeCheck;
import ai.kumbuka.documents.domain.ValueRefusal;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A test double of the type check (DEC-0060 C11), enabled by
 * {@link WithTestParts} alone: the check of the community edition, built from
 * the same catalogue and address form, that counts its calls and drops every
 * refusal of a path a test bypasses -- the check of that case switched off,
 * so that a test observes the refusal go and come back (C22.4). It holds no
 * test.
 */
@Alternative
@ApplicationScoped
public class SwitchableTypeCheck implements TypeCheck {

    private static final Set<String> BYPASSED = ConcurrentHashMap.newKeySet();
    private static final AtomicInteger CALLS = new AtomicInteger();

    private final CommunityTypeCheck community;

    public SwitchableTypeCheck(TypeCatalogue catalogue, AddressForm addresses) {
        this.community = new CommunityTypeCheck(catalogue, addresses);
    }

    /** Switches the check of {@code path} off: its refusals are dropped until {@link #restore}. */
    public static void bypass(String path) {
        BYPASSED.add(path);
    }

    /** Switches every check on again. */
    public static void restore() {
        BYPASSED.clear();
    }

    /** How many times the service asked the check, by {@link #check} or {@link #missing}. */
    public static int calls() {
        return CALLS.get();
    }

    @Override
    public List<ValueRefusal> check(List<Membership> members, SentValues sent) {
        CALLS.incrementAndGet();
        return community.check(members, sent).stream().filter(refusal -> !BYPASSED.contains(refusal.path()))
            .toList();
    }

    @Override
    public List<ValueRefusal> missing(List<Membership> members, Set<String> held) {
        CALLS.incrementAndGet();
        return community.missing(members, held).stream().filter(refusal -> !BYPASSED.contains(refusal.path()))
            .toList();
    }

    @Override
    public List<String> stored(Membership member, Object value) {
        return community.stored(member, value);
    }

    @Override
    public Object answered(Membership member, List<String> stored) {
        return community.answered(member, stored);
    }
}
