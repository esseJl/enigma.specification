package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.lifecycle.Shop.Customer;
import ir.sinqro.enigma.lifecycle.Shop.Line;
import ir.sinqro.enigma.lifecycle.Shop.Purchase;
import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.SortRequest;
import jakarta.data.Sort;
import jakarta.persistence.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;

import static ir.sinqro.enigma.query.Filters.and;
import static ir.sinqro.enigma.query.Filters.between;
import static ir.sinqro.enigma.query.Filters.contains;
import static ir.sinqro.enigma.query.Filters.endsWith;
import static ir.sinqro.enigma.query.Filters.eq;
import static ir.sinqro.enigma.query.Filters.gt;
import static ir.sinqro.enigma.query.Filters.gte;
import static ir.sinqro.enigma.query.Filters.in;
import static ir.sinqro.enigma.query.Filters.isNotNull;
import static ir.sinqro.enigma.query.Filters.isNull;
import static ir.sinqro.enigma.query.Filters.like;
import static ir.sinqro.enigma.query.Filters.lt;
import static ir.sinqro.enigma.query.Filters.lte;
import static ir.sinqro.enigma.query.Filters.neq;
import static ir.sinqro.enigma.query.Filters.not;
import static ir.sinqro.enigma.query.Filters.notContains;
import static ir.sinqro.enigma.query.Filters.notIn;
import static ir.sinqro.enigma.query.Filters.notLike;
import static ir.sinqro.enigma.query.Filters.or;
import static ir.sinqro.enigma.query.Filters.startsWith;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NativeLifecycleTest extends LifecycleTestSupport {

    private static final String TOTALS = """
            select p.number as number, c.name as buyer, p.placed as placed,
                   sum(l.quantity * l.price) as total
              from lc_purchase p
              left join lc_customer c on c.id = p.customer_id
              left join lc_line l on l.purchase_id = p.id
             group by p.number, c.name, p.placed -- the last line may be a comment""";

    private static void totals(ProjectionContext query) {
        query.nativeQuery(TOTALS)
                .column("number", String.class)
                .column("buyer", String.class)
                .column("placed", LocalDate.class)
                .column("total", BigDecimal.class)
                .key("number");
    }

    private List<Object> numbers(FilterNode filter) {
        return firsts(run(request(filter, 0, 10), NativeLifecycleTest::totals));
    }

    @Test
    void appliesFilterOrderPageAndTotal() {
        var page = run(request(gte("total", 7), 0, 2, SortRequest.desc("total")), NativeLifecycleTest::totals);

        assertThat(firsts(page)).containsExactly("P-4", "P-3");
        assertThat(page.count()).isEqualTo(4);
        assertThat(page.result().get(0)).satisfies(row -> {
            assertThat(row.get(1)).isEqualTo("Bob");
            assertThat(row.get(2)).isEqualTo(LocalDate.of(2026, 1, 4));
            assertThat((BigDecimal) row.get(3)).isEqualByComparingTo("115");
        });
    }

    @Test
    void understandsEveryOperator() {
        assertThat(numbers(eq("buyer", "Ada"))).containsExactly("P-1", "P-2");
        assertThat(numbers(neq("buyer", "Ada"))).containsExactly("P-3", "P-4");
        assertThat(numbers(gt("placed", "2026-01-03"))).containsExactly("P-4", "P-5");
        assertThat(numbers(lt("placed", "2026-01-02"))).containsExactly("P-1");
        assertThat(numbers(lte("placed", "2026-01-02"))).containsExactly("P-1", "P-2");
        assertThat(numbers(between("total", 8, 100))).containsExactly("P-2", "P-3");
        assertThat(numbers(between("total", null, 7))).containsExactly("P-1");
        assertThat(numbers(in("number", "P-1", "P-5"))).containsExactly("P-1", "P-5");
        assertThat(numbers(notIn("number", "P-1", "P-5"))).containsExactly("P-2", "P-3", "P-4");
        assertThat(numbers(isNull("buyer"))).containsExactly("P-5");
        assertThat(numbers(isNotNull("total"))).containsExactly("P-1", "P-2", "P-3", "P-4");
        assertThat(numbers(contains("buyer", "D"))).containsExactly("P-1", "P-2");
        assertThat(numbers(notContains("buyer", "d"))).containsExactly("P-3", "P-4");
        assertThat(numbers(startsWith("buyer", "b"))).containsExactly("P-3", "P-4");
        assertThat(numbers(endsWith("number", "-2"))).containsExactly("P-2");
        assertThat(numbers(like("number", "p_1"))).containsExactly("P-1");
        assertThat(numbers(notLike("number", "%1"))).hasSize(4);
        assertThat(numbers(or(eq("number", "P-1"), and(eq("buyer", "Bob"), not(gt("total", 100))))))
                .containsExactly("P-1", "P-3");
    }

    @Test
    void wildcardsOfValuesAreLiteral() {
        Consumer<ProjectionContext> values = query -> query.nativeQuery("""
                select '50%' as v union all select '50x' union all select 'a_b' union all select 'axb'
                union all select 'wow!' union all select 'c\\d'""").column("v", String.class);

        assertThat(firsts(run(request(contains("v", "0%"), 0, 9), values))).containsExactly("50%");
        assertThat(firsts(run(request(contains("v", "a_b"), 0, 9), values))).containsExactly("a_b");
        assertThat(firsts(run(request(endsWith("v", "w!"), 0, 9), values))).containsExactly("wow!");
        assertThat(firsts(run(request(contains("v", "c\\d"), 0, 9), values))).containsExactly("c\\d");
        assertThat(firsts(run(request(like("v", "50\\%"), 0, 9), values))).containsExactly("50%");
        assertThat(firsts(run(request(like("v", "%!"), 0, 9), values))).containsExactly("wow!");
    }

    @Test
    void bindsParametersAndDisabledFilters() {
        var page = run(request(eq("city", "Paris"), 0, 10), filters -> filters.disable("city"), query ->
                query.nativeQuery("select c.id as id, c.name as name from lc_customer c"
                                + " where c.city = :city and c.id in (:ids)")
                        .column("id", Long.class).column("name", String.class)
                        .parameter("city", query.disabledFilters().value("city", String.class).orElseThrow())
                        .parameter("ids", List.of(1L, 2L, 3L))
                        .orderBy(Sort.descIgnoreCase("name"))
                        .synchronize(Customer.class));

        assertThat(page.result()).containsExactly(List.of(3L, "Cid"), List.of(1L, "Ada"));
    }

    @Test
    void appliesRenamedFieldsAndRestrictions() {
        var page = run(request(eq("customer", "ada"), 0, 10, SortRequest.desc("sum")), filters -> filters
                .rename("customer", "buyer").rename("sum", "total").add(gt("total", 7))
                .conditions("buyer").forEach(c -> c.compare(
                        ComparisonOperator.CONTAINS, c.value())), NativeLifecycleTest::totals);

        assertThat(firsts(page)).containsExactly("P-2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"city", "number; drop table lc_line", "1=1 or number", "NUMBER"})
    void rejectsFieldsThatAreNotDeclared(String field) {
        assertThatThrownBy(() -> run(request(eq(field, "x"), 0, 10), NativeLifecycleTest::totals))
                .isInstanceOf(QueryRuleException.class);
        assertThatThrownBy(() -> run(request(null, 0, 10, SortRequest.asc(field)), NativeLifecycleTest::totals))
                .isInstanceOf(QueryRuleException.class);
    }

    @Test
    void valuesNeverBecomePartOfTheStatement() {
        assertThat(numbers(eq("buyer", "x' or '1'='1"))).isEmpty();
        assertThat(numbers(contains("buyer", "' or 1=1 --"))).isEmpty();
        assertThat(numbers(eq("number", "P-1"))).containsExactly("P-1");
    }

    @Test
    void reportsValuesThatDoNotFit() {
        assertThatThrownBy(() -> numbers(eq("total", "much")))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("total");
        assertThatThrownBy(() -> numbers(contains("total", "1")))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("String");
    }

    @Test
    void namesTheElementsOfTheTuple() {
        var names = engine(em).execute(request(null, 0, 2), new PageQueryLifecycle<String>() {
            @Override
            public void project(ProjectionContext query) {
                totals(query);
            }

            @Override
            public String map(Tuple row) {
                return row.get("number", String.class) + row.get("buyer") + row.get(1, String.class);
            }
        });
        assertThat(names.result()).containsExactly("P-1AdaAda", "P-2AdaAda");
    }

    @Test
    void seesPendingChangesOfTheTransaction() {
        em.find(Customer.class, 1L).name = "Eve";
        assertThat(numbers(eq("buyer", "Eve"))).containsExactly("P-1", "P-2");
    }

    @Test
    void rejectsMistakesOfTheApplication() {
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> query.nativeQuery("select 1")));
        assertThatIllegalArgumentException().isThrownBy(() -> run(null, query -> query.nativeQuery(" ")));
        for (String name : new String[]{"a b", "a;", "\"a\"", "1a", "", "a.b"}) {
            assertThatIllegalArgumentException().isThrownBy(
                    () -> run(null, query -> query.nativeQuery("select 1 as a").column(name, Integer.class)));
        }
        assertThatIllegalArgumentException().isThrownBy(
                () -> run(null, query -> query.nativeQuery("select 1 as a").key("a")));
        assertThatIllegalArgumentException().isThrownBy(
                () -> run(null, query -> query.nativeQuery("select 1 as a").orderBy(Sort.asc("a"))));
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> {
            query.nativeQuery("select 1 as a").column("a", Integer.class);
            query.nativeQuery("select 1 as a");
        }));
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> {
            query.nativeQuery("select 1 as a").column("a", Integer.class);
            query.from(Purchase.class);
        }));
        assertThatIllegalArgumentException().isThrownBy(() -> run(null, query -> query.nativeQuery("select 1 as a")
                .column("a", Integer.class).synchronize(Line.class).parameter("enigma_p0", 1)));
    }
}
