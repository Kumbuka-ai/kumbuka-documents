/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.adapter.payload;

import ai.kumbuka.documents.domain.CommunityTypeCatalogue;
import ai.kumbuka.documents.domain.CommunityTypeCheck;
import ai.kumbuka.documents.domain.FieldDeclaration;
import ai.kumbuka.documents.domain.Membership;
import ai.kumbuka.documents.domain.SentValues;
import ai.kumbuka.documents.domain.TypeCheck;
import ai.kumbuka.documents.surface.CanonicalValue;
import ai.kumbuka.documents.surface.PlatformAddressForm;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The canonical form of every row of the shared table (DEC-0060 C6), byte
 * for byte: the table is the test data {@code contract/canonical-forms.md}, its
 * 37 rows read here, never copied into code. Each input travels the way of a
 * value on the wire -- read by a reader of this test with the one setting the
 * adapters read a number with (exact decimals; the readers of the adapters
 * themselves are held by {@code WireNumberTest} and {@code McpNumberTest}), closed as {@code values} by {@link ArgumentForm#values}, stored by the
 * type check of the community edition -- and its canonical form is computed
 * from what is stored ({@link CanonicalValue}) and compared with the bytes of
 * the last column. A choice is checked against a membership that declares the
 * names of its own input; row 22, a value of the table and no address of a
 * known service, is stored without the check of its form, which no other row
 * meets.
 */
class CanonicalFormTableTest {

    private static final ObjectMapper WIRE = new ObjectMapper()
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final Pattern LITERAL = Pattern.compile("`([^`]*)`");
    private static final Pattern POINT = Pattern.compile("U\\+([0-9A-F]{4,6})");
    private static final int ROWS = 37;
    private static final String TABLE_VALUE = "22";

    private final TypeCheck check = new CommunityTypeCheck(new CommunityTypeCatalogue(), new PlatformAddressForm());

    @Test
    void every_row_of_the_table_has_its_canonical_form_byte_for_byte() throws IOException {
        List<String> rows = rows();
        assertThat(rows).as("the rows of the table").hasSize(ROWS);
        List<String> numbers = new ArrayList<>();
        for (String row : rows) {
            String[] cells = row.substring(2, row.length() - 2).split(" \\| ", -1);
            assertThat(cells).as("a row of five cells: " + row).hasSize(5);
            String number = cells[0];
            numbers.add(number);
            String type = cells[1];
            boolean many = "yes".equals(cells[2]);
            Object value = wire(input(cells[3]));
            List<String> choices = "choice".equals(type) ? names(value) : List.of();
            Membership member = new Membership(UUID.randomUUID(), "f", type, many, false, FieldDeclaration.CALLER,
                choices);
            if (!TABLE_VALUE.equals(number)) {
                assertThat(check.check(List.of(member), new SentValues(Map.of("f", Optional.of(value)))))
                    .as("row " + number + " passes the type check").isEmpty();
            }
            byte[] canonical = CanonicalValue.of(type, many, check.stored(member, value));
            assertThat(HexFormat.of().formatHex(canonical)).as("row " + number + ": " + row)
                .isEqualTo(HexFormat.of().formatHex(expected(cells[4])));
        }
        assertThat(numbers).as("rows 1 to 37 in order").isEqualTo(IntStream.rangeClosed(1, ROWS)
            .mapToObj(Integer::toString).toList());
    }

    /** The rows of the table, from the test data. */
    private static List<String> rows() throws IOException {
        try (InputStream in = CanonicalFormTableTest.class.getResourceAsStream("/contract/canonical-forms.md")) {
            assertThat(in).as("the test data contract/canonical-forms.md").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                .filter(line -> line.matches("\\| \\d+ \\|.*")).toList();
        }
    }

    /**
     * The JSON text of an input cell: a literal in backticks as it stands; a
     * cell in words as the JSON string of the characters it names, each
     * literal in backticks and each {@code U+XXXX}, in their order.
     */
    private static String input(String cell) {
        if (cell.startsWith("`") && cell.endsWith("`") && cell.indexOf('`', 1) == cell.length() - 1) {
            return cell.substring(1, cell.length() - 1);
        }
        StringBuilder text = new StringBuilder();
        Matcher parts = Pattern.compile("`([^`]*)`|U\\+([0-9A-F]{4,6})").matcher(cell);
        while (parts.find()) {
            if (parts.group(1) != null) {
                text.append(parts.group(1));
            } else {
                text.appendCodePoint(Integer.parseInt(parts.group(2), 16));
            }
        }
        try {
            return WIRE.writeValueAsString(text.toString());
        } catch (IOException unwritable) {
            throw new IllegalStateException(unwritable);
        }
    }

    /** The value of a JSON text as the adapters hand it on as a member of {@code values}. */
    private static Object wire(String json) throws IOException {
        Object read = WIRE.readValue(json, Object.class);
        return ArgumentForm.values(Map.of("values", Map.of("f", read))).fields().get("f").orElseThrow();
    }

    /** The names a choice of the table sends, which the membership of its row declares. */
    private static List<String> names(Object value) {
        return value instanceof List<?> list ? list.stream().map(String.class::cast).toList()
            : List.of((String) value);
    }

    /** The bytes of an expected cell: the hex the cell names, or the UTF-8 of the literal in backticks. */
    private static byte[] expected(String cell) {
        Matcher literal = LITERAL.matcher(cell);
        if (cell.startsWith("hex")) {
            assertThat(literal.find()).as("the bytes of " + cell).isTrue();
            return HexFormat.of().parseHex(literal.group(1).replace(" ", ""));
        }
        assertThat(literal.matches()).as("a literal cell " + cell).isTrue();
        assertThat(POINT.matcher(cell).find()).as("no code point named in a literal cell").isFalse();
        return literal.group(1).getBytes(StandardCharsets.UTF_8);
    }
}
