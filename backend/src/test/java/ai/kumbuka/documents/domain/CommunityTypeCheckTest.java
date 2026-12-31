/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * The type check of the community edition against the rules of the order
 * that builds it (DEC-0060 C2, C4, C5, C7, C8, C12, C13): every refusal with
 * its code and its path, the forms each type takes from the wire, stores and
 * answers, and the bounds this service sets beside them (at most 4096
 * characters of the plain notation of a number, at most 19 digits of a
 * component of a duration). The expectations are literals of those rules and
 * bounds, never values the check computes; the platform address is a stand-in that takes the addresses
 * of one fixed form, so that the check is seen to ask it.
 */
class CommunityTypeCheckTest {

    private static final String ADDRESS = "documents://probe/default/target";

    private final TypeCheck check = new CommunityTypeCheck(new CommunityTypeCatalogue(), text -> Optional
        .of(text).filter(ADDRESS::equals).map(found -> new ProseReference(found, "probe", Optional.empty())));

    private static Membership field(String name, String type, boolean many) {
        return new Membership(UUID.randomUUID(), name, type, many, false, FieldDeclaration.CALLER, List.of());
    }

    private static Membership choice(String name, boolean many, boolean required) {
        return new Membership(UUID.randomUUID(), name, "choice", many, required, FieldDeclaration.CALLER,
            List.of("low", "high"));
    }

    private static SentValues sent(String name, Object value) {
        Map<String, Optional<Object>> fields = new LinkedHashMap<>();
        fields.put(name, Optional.ofNullable(value));
        return new SentValues(fields);
    }

    private List<ValueRefusal> refusals(Membership member, Object value) {
        return check.check(List.of(member), sent(member.name(), value));
    }

    private static ValueRefusal refusal(DocumentsException.Reason reason, String path) {
        return new ValueRefusal(reason, path);
    }

    @ParameterizedTest(name = "{0} takes {1}")
    @CsvSource(delimiter = '|', value = {
        "date|2026-12-10", "date|2024-02-29",
        "datetime|2026-12-20T10:18:00+01:00", "datetime|2026-12-20t10:18:00z", "datetime|2026-12-20T09:18:00.5Z",
        "datetime|0001-01-01T00:00:00Z", "datetime|9999-12-31T23:59:59.999Z", "datetime|2026-12-20T09:18:00-23:59",
        "time|00:00:00", "time|23:59:59.999", "time|12:00:00.5",
        "duration|PT90M", "duration|P1DT0.5S", "duration|PT0S", "duration|P0D", "duration|PT0.001S",
        "duration|PT9223372036854775.807S",
        "secret_ref|vault:prod/db.password", "secret_ref|a",
        "ref|documents://probe/default/target",
        "text|plain"})
    void a_value_of_its_form_is_taken(String type, String value) {
        assertThat(refusals(field("f", type, false), value)).isEmpty();
    }

    @ParameterizedTest(name = "{0} refuses {1}")
    @CsvSource(delimiter = '|', value = {
        "date|2026-02-30", "date|2026-1-01", "date|26-12-10", "date|2026-12-10T00:00:00Z",
        "datetime|10000-01-01T00:00:00Z", "datetime|2026-12-20T23:59:60Z", "datetime|2026-12-20T09:18:00.1234Z",
        "datetime|2026-12-20T09:18:00", "datetime|2026-12-20 09:18:00Z", "datetime|2026-12-20T09:18:00+24:00",
        "datetime|0001-01-01T00:00:00+00:01", "datetime|9999-12-31T23:59:59.999-00:01",
        "time|24:00:00", "time|12:00:00Z", "time|12:00:00+01:00", "time|12:00", "time|12:00:00.1234",
        "time|12:60:00",
        "duration|P1M", "duration|P1Y", "duration|P1W", "duration|-PT1S", "duration|PT1.5M", "duration|P",
        "duration|PT", "duration|P1DT", "duration|PT1.1234S", "duration|PT9223372036854775.808S",
        "duration|P1.5D",
        "secret_ref|has space", "secret_ref|vault#name",
        "ref|document://acme/report/7", "ref|documents://probe/default/other"})
    void a_value_outside_its_form_or_its_bounds_is_refused_naming_the_field(String type, String value) {
        assertThat(refusals(field("f", type, false), value))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.f"));
    }

