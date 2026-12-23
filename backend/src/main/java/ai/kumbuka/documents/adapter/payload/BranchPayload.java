/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.surface.Answer;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One member of {@code expanded}, the edges of an object of query in one
 * relation (REA-0001 S8; C7.1): {@code edges}, each with the members of an
 * edge of {@code include=refs} and, where it shows one, {@code object}, the
 * object at its other end in the form of an object of a page of query; and
 * {@code remaining}, how many edges of the object in the relation the budget
 * of the call no longer admitted, 0 where it admitted all; an incoming edge
 * left out because its source vanished between two statements of the call is
 * not counted in it. Both members are always there.
 *
 * @param edges     the edges shown, in their order
 * @param remaining how many edges of the object in the relation the budget no longer admitted
 */
public record BranchPayload(@JsonProperty("edges") List<Map<String, Object>> edges,
                            @JsonProperty("remaining") long remaining) {

    /** The payload of a branch. */
    static BranchPayload of(Answer.Branch branch) {
        return new BranchPayload(branch.edges().stream().map(linked -> {
            Map<String, Object> edge = new LinkedHashMap<>(linked.edge());
            linked.object().ifPresent(object -> edge.put("object", DocumentPayload.of(object)));
            return edge;
        }).toList(), branch.remaining());
    }
}
