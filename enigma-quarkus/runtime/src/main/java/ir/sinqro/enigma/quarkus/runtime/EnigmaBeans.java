package ir.sinqro.enigma.quarkus.runtime;

import io.quarkus.arc.DefaultBean;
import ir.sinqro.enigma.engine.ConversionStrategy;
import ir.sinqro.enigma.engine.QueryEngine;
import ir.sinqro.enigma.engine.QueryLifecycleEngine;
import ir.sinqro.enigma.engine.QuerySettings;
import ir.sinqro.enigma.engine.ValueConverter;
import ir.sinqro.enigma.metadata.MetadataRegistry;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;

import java.time.Clock;

/** Default beans; each one gives way to a bean of the same type declared by the application. */
@Singleton
public class EnigmaBeans {

    @Produces
    @Singleton
    @DefaultBean
    QuerySettings settings(EnigmaRuntimeConfig config) {
        return config.toSettings();
    }

    /** Declare a bean of this type to filter by attributes of types Enigma does not know. */
    @Produces
    @Singleton
    @DefaultBean
    ConversionStrategy conversions() {
        return ConversionStrategy.NONE;
    }

    @Produces
    @Singleton
    @DefaultBean
    ValueConverter valueConverter(ConversionStrategy conversions, QuerySettings settings) {
        return new ValueConverter(conversions, settings.zone(), settings.maxInSize());
    }

    @Produces
    @Singleton
    @DefaultBean
    QueryEngine engine(EntityManager entityManager, MetadataRegistry registry, ValueConverter converter,
                       QuerySettings settings) {
        return new QueryEngine(entityManager, registry, converter, settings, Clock.systemDefaultZone());
    }

    @Produces
    @Singleton
    @DefaultBean
    QueryLifecycleEngine lifecycleEngine(EntityManager entityManager, MetadataRegistry registry,
                                         ValueConverter converter, QuerySettings settings) {
        return new QueryLifecycleEngine(entityManager, registry, converter, settings);
    }
}
