package ir.sinqro.enigma.autoconfigure;

import ir.sinqro.enigma.engine.ConversionStrategy;
import ir.sinqro.enigma.engine.QueryEngine;
import ir.sinqro.enigma.engine.QueryLifecycleEngine;
import ir.sinqro.enigma.engine.QuerySettings;
import ir.sinqro.enigma.engine.ValueConverter;
import ir.sinqro.enigma.metadata.MetadataRegistry;
import ir.sinqro.enigma.service.QueryLifecycleExecutor;
import ir.sinqro.enigma.specification.SpecificationBuilder;
import ir.sinqro.enigma.utils.response.DefaultResponseUtils;
import ir.sinqro.enigma.utils.response.ResponseUtils;
import jakarta.persistence.EntityManager;
import org.apache.commons.logging.LogFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ImportRuntimeHints;
import org.springframework.core.convert.ConversionService;
import org.springframework.core.convert.support.DefaultConversionService;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ResourceLoader;
import org.springframework.data.jpa.domain.Specification;

import java.time.Clock;

/** Auto-configuration of Enigma. Every bean backs off if the application declares its own. */
@AutoConfiguration(afterName = "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration")
@ConditionalOnClass({Specification.class, EntityManager.class})
@EnableConfigurationProperties(EnigmaProperties.class)
@ImportRuntimeHints(EnigmaRuntimeHints.class)
public class EnigmaAutoConfiguration {

    static final String LEGACY_PREFIX = "app.specification";

    @Bean
    @ConditionalOnMissingBean
    public QuerySettings enigmaQuerySettings(EnigmaProperties properties, Environment environment) {
        Binder binder = Binder.get(environment);
        EnigmaProperties legacy = binder.bind(LEGACY_PREFIX, Bindable.of(EnigmaProperties.class)).orElse(null);
        if (legacy == null) {
            return properties.toSettings();
        }
        LogFactory.getLog(EnigmaAutoConfiguration.class).warn("The configuration prefix '" + LEGACY_PREFIX
                + "' is deprecated; rename it to '" + EnigmaProperties.PREFIX + "'");
        // The old names keep working, and the new ones win where both are present.
        binder.bind(EnigmaProperties.PREFIX, Bindable.ofInstance(legacy));
        return legacy.toSettings();
    }

    @Bean
    @ConditionalOnMissingBean
    public MetadataRegistry enigmaMetadataRegistry(ResourceLoader resourceLoader) {
        return MetadataRegistry.load(resourceLoader.getClassLoader());
    }

    /**
     * Uses the application's conversion service if there is exactly one or a primary one. None is
     * registered otherwise, because a {@code ConversionService} bean changes how Spring converts
     * values everywhere.
     */
    @Bean
    @ConditionalOnMissingBean
    public ValueConverter enigmaValueConverter(ObjectProvider<ConversionService> conversionServices,
                                               QuerySettings settings) {
        ConversionService conversions = conversionServices.getIfUnique(DefaultConversionService::getSharedInstance);
        return new ValueConverter(new ConversionStrategy() {
            @Override
            public boolean canConvert(Class<?> source, Class<?> target) {
                return conversions.canConvert(source, target);
            }

            @Override
            public Object convert(Object value, Class<?> target) {
                return conversions.convert(value, target);
            }
        }, settings.zone(), settings.maxInSize());
    }

    @Bean
    @ConditionalOnMissingBean
    public QueryEngine enigmaQueryEngine(EntityManager entityManager, MetadataRegistry registry,
                                         ValueConverter valueConverter, QuerySettings settings) {
        return new QueryEngine(entityManager, registry, valueConverter, settings, Clock.systemDefaultZone());
    }

    @Bean
    @ConditionalOnMissingBean
    public QueryLifecycleEngine enigmaQueryLifecycleEngine(EntityManager entityManager, MetadataRegistry registry,
                                                           ValueConverter valueConverter, QuerySettings settings) {
        return new QueryLifecycleEngine(entityManager, registry, valueConverter, settings);
    }

    @Bean
    @ConditionalOnMissingBean
    public QueryLifecycleExecutor enigmaQueryLifecycleExecutor(QueryLifecycleEngine engine) {
        return new QueryLifecycleExecutor(engine);
    }

    @Bean
    @ConditionalOnMissingBean
    public SpecificationBuilder enigmaSpecificationBuilder(QueryEngine engine) {
        return new SpecificationBuilder(engine);
    }

    @Bean
    @ConditionalOnMissingBean
    public ResponseUtils enigmaResponseUtils() {
        return new DefaultResponseUtils();
    }
}
