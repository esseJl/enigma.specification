package ir.sinqro.enigma.metadata;

import ir.sinqro.enigma.exception.QueryRuleException;

/**
 * Checked conversions from query results to DTO field types; called by generated code.
 * <p>
 * Primitives accept the same widening conversions as an assignment, and {@code null} becomes the
 * default value of the type.
 */
public final class Values {

    private Values() {
    }

    public static <V> V cast(Object value, Class<V> type, String field) {
        if (value != null && !type.isInstance(value)) {
            throw mismatch(value, type, field);
        }
        return type.cast(value);
    }

    public static boolean toBoolean(Object value, String field) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        throw mismatch(value, boolean.class, field);
    }

    public static char toChar(Object value, String field) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Character c) {
            return c;
        }
        throw mismatch(value, char.class, field);
    }

    public static byte toByte(Object value, String field) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Byte b) {
            return b;
        }
        throw mismatch(value, byte.class, field);
    }

    public static short toShort(Object value, String field) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Short || value instanceof Byte) {
            return ((Number) value).shortValue();
        }
        throw mismatch(value, short.class, field);
    }

    public static int toInt(Object value, String field) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return ((Number) value).intValue();
        }
        throw mismatch(value, int.class, field);
    }

    public static long toLong(Object value, String field) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte) {
            return ((Number) value).longValue();
        }
        throw mismatch(value, long.class, field);
    }

    public static float toFloat(Object value, String field) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Float || value instanceof Long || value instanceof Integer
                || value instanceof Short || value instanceof Byte) {
            return ((Number) value).floatValue();
        }
        throw mismatch(value, float.class, field);
    }

    public static double toDouble(Object value, String field) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Double || value instanceof Float || value instanceof Long || value instanceof Integer
                || value instanceof Short || value instanceof Byte) {
            return ((Number) value).doubleValue();
        }
        throw mismatch(value, double.class, field);
    }

    private static QueryRuleException mismatch(Object value, Class<?> type, String field) {
        return new QueryRuleException("Cannot set DTO field '" + field + "' of type " + type.getSimpleName()
                + " from a value of type " + value.getClass().getName()
                + ". Declare the field with the type of the entity attribute it is mapped to.");
    }
}
