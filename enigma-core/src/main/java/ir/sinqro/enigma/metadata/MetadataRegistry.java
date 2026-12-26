package ir.sinqro.enigma.metadata;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.model.FieldMeta;

import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;

/**
 * The generated {@link TypeMetadata} of an application, by class. Immutable and thread-safe.
 */
public final class MetadataRegistry {

    private static final System.Logger LOG = System.getLogger(MetadataRegistry.class.getName());

    private final Map<Class<?>, TypeMetadata<?>> types;

    private MetadataRegistry(Map<Class<?>, TypeMetadata<?>> types) {
        this.types = Map.copyOf(types);
    }

    /** Collects the metadata registered as services and visible to {@code classLoader}. */
    public static MetadataRegistry load(ClassLoader classLoader) {
        Map<Class<?>, TypeMetadata<?>> types = new LinkedHashMap<>();
        @SuppressWarnings("rawtypes")
        Iterator<TypeMetadata> services = ServiceLoader.load(TypeMetadata.class, classLoader).iterator();
        while (true) {
            try {
                if (!services.hasNext()) {
                    break;
                }
                TypeMetadata<?> metadata = services.next();
                types.putIfAbsent(metadata.type(), metadata);
            } catch (ServiceConfigurationError | NoClassDefFoundError stale) {
                // An entry left behind by an incremental build. If the class is in use after all,
                // require() reports it.
                LOG.log(System.Logger.Level.WARNING, "Skipping unusable Enigma metadata: " + stale.getMessage());
            }
        }
        return new MetadataRegistry(types);
    }

    /** A registry of exactly the given metadata. */
    public static MetadataRegistry of(Collection<? extends TypeMetadata<?>> metadata) {
        Map<Class<?>, TypeMetadata<?>> types = new LinkedHashMap<>();
        for (TypeMetadata<?> m : metadata) {
            types.putIfAbsent(m.type(), m);
        }
        return new MetadataRegistry(types);
    }

    public boolean contains(Class<?> type) {
        return types.containsKey(type);
    }

    public int size() {
        return types.size();
    }

    /**
     * Metadata of {@code type}.
     *
     * @throws IllegalStateException if none was generated
     */
    @SuppressWarnings("unchecked")
    public <T> TypeMetadata<T> require(Class<T> type) {
        Objects.requireNonNull(type, "type must not be null");
        TypeMetadata<?> metadata = types.get(type);
        if (metadata == null) {
            throw new IllegalStateException("No Enigma metadata for " + type.getName()
                    + ". Annotate the class with @DtoMapper (or @Entity) and compile it with the annotation"
                    + " processor ir.sinqro.enigma:enigma-processor on the annotation processor path.");
        }
        return (TypeMetadata<T>) metadata;
    }

    /**
     * Resolves a field name received from a client.
     *
     * @param usage what the field is needed for, for the error message
     * @throws QueryRuleException if the field is not part of {@code type} or may not be queried
     */
    public FieldMeta requireAllowed(String clientField, Class<?> type, String usage) {
        if (clientField == null || clientField.isBlank()) {
            throw new QueryRuleException(usage + " field must not be blank");
        }
        TypeMetadata<?> metadata = require(type);
        FieldMeta field = metadata.fields().get(clientField);
        if (field == null) {
            throw new QueryRuleException("Field '" + clientField + "' is not part of the declared projection for "
                    + metadata.entityType().getSimpleName() + " and cannot be used for " + usage);
        }
        if (field.disabled()) {
            String reason = field.disableReason() == null || field.disableReason().isBlank()
                    ? "" : ": " + field.disableReason();
            throw new QueryRuleException("Field '" + clientField + "' is disabled" + reason
                    + " and cannot be used for " + usage);
        }
        return field;
    }
}
