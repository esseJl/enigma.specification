package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.engine.QueryLifecycleEngine;
import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.lifecycle.Shop.Line;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.SortRequest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.hibernate.SessionFactory;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import static ir.sinqro.enigma.query.Filters.and;
import static ir.sinqro.enigma.query.Filters.eq;
import static org.assertj.core.api.Assertions.assertThat;

/** One engine and one lifecycle serve many threads, each with a request of its own. */
class ConcurrentLifecycleTest extends LifecycleTestSupport {

    private static final int THREADS = 12;
    private static final int ROUNDS = 150;

    record Sale(String product, int least, long sold, Object marker) {
    }

    /** Every stage passes on what belongs to the execution, so that a mix-up becomes visible. */
    record Sales(String kind, BiConsumer<ProjectionContext, Integer> query) implements PageQueryLifecycle<Sale> {
        @Override
        public void filter(FilterContext filters) {
            filters.rename("name", "product").disable("least");
            filters.attributes().put("marker", filters.request());
        }

        @Override
        public void project(ProjectionContext context) {
            query.accept(context, context.disabledFilters().value("least", Integer.class).orElseThrow());
        }

        @Override
        public Sale map(Tuple row) {
            return new Sale(row.get(0, String.class), row.get(1, Integer.class), row.get(2, Long.class), null);
        }

        @Override
        public PageResponse<Sale> respond(PageResponse<Sale> page, ResultContext context) {
            assertThat(context.attributes()).containsOnlyKeys("marker");
            assertThat(context.attributes().get("marker")).isSameAs(context.request());
            return page;
        }

        @Override
        public String toString() {
            return kind;
        }
    }

    static Stream<Sales> lifecycles() {
        return Stream.of(
                new Sales("Criteria API", (query, least) -> {
                    var cb = query.criteriaBuilder();
                    var line = query.from(Line.class, "l");
                    var sold = cb.sumAsLong(line.<Integer>get("quantity"));
                    query.select("product", line.get("product"));
                    query.select(cb.literal(least));
                    query.aggregate("sold", sold);
                    query.groupBy(line.get("product"));
                    query.having(cb.ge(sold, least));
                }),
                new Sales("HQL", (query, least) -> query.hqlQuery("""
                        select l.product as product, cast(:least as integer), sum(l.quantity) as sold
                          from Line l group by product having sum(l.quantity) >= :least""")
                        .parameter("least", least)),
                new Sales("HQL with a limit", (query, least) -> query.hqlQuery("""
                        select l.product as product, cast(:least as integer) as least, sum(l.quantity) as sold
                          from Line l group by product having sum(l.quantity) >= :least order by product limit 9""")
                        .parameter("least", least)),
                new Sales("SQL", (query, least) -> query.nativeQuery("""
                        select l.product as product, cast(:least as integer) as least, sum(l.quantity) as sold
                          from lc_line l group by l.product having sum(l.quantity) >= :least""")
                        .column("product", String.class).column("least", Integer.class).column("sold", Long.class)
                        .key("product").parameter("least", least)));
    }

    @ParameterizedTest
    @MethodSource("lifecycles")
    void executionsDoNotInfluenceEachOther(Sales lifecycle) throws Exception {
        ThreadLocal<EntityManager> current = new ThreadLocal<>();
        QueryLifecycleEngine engine = engine(threadBound(current));
        String[] products = {"pen", "ink", "desk"};
        long[] sold = {12, 4, 2};
        CyclicBarrier start = new CyclicBarrier(THREADS);
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        try {
            List<Future<?>> results = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                int thread = t;
                results.add(executor.submit(() -> {
                    start.await(30, TimeUnit.SECONDS);
                    for (int round = 0; round < ROUNDS; round++) {
                        int product = (thread + round) % products.length;
                        int least = 1 + round % 20;
                        boolean invalid = round % 10 == 9;
                        try (EntityManager em = factory.createEntityManager()) {
                            current.set(em);
                            var request = request(and(eq(invalid ? "nope" : "name", products[product]),
                                    eq("least", least)), 0, 5, SortRequest.desc("sold"));
                            try {
                                var page = engine.execute(request, lifecycle);
                                assertThat(invalid).isFalse();
                                assertThat(page.result()).isEqualTo(sold[product] < least ? List.of()
                                        : List.of(new Sale(products[product], least, sold[product], null)));
                            } catch (QueryRuleException rejected) {
                                assertThat(invalid).isTrue();
                            }
                        } finally {
                            current.remove();
                        }
                    }
                    return null;
                }));
            }
            for (Future<?> result : results) {
                result.get(60, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }
        var statistics = factory.unwrap(SessionFactory.class).getStatistics();
        assertThat(statistics.getSessionOpenCount()).isEqualTo(statistics.getSessionCloseCount());
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(statistics.getCloseStatementCount());
    }

    /** What the injected entity managers of Spring and Quarkus do. */
    private static EntityManager threadBound(ThreadLocal<EntityManager> current) {
        return (EntityManager) Proxy.newProxyInstance(ConcurrentLifecycleTest.class.getClassLoader(),
                new Class<?>[]{EntityManager.class}, (proxy, method, args) -> {
                    try {
                        return method.invoke(current.get(), args);
                    } catch (InvocationTargetException ex) {
                        throw ex.getCause();
                    }
                });
    }
}
