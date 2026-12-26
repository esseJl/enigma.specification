package ir.sinqro.enigma.metadata;

import ir.sinqro.enigma.model.FieldMeta;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Builds {@link TypeMetadata#fields()}; called by generated code. Not thread-safe. */
public final class FieldTable {

    private final Map<String, FieldMeta> fields = new LinkedHashMap<>();

    public FieldTable field(String name, String entityPath, boolean throughCollection) {
        fields.put(name, new FieldMeta(name, entityPath, false, null, throughCollection));
        return this;
    }

    public FieldTable disabled(String name, String entityPath, boolean throughCollection, String reason) {
        fields.put(name, new FieldMeta(name, entityPath, true, reason, throughCollection));
        return this;
    }

    /** Lets clients use the unambiguous last segment of a nested field name. */
    public FieldTable alias(String alias, String name) {
        fields.putIfAbsent(alias, fields.get(name));
        return this;
    }

    public Map<String, FieldMeta> build() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }
}
