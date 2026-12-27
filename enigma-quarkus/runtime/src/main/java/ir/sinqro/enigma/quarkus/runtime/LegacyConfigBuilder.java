package ir.sinqro.enigma.quarkus.runtime;

import io.quarkus.runtime.configuration.ConfigBuilder;
import io.smallrye.config.FallbackConfigSourceInterceptor;
import io.smallrye.config.SmallRyeConfigBuilder;

/** Reads settings under the prefix {@code enigma.} of version 3.0.0 where {@code quarkus.enigma.} is not set. */
public class LegacyConfigBuilder implements ConfigBuilder {

    private static final String QUARKUS = "quarkus.";
    private static final String PREFIX = QUARKUS + "enigma.";

    @Override
    public SmallRyeConfigBuilder configBuilder(SmallRyeConfigBuilder builder) {
        return builder.withInterceptors(new FallbackConfigSourceInterceptor(
                name -> name.startsWith(PREFIX) ? name.substring(QUARKUS.length()) : name));
    }
}
