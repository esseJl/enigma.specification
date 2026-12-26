package ir.sinqro.enigma.engine;

import java.util.Map;

/** Primitive/wrapper bookkeeping. */
final class Types {

    private static final Map<Class<?>, Class<?>> WRAPPERS = Map.of(
            boolean.class, Boolean.class, byte.class, Byte.class, char.class, Character.class,
            short.class, Short.class, int.class, Integer.class, long.class, Long.class,
            float.class, Float.class, double.class, Double.class);

    private Types() {
    }

    static Class<?> wrap(Class<?> type) {
        return WRAPPERS.getOrDefault(type, type);
    }
}
