/*
 * Copyright (c) 2026-2027 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.DocumentsException;
import ai.kumbuka.documents.domain.FolderView;
import ai.kumbuka.documents.surface.AddressParser;
import ai.kumbuka.documents.surface.Answer;
import ai.kumbuka.documents.surface.AnswerShape;
import ai.kumbuka.documents.surface.Caller;
import ai.kumbuka.documents.surface.PlatformLog;
import ai.kumbuka.documents.surface.RefusalCode;
import ai.kumbuka.documents.surface.RefusalTexts;
import ai.kumbuka.documents.surface.SurfaceDeclaration;
import ai.kumbuka.documents.surface.SurfaceException;
import ai.kumbuka.documents.surface.UnexpectedFailures;
import ai.kumbuka.documents.surface.VerbName;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.List;
import java.util.Optional;

/**
 * The envelopes of the refusals (C8.4), once for both adapters, which map a
 * refusal at the outermost edge and nowhere else (C8.2). Every refusal that
 * falls once the route stands names the call as {@code attempted} (C6.2);
 * {@code NOT_FOUND} carries no {@code data} and is the same for every cause
 * (C8.4); an occupied address names the read of the document or the redirect
 * that occupies it under {@code next} (C8.7), an occupied selector of a folder
 * nothing beyond {@code attempted}; a former address names the read
 * of the current address under {@code next} and nothing else beyond
 * {@code attempted} (REA-0001 A1, A3); a stale conflict token carries the document or
 * the section as the caller's own read answers it (DEC-0041), a folder its
 * address {@code <scheme>://<scope>/<folder>}, its token, its fields and the
 * service, without {@code next}, since no answer names a call of the
 * administration surface there, and nothing beyond {@code attempted} where
 * the section it was read from no longer stands; a malformed body is answered with the message of its violation, a
 * malformed reference in a body with the message that names its position, a
 * refused upload into the attachment store with the message of what is wrong
 * with it; a refused erasure of an object of the attachment store that
 * sections still name carries their complete addresses under
 * {@code addresses}, and a ring an element of a field with {@code acyclic}
 * closes the complete addresses of its objects there, every other refusal no
 * such member; a refused start of
 * an export names the read of the job that waits or runs in the scope under
 * {@code next}, its one call; an
 * object rule on an argument names it under {@code offenders}; an unexpected
 * failure is reported by
 * {@code UnexpectedFailures}, which mints its reference (C8.3).
 */
@ApplicationScoped
public class Envelopes {

    private final RefusalTexts texts;
    private final AnswerShape shape;

    public Envelopes(RefusalTexts texts, AnswerShape shape) {
        this.texts = texts;
        this.shape = shape;
    }

    /** The envelope of a refusal of grammar or transport; {@code attempted} is empty before the route stands. */
    public RefusalPayload of(SurfaceException refused, Optional<VerbName> attempted) {
        Optional<String> named = refused.isBeforeTheRoute() ? Optional.empty() : attempted.map(VerbName::toString);
        RefusalDataPayload data = new RefusalDataPayload(named, emptyAsAbsent(refused.offenders()),
            emptyAsAbsent(refused.accepts()), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), Optional.empty(), Optional.empty());
        return envelope(refused.code(), refused.violation().map(texts::message)
            .or(() -> refused.position().map(texts::message))
            .or(() -> refused.stop().map(texts::message))
            .or(() -> refused.attachment().map(texts::message))
            .orElseGet(() -> texts.message(refused.code())), data);
    }

    /** The envelope of a domain refusal of the call {@code attempted}. */
    public RefusalPayload of(DocumentsException refused, Caller caller, VerbName attempted) {
        RefusalCode code = RefusalCode.of(refused.reason());
        if (code == RefusalCode.NOT_FOUND) {
            return notFound();
        }
        Optional<String> named = Optional.of(attempted.toString());
        Optional<Answer> current = refused.current().map(document -> shape.of(document, caller))
            .or(() -> refused.currentSection().map(section -> shape.of(section, caller, false)));
        if (current.isPresent()) {
            Answer standing = current.get();
            return envelope(code, texts.message(code), new RefusalDataPayload(named, Optional.empty(),
                Optional.empty(), Optional.of(standing.address()), standing.token(),
                Optional.of(standing.fields()), Optional.of(SurfaceDeclaration.SERVICE),
                Optional.of(steps(standing)), Optional.empty(), Optional.empty()));
        }
        Optional<DocumentsException.StandingFolder> folder = refused.currentFolder();
        if (folder.isPresent()) {
            FolderView standing = folder.get().folder();
            return envelope(code, texts.message(code), new RefusalDataPayload(named, Optional.empty(),
                Optional.empty(), Optional.of(AddressParser.prefix(folder.get().scope()) + standing.folder()),
                standing.stored().map(FolderView.Stored::token), Optional.of(standing.fields()),
                Optional.of(SurfaceDeclaration.SERVICE), Optional.empty(), Optional.empty(), Optional.empty()));
        }
        Optional<List<StepPayload>> next = refused.occupant().map(occupant -> steps(shape.of(occupant, caller)))
            .or(() -> refused.occupyingRedirect().map(redirect -> shape.occupiedBy(caller).stream()
                .map(StepPayload::of).toList()))
            .or(() -> refused.redirect().map(redirect -> steps(shape.of(redirect, caller))))
            .or(() -> refused.runningJob().map(running -> List.of(StepPayload.of(shape.exportRead(running)))));
        return envelope(code, texts.message(code), new RefusalDataPayload(named, emptyAsAbsent(refused.offenders()),
            refused.accepts(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            next, emptyAsAbsent(refused.addresses()), Optional.empty()));
    }

    /** The envelope of {@code NOT_FOUND}: the same for an absent, an invisible and an unroutable address. */
    public RefusalPayload notFound() {
        PlatformLog.refused(RefusalCode.NOT_FOUND);
        return new RefusalPayload(RefusalCode.NOT_FOUND.name(), texts.message(RefusalCode.NOT_FOUND),
            Optional.empty());
    }

    /** The envelope of a failure nobody foresaw, reported under a fresh reference. */
    public RefusalPayload unexpected(Throwable failure, Optional<VerbName> attempted) {
        String reference = UnexpectedFailures.report(failure).toString();
        return new RefusalPayload(RefusalCode.UNEXPECTED_FAILURE.name(),
            texts.message(RefusalCode.UNEXPECTED_FAILURE), Optional.of(new RefusalDataPayload(
                attempted.map(VerbName::toString), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.of(reference))));
    }

    private static RefusalPayload envelope(RefusalCode code, String message, RefusalDataPayload data) {
        PlatformLog.refused(code);
        return new RefusalPayload(code.name(), message, data.empty() ? Optional.empty() : Optional.of(data));
    }

    private static List<StepPayload> steps(Answer answer) {
        return answer.next().stream().map(StepPayload::of).toList();
    }

    /** The names, where there are any: an empty list is an absent member (C7.4). */
    private static Optional<List<String>> emptyAsAbsent(List<String> names) {
        return names.isEmpty() ? Optional.empty() : Optional.of(names);
    }
}
