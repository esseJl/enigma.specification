package ir.sinqro.enigma.autoconfigure;

import ir.sinqro.enigma.engine.QueryEngine;
import ir.sinqro.enigma.engine.QueryLifecycleEngine;
import ir.sinqro.enigma.engine.QuerySettings;
import ir.sinqro.enigma.engine.ValueConverter;
import ir.sinqro.enigma.repository.GenericRepository;
import ir.sinqro.enigma.service.QueryLifecycleExecutor;
import ir.sinqro.enigma.service.QueryService;
import ir.sinqro.enigma.utils.response.DefaultResponseUtils;
import ir.sinqro.enigma.utils.response.ResponseUtils;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.predicate.RuntimeHintsPredicates;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.ConversionService;

import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class EnigmaAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EnigmaAutoConfiguration.class))
            .withBean(EntityManager.class, () -> mock(EntityManager.class));

    @Test
    void defaultsApplyWithoutConfiguration() {
        runner.run(context -> {
            assertThat(context.getBean(QuerySettings.class)).isEqualTo(QuerySettings.defaults());
            assertThat(context).hasSingleBean(QueryEngine.class).hasSingleBean(DefaultResponseUtils.class)
                    .hasSingleBean(QueryLifecycleEngine.class).hasSingleBean(QueryLifecycleExecutor.class);
        });
    }

    @Test
    void doesNotAddAConversionServiceToTheApplication() {
        runner.run(context -> assertThat(context).doesNotHaveBean(ConversionService.class)
                .hasSingleBean(ValueConverter.class));
    }

    @Test
    void readsTheConfiguration() {
        runner.withPropertyValues("enigma.timezone=Asia/Tehran", "enigma.spec.max-in-size=7").run(context -> {
            assertThat(context.getBean(QuerySettings.class).zone()).isEqualTo(ZoneId.of("Asia/Tehran"));
            assertThat(context.getBean(QuerySettings.class).maxInSize()).isEqualTo(7);
        });
    }

    @Test
    void keepsAcceptingTheFormerPrefix() {
        runner.withPropertyValues("app.specification.spec.max-in-size=7", "app.specification.spec.max-joins=3",
                "enigma.spec.max-joins=4").run(context -> {
            assertThat(context.getBean(QuerySettings.class).maxInSize()).isEqualTo(7);
            assertThat(context.getBean(QuerySettings.class).maxJoins()).isEqualTo(4);
        });
    }

    @Test
    void rejectsInvalidLimitsAtStartup() {
        runner.withPropertyValues("enigma.spec.max-joins=0").run(context -> assertThat(context).hasFailed()
                .getFailure().rootCause().hasMessageContaining("maxJoins must be in 1.."));
    }

    @Test
    void backsOffForApplicationBeans() {
        ResponseUtils custom = mock(ResponseUtils.class);
        runner.withBean(ResponseUtils.class, () -> custom)
                .run(context -> assertThat(context.getBean(ResponseUtils.class)).isSameAs(custom));

        QueryLifecycleExecutor executor = new QueryLifecycleExecutor(mock(QueryLifecycleEngine.class));
        runner.withBean("custom", QueryLifecycleExecutor.class, () -> executor)
                .run(context -> assertThat(context.getBean(QueryLifecycleExecutor.class)).isSameAs(executor));
    }

    @Test
    void aDtoWithoutMetadataFailsAtStartup() {
        runner.withUserConfiguration(Unprocessed.class).run(context -> assertThat(context).hasFailed()
                .getFailure().rootCause().hasMessageContaining("enigma-processor"));
    }

    @Test
    void theRequestModelIsUsableInANativeImage() {
        RuntimeHints hints = new RuntimeHints();
        new EnigmaRuntimeHints().registerHints(hints, getClass().getClassLoader());
        assertThat(RuntimeHintsPredicates.reflection().onType(ir.sinqro.enigma.model.FilterPredicate.class)).accepts(hints);
    }

    @Configuration
    static class Unprocessed {
        /** Not annotated, so the processor does not see it. */
        record Plain(Long id) {
        }

        static class Service extends QueryService<Object, Long, Plain> {
            @SuppressWarnings("unchecked")
            Service() {
                super(mock(GenericRepository.class), Plain.class);
            }
        }

        @Bean
        Service service() {
            return new Service();
        }
    }
}
