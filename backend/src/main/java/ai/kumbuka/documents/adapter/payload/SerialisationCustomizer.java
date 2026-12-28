/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.DecimalForm;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import io.quarkus.jackson.ObjectMapperCustomizer;
import jakarta.inject.Singleton;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * The one customizer of the service's JSON (C7.2, C7.3): a member without a
 * value -- null or an empty {@code Optional} -- is absent, in a record and in a
 * map alike, an instant is written
 * as ISO-8601 UTC at the microsecond, here and nowhere else, and an exact
 * decimal -- the value of a declared field of type number -- as a JSON number
 * in plain notation with its scale, never with an exponent, and never one
 * beyond the bound of {@link DecimalForm} (DEC-0060 C12:
 * {@code 1.50} is answered as {@code 1.50}, {@code 0.0000001} as
 * {@code 0.0000001}).
 */
@Singleton
public class SerialisationCustomizer implements ObjectMapperCustomizer {

    /** Applied last, after the module of {@code java.time}, whose instant serializer would replace the one below. */
    @Override
    public int priority() {
        return MINIMUM_PRIORITY;
    }

    @Override
    public void customize(ObjectMapper mapper) {
        mapper.setDefaultPropertyInclusion(JsonInclude.Value.construct(JsonInclude.Include.NON_ABSENT,
            JsonInclude.Include.NON_ABSENT));
        mapper.disable(SerializationFeature.FAIL_ON_EMPTY_BEANS);
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mapper.registerModule(new SimpleModule("instants-and-decimals")
            .addSerializer(Instant.class, new InstantSerializer())
            .addSerializer(BigDecimal.class, new PlainDecimalSerializer()));
    }

    /**
     * An exact decimal as a JSON number in plain notation, its scale kept; a
     * decimal whose plain notation would exceed
     * {@value DecimalForm#PLAIN_MAXIMUM} characters is refused as a failure of
     * the service, decided from its precision and scale before anything is
     * written ({@link DecimalForm}), never expanded: no stored value reaches
     * that length, since the type check holds the same bound.
     */
    static final class PlainDecimalSerializer extends StdSerializer<BigDecimal> {

        private static final long serialVersionUID = 1L;

        PlainDecimalSerializer() {
            super(BigDecimal.class);
        }

        @Override
        public void serialize(BigDecimal number, JsonGenerator out, SerializerProvider provider) throws IOException {
            if (!DecimalForm.fits(number)) {
                throw new IllegalStateException("a decimal of " + DecimalForm.plainLength(number)
                    + " characters in plain notation, beyond " + DecimalForm.PLAIN_MAXIMUM);
            }
            out.writeNumber(number.toPlainString());
        }
    }

    /** An instant in UTC, truncated to the microsecond. */
    static final class InstantSerializer extends StdSerializer<Instant> {

        private static final long serialVersionUID = 1L;

        InstantSerializer() {
            super(Instant.class);
        }

        @Override
        public void serialize(Instant instant, JsonGenerator out, SerializerProvider provider) throws IOException {
            out.writeString(instant.truncatedTo(ChronoUnit.MICROS).toString());
        }
    }
}
