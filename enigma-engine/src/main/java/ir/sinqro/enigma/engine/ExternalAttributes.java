package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.external.ExternalAttribute;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * The {@link ExternalAttribute}s of one execution. The values of each are read at most once, when it is used
 * for the first time. Not thread-safe.
 */
final class ExternalAttributes {

    private final Map<String, ExternalAttribute<?>> attributes = new HashMap<>();
    private final Map<String, ExternalValues> used = new HashMap<>();

    /** Of several attributes with the same name, the last one counts. */
    void add(Collection<? extends ExternalAttribute<?>> added) {
        added.forEach(attribute -> attributes.put(attribute.name(), attribute));
    }

    /** {@code null} if {@code name} is no external attribute. */
    ExternalValues find(String name) {
        ExternalAttribute<?> attribute = attributes.get(name);
        return attribute == null ? null : used.computeIfAbsent(name, n -> new ExternalValues(attribute));
    }

    /** Those found so far. */
    Map<String, ExternalValues> used() {
        return Map.copyOf(used);
    }
}
