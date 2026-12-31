/*
 * Copyright (c) 2026 JBAConsult - Architekturberatung Johannes Bayer-Albert
 * SPDX-License-Identifier: AGPL-3.0-only
 * This file is part of Kumbuka and is licensed under the GNU Affero
 * General Public License v3.0 only. See the LICENSE file in the
 * repository root for the full licence text.
 */
package ai.kumbuka.documents.domain;

import io.quarkus.arc.DefaultBean;
import jakarta.enterprise.context.ApplicationScoped;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The type check of the community edition (DEC-0060 C5, C7, C8, C12, C13;
 * REA-0002 S3): the types of {@link CommunityTypeCatalogue}, each with its
 * wire form, its bounds, the form it is stored in and the form an answer
 * carries. A type the catalogue of the build does not carry, or that this
 * check holds no form of, is refused as such, naming the field; the community
 * code holds no other knowledge of a type of another edition.
 *
 * <p><strong>The refusals</strong>, each with its path {@code values.<field>},
 * or {@code values.<field>.<position>} for one element of a list, and never a
 * value: a field the schema version does not declare,
 * {@code ARGUMENT_UNKNOWN}, whose path the refusal of the call does not
 * repeat ({@link ValueRefusal#of}); a required field without a value after the call
 * ({@link #missing}), and a field that is many and required sent as the
 * empty list, {@code ARGUMENT_MISSING}; a name outside the values of a
 * choice, {@code VALUE_UNDECLARED}; every other case, {@code ARGUMENT_INVALID}:
 * a field maintained by machine, a type the build does not carry, a list at a
 * field that is not many or anything but a list at one that is, a value of
 * another JSON type or of another form, a value outside its bounds, and a
 * repeated value in the list of a choice or a reference (DEC-0060 C2).
 *
 * <p><strong>The forms</strong>, from the wire, stored, answered:
 * <ul>
 *   <li>boolean: a JSON boolean; {@code true} or {@code false}; a JSON boolean.</li>
 *   <li>number: a JSON number, read by the adapter from its literal as an exact
 *       decimal ({@link BigDecimal}), never through a binary floating point
 *       value (C12), a number sent as a text refused; the decimal in plain
 *       notation with the scale it was sent with, at most
 *       {@value #NUMBER_MAXIMUM} characters, a bound against a short literal
 *       such as {@code 1e999999999} whose plain notation no store could hold,
 *       decided from precision and scale before it is ever written
 *       ({@link DecimalForm});
 *       a JSON number in plain notation with the stored scale.</li>
 *   <li>date: {@code YYYY-MM-DD}, a day of the calendar; as sent; as stored.</li>
 *   <li>datetime: the date-time of RFC 3339, {@code T} and {@code Z} also in
 *       lower case, at most three digits of the fraction of a second, any
 *       offset, a second of 60 refused, converted to UTC without loss, within
 *       {@code 0001-01-01T00:00:00.000Z} to {@code 9999-12-31T23:59:59.999Z};
 *       {@code YYYY-MM-DDTHH:MM:SS.sssZ} in UTC (C6); as stored.</li>
 *   <li>time: {@code HH:MM:SS} with at most three digits of the fraction of a
 *       second and no offset, {@code 00:00:00} to {@code 23:59:59.999};
 *       {@code HH:MM:SS.sss} (C6); as stored.</li>
 *   <li>duration: {@code P[nD][T[nH][nM][n[.f]S]]} with at least one
 *       component, whole numbers for days, hours and minutes, at most three
 *       digits of a fraction on the seconds alone, no sign, a day of 24 hours,
 *       each component at most {@value #COMPONENT_DIGITS} digits once its
 *       leading zeros are left out, counted before it is read as a number,
 *       at most {@value Long#MAX_VALUE} milliseconds, summed with exact
 *       arithmetic; its whole number of
 *       milliseconds; its normal form (C13): days, then hours below 24,
 *       minutes below 60 and seconds below 60, a fraction only where it is not
 *       zero and without trailing zeros, every component of zero left out, and
 *       {@code PT0S} for zero.</li>
 *   <li>text: a JSON string of at most {@value #TEXT_MAXIMUM} characters
 *       (code points), without U+0000, which no text column of the store
 *       holds; as sent, never normalised; as stored.</li>
 *   <li>choice: a JSON string, a name of the values of the choice the
 *       membership declares; as sent; as stored.</li>
 *   <li>ref: a JSON string in the form of a platform address
 *       ({@link AddressForm}), its form alone; as sent; as stored. Which
 *       targets its field takes, and the edge each element becomes, are
 *       decided after this check ({@link FieldReferences}).</li>
 *   <li>secret_ref: a JSON string of 1 to 255 ASCII letters, digits and
 *       {@code . _ / : -} (C8), a name, never resolved; as sent; as stored.</li>
 * </ul>
 *
 * <p>A default bean: an edition that carries more types brings its own
 * {@link TypeCheck} and this one stands down.
 */
@DefaultBean
@ApplicationScoped
public class CommunityTypeCheck implements TypeCheck {

    /** The most characters (code points) a text holds (DEC-0060 C7). */
    public static final int TEXT_MAXIMUM = 4096;

    /** The most characters the plain notation of a number holds, the sign and the point included. */
    public static final int NUMBER_MAXIMUM = DecimalForm.PLAIN_MAXIMUM;

    private static final Pattern DATE = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");
    /** The time of day of a date-time, after its {@code T}: the time with its fraction, then the offset. */
    private static final Pattern CLOCK_AND_OFFSET = Pattern.compile("(\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d{1,3}))?"
        + "([Zz]|[+-]\\d{2}:\\d{2})");
    private static final int DATE_LENGTH = 10;
    private static final Pattern TIME = Pattern.compile("(\\d{2}):(\\d{2}):(\\d{2})(?:\\.(\\d{1,3}))?");
    /** The days of a duration, and what follows its {@code T}, which {@link #DURATION_TIME} reads. */
    private static final Pattern DURATION = Pattern.compile("P(?:(\\d+)D)?(?:T([0-9HMS.]+))?");
    /** The hours, the minutes and the seconds of a duration after its {@code T}, each where it is given. */
    private static final Pattern DURATION_TIME = Pattern.compile("(?:(\\d+)H)?(?:(\\d+)M)?"
        + "(?:(\\d+)(?:\\.(\\d{1,3}))?S)?");
    private static final Pattern SECRET = Pattern.compile("[A-Za-z0-9._/:-]{1,255}");

    private static final Instant EARLIEST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59.999Z");
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'",
        Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss.SSS", Locale.ROOT);

    private static final long SECOND = 1_000L;
    private static final long MINUTE = 60 * SECOND;
    private static final long HOUR = 60 * MINUTE;
    private static final long DAY = 24 * HOUR;
    private static final int HOURS = 24;
    private static final int SIXTY = 60;
    private static final int MILLIS_DIGITS = 3;
    /** The most significant digits a component of a duration holds: as many as {@value Long#MAX_VALUE} has. */
    private static final int COMPONENT_DIGITS = 19;

    private static final String BOOLEAN = "boolean";
    private static final String NUMBER = "number";
    private static final String DATE_TYPE = "date";
    private static final String DATETIME_TYPE = "datetime";
    private static final String TIME_TYPE = "time";
    private static final String DURATION_TYPE = "duration";
    private static final String TEXT = "text";
    private static final String CHOICE = "choice";
    private static final String REF = "ref";
    private static final String SECRET_REF = "secret_ref";

    /** The types this check holds a form of: the community part of the catalogue (DEC-0060 C1). */
    private static final Set<String> FORMS = Set.of(BOOLEAN, NUMBER, DATE_TYPE, DATETIME_TYPE, TIME_TYPE,
        DURATION_TYPE, TEXT, CHOICE, REF, SECRET_REF);

    private final TypeCatalogue catalogue;
    private final AddressForm addresses;

    public CommunityTypeCheck(TypeCatalogue catalogue, AddressForm addresses) {
        this.catalogue = catalogue;
        this.addresses = addresses;
    }

    @Override
    public List<ValueRefusal> check(List<Membership> members, SentValues sent) {
        Map<String, Membership> byName = members.stream()
            .collect(Collectors.toMap(Membership::name, Function.identity()));
        List<ValueRefusal> refusals = new ArrayList<>();
        sent.fields().forEach((name, tree) -> {
            String path = SentValues.ARGUMENT + "." + name;
            Membership member = byName.get(name);
            if (member == null) {
                refusals.add(new ValueRefusal(DocumentsException.Reason.ARGUMENT_UNKNOWN, path));
            } else if (!member.byCaller() || !carried(member.type())) {
                refusals.add(invalid(path));
            } else {
                tree.ifPresent(value -> field(member, value, refusals));
            }
        });
        return List.copyOf(refusals);
    }

    /**
     * {@inheritDoc} A required field missing after the call is
     * {@code ARGUMENT_MISSING} naming {@code values.<field>}; a field
     * maintained by machine is no field a caller writes, so it is never
     * missing here (the meta-schema excludes {@code required} beside it).
     */
    @Override
    public List<ValueRefusal> missing(List<Membership> members, Set<String> held) {
        return members.stream().filter(member -> member.required() && member.byCaller()
                && !held.contains(member.name()))
            .map(member -> new ValueRefusal(DocumentsException.Reason.ARGUMENT_MISSING, member.path())).toList();
    }

    /** Whether the build carries {@code type} and this check holds a form of it. */
    private boolean carried(String type) {
        return catalogue.types().contains(type) && FORMS.contains(type);
    }

    /** The refusals of the value {@code value} of {@code member}, a field the caller writes. */
    private void field(Membership member, Object value, List<ValueRefusal> refusals) {
        String path = member.path();
        if (!member.many()) {
            if (value instanceof List<?>) {
                refusals.add(invalid(path));
            } else {
                element(member, value, path).ifPresent(refusals::add);
            }
            return;
        }
        if (!(value instanceof List<?> elements)) {
            refusals.add(invalid(path));
            return;
        }
        if (elements.isEmpty() && member.required()) {
            refusals.add(new ValueRefusal(DocumentsException.Reason.ARGUMENT_MISSING, path));
        }
        boolean distinct = CHOICE.equals(member.type()) || REF.equals(member.type());
        Set<Object> seen = new HashSet<>();
        for (int position = 0; position < elements.size(); position++) {
            Object item = elements.get(position);
            String at = path + "." + position;
            Optional<ValueRefusal> refused = item == null ? Optional.of(invalid(at)) : element(member, item, at);
            if (refused.isPresent()) {
                refusals.add(refused.get());
            } else if (distinct && !seen.add(item)) {
                refusals.add(invalid(at));
            }
        }
    }

    /** The refusal of one element {@code value} of {@code member} at {@code path}; empty where it is of its form. */
    private Optional<ValueRefusal> element(Membership member, Object value, String path) {
        boolean valid = switch (member.type()) {
            case BOOLEAN -> value instanceof Boolean;
            case NUMBER -> value instanceof BigDecimal number && DecimalForm.fits(number);
            case DATE_TYPE -> value instanceof String text && date(text).isPresent();
            case DATETIME_TYPE -> value instanceof String text && instant(text).isPresent();
            case TIME_TYPE -> value instanceof String text && time(text).isPresent();
            case DURATION_TYPE -> value instanceof String text && millis(text).isPresent();
            case TEXT -> value instanceof String text && text.indexOf('\u0000') < 0
                && text.codePointCount(0, text.length()) <= TEXT_MAXIMUM;
            case REF -> value instanceof String text && addresses.accepts(text);
            case SECRET_REF -> value instanceof String text && SECRET.matcher(text).matches();
            case CHOICE -> value instanceof String;
            default -> false;
        };
        if (CHOICE.equals(member.type()) && value instanceof String text && !member.choices().contains(text)) {
            return Optional.of(new ValueRefusal(DocumentsException.Reason.VALUE_UNDECLARED, path));
        }
        return valid ? Optional.empty() : Optional.of(invalid(path));
    }

    @Override
    public List<String> stored(Membership member, Object value) {
        if (!member.many()) {
            return List.of(storedElement(member.type(), value));
        }
        List<String> stored = new ArrayList<>();
        for (Object element : (List<?>) value) {
            stored.add(storedElement(member.type(), element));
        }
        return List.copyOf(stored);
    }

    /** One element as stored; called only for an element {@link #check} refused nothing of. */
    private String storedElement(String type, Object value) {
        return switch (type) {
            case NUMBER -> ((BigDecimal) value).toPlainString();
            case DATETIME_TYPE -> UTC.format(instant((String) value).orElseThrow(() -> unchecked(type)));
            case TIME_TYPE -> CLOCK.format(time((String) value).orElseThrow(() -> unchecked(type)));
            case DURATION_TYPE -> Long.toString(millis((String) value).orElseThrow(() -> unchecked(type)));
            case BOOLEAN -> value.toString();
            case DATE_TYPE, TEXT, CHOICE, REF, SECRET_REF -> (String) value;
            default -> throw unchecked(type);
        };
    }

    @Override
    public Object answered(Membership member, List<String> stored) {
        if (member.many()) {
            return stored.stream().map(element -> answeredElement(member.type(), element)).toList();
        }
        if (stored.size() != 1) {
            throw new IllegalStateException("a field that is not many holds one element, and holds "
                + stored.size());
        }
        return answeredElement(member.type(), stored.get(0));
    }

    /** One stored element as an answer carries it. */
    private static Object answeredElement(String type, String stored) {
        return switch (type) {
            case BOOLEAN -> Boolean.valueOf(stored);
            case NUMBER -> new BigDecimal(stored);
            case DURATION_TYPE -> normal(Long.parseLong(stored));
            default -> stored;
        };
    }

    /** The day {@code text} names in the form {@code YYYY-MM-DD}; empty where it names none. */
    private static Optional<LocalDate> date(String text) {
        Matcher form = DATE.matcher(text);
        if (!form.matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDate.of(Integer.parseInt(form.group(1)), Integer.parseInt(form.group(2)),
                Integer.parseInt(form.group(3))));
        } catch (DateTimeException none) {
            return Optional.empty();
        }
    }

    /**
     * The instant {@code text} names in the date-time form of RFC 3339 with
     * at most three digits of the fraction, within the bounds of C7; empty
     * where it names none, a second of 60 among them. The offset is
     * subtracted from the local time by hand, since RFC 3339 admits offsets
     * up to 23:59 and the zone offsets of Java stop at 18:00.
     */
    static Optional<Instant> instant(String text) {
        if (text.length() <= DATE_LENGTH || "Tt".indexOf(text.charAt(DATE_LENGTH)) < 0) {
            return Optional.empty();
        }
        Optional<LocalDate> day = date(text.substring(0, DATE_LENGTH));
        Matcher clock = CLOCK_AND_OFFSET.matcher(text.substring(DATE_LENGTH + 1));
        if (day.isEmpty() || !clock.matches()) {
            return Optional.empty();
        }
        try {
            LocalDateTime local = LocalDateTime.of(day.get(), LocalTime.of(Integer.parseInt(clock.group(1)),
                Integer.parseInt(clock.group(2)), Integer.parseInt(clock.group(3)),
                millisOf(clock.group(4)) * 1_000_000));
            Optional<Integer> offset = offset(clock.group(5));
            if (offset.isEmpty()) {
                return Optional.empty();
            }
            Instant at = local.toInstant(ZoneOffset.UTC).minusSeconds(offset.get());
            return at.isBefore(EARLIEST) || at.isAfter(LATEST) ? Optional.empty() : Optional.of(at);
        } catch (DateTimeException none) {
            return Optional.empty();
        }
    }

    /**
     * The offset {@code text} names in seconds east of UTC: {@code Z} or
     * {@code z} zero, {@code +HH:MM} and {@code -HH:MM} with hours below 24
     * and minutes below 60; empty for any other.
     */
    private static Optional<Integer> offset(String text) {
        if ("Z".equalsIgnoreCase(text)) {
            return Optional.of(0);
        }
        int hours = Integer.parseInt(text.substring(1, 3));
        int minutes = Integer.parseInt(text.substring(4, 6));
        if (hours >= HOURS || minutes >= SIXTY) {
            return Optional.empty();
        }
        int seconds = (hours * SIXTY + minutes) * SIXTY;
        return Optional.of(text.charAt(0) == '-' ? -seconds : seconds);
    }

    /** The time of day {@code text} names as {@code HH:MM:SS} with at most three digits of the fraction. */
    static Optional<LocalTime> time(String text) {
        Matcher form = TIME.matcher(text);
        if (!form.matches()) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalTime.of(Integer.parseInt(form.group(1)), Integer.parseInt(form.group(2)),
                Integer.parseInt(form.group(3)), millisOf(form.group(4)) * 1_000_000));
        } catch (DateTimeException none) {
            return Optional.empty();
        }
    }

    /**
     * The whole number of milliseconds of the duration {@code text} names, at
     * most {@value Long#MAX_VALUE}; empty where it names none: no component,
     * a {@code T} without a component after it, a sign, a year, a month or a
     * week, a fraction on a component but the seconds, more than three digits
     * of a fraction.
     */
    static Optional<Long> millis(String text) {
        Matcher form = DURATION.matcher(text);
        if (!form.matches() || (form.group(1) == null && form.group(2) == null)) {
            return Optional.empty();
        }
        Optional<Long> total = component(form.group(1), DAY);
        if (form.group(2) != null) {
            Matcher time = DURATION_TIME.matcher(form.group(2));
            if (!time.matches() || (time.group(1) == null && time.group(2) == null && time.group(3) == null)) {
                return Optional.empty();
            }
            total = sum(sum(sum(total, component(time.group(1), HOUR)), component(time.group(2), MINUTE)),
                sum(component(time.group(3), SECOND), Optional.of((long) millisOf(time.group(4)))));
        }
        return total;
    }

    /**
     * A whole component of a duration in milliseconds, zero where the duration
     * leaves it out; empty where its digits, leading zeros aside, are more than
     * {@value #COMPONENT_DIGITS} or it exceeds {@value Long#MAX_VALUE}
     * milliseconds. The digits are counted before any number is formed, so a
     * component of any length costs no arithmetic beyond its count.
     */
    private static Optional<Long> component(String digits, long unit) {
        if (digits == null) {
            return Optional.of(0L);
        }
        int first = 0;
        while (first < digits.length() - 1 && digits.charAt(first) == '0') {
            first++;
        }
        if (digits.length() - first > COMPONENT_DIGITS) {
            return Optional.empty();
        }
        try {
            return Optional.of(Math.multiplyExact(Long.parseLong(digits, first, digits.length(), 10), unit));
        } catch (ArithmeticException | NumberFormatException beyond) {
            return Optional.empty();
        }
    }

    /** The sum of two parts of a duration; empty where either is or where it exceeds {@value Long#MAX_VALUE}. */
    private static Optional<Long> sum(Optional<Long> one, Optional<Long> other) {
        if (one.isEmpty() || other.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Math.addExact(one.get(), other.get()));
        } catch (ArithmeticException beyond) {
            return Optional.empty();
        }
    }

    /** The milliseconds of a fraction of a second of at most three digits; zero where there is none. */
    private static int millisOf(String fraction) {
        if (fraction == null) {
            return 0;
        }
        StringBuilder digits = new StringBuilder(fraction);
        while (digits.length() < MILLIS_DIGITS) {
            digits.append('0');
        }
        return Integer.parseInt(digits.toString());
    }

    /** The normal form of a duration of {@code millis} milliseconds (DEC-0060 C13). */
    static String normal(long millis) {
        if (millis == 0) {
            return "PT0S";
        }
        long days = millis / DAY;
        StringBuilder text = new StringBuilder("P");
        if (days > 0) {
            text.append(days).append('D');
        }
        long rest = millis % DAY;
        if (rest > 0) {
            text.append('T');
            appendUnit(text, rest / HOUR, 'H');
            appendUnit(text, rest % HOUR / MINUTE, 'M');
            long seconds = rest % MINUTE;
            if (seconds > 0) {
                text.append(seconds / SECOND).append(fraction(seconds % SECOND)).append('S');
            }
        }
        return text.toString();
    }

    /** Appends {@code count} and {@code unit} where {@code count} is not zero. */
    private static void appendUnit(StringBuilder text, long count, char unit) {
        if (count > 0) {
            text.append(count).append(unit);
        }
    }

    /**
     * The fraction of a second of {@code millis} milliseconds: a point and its
     * digits without trailing zeros, in ASCII digits whatever the default
     * locale of the JVM.
     */
    private static String fraction(long millis) {
        if (millis == 0) {
            return "";
        }
        String digits = String.format(Locale.ROOT, "%03d", millis);
        int end = digits.length();
        while (digits.charAt(end - 1) == '0') {
            end--;
        }
        return "." + digits.substring(0, end);
    }

    private static ValueRefusal invalid(String path) {
        return new ValueRefusal(DocumentsException.Reason.ARGUMENT_INVALID, path);
    }

    private static IllegalStateException unchecked(String type) {
        return new IllegalStateException("a value of type " + type + " is stored only once the check took it");
    }
}
