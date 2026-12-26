package ir.sinqro.enigma.engine;

/**
 * Extension point for value types Enigma does not convert itself, typically backed by the
 * conversion service of the host framework. Implementations must be thread-safe.
 */
public interface ConversionStrategy {

    /** Converts nothing. */
    ConversionStrategy NONE = new ConversionStrategy() {
        @Override
        public boolean canConvert(Class<?> source, Class<?> target) {
            return false;
        }

        @Override
        public Object convert(Object value, Class<?> target) {
            throw new IllegalArgumentException("No conversion to " + target.getName());
        }
    };

    boolean canConvert(Class<?> source, Class<?> target);

    /** Only called after {@link #canConvert} returned {@code true}. */
    Object convert(Object value, Class<?> target);
}
