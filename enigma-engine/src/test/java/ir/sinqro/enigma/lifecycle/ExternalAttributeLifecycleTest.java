package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.external.ExternalAttribute;
import ir.sinqro.enigma.lifecycle.Shop.Purchase;
import ir.sinqro.enigma.lifecycle.Shop.Slot;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.SortRequest;
import jakarta.data.Sort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static ir.sinqro.enigma.query.Filters.and;
import static ir.sinqro.enigma.query.Filters.eq;
import static ir.sinqro.enigma.query.Filters.in;
import static ir.sinqro.enigma.query.Filters.isNull;
import static ir.sinqro.enigma.query.Filters.neq;
import static ir.sinqro.enigma.query.Filters.not;
import static ir.sinqro.enigma.query.Filters.or;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** External attributes in queries written with the Criteria API, HQL and SQL. */
class ExternalAttributeLifecycleTest extends LifecycleTestSupport {

    enum Truck {LOADING, DRIVING, ARRIVED}

    /** Purchases 2 and 4. */
    private static final ExternalAttribute<Boolean> WATCHED =
            ExternalAttribute.flag("watched", () -> Set.of(2L, 4L)).keyedBy("id");
    /** Purchase 5 has none. */
    private static final ExternalAttribute<Truck> TRUCK = ExternalAttribute.of("truck", Truck.class,
            () -> Map.of(1L, Truck.ARRIVED, 2L, Truck.LOADING, 3L, Truck.DRIVING, 4L, Truck.LOADING)).keyedBy("id");
    /** Customer 1; purchase 5 has no customer. */
    private static final ExternalAttribute<Boolean> PRESENT =
            ExternalAttribute.flag("present", () -> Set.of(1L)).keyedBy("buyer");

    record Query(String kind, Consumer<ProjectionContext> project) {
        @Override
        public String toString() {
            return kind;
        }
    }

    static Stream<Query> queries() {
        return Stream.of(
                new Query("Criteria API", query -> {
                    var purchase = query.from(Purchase.class, "p");
                    query.select("id", purchase.get("id"));
                    query.select("buyer", query.path("customer.id"));
                    query.select("status", purchase.get("status"));
                }),
                new Query("HQL", query -> query.hqlQuery("""
                        select p.id as id, c.id as buyer, p.status as status
                          from Purchase p left join p.customer c""")),
                new Query("HQL with a limit", query -> query.hqlQuery("""
                        select p.id as id, c.id as buyer, p.status as status
                          from Purchase p left join p.customer c order by p.id limit 100""")),
                new Query("SQL", query -> query.nativeQuery("""
                        select p.id as id, p.customer_id as buyer, p.status as status from lc_purchase p""")
                        .column("id", Long.class).column("buyer", Long.class).column("status", String.class).key("id")));
    }

    private static final Consumer<FilterContext> DECLARED = filters -> filters.external(WATCHED, TRUCK, PRESENT);

    @ParameterizedTest
    @MethodSource("queries")
    void filters(Query query) {
        assertThat(firsts(run(request(eq("watched", true), 0, 10), DECLARED, query.project))).containsExactly(2L, 4L);
        assertThat(firsts(run(request(eq("watched", false), 0, 10), DECLARED, query.project)))
                .containsExactly(1L, 3L, 5L);
        assertThat(firsts(run(request(or(eq("truck", "ARRIVED"), isNull("truck")), 0, 10), DECLARED, query.project)))
                .containsExactly(1L, 5L);
        assertThat(firsts(run(request(and(in("truck", "LOADING", "DRIVING"), not(eq("watched", true))), 0, 10),
                DECLARED, query.project))).containsExactly(3L);
        assertThat(firsts(run(request(and(eq("status", "PAID"), neq("truck", "DRIVING")), 0, 10), DECLARED,
                query.project))).containsExactly(1L);
    }

    @ParameterizedTest
    @MethodSource("queries")
    void aMissingKeyHasTheDefaultValue(Query query) {
        assertThat(firsts(run(request(eq("present", true), 0, 10), DECLARED, query.project))).containsExactly(1L, 2L);
        assertThat(firsts(run(request(eq("present", false), 0, 10), DECLARED, query.project)))
                .containsExactly(3L, 4L, 5L);
        assertThat(firsts(run(request(not(eq("present", true)), 0, 10), DECLARED, query.project)))
                .containsExactly(3L, 4L, 5L);
        assertThat(firsts(run(request(not(eq("present", false)), 0, 10), DECLARED, query.project)))
                .containsExactly(1L, 2L);
    }

    @ParameterizedTest
    @MethodSource("queries")
    void sortsAndPages(Query query) {
        assertThat(pages(query, SortRequest.desc("watched"))).containsExactly(2L, 4L, 1L, 3L, 5L);
        assertThat(pages(query, SortRequest.asc("watched"))).containsExactly(1L, 3L, 5L, 2L, 4L);
        assertThat(pages(query, SortRequest.asc("truck"), SortRequest.desc("id"))).containsExactly(4L, 2L, 3L, 1L, 5L);
        assertThat(pages(query, SortRequest.desc("truck"))).containsExactly(1L, 3L, 2L, 4L, 5L);
        assertThat(pages(query, SortRequest.desc("present"), SortRequest.desc("id")))
                .containsExactly(2L, 1L, 5L, 4L, 3L);
    }

