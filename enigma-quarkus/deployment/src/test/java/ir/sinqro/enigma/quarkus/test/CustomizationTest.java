package ir.sinqro.enigma.quarkus.test;

import io.quarkus.test.QuarkusExtensionTest;
import ir.sinqro.enigma.engine.ConversionStrategy;
import ir.sinqro.enigma.engine.QuerySettings;
import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.metadata.TypeMetadata;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.quarkus.ResponseUtils;
import ir.sinqro.enigma.quarkus.test.Model.Site;
import ir.sinqro.enigma.quarkus.test.Model.SiteDto;
import ir.sinqro.enigma.quarkus.test.Model.SiteService;
import ir.sinqro.enigma.query.Filters;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.transaction.UserTransaction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.net.URI;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Configuration, beans that replace defaults, and transactions. */
class CustomizationTest {

    @RegisterExtension
    static final QuarkusExtensionTest APP = new QuarkusExtensionTest()
            .withApplicationRoot(jar -> jar.addClasses(Model.class, Site.class, SiteDto.class, SiteService.class,
                    UriConversion.class, ListOnly.class)
                    .addClass(Model.class.getName() + "_Site_EnigmaMetadata")
                    .addClass(Model.class.getName() + "_SiteDto_EnigmaMetadata")
                    .addAsResource("META-INF/services/" + TypeMetadata.class.getName()))
            .overrideConfigKey("quarkus.datasource.db-kind", "h2")
            .overrideConfigKey("quarkus.datasource.jdbc.url", "jdbc:h2:mem:customization")
            .overrideConfigKey("quarkus.hibernate-orm.schema-management.strategy", "drop-and-create")
            .overrideConfigKey("quarkus.enigma.timezone", "Europe/Berlin")
            .overrideConfigKey("quarkus.enigma.spec.max-in-size", "2");

    @Singleton
    static class UriConversion implements ConversionStrategy {
        @Override
        public boolean canConvert(Class<?> source, Class<?> target) {
            return source == String.class && target == URI.class;
        }

        @Override
        public Object convert(Object value, Class<?> target) {
            return URI.create((String) value);
        }
    }

    @Singleton
    static class ListOnly implements ResponseUtils {
        @Override
        public Map<String, Object> getResponsePageable(PageResponse<?> page) {
            return Map.of("items", page.result());
        }

        @Override
        public Object getResponse(List<?> list) {
            return list;
        }
    }

    @Inject
    SiteService sites;
    @Inject
    QuerySettings settings;
    @Inject
    EntityManager em;
    @Inject
    UserTransaction transaction;

    @Test
    void readsTheConfiguration() {
        assertThat(settings.zone()).isEqualTo(ZoneId.of("Europe/Berlin"));
        assertThat(settings.maxSortFields()).isEqualTo(20);
        assertThatThrownBy(() -> sites.query(QueryRequest.of(Filters.in("id", 1, 2, 3))))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("2");
    }

    @Test
    void usesTheBeansOfTheApplicationInTheActiveTransaction() throws Exception {
        transaction.begin();
        try {
            em.persist(new Site(1, "https://a.example"));
            em.persist(new Site(2, "https://b.example"));
            assertThat(sites.queryPageable(QueryRequest.of(Filters.eq("address", "https://b.example"))))
                    .isEqualTo(Map.of("items", List.of(new SiteDto(2L, URI.create("https://b.example"), null))));
        } finally {
            transaction.rollback();
        }
        assertThat(sites.query(null).count()).isZero();
    }
}
