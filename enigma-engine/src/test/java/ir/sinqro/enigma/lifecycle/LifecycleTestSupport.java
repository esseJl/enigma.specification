package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.engine.ConversionStrategy;
import ir.sinqro.enigma.engine.QueryLifecycleEngine;
import ir.sinqro.enigma.engine.QuerySettings;
import ir.sinqro.enigma.engine.ValueConverter;
import ir.sinqro.enigma.metadata.MetadataRegistry;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.PageRequest;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.model.SortRequest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Tuple;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestInstance;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

/** Runs lifecycles against Hibernate and an in-memory database. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class LifecycleTestSupport {

    /** Rows as lists, in the order of the selection. */
    record Script(Consumer<FilterContext> stage1, Consumer<ProjectionContext> stage2)
            implements PageQueryLifecycle<List<Object>> {
        @Override
        public void filter(FilterContext filters) {
            stage1.accept(filters);
        }

        @Override
        public void project(ProjectionContext query) {
            stage2.accept(query);
        }

        @Override
        public List<Object> map(Tuple row) {
            return Arrays.asList(row.toArray());
        }
    }

    EntityManagerFactory factory;
    EntityManager em;

    @BeforeAll
    void createDatabase() {
        factory = Shop.create(getClass().getSimpleName());
    }

    @AfterAll
    void dropDatabase() {
        factory.close();
    }

    @BeforeEach
    void open() {
        em = factory.createEntityManager();
        em.getTransaction().begin();
        statistics().clear();
    }

    @AfterEach
    void close() {
        em.getTransaction().rollback();
        em.close();
    }

    Statistics statistics() {
        return factory.unwrap(SessionFactory.class).getStatistics();
    }

    static QueryLifecycleEngine engine(EntityManager em) {
        return engine(em, QuerySettings.defaults());
    }

    static QueryLifecycleEngine engine(EntityManager em, QuerySettings settings) {
        return new QueryLifecycleEngine(em, MetadataRegistry.load(Shop.class.getClassLoader()),
                new ValueConverter(ConversionStrategy.NONE, settings.zone(), settings.maxInSize()), settings);
    }

    static QueryRequest request(FilterNode filter, int page, int size, SortRequest... sort) {
        return new QueryRequest(filter, List.of(sort), new PageRequest(page, size));
    }

    PageResponse<List<Object>> run(QueryRequest request, Consumer<FilterContext> filter,
                                   Consumer<ProjectionContext> project) {
        return engine(em).execute(request, new Script(filter, project));
    }

    PageResponse<List<Object>> run(QueryRequest request, Consumer<ProjectionContext> project) {
        return run(request, filters -> { }, project);
    }

    /** The first element of every row. */
    static List<Object> firsts(PageResponse<List<Object>> page) {
        return page.result().stream().map(row -> row.get(0)).toList();
    }
}