    @Test
    void a_secret_ref_holds_1_to_255_characters_and_a_text_4096() {
        assertThat(refusals(field("s", "secret_ref", false), "a".repeat(255))).isEmpty();
        assertThat(refusals(field("s", "secret_ref", false), "a".repeat(256)))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.s"));
        assertThat(refusals(field("s", "secret_ref", false), ""))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.s"));
        assertThat(refusals(field("t", "text", false), "x".repeat(4096))).isEmpty();
        assertThat(refusals(field("t", "text", false), "x".repeat(4097)))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.t"));
        assertThat(refusals(field("t", "text", false), "😀".repeat(4096)))
            .as("a character outside the basic plane counts once").isEmpty();
        assertThat(refusals(field("t", "text", false), "a\u0000b"))
            .as("U+0000, which no text column holds")
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.t"));
        assertThat(refusals(field("t", "text", false), "")).as("an empty text is a text").isEmpty();
    }

    @Test
    void a_value_of_another_json_type_is_refused_a_number_sent_as_a_text_among_them() {
        assertThat(refusals(field("n", "number", false), "1.5"))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.n"));
        assertThat(refusals(field("n", "number", false), 1.5d))
            .as("a binary floating point value, which no adapter hands on")
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.n"));
        assertThat(refusals(field("b", "boolean", false), "true"))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.b"));
        assertThat(refusals(field("t", "text", false), new BigDecimal("7")))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.t"));
        assertThatThrownBy(() -> sent("d", Map.of("y", "2026")))
            .as("an object, which no type takes, is refused before the type check sees it")
            .isInstanceOfSatisfying(DocumentsException.class, refused -> {
                assertThat(refused.reason()).isEqualTo(DocumentsException.Reason.ARGUMENT_INVALID);
                assertThat(refused.offenders()).containsExactly("values.d");
            });
        assertThat(refusals(field("b", "boolean", false), true)).isEmpty();
        assertThat(refusals(field("n", "number", false), new BigDecimal("-12.3400"))).isEmpty();
    }

    @Test
    void a_number_whose_plain_notation_exceeds_4096_characters_is_refused() {
        assertThat(refusals(field("n", "number", false), new BigDecimal("1E+4095"))).as("4096 digits").isEmpty();
        assertThat(refusals(field("n", "number", false), new BigDecimal("1E+4096")))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.n"));
        assertThat(refusals(field("n", "number", false), new BigDecimal("-1E+4094"))).as("a sign and 4095 digits")
            .isEmpty();
        assertThat(refusals(field("n", "number", false), new BigDecimal("-1E+4095")))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.n"));
        assertThat(refusals(field("n", "number", false), new BigDecimal("1E-4094"))).as("0, a point, 4094 digits")
            .isEmpty();
        assertThat(refusals(field("n", "number", false), new BigDecimal("1E-4095")))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.n"));
    }

