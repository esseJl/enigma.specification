package ir.sinqro.enigma.quarkus.runtime;

import ir.sinqro.enigma.metadata.MetadataRegistry;
import ir.sinqro.enigma.metadata.TypeMetadata;

import java.util.ArrayList;
import java.util.List;

/** Creates the metadata registry from the classes found by the build; nothing is searched at runtime. */
public final class GeneratedMetadata {

    private GeneratedMetadata() {
    }

    /**
     * Called during static initialization, which a native image executes at build time.
     *
     * @param metadata implementations of {@link TypeMetadata} written by the annotation processor
     */
    public static MetadataRegistry registry(List<Class<?>> metadata) {
        List<TypeMetadata<?>> types = new ArrayList<>(metadata.size());
        for (Class<?> type : metadata) {
            try {
                types.add((TypeMetadata<?>) type.getDeclaredConstructor().newInstance());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Cannot create the Enigma metadata " + type.getName(), e);
            }
        }
        return MetadataRegistry.of(types);
    }
}
