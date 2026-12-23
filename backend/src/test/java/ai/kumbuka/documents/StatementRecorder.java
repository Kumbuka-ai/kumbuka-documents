/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents;

import io.quarkus.hibernate.orm.PersistenceUnitExtension;
import org.hibernate.resource.jdbc.spi.StatementInspector;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The SQL the ORM sends, as it sends it, recorded for the test that asks for it
 * ({@link #during}) and for no other: the statement inspector of the
 * persistence unit, which the tests of the service add to it and which hands
 * every statement on unchanged. It lets a test read what a call asked of the
 * database -- which columns a statement reads, and where --, which a count of
 * statements does not show.
 */
@PersistenceUnitExtension
public class StatementRecorder implements StatementInspector {

    private static final List<String> RECORDED = new CopyOnWriteArrayList<>();
    private static volatile boolean recording;

    @Override
    public String inspect(String sql) {
        if (recording) {
            RECORDED.add(sql);
        }
        return sql;
    }

    /** The statements the ORM sent while {@code call} ran, in their order; one call at a time. */
    public static synchronized List<String> during(Runnable call) {
        RECORDED.clear();
        recording = true;
        try {
            call.run();
        } finally {
            recording = false;
        }
        List<String> recorded = new ArrayList<>(RECORDED);
        RECORDED.clear();
        return recorded;
    }
}