    @Test
    void a_short_literal_of_an_unbounded_plain_notation_is_refused_without_writing_it() {
        BigDecimal huge = new BigDecimal("1e999999999");
        BigDecimal tiny = new BigDecimal("1e-999999999");
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            assertThat(refusals(field("n", "number", false), huge))
                .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.n"));
            assertThat(refusals(field("n", "number", true), List.of(tiny)))
                .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.n.0"));
            assertThat(sent("n", huge).fingerprint()).as("the fingerprint writes the unscaled value and the scale")
                .isEqualTo("1:n13:n1e-999999999");
            assertThat(sent("n", tiny).fingerprint()).isEqualTo("1:n12:n1e999999999");
        }, "a plain notation of a billion characters, which toPlainString would write");
    }

    @Test
    void a_component_of_a_duration_holds_19_significant_digits_and_its_milliseconds_a_long() {
        String zeros = "0".repeat(100_000);
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            assertThat(refusals(field("f", "duration", false), "PT" + "9".repeat(100_000) + "S"))
                .as("a component of 100000 digits")
                .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.f"));
            assertThat(refusals(field("f", "duration", false), "P" + zeros + "1D"))
                .as("leading zeros count for nothing").isEmpty();
        });
        assertThat(check.stored(field("f", "duration", false), "P" + zeros + "1D")).containsExactly("86400000");
        assertThat(refusals(field("f", "duration", false), "PT9223372036854775807S"))
            .as("19 digits whose milliseconds exceed a long")
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.f"));
        assertThat(refusals(field("f", "duration", false), "PT10000000000000000000S")).as("20 digits")
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.f"));
        assertThat(refusals(field("f", "duration", false), "P106751991167DT7H12M55.807S"))
            .as("components each in range whose sum is the largest long").isEmpty();
        assertThat(refusals(field("f", "duration", false), "P106751991167DT7H12M55.808S"))
            .as("components each in range whose sum exceeds a long")
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.f"));
    }

    @Test
    void a_scalar_at_a_field_that_is_many_and_a_list_at_one_that_is_not_are_refused() {
        assertThat(refusals(field("m", "text", true), "one"))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.m"));
        assertThat(refusals(field("s", "text", false), List.of("one")))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.s"));
    }

    @Test
    void an_element_is_refused_by_its_position_from_0() {
        List<Object> elements = new ArrayList<>(List.of("2026-01-01T00:00:00Z", "2026-13-01T00:00:00Z"));
        elements.add(null);
        assertThat(refusals(field("m", "datetime", true), elements)).containsExactly(
            refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.m.1"),
            refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.m.2"));
    }

    @Test
    void a_repeated_value_is_refused_in_a_list_of_a_choice_and_of_a_reference_and_taken_in_any_other() {
        assertThat(refusals(choice("c", true, false), List.of("low", "high", "low")))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.c.2"));
        assertThat(refusals(field("r", "ref", true), List.of(ADDRESS, ADDRESS)))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.r.1"));
        assertThat(refusals(field("t", "text", true), List.of("b", "b"))).isEmpty();
    }

    @Test
    void a_name_outside_the_values_of_a_choice_is_value_undeclared() {
        assertThat(refusals(choice("c", false, false), "medium"))
            .containsExactly(refusal(DocumentsException.Reason.VALUE_UNDECLARED, "values.c"));
        assertThat(refusals(choice("c", true, false), List.of("high", "medium")))
            .containsExactly(refusal(DocumentsException.Reason.VALUE_UNDECLARED, "values.c.1"));
        assertThat(refusals(choice("c", false, false), 1))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.c"));
    }

    @Test
    void the_empty_list_of_a_field_that_is_many_and_required_is_missing_and_of_one_that_is_not_required_taken() {
        assertThat(refusals(choice("c", true, true), List.of()))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_MISSING, "values.c"));
        assertThat(refusals(choice("c", true, false), List.of())).isEmpty();
    }

    @Test
    void a_required_field_without_a_value_after_the_call_is_missing_and_an_optional_one_never() {
        Membership required = choice("status", false, true);
        Membership optional = field("note", "text", false);
        assertThat(check.missing(List.of(required, optional), java.util.Set.of()))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_MISSING, "values.status"));
        assertThat(check.missing(List.of(required, optional), java.util.Set.of("status"))).isEmpty();
    }

    @Test
    void a_field_the_version_does_not_declare_is_unknown_and_one_maintained_by_machine_invalid() {
        Membership machine = new Membership(UUID.randomUUID(), "score", "number", false, false,
            FieldDeclaration.MACHINE, List.of());
        assertThat(check.check(List.of(machine), sent("other", "x")))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_UNKNOWN, "values.other"));
        assertThat(check.check(List.of(machine), sent("score", new BigDecimal("1"))))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.score"));
        assertThat(check.check(List.of(machine), sent("score", null)))
            .as("a removal is a write of the field too")
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.score"));
    }

    @ParameterizedTest(name = "a field of type {0} is refused")
    @CsvSource({"record", "versioned_ref", "integer"})
    void a_field_of_a_type_the_build_does_not_carry_is_refused_on_every_write(String type) {
        assertThat(refusals(field("f", type, false), "anything"))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.f"));
        assertThat(refusals(field("f", type, false), null))
            .containsExactly(refusal(DocumentsException.Reason.ARGUMENT_INVALID, "values.f"));
    }

    @ParameterizedTest(name = "{0} {1} is stored as {2}")
    @CsvSource(delimiter = '|', value = {
        "datetime|2026-12-20T10:18:00+01:00|2026-12-20T09:18:00.000Z",
        "datetime|2026-12-20t10:18:00z|2026-12-20T10:18:00.000Z",
        "datetime|2025-12-31T23:59:59.999-01:00|2026-01-01T00:59:59.999Z",
        "datetime|0001-01-01T00:00:00.5Z|0001-01-01T00:00:00.500Z",
        "time|12:00:00|12:00:00.000", "time|12:00:00.5|12:00:00.500",
        "duration|PT90M|5400000", "duration|P1DT0.5S|86400500", "duration|PT0S|0",
        "duration|PT9223372036854775.807S|9223372036854775807",
        "date|2026-12-10|2026-12-10", "secret_ref|vault:prod/db.password|vault:prod/db.password"})
    void a_value_is_stored_in_the_form_of_its_type(String type, String value, String stored) {
        assertThat(check.stored(field("f", type, false), value)).containsExactly(stored);
    }

    @Test
    void a_number_is_stored_in_plain_notation_with_its_scale_and_answered_as_the_same_decimal() {
        Membership number = field("n", "number", false);
        assertThat(check.stored(number, new BigDecimal("1.50"))).containsExactly("1.50");
        assertThat(check.stored(number, new BigDecimal("1e3"))).containsExactly("1000");
        assertThat(check.stored(number, new BigDecimal("2.5E-3"))).containsExactly("0.0025");
        assertThat(check.stored(number, new BigDecimal("0.123456789012345678901234567890")))
            .containsExactly("0.123456789012345678901234567890");
        assertThat(check.answered(number, List.of("1.50"))).isEqualTo(new BigDecimal("1.50"))
            .extracting(value -> ((BigDecimal) value).scale()).isEqualTo(2);
    }

    @ParameterizedTest(name = "{0} is answered as {1}")
    @CsvSource({"5400000,PT1H30M", "500,PT0.5S", "0,PT0S", "86400500,P1DT0.5S", "90061001,P1DT1H1M1.001S",
        "60000,PT1M", "172800000,P2D", "1,PT0.001S", "10,PT0.01S"})
    void a_duration_is_answered_in_its_normal_form(String stored, String answered) {
        assertThat(check.answered(field("d", "duration", false), List.of(stored))).isEqualTo(answered);
    }

    @Test
    void a_field_that_is_many_is_answered_as_its_list_in_order_and_the_empty_list_as_empty() {
        assertThat(check.answered(field("m", "boolean", true), List.of("true", "false")))
            .isEqualTo(List.of(true, false));
        assertThat(check.answered(field("m", "text", true), List.of())).isEqualTo(List.of());
        assertThat(check.stored(field("m", "time", true), List.of("01:02:03", "04:05:06.7")))
            .containsExactly("01:02:03.000", "04:05:06.700");
    }

    @Test
    void every_refusal_names_a_path_and_carries_no_value() {
        String secret = "value-that-must-not-travel";
        List<ValueRefusal> found = check.check(List.of(field("t", "time", false), field("m", "text", true)),
            new SentValues(Map.of("t", Optional.of(secret), "m", Optional.of(secret), "x", Optional.of(secret))));
        assertThat(found).isNotEmpty().allSatisfy(refusal -> assertThat(refusal.toString()).doesNotContain(secret));
    }
}
