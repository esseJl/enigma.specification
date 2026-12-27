package ir.sinqro.enigma.quarkus.test;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.QuarkusExtensionTest;
import ir.sinqro.enigma.lifecycle.FilterContext;
import ir.sinqro.enigma.lifecycle.PageQueryLifecycle;
import ir.sinqro.enigma.lifecycle.ProjectionContext;
import ir.sinqro.enigma.lifecycle.ResultContext;
import ir.sinqro.enigma.metadata.TypeMetadata;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.quarkus.QueryLifecycleExecutor;
import ir.sinqro.enigma.quarkus.test.Model.Site;
import ir.sinqro.enigma.quarkus.test.Model.SiteDto;
import ir.sinqro.enigma.query.Filters;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.transaction.UserTransaction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Lifecycles with the entity manager and the transactions of Quarkus. */
class QueryLifecycleExecutorTest {

    @RegisterExtension
    static final QuarkusExtensionTest APP = new QuarkusExtensionTest()
            .withApplicationRoot(jar -> jar.addClasses(Model.class, Site.class, SiteDto.class, Hosts.class)
                    .addClass(Model.class.getName() + "_Site_EnigmaMetadata")
                    .addClass(Model.class.getName() + "_SiteDto_EnigmaMetadata")
                    .addAsResource("META-INF/services/" + TypeMetadata.class.getName()))
            .overrideConfigKey("quarkus.datasource.db-kind", "h2")
            .overrideConfigKey("quarkus.datasource.jdbc.url", "jdbc:h2:mem:lifecycle")
            .overrideConfigKey("quarkus.datasource.jdbc.max-size", "2")
            .overrideConfigKey("quarkus.datasource.jdbc.acquisition-timeout", "2S")
            .overrideConfigKey("quarkus.hibernate-orm.schema-management.strategy", "drop-and-create");

    @ApplicationScoped
    static class Hosts implements PageQueryLifecycle<String> {
        @Override
        public void filter(FilterContext filters) {
            assertThat(QuarkusTransaction.isActive()).isTrue();
            filters.rename("number", "id").disable("broken");
        }

        @Override
        public void project(ProjectionContext query) {
            query.select(query.from(Site.class).get("address"));
            if (query.disabledFilters().containsKey("broken")) {
                throw new IllegalStateException("broken");
            }
        }

        @Override
        public String map(Tuple row) {
            return row.get(0, URI.class).getHost();
        }

        @Override
        public PageResponse<String> respond(PageResponse<String> page, ResultContext context) {
            assertThat(QuarkusTransaction.isActive()).isTrue();
            return page;
        }
    }

    @Inject
    QueryLifecycleExecutor executor;
    @Inject
    Hosts hosts;
    @Inject
    EntityManager em;
    @Inject
    UserTransaction transaction;

    @Test
    void joinsTheTransactionOfTheCallerOrStartsOne() throws Exception {
        transaction.begin();
        try {
            em.persist(new Site(1, "https://a.example"));
            em.persist(new Site(2, "https://b.example"));
            assertThat(executor.execute(null, hosts).result()).containsExactly("a.example", "b.example");
            assertThat(executor.execute(QueryRequest.of(Filters.gt("number", 1)), hosts).result())
                    .containsExactly("b.example");
        } finally {
            transaction.rollback();
        }
        assertThat(executor.execute(null, hosts).count()).isZero();
        assertThat(QuarkusTransaction.isActive()).isFalse();
    }

    @Test
    void anExceptionOfAStageReachesTheCallerAndReleasesTheConnection() {
        for (int i = 0; i < 10; i++) { // more than the pool holds
            assertThatThrownBy(() -> executor.execute(QueryRequest.of(Filters.eq("broken", true)), hosts))
                    .isInstanceOf(IllegalStateException.class).hasMessage("broken");
        }
        assertThat(executor.execute(null, hosts).count()).isZero();
    }
}
