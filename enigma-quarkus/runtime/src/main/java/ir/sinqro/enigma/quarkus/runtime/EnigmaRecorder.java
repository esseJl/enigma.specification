package ir.sinqro.enigma.quarkus.runtime;

import io.quarkus.runtime.RuntimeValue;
import io.quarkus.runtime.annotations.Recorder;
import ir.sinqro.enigma.metadata.MetadataRegistry;
import ir.sinqro.enigma.metadata.TypeMetadata;

import java.util.ArrayList;
import java.util.List;

/** Creates the metadata registry from the classes found by the build; nothing is searched at runtime. */
@Recorder
public class EnigmaRecorder {

    /** @param metadata instances of the classes written by the annotation processor */
    public RuntimeValue<MetadataRegistry> registry(List<RuntimeValue<?>> metadata) {
        List<TypeMetadata<?>> types = new ArrayList<>(metadata.size());
        for (RuntimeValue<?> value : metadata) {
            types.add((TypeMetadata<?>) value.getValue());
        }
        return new RuntimeValue<>(MetadataRegistry.of(types));
    }
}
