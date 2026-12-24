/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * The refusal of grammar and transport (C8.1): a code, and the members of
 * {@code data} it names beyond {@code attempted} -- the arguments it concerns
 * ({@code offenders}) or what the call accepts ({@code accepts}) -- and, for a
 * malformed body, the violation, which chooses the message that states it, for
 * a malformed reference in a body its position, which the message states, and
 * for a refused upload into the attachment store what is wrong with it, which
 * chooses the message that states it.
 */
public class SurfaceException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The name an upload's refusal gives its body under {@code offenders}. */
    private static final String BODY = "body";

    private final RefusalCode code;
    private final transient List<String> offenders;
    private final transient List<String> accepts;
    private final boolean beforeTheRoute;
    private final @Nullable BodyViolation violation;
    private final transient @Nullable ReferencePosition position;
    private final transient @Nullable FilterPosition stop;
    private final @Nullable AttachmentViolation attachment;

    private SurfaceException(RefusalCode code, List<String> offenders, List<String> accepts, boolean beforeTheRoute,
                             @Nullable BodyViolation violation, @Nullable ReferencePosition position,
                             @Nullable FilterPosition stop) {
        this(code, offenders, accepts, beforeTheRoute, violation, position, stop, null);
    }

    private SurfaceException(RefusalCode code, List<String> offenders, List<String> accepts, boolean beforeTheRoute,
                             @Nullable BodyViolation violation, @Nullable ReferencePosition position,
                             @Nullable FilterPosition stop, @Nullable AttachmentViolation attachment) {
        super(code.name(), null, false, false);
        this.code = code;
        this.offenders = List.copyOf(offenders);
        this.accepts = List.copyOf(accepts);
        this.beforeTheRoute = beforeTheRoute;
        this.violation = violation;
        this.position = position;
        this.stop = stop;
        this.attachment = attachment;
    }

    /** A refusal with nothing under {@code data} but {@code attempted}. */
    public static SurfaceException of(RefusalCode code) {
        return new SurfaceException(code, List.of(), List.of(), false, null, null, null);
    }

    /** A refusal naming the arguments it concerns. */
    public static SurfaceException offenders(RefusalCode code, List<String> offenders) {
        return new SurfaceException(code, offenders, List.of(), false, null, null, null);
    }

    /** A refusal naming what the call or the address accepts. */
    public static SurfaceException accepts(RefusalCode code, List<String> accepts) {
        return new SurfaceException(code, List.of(), accepts, false, null, null, null);
    }

    /** The refusal of a body outside the Markdown a section takes, naming {@code offender} and the violation. */
    public static SurfaceException malformedBody(String offender, BodyViolation violation) {
        return new SurfaceException(RefusalCode.BODY_MALFORMED, List.of(offender), List.of(), false, violation, null,
            null);
    }

    /**
     * The refusal of a body that names a malformed reference (REA-0001 S7, A3),
     * naming {@code offender} and the position of the first one.
     */
    public static SurfaceException malformedReference(String offender, ReferencePosition position) {
        return new SurfaceException(RefusalCode.REFERENCE_MALFORMED, List.of(offender), List.of(), false, null,
            position, null);
    }

    /**
     * The refusal of a filter of {@code query} the parser does not take,
     * naming {@code filter} and where the parser stopped (REA-0001 A3).
     */
    public static SurfaceException unreadableFilter(String offender, FilterPosition stop) {
        return new SurfaceException(RefusalCode.ARGUMENT_INVALID, List.of(offender), List.of(), false, null, null,
            stop);
    }

    /**
     * The refusal of an upload into the attachment store for {@code violation},
     * with its code: a header outside its form names nothing beyond
     * {@code attempted} (C8.7), a body that is empty, oversized or without the
     * signature of its declared format names {@code body}.
     */
    public static SurfaceException upload(AttachmentViolation violation) {
        List<String> offenders = violation.code() == RefusalCode.HEADER_INVALID ? List.of() : List.of(BODY);
        return new SurfaceException(violation.code(), offenders, List.of(), false, null, null, null, violation);
    }

    /** The same refusal, decided before any route stands: it names no {@code attempted} (C8.7). */
    public SurfaceException beforeTheRoute() {
        return new SurfaceException(code, offenders, accepts, true, violation, position, stop, attachment);
    }

    public RefusalCode code() {
        return code;
    }

    public List<String> offenders() {
        return offenders;
    }

    public List<String> accepts() {
        return accepts;
    }

    /** The violation of a malformed body; empty for every other refusal. */
    public Optional<BodyViolation> violation() {
        return Optional.ofNullable(violation);
    }

    /** The position of a malformed reference; empty for every other refusal. */
    public Optional<ReferencePosition> position() {
        return Optional.ofNullable(position);
    }

    /** Where the parser stopped in a filter it does not take; empty for every other refusal. */
    public Optional<FilterPosition> stop() {
        return Optional.ofNullable(stop);
    }

    /** What is wrong with a refused upload into the attachment store; empty for every other refusal. */
    public Optional<AttachmentViolation> attachment() {
        return Optional.ofNullable(attachment);
    }

    public boolean isBeforeTheRoute() {
        return beforeTheRoute;
    }
}
