package ir.sinqro.enigma.engine;


import ir.sinqro.enigma.model.FilterValue;
import ir.sinqro.enigma.model.MultiValue;
import ir.sinqro.enigma.model.RangeValue;
import ir.sinqro.enigma.model.SingleValue;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Converts the loosely typed values of a filter (JSON strings, numbers, booleans) to the type of the
 * entity attribute they are compared with. Immutable and thread-safe.
 */
public final class ValueConverter {

    /** Longest number accepted, and largest exponent: "1e999999999" must not expand to gigabytes. */
    private static final int MAX_NUMBER_LENGTH = 1_000;
    private static final int MAX_NUMBER_SCALE = 1_000;

    private static final Pattern OFFSET = Pattern.compile(".*[+-]\\d{2}:?\\d{2}$");


    // Strict: 2024-02-30 is an error, not the 29th. Requires "uuuu" instead of "yyyy".
    private static final DateTimeFormatter LOCAL_DATE_TIME = new DateTimeFormatterBuilder()
            .appendPattern("uuuu-MM-dd['T'][ ]HH:mm[:ss]")
            .optionalStart().appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true).optionalEnd()
            .toFormatter(Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);

    private static final DateTimeFormatter LOCAL_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);

    private final ConversionStrategy conversions;
    private final ZoneId zoneId;
    private final int maxInSize;


    public Object convertSingle(FilterValue filterValue, Class<?> targetType) {
        requireType(filterValue, FilterValue.ValueType.SINGLE);
        return convertValue(((SingleValue) filterValue).value(), targetType);
    }


    /**
     * @param conversions fallback for types not handled here
     * @param zoneId      zone of date-time strings without an offset
     * @param maxInSize   maximum number of values of an {@code IN} list
     */
    public ValueConverter(ConversionStrategy conversions, ZoneId zoneId, int maxInSize) {
        this.conversions = Objects.requireNonNull(conversions, "conversions must not be null");
        this.zoneId = Objects.requireNonNull(zoneId, "zoneId must not be null");
        if (maxInSize < 1) {
            throw new IllegalArgumentException("maxInSize must be >= 1");
        }
        this.maxInSize = maxInSize;
    }

    public Collection<?> convertMulti(FilterValue filterValue, Class<?> targetType) {
        requireType(filterValue, FilterValue.ValueType.MULTI);
        List<?> values = ((MultiValue) filterValue).values();
        if (values == null || values.isEmpty()) {
            throw new IllegalArgumentException("MULTI value must contain at least one element");
        }
        if (values.size() > maxInSize) {
            throw new IllegalArgumentException(
                    "IN/MULTI list exceeds maximum allowed size of " + maxInSize);
        }
        List<Object> converted = new ArrayList<>(values.size());
        for (Object value : values) {
            converted.add(convertValue(value, targetType));
        }
        return converted;
    }

    public RangeValue requireRange(FilterValue filterValue) {
        requireType(filterValue, FilterValue.ValueType.RANGE);
        return (RangeValue) filterValue;
    }

    public Object convertValue(Object value, Class<?> targetType) {
        if (value == null) {
            return null;
        }
        Objects.requireNonNull(targetType, "targetType must not be null");

        if (Types.wrap(targetType).isInstance(value)) {
            return value;
        }

        try {
            if (value instanceof String strValue) {
                Object temporal = tryConvertTemporal(strValue.trim(), targetType);
                if (temporal != null) {
                    return temporal;
                }
            }

            // Before the numeric branch: boolean.class is a primitive, but not a number.
            if (targetType == Boolean.class || targetType == boolean.class) {
                return parseBoolean(value);
            }

            if (isNumericType(targetType)) {
                return convertNumber(value, targetType);
            }

            if (Enum.class.isAssignableFrom(targetType)) {
                return convertEnum(value, targetType);
            }

            if (targetType == String.class) {
                return value instanceof Enum<?> e ? e.name() : value.toString();
            }

            if (targetType == UUID.class) {
                return UUID.fromString(value.toString().trim());
            }

            if (targetType == Character.class || targetType == char.class) {
                return convertCharacter(value);
            }

            if (conversions.canConvert(value.getClass(), targetType)) {
                return conversions.convert(value, targetType);
            }

            if (!(value instanceof String)) {
                return convertValue(value.toString(), targetType);
            }

            throw new IllegalArgumentException(
                    "Unsupported conversion from " + value.getClass().getSimpleName()
                            + " to " + targetType.getSimpleName());
        } catch (IllegalArgumentException | DateTimeException ex) {
            throw new IllegalArgumentException(
                    "Cannot convert value '" + value + "' to " + targetType.getSimpleName()
                            + ". Cause: " + ex.getMessage(), ex);
        }
    }

    /** Numbers and numeric primitives; {@code boolean} and {@code char} are primitives but not numbers. */
    private static boolean isNumericType(Class<?> targetType) {
        if (Number.class.isAssignableFrom(targetType)) {
            return true;
        }
        return targetType.isPrimitive()
                && targetType != boolean.class
                && targetType != char.class
                && targetType != void.class;
    }

    private Object tryConvertTemporal(String str, Class<?> targetType) {
        if (str.isEmpty()) {
            return null;
        }
        if (targetType == Instant.class) {
            return parseInstant(str);
        }
        if (targetType == LocalDateTime.class) {
            return parseLocalDateTime(str);
        }
        if (targetType == LocalDate.class) {
            return parseLocalDate(str);
        }
        if (targetType == LocalTime.class) {
            return parseLocalTime(str);
        }
        if (targetType == OffsetDateTime.class) {
            return OffsetDateTime.parse(str, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        }
        if (targetType == ZonedDateTime.class) {
            return ZonedDateTime.parse(str, DateTimeFormatter.ISO_ZONED_DATE_TIME);
        }
        return null;
    }

    private Instant parseInstant(String str) {
        if (str.endsWith("Z") || hasOffset(str)) {
            return Instant.parse(str);
        }
        LocalDateTime ldt = parseLocalDateTime(str);
        return ldt.atZone(zoneId).toInstant();
    }

    private LocalDateTime parseLocalDateTime(String str) {
        if (str.contains("T") && (str.endsWith("Z") || hasOffset(str))) {
            return LocalDateTime.ofInstant(Instant.parse(str), zoneId);
        }
        String normalized = str.replace('/', '-');
        if (isDateOnly(normalized)) {
            return LocalDate.parse(normalized, LOCAL_DATE).atStartOfDay();
        }
        return LocalDateTime.parse(normalized, LOCAL_DATE_TIME);
    }

    private LocalDate parseLocalDate(String str) {
        if (str.contains("T") || str.contains(" ")) {
            return parseLocalDateTime(str).toLocalDate();
        }
        return LocalDate.parse(str.replace('/', '-'), LOCAL_DATE);
    }

    private static boolean isDateOnly(String str) {
        return str.length() == 10 && str.indexOf('T') < 0 && str.indexOf(' ') < 0;
    }

    private LocalTime parseLocalTime(String str) {
        if (str.contains("T")) {
            return parseLocalDateTime(str).toLocalTime();
        }
        return LocalTime.parse(str, DateTimeFormatter.ISO_LOCAL_TIME);
    }

    private static boolean hasOffset(String str) {
        return OFFSET.matcher(str).matches();
    }

    private Object convertNumber(Object value, Class<?> targetType) {
        String s = value.toString().trim();
        if (s.isEmpty() || s.length() > MAX_NUMBER_LENGTH) {
            throw new IllegalArgumentException(s.isEmpty() ? "Empty number" : "Number is too long");
        }
        Class<?> type = Types.wrap(targetType);
        try {
            if (type == Double.class) return Double.valueOf(s);
            if (type == Float.class) return Float.valueOf(s);
            if (type == BigDecimal.class || type == Number.class) return decimal(s);
            // Integral types: "5.0" and 5.0 are the number five; 5.5 and overflows are errors.
            if (type == Long.class) return decimal(s).longValueExact();
            if (type == Integer.class) return decimal(s).intValueExact();
            if (type == Short.class) return decimal(s).shortValueExact();
            if (type == Byte.class) return decimal(s).byteValueExact();
            if (type == BigInteger.class) return decimal(s).toBigIntegerExact();
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid number: '" + s + "'", ex);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(
                    "Number '" + s + "' does not fit into " + type.getSimpleName(), ex);
        }
        if (conversions.canConvert(value.getClass(), targetType)) {
            return conversions.convert(value, targetType);
        }
        throw new IllegalArgumentException("Unsupported number type " + targetType.getName());
    }

    private static BigDecimal decimal(String s) {
        BigDecimal number = new BigDecimal(s);
        if (Math.abs((long) number.scale()) > MAX_NUMBER_SCALE) {
            throw new IllegalArgumentException("Exponent out of range: '" + s + "'");
        }
        return number;
    }

    private static Character convertCharacter(Object value) {
        String s = value.toString();
        if (s.length() != 1) {
            throw new IllegalArgumentException("Expected a single character");
        }
        return s.charAt(0);
    }

    private static Boolean parseBoolean(Object value) {
        if (value instanceof Boolean b) {
            return b;
        }
        String s = value.toString().trim().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "true", "1", "yes", "y", "on" -> Boolean.TRUE;
            case "false", "0", "no", "n", "off" -> Boolean.FALSE;
            default -> throw new IllegalArgumentException("Cannot parse boolean from: '" + value + "'");
        };
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object convertEnum(Object value, Class<?> targetType) {
        Class<? extends Enum> enumType = (Class<? extends Enum>) targetType;
        String name = value.toString().trim();
        Enum caseInsensitive = null;
        for (Enum constant : enumType.getEnumConstants()) {
            if (constant.name().equals(name)) {
                return constant;
            }
            if (caseInsensitive == null && constant.name().equalsIgnoreCase(name)) {
                caseInsensitive = constant;
            }
        }
        if (caseInsensitive == null) {
            throw new IllegalArgumentException(
                    "Unknown enum constant '" + name + "' for " + enumType.getSimpleName());
        }
        return caseInsensitive;
    }

    private static void requireType(FilterValue filterValue, FilterValue.ValueType expected) {
        if (filterValue == null) {
            throw new IllegalArgumentException("FilterValue must not be null");
        }
        if (filterValue.type() != expected) {
            throw new IllegalArgumentException(
                    "Expected " + expected + " value, got " + filterValue.type());
        }
    }

    /**
     * Adapts a selected value to the declared type of a DTO field, e.g. an enum attribute to a
     * {@code String} field.
     */
    Object adapt(Object value, Class<?> targetType) {
        if (value == null || Types.wrap(targetType).isInstance(value)) {
            return value;
        }
        if (conversions.canConvert(value.getClass(), targetType)) {
            return conversions.convert(value, targetType);
        }
        return convertValue(value, targetType);
    }
}
