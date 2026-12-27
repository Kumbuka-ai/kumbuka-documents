/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.surface;

import ai.kumbuka.documents.domain.ExportFile;
import ai.kumbuka.documents.domain.ExportJobView;
import ai.kumbuka.documents.domain.FolderView;
import ai.kumbuka.documents.platform.ScopeDirectory;
import org.jboss.logging.MDC;
import org.jboss.logmanager.formatters.PatternFormatter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The lines that hold a person to account for a fetch or a deletion of an
 * export job (REA-0001 S13) and for a committed change of a folder (REA-0002
 * S1) carry no value a caller chose, not in their logging context either:
 * with a request id in the context as a caller would
 * have sent it ({@code Kumbuka-Request-Id}), the whole formatted output of
 * each of those lines -- formatted by the console format of the service,
 * read from {@code application.properties} -- holds it nowhere, while a line
 * of another kind still carries it and the context holds it again after each
 * of them.
 */
class PlatformLogAuditTest {

    /** A request id as a caller could send it, a UUID of a form no other value here has. */
    private static final String SENT = "5e17c0de-0000-4000-8000-0000000000aa";
    private static final UUID JOB = UUID.fromString("0b1c2d3e-4f50-4617-8899-aabbccddeeff");
    private static final UUID SCOPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000010");
    private static final ExportJobView DONE = new ExportJobView(JOB, SCOPE_ID, "done", Optional.empty(),
        "probe-writer", Instant.parse("2026-12-24T10:00:00Z"), Optional.of(Instant.parse("2026-12-24T10:00:01Z")),
        Optional.of(Instant.parse("2026-12-24T10:00:02Z")), Optional.empty(), Optional.of("0".repeat(64)));

    @AfterEach
    void clear() {
        MDC.remove("request_id");
    }

    @Test
    void the_lines_of_a_fetch_a_deletion_and_a_committed_folder_change_carry_no_request_id_a_caller_sent()
            throws IOException {
        PatternFormatter format = new PatternFormatter(consoleFormat());
        PlatformLog.TechnicalAddress job = PlatformLog.TechnicalAddress.of(DONE);
        PlatformLog.TechnicalAddress actor = PlatformLog.TechnicalAddress.of(new Caller("probe-writer",
            Set.of("owner"), false));
        PlatformLog.ScopeId scope = PlatformLog.ScopeId.of(new ScopeDirectory.VisibleScope(SCOPE_ID,
            "probe-documents", false));
        VerbName delete = ExportCall.DELETE.callName();
        MDC.put("request_id", SENT);

        List<String> audit = formatted(format, () -> {
            PlatformLog.delivered(ExportCall.FETCH.callName(), job, PlatformLog.TechnicalAddress.of(
                ExportFile.parse("manifest.json").orElseThrow()), actor, scope);
            PlatformLog.deletionBegun(delete, job, actor, scope);
            PlatformLog.deletionInterrupted(delete, job, actor, scope, PlatformLog.Status.STORE_FAILED);
            PlatformLog.deleted(delete, job, actor, scope);
            Instant at = Instant.parse("2026-12-24T10:00:00Z");
            PlatformLog.committed(FolderCall.WITHDRAW.callName(), PlatformLog.TechnicalAddress.of(
                new FolderView.Stored(JOB, at, at, at)), actor, scope);
        });
        List<String> other = formatted(format, () -> PlatformLog.written(ExportCall.START.callName(), job, scope));

        assertThat(audit).hasSize(5);
        assertThat(audit).allSatisfy(line -> assertThat(line).contains("by subject/probe-writer")
            .doesNotContain(SENT));
        assertThat(other).singleElement().asString().as("another line of the call keeps the request id")
            .contains(SENT);
        assertThat(MDC.get("request_id")).as("the context holds it again after the lines").isEqualTo(SENT);
    }

    /** The console format of the service, as {@code application.properties} sets it. */
    private static String consoleFormat() throws IOException {
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(Path.of("src/main/resources/application.properties"))) {
            properties.load(in);
        }
        String format = properties.getProperty("quarkus.log.console.format");
        assertThat(format).as("the format names the request id").contains("%X{request_id}");
        return format;
    }

    /** The lines of {@link PlatformLog} that {@code work} logs, each formatted whole by {@code format}. */
    private static List<String> formatted(PatternFormatter format, Runnable work) {
        Logger logger = Logger.getLogger(PlatformLog.class.getName());
        List<String> lines = new CopyOnWriteArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord entry) {
                lines.add(format.format(entry));
            }

            @Override
            public void flush() {
                // Every line is formatted as it is published; nothing is held back to flush.
            }

            @Override
            public void close() {
                // The handler holds nothing to release; it is removed from the logger after the work.
            }
        };
        logger.addHandler(handler);
        try {
            work.run();
        } finally {
            logger.removeHandler(handler);
        }
        return lines;
    }
}