    /** All rows, read two at a time, together with a filter and so with different parameters for the total. */
    private List<Object> pages(Query query, SortRequest... sort) {
        List<Object> all = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            PageResponse<List<Object>> response = run(request(in("id", 1, 2, 3, 4, 5), page, 2, sort), DECLARED,
                    query.project);
            assertThat(response.count()).isEqualTo(5);
            all.addAll(firsts(response));
        }
        return all;
    }

    @ParameterizedTest
    @MethodSource("queries")
    void theApplicationCanUseThemToo(Query query) {
        PageResponse<List<Object>> page = run(request(null, 0, 1, SortRequest.asc("state")),
                filters -> filters.external(WATCHED, TRUCK).rename("state", "watched").add(neq("truck", "ARRIVED")),
                context -> {
                    query.project.accept(context);
                    if (query.kind.equals("SQL")) {
                        return;
                    }
                    context.where(neq("truck", "DRIVING"));
                    context.orderBy(Sort.desc("truck"));
                });
        assertThat(firsts(page)).containsExactly(query.kind.equals("SQL") ? 3L : 5L);
        assertThat(page.count()).isEqualTo(query.kind.equals("SQL") ? 4 : 3);
    }

    @Test
    void theDefaultOrderOfSqlCanUseThem() {
        PageResponse<List<Object>> page = run(request(null, 0, 2), filters -> filters.external(WATCHED),
                query -> query.nativeQuery("select id from lc_purchase").column("id", Long.class)
                        .orderBy(Sort.desc("watched"), Sort.desc("id")).key("id"));
        assertThat(firsts(page)).containsExactly(4L, 2L);
        assertThat(page.count()).isEqualTo(5);
    }

    @ParameterizedTest
    @MethodSource("queries")
    void moreKeysThanADatabaseHasParameters(Query query) {
        ExternalAttribute<Boolean> large = ExternalAttribute.flag("watched",
                () -> LongStream.range(3, 70_000).boxed().toList()).keyedBy("id");
        PageResponse<List<Object>> page = run(request(neq("watched", false), 0, 2, SortRequest.desc("watched")),
                filters -> filters.external(large), query.project);
        assertThat(firsts(page)).containsExactly(3L, 4L);
        assertThat(page.count()).isEqualTo(3);
    }

    @ParameterizedTest
    @MethodSource("queries")
    void valuesAreReadOnceAndOnlyIfNeeded(Query query) {
        AtomicInteger reads = new AtomicInteger();
        ExternalAttribute<Boolean> counted = ExternalAttribute.flag("watched", () -> {
            reads.incrementAndGet();
            return Set.of(2L);
        }).keyedBy("id");
        run(request(eq("id", 1), 0, 1), filters -> filters.external(counted), query.project);
        run(request(eq("watched", true), 0, 1), filters -> filters.external(counted).disable("watched"), query.project);
        assertThat(reads).hasValue(0);
        run(request(or(eq("watched", true), eq("watched", false)), 0, 1, SortRequest.desc("watched")),
                filters -> filters.external(counted), query.project);
        assertThat(reads).hasValue(1);
    }

    @Test
    void combinesWithFiltersThroughCollectionsAndWithGroups() {
        assertThat(firsts(run(request(and(eq("watched", true), eq("lines.product", "ink")), 0, 10),
                filters -> filters.external(WATCHED).allow("lines.product"),
                query -> query.select("id", query.from(Purchase.class).get("id"))))).containsExactly(4L);

        PageResponse<List<Object>> grouped = run(request(eq("watched", false), 0, 10, SortRequest.desc("present")),
                DECLARED, query -> {
                    var purchase = query.from(Purchase.class);
                    var buyer = query.<Long>path("customer.id");
                    query.select("buyer", buyer);
                    query.select("purchases", query.criteriaBuilder().count(purchase));
                    query.groupBy(buyer);
                });
        assertThat(grouped.result().get(0)).containsExactly(1L, 1L);
        assertThat(grouped.count()).isEqualTo(3);
    }

    @Test
    void anAggregatedKeyBelongsToHaving() {
        ExternalAttribute<Boolean> latest = ExternalAttribute.flag("latest", () -> Set.of(4L)).keyedBy("last");
        PageResponse<List<Object>> page = run(request(eq("latest", true), 0, 10), filters -> filters.external(latest),
                query -> {
                    var purchase = query.from(Purchase.class);
                    var buyer = query.<Long>path("customer.id");
                    query.select("buyer", buyer);
                    query.select("last", query.criteriaBuilder().max(purchase.<Long>get("id")));
                    query.groupBy(buyer);
                });
        assertThat(page.result()).containsExactly(List.of(2L, 4L));
    }

    @Test
    void mistakesAreReported() {
        Consumer<ProjectionContext> distinct = query -> {
            query.select("status", query.from(Purchase.class).get("status"));
            query.distinct(true);
        };
        assertThatThrownBy(() -> run(request(null, 0, 1, SortRequest.asc("watched")), DECLARED, distinct))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("distinct");
        assertThatThrownBy(() -> run(request(eq("tag", true), 0, 1),
                filters -> filters.external(ExternalAttribute.flag("tag", Set::of).keyedBy("lines.product")),
                query -> query.from(Purchase.class)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("to-many");
        assertThatThrownBy(() -> run(request(eq("free", true), 0, 1),
                filters -> filters.external(ExternalAttribute.flag("free", Set::of)), query -> query.from(Slot.class)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("keyedBy");
        assertThatThrownBy(() -> run(request(eq("free", true), 0, 1),
                filters -> filters.external(ExternalAttribute.flag("free", Set::of)),
                query -> query.nativeQuery("select id from lc_purchase").column("id", Long.class)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("keyedBy");
        assertThatThrownBy(() -> run(request(eq("watched", "maybe"), 0, 1), DECLARED,
                query -> query.from(Purchase.class)))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("watched");
        assertThatThrownBy(() -> run(request(eq("watched", true), 0, 1), query -> query.from(Purchase.class)))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("not part of this query");
    }
}
