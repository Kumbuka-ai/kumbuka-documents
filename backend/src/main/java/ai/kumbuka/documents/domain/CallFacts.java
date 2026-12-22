/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

/**
 * The facts of a call that the reserved path of the administration surface
 * reads (REA-0001 S9, DEC-0053 C1 to C3, ADR-0053 C10): whether the call carries
 * an actor, a delegated identity acting for its subject, and whether its token
 * was issued to the console. They are facts, not a decision: who establishes
 * them is the edition's ({@code platform.CallFactsSource}), and the one rule
 * that reads them is the domain service's ({@code DocumentService}, the
 * reserved path).
 *
 * <p>Neither member holds a value of the token: not the actor, not the client.
 * A call whose facts cannot be established has none, and is refused as one
 * that carries an actor.
 *
 * @param actor   whether the call carries an actor
 * @param console whether the token of the call was issued to the console
 */
public record CallFacts(boolean actor, boolean console) {
}
