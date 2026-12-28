/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.repository;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The deletion of a value a field is written anew over: it takes exactly the
 * one row it was read as, or the call fails, so that its transaction rolls
 * back and no field is laid down beside the value it was to replace -- where a
 * restrictive policy hides the row, the statement deletes none, silently.
 */
class FieldValueRepositoryModuleTest {

    private final EntityManager entities = mock(EntityManager.class);
    private final Query statement = mock(Query.class);
    private final FieldValueRepository values = new FieldValueRepository(entities);

    private void deletes(int rows) {
        when(entities.createQuery(anyString())).thenReturn(statement);
        when(statement.setParameter(anyString(), any())).thenReturn(statement);
        when(statement.executeUpdate()).thenReturn(rows);
    }

    @Test
    void a_deletion_that_takes_the_one_value_passes() {
        deletes(1);
        assertThatCode(() -> values.delete(UUID.randomUUID(), UUID.randomUUID())).doesNotThrowAnyException();
    }

    @Test
    void a_deletion_that_takes_no_row_or_more_than_one_fails_the_call() {
        deletes(0);
        assertThatThrownBy(() -> values.delete(UUID.randomUUID(), UUID.randomUUID()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("deleted 0 rows");
        deletes(2);
        assertThatThrownBy(() -> values.delete(UUID.randomUUID(), UUID.randomUUID()))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("deleted 2 rows");
    }
}
