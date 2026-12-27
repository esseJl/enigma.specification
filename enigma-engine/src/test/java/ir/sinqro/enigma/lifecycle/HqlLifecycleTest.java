package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.lifecycle.Shop.Customer;
import ir.sinqro.enigma.lifecycle.Shop.Line;
import ir.sinqro.enigma.lifecycle.Shop.Purchase;
import ir.sinqro.enigma.lifecycle.Shop.Status;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.SortRequest;
import jakarta.data.Sort;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.JoinType;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static ir.sinqro.enigma.query.Filters.and;
import static ir.sinqro.enigma.query.Filters.contains;
import static ir.sinqro.enigma.query.Filters.eq;
import static ir.sinqro.enigma.query.Filters.gt;
import static ir.sinqro.enigma.query.Filters.gte;
import static ir.sinqro.enigma.query.Filters.in;
import static ir.sinqro.enigma.query.Filters.isNull;
import static ir.sinqro.enigma.query.Filters.lt;
import static ir.sinqro.enigma.query.Filters.or;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class HqlLifecycleTest extends LifecycleTestSupport {

    private static final String PURCHASES = """
            select p.number as number, c.name as buyer
              from Purchase p left join p.customer c""";

    private static final String TOTALS = """
            select p.number as number, count(l) as lines, sum(l.quantity * l.price) as total
              from Purchase p left join p.lines l
             group by p.number""";

    private PageResponse<List<Object>> hql(String hql, FilterNode filter, SortRequest... sort) {
        return run(request(filter, 0, 20, sort), query -> query.hqlQuery(hql));
    }

    /** Reads every page with one row each, which also counts with a statement of its own. */
    private List<Object> pageByPage(int expected, SortRequest[] sort, Consumer<ProjectionContext> project) {
        List<Object> rows = new ArrayList<>();
        for (int i = 0; i < expected; i++) {
            var page = run(request(null, i, 1, sort), project);
            assertThat(page.count()).as("total on page %s", i).isEqualTo(expected);
            rows.addAll(page.result());
        }
        assertThat(rows).doesNotHaveDuplicates();
        return rows;
    }

    // ------------------------------------------------------------------ what the request adds

    @Test
    void appliesFilterOrderPageAndTotal() {
        var page = run(request(contains("number", "P-"), 1, 2, SortRequest.desc("number")),
                query -> query.hqlQuery(PURCHASES));

        assertThat(page.result()).containsExactly(List.of("P-3", "Bob"), List.of("P-2", "Ada"));
        assertThat(page.count()).isEqualTo(5);
    }

    @Test
    void addsConditionsToThoseOfTheStatement() {
        String paidOrOpen = PURCHASES + " where p.status = PAID or p.status = OPEN";

        assertThat(firsts(hql(paidOrOpen, eq("buyer", "Ada")))).containsExactly("P-1", "P-2");
        assertThat(firsts(hql(paidOrOpen, isNull("buyer")))).containsExactly("P-5");
        assertThat(firsts(hql(paidOrOpen, or(eq("buyer", "Bob"), eq("number", "P-5"))))).containsExactly("P-3", "P-5");
    }

    @Test
    void sortsByTheClientThenByTheStatement() {
        String byBuyer = PURCHASES + " order by c.name desc nulls last, p.number desc";

        assertThat(firsts(hql(byBuyer, null))).containsExactly("P-4", "P-3", "P-2", "P-1", "P-5");
        assertThat(firsts(hql(byBuyer, null, SortRequest.asc("number"))))
                .containsExactly("P-1", "P-2", "P-3", "P-4", "P-5");
        assertThat(firsts(hql("select p.status as status, p.number as number from Purchase p order by number desc",
                null, SortRequest.asc("status"))).stream().map(Object::toString))
                .containsExactly("CANCELLED", "OPEN", "OPEN", "PAID", "PAID");
    }

    @Test
    void filtersAggregatesAfterGroupingAndTheRestBefore() {
        var page = run(request(and(gte("total", 7), gt("number", "P-1")), 0, 1, SortRequest.desc("total")),
                query -> query.hqlQuery(TOTALS));

        assertThat(firsts(page)).containsExactly("P-4");
        assertThat(page.count()).isEqualTo(3);
        assertThat(firsts(hql(TOTALS, eq("lines", 0)))).containsExactly("P-5");
        assertThat(firsts(hql(TOTALS + " having count(l) > 1", gt("total", 10)))).containsExactly("P-4");
    }

    @Test
    void understandsReferencesToSelectedElements() {
        String hql = """
                select l.product as product, sum(l.quantity) as pieces
                  from Line l
                 group by product
                 order by 2 desc, product""";

        assertThat(hql(hql, null).result()).containsExactly(
                List.of("pen", 12L), List.of("ink", 4L), List.of("desk", 2L));
        assertThat(firsts(hql(hql, lt("pieces", 5), SortRequest.asc("pieces")))).containsExactly("desk", "ink");
        pageByPage(3, new SortRequest[0], query -> query.hqlQuery(hql));
    }

    @Test
    void understandsReferencesToSelectedElementsInSubqueries() {
        String hql = """
                select s.product as product, s.pieces as pieces
                  from (select l.product as product, sum(l.quantity) as pieces from Line l group by product) s""";

        assertThat(firsts(hql(hql, gt("pieces", 3), SortRequest.asc("product")))).containsExactly("ink", "pen");
    }

    @Test
    void countsOneRowForAggregatesWithoutGroups() {
        String hql = "select count(l) as lines, sum(l.quantity) as pieces from Line l";

        var page = run(request(null, 0, 1), query -> query.hqlQuery(hql));
        assertThat(page.result()).containsExactly(List.of(6L, 18L));
        assertThat(page.count()).isEqualTo(1);
        assertThat(run(request(null, 1, 1), query -> query.hqlQuery(hql)).count()).isEqualTo(1);
        assertThat(run(request(gt("lines", 6), 0, 1), query -> query.hqlQuery(hql)).count()).isZero();
        assertThat(run(request(null, 0, 1, SortRequest.desc("lines")), query -> query.hqlQuery(hql)).count())
                .isEqualTo(1);
        assertThat(run(request(null, 0, 1), query -> query.hqlQuery("select max(l.price) from Line l")).count())
                .isEqualTo(1);
    }

    /** A path such as {@code p.customer.name} joins the customer, so a purchase without one has no row. */
    @ParameterizedTest
    @ValueSource(strings = {
            "select p.customer.name as n from Purchase p",
            "select p.customer.name as n, p.customer.name as m from Purchase p",
            "select p.customer as c from Purchase p",
            "select p.customer.referredBy as c from Purchase p",
            "select p.customer.id as c from Purchase p",
            "select p.number as n from Purchase p order by p.customer.name",
            "select p.number as n from Purchase p order by p.customer",
            "select coalesce(p.customer.name, 'none') as n from Purchase p",
            "select concat(:prefix, p.customer.name) as n from Purchase p",
            "select case when p.customer is null then 1 else 2 end as n from Purchase p",
            "select size(p.customer.purchases) as n from Purchase p",
            "select p.number as n, (select count(l) from Line l where l.product = p.customer.name) as c from Purchase p",
            "select new ir.sinqro.enigma.lifecycle.HqlLifecycleTest$Pair(p.customer.name, 1) as pair, p.id as id"
                    + " from Purchase p left join p.customer c order by c.name",
            "select p, p.customer.referredBy.name as n from Purchase p join fetch p.customer",
            "select p.number as n, max(l.id) as m from Purchase p left join p.lines l group by p.number, p.customer"
                    + " order by max(p.customer.name)",
            "select distinct p.customer.city as c, p.status as s from Purchase p",
            "with t as (select c.id as i from Customer c) select p.customer.name as n, t.i as i from Purchase p"
                    + " join t t on t.i = p.id",
            "select c.name as n, l.id as id from Customer c left join c.purchases p left join p.lines l with l.quantity > 1",
            "select p.number as n, t as t from Purchase p left join p.tags t",
            "from Purchase p left join p.lines l"})
    void theTotalMatchesTheRows(String hql) {
        Consumer<ProjectionContext> project = query -> {
            query.hqlQuery(hql);
            if (hql.contains(":prefix")) {
                query.parameter("prefix", "x-");
            }
        };

        int rows = run(request(null, 0, 100), project).result().size();
        assertThat(rows).isPositive();
        assertThat(run(request(null, 0, 1), project).count()).isEqualTo(rows);
    }

    @Test
    void keepsDistinctRows() {
        String hql = "select distinct c.city as city from Customer c";

        assertThat(firsts(hql(hql, null, SortRequest.desc("city")))).containsExactly("Paris", "Berlin");
        assertThat(pageByPage(2, new SortRequest[0], query -> query.hqlQuery(hql))).hasSize(2);
        assertThat(firsts(hql(hql, eq("city", "Paris")))).containsExactly("Paris");
    }

    @Test
    void renamesAndDisablesFiltersOfTheClient() {
        var page = run(request(and(eq("customerName", "Ada"), eq("morePiecesThan", 2)), 0, 10), filters -> {
            filters.rename("customerName", "buyer");
            filters.disable("morePiecesThan");
        }, query -> query
                .hqlQuery(PURCHASES + " where (select sum(l.quantity) from Line l where l.purchase = p) > :pieces")
                .parameter("pieces", query.disabledFilters().value("morePiecesThan", Long.class).orElse(0L)));

        assertThat(page.result()).containsExactly(List.of("P-1", "Ada"), List.of("P-2", "Ada"));
    }

    @Test
    void filtersByAllowedPathsWithoutRepeatingRows() {
        var page = run(request(in("lines.product", "pen", "ink"), 0, 1), filters -> filters.allow("lines.product"),
                query -> query.hqlQuery("select p.number as number from Purchase p"));

        assertThat(firsts(page)).containsExactly("P-1");
        assertThat(page.count()).isEqualTo(3);
    }

    // ------------------------------------------------------------------ what the application adds

    @Test
    void extendsTheStatementWithCode() {
        var page = run(request(eq("city", "Paris"), 0, 1), query -> {
            var cb = query.criteriaBuilder();
            query.hqlQuery(PURCHASES);
            query.select("city", query.path("c.city"));
            query.where(cb.notEqual(query.path("p.status"), Status.CANCELLED));
            query.where(eq("p.number", "P-2"));
            query.orderBy(Sort.desc("c.name"));
        });

        assertThat(page.result()).containsExactly(List.of("P-2", "Ada", "Paris"));
        assertThat(page.count()).isEqualTo(1);
    }

    @Test
    void joinsAndGroupsWhatTheStatementStarted() {
        var page = run(request(gt("lines", 1), 0, 10), query -> {
            query.hqlQuery("select p.number as number from Purchase p");
            var line = query.join("p.lines", "l", JoinType.LEFT);
            query.groupBy(query.path("p.number"));
            query.select("lines", query.criteriaBuilder().count(line));
        });

        assertThat(page.result()).containsExactly(List.of("P-1", 2L), List.of("P-4", 2L));
    }

    @Test
    void offersAliasesOfAllRootsAndJoins() {
        run(null, query -> {
            query.hqlQuery("""
                    select c.name as name from Customer c
                      join Purchase p on p.customer = c
                      left join p.lines l
                      cross join Slot s""");
            assertThat(query.from("c").getJavaType()).isEqualTo(Customer.class);
            assertThat(query.from("p").getJavaType()).isEqualTo(Purchase.class);
            assertThat(query.from("l").getJavaType()).isEqualTo(Line.class);
            assertThat(query.from("s").getJavaType()).isEqualTo(Shop.Slot.class);
            assertThatIllegalArgumentException().isThrownBy(() -> query.join("p.lines", "l"));
        });
    }

    @Test
    void identifiesEveryRowOfJoinedEntities() {
        String entityJoin = "select c.name as name, p.number as number from Customer c join Purchase p on p.customer = c";
        assertThat(pageByPage(4, new SortRequest[]{SortRequest.asc("name")}, query -> query.hqlQuery(entityJoin)))
                .hasSize(4);
        String crossJoin = "select c.name as name, s.shelf as shelf, s.position as position from Customer c cross join Slot s";
        assertThat(pageByPage(18, new SortRequest[]{SortRequest.asc("name")}, query -> query.hqlQuery(crossJoin)))
                .hasSize(18);
    }

    // ------------------------------------------------------------------ parameters

    @Test
    void bindsParametersForThePageAndTheTotal() {
        var page = run(request(null, 0, 1), query -> query
                .hqlQuery("select l.id as id from Line l where l.quantity >= :least and l.product in :products")
                .parameter("least", 2).parameter("products", List.of("pen", "ink")));

        assertThat(firsts(page)).containsExactly(1L);
        assertThat(page.count()).isEqualTo(3);
    }

    @Test
    void bindsParametersOfTheSelectionOnlyWhereTheyOccur() {
        var page = run(request(null, 0, 1), query -> query
                .hqlQuery("select concat(:prefix, l.product) as label from Line l").parameter("prefix", "x-"));

        assertThat(firsts(page)).containsExactly("x-pen");
        assertThat(page.count()).isEqualTo(6);
    }

    @Test
    void bindsNull() {
        var page = run(request(null, 0, 1), query -> query
                .hqlQuery("select l.id as id from Line l where :product is null or l.product = :product")
                .parameter("product", null));

        assertThat(page.count()).isEqualTo(6);
    }

    @Test
    void rejectsParametersThatDoNotFit() {
        String hql = "select l.id as id from Line l where l.quantity >= :least";

        assertThatIllegalArgumentException().isThrownBy(
                () -> run(null, query -> query.hqlQuery(hql).parameter("least", 1).parameter("most", 2)))
                .withMessageContaining("most");
        assertThatIllegalArgumentException().isThrownBy(() -> run(null, query -> query.parameter(" ", 1)));
        assertThatIllegalArgumentException().isThrownBy(() -> run(null, query -> query.parameter("enigma_p1", 1)));
        assertThatThrownBy(() -> run(null, query -> query.hqlQuery(hql))).hasMessageContaining("least");
        assertThatIllegalArgumentException().isThrownBy(() -> run(null,
                query -> query.hqlQuery("select l.id as id from Line l where l.quantity >= ?1")))
                .withMessageContaining("named parameters");
    }

    // ------------------------------------------------------------------ set operations, limits, tables

    @Test
    void appliesTheRequestToTheResultOfASetOperation() {
        String hql = """
                select c.name as name, 'customer' as kind from Customer c
                union all
                select l.product as name, 'product' as kind from Line l where l.quantity > :least /* comment */""";
        Consumer<ProjectionContext> project = query -> query.hqlQuery(hql).parameter("least", 2);

        assertThat(firsts(run(request(null, 0, 10, SortRequest.asc("name")), project)))
                .containsExactly("Ada", "Bob", "Cid", "ink", "pen");
        var page = run(request(eq("kind", "product"), 0, 1, SortRequest.desc("name")), project);
        assertThat(firsts(page)).containsExactly("pen");
        assertThat(page.count()).isEqualTo(2);
        pageByPage(5, new SortRequest[0], project);
    }

    @Test
    void extendsASetOperation() {
        var page = run(null, query -> {
            var cb = query.criteriaBuilder();
            query.hqlQuery("""
                    select c.name as name, c.city as city from Customer c where c.city = 'Paris'
                    union select c.name as name, c.city as city from Customer c where c.id = 2""");
            query.where(cb.like(query.path("name"), "%d%"));
            query.select("upper", cb.upper(query.path("name")));
        });

        assertThat(page.result()).containsExactlyInAnyOrder(List.of("Ada", "Paris", "ADA"), List.of("Cid", "Paris", "CID"));
    }

    @Test
    void keepsTheOrderOfASetOperation() {
        String union = "(select c.name as name, c.id as id from Customer c union all select l.product, l.id from Line l where l.id < 3)";

        assertThat(firsts(hql(union + " order by name desc", null))).containsExactly("pen", "ink", "Cid", "Bob", "Ada");
        assertThat(firsts(hql(union + " order by 2 desc, 1", null))).containsExactly("Cid", "Bob", "ink", "Ada", "pen");
        assertThat(firsts(hql(union + " order by 2 desc, 1", null, SortRequest.asc("name"))))
                .containsExactly("Ada", "Bob", "Cid", "ink", "pen");
        assertThat(hql(union + " order by name desc limit 2", null, SortRequest.asc("name")).result())
                .containsExactly(List.of("ink", 2L), List.of("pen", 1L));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> hql(union.substring(1, union.length() - 1) + " order by name desc", null))
                .withMessageContaining("parentheses");
    }

    @Test
    void readsSubqueriesWithinSetOperations() {
        String hql = """
                select c.name as name from Customer c where exists (from Purchase p where p.customer = c)
                union all
                select l.product as name from Line l where l.price = (select max(o.price) from Line o) and l.id < 5""";

        assertThat(firsts(hql(hql, null, SortRequest.asc("name")))).containsExactly("Ada", "Bob", "desk");
        pageByPage(3, new SortRequest[0], query -> query.hqlQuery(hql));
    }

    @Test
    void understandsOrderedSetOperationsAtAnyDepth() {
        String two = "(select c.name as name, c.id as id from Customer c union all select l.product, l.id from Line l where l.id < 3)"
                + " order by name desc limit 2";

        assertThat(firsts(hql("select q.name as name from (" + two + ") q", null, SortRequest.asc("name"))))
                .containsExactly("ink", "pen");
        assertThat(firsts(hql("select s.shelf as name, 0L as id from Slot s where s.position = 0 union all (" + two + ")",
                null, SortRequest.asc("name")))).containsExactly("A", "ink", "pen");
        assertThat(firsts(hql("with t as (" + two + ") select t.name as name from t t", null, SortRequest.asc("name"))))
                .containsExactly("ink", "pen");
        assertThatIllegalArgumentException().isThrownBy(
                () -> hql("(from Customer c where c.id = 1 union from Customer c where c.id = 2) order by city", null));
    }

    @Test
    void appliesTheRequestToTheRowsWithinALimit() {
        String cheapest = "select l.id as id, l.product as product, l.price as price from Line l order by l.price, l.id limit 3";

        assertThat(firsts(hql(cheapest, null))).containsExactly(1L, 3L, 2L);
        assertThat(firsts(hql(cheapest, eq("product", "ink")))).containsExactly(2L);
        var page = run(request(null, 1, 2), query -> query.hqlQuery(cheapest));
        assertThat(firsts(page)).containsExactly(2L);
        assertThat(page.count()).isEqualTo(3);
        assertThat(firsts(hql("select l.id as id from Line l order by l.id desc offset 4", null)))
                .containsExactly(2L, 1L);
    }

    @Test
    void explainsWhatADerivedTableNeeds() {
        assertThatIllegalArgumentException().isThrownBy(() -> hql("select l.product from Line l limit 3", null))
                .withMessageContaining("alias");
        assertThatIllegalArgumentException().isThrownBy(() -> hql("from Line l limit 3", null))
                .withMessageContaining("alias");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> hql("select l.product as product from Line l order by l.price limit 3", null))
                .withMessageContaining("ordered by what it selects");
    }

    @Test
    void readsCommonTableExpressions() {
        String hql = """
                with totals as (select l.product as product, sum(l.quantity) as pieces from Line l group by l.product)
                select t.product as product, t.pieces as pieces from totals t""";

        assertThat(hql(hql, gt("pieces", 3), SortRequest.asc("product")).result())
                .containsExactly(List.of("ink", 4L), List.of("pen", 12L));
        pageByPage(3, new SortRequest[0], query -> query.hqlQuery(hql));
    }

    @Test
    void limitsCommonTableExpressions() {
        assumeFalse(((SessionFactoryImplementor) factory).getJdbcServices().getDialect() instanceof H2Dialect,
                "Hibernate cannot use a common table expression within a derived table of H2");

        assertThat(hql("""
                with t as (select l.product as product, sum(l.quantity) as pieces from Line l group by l.product)
                select t.product as product, t.pieces as pieces from t t order by t.pieces desc limit 2""",
                gt("pieces", 5)).result()).containsExactly(List.of("pen", 12L));
    }

    @Test
    void filtersWindowFunctionsOnlyInADerivedTable() {
        String window = "select l.id as id, row_number() over (partition by l.product order by l.id) as nr from Line l";

        assertThat(firsts(hql(window, null, SortRequest.desc("nr"), SortRequest.asc("id"))))
                .containsExactly(3L, 5L, 6L, 1L, 2L, 4L);
        assertThatThrownBy(() -> hql(window, eq("nr", 1))).isInstanceOf(QueryRuleException.class)
                .hasMessageContaining("'nr'");
        assertThat(firsts(hql("select w.id as id, w.nr as nr from (" + window + ") w", eq("nr", 1),
                SortRequest.asc("id")))).containsExactly(1L, 2L, 4L);
        assertThatThrownBy(() -> hql("select l.id as id, sum(l.quantity) over () as pieces from Line l",
                gt("pieces", 1))).isInstanceOf(QueryRuleException.class);
    }

    // ------------------------------------------------------------------ rows

    public record Pair(String product, Integer quantity) {
    }

    @Test
    void readsEntitiesAndConstructorExpressions() {
        assertThat(firsts(hql("from Line", null)).get(0)).isInstanceOf(Line.class);
        assertThat(firsts(hql("from Line l where l.id > 4", null))).hasSize(2);
        String pair = "select new " + Pair.class.getName() + "(l.product, l.quantity)";
        assertThat(firsts(hql(pair + " from Line l where l.id < 3", null)))
                .containsExactly(new Pair("pen", 2), new Pair("ink", 1));
        assertThat(hql(pair + " as pair, l.id as id from Line l", eq("id", 3)).result())
                .containsExactly(List.of(new Pair("pen", 10), 3L));
        assertThat(firsts(hql("select l.product, l.id from Line l", eq("product", "desk")))).hasSize(2);
    }

    @Test
    void readsElementsByNameAndByPosition() {
        Tuple[] rows = new Tuple[1];
        engine(em).execute(request(null, 0, 1), new PageQueryLifecycle<Object>() {
            @Override
            public void project(ProjectionContext query) {
                query.hqlQuery("select l.product as product, l.quantity, l.id as id from Line l")
                        .select("twice", query.criteriaBuilder().prod(query.<Integer>path("l.quantity"), 2));
            }

            @Override
            public Object map(Tuple row) {
                rows[0] = row;
                return row;
            }
        });

        assertThat(rows[0].get("product")).isEqualTo("pen");
        assertThat(rows[0].get(1)).isEqualTo(2);
        assertThat(rows[0].get("id", Long.class)).isEqualTo(1L);
        assertThat(rows[0].get("twice")).isEqualTo(4);
        assertThat(rows[0].toArray()).hasSize(4);
    }

    @Test
    void fetchesAssociationsWithOneStatement() {
        var page = run(request(null, 0, 2), query -> query
                .hqlQuery("select p from Purchase p join fetch p.customer order by p.number desc"));

        assertThat(page.count()).isEqualTo(4);
        assertThat(firsts(page)).extracting(each -> ((Purchase) each).customer.name).containsExactly("Bob", "Bob");
        assertThat(statistics().getPrepareStatementCount()).isEqualTo(2);
        assertThatIllegalStateException()
                .isThrownBy(() -> hql("select p from Purchase p left join fetch p.lines", null))
                .withMessageContaining("fetched collection");
    }

    // ------------------------------------------------------------------ rules and mistakes

    @Test
    void letsTheClientUseOnlyWhatTheStatementSelects() {
        assertThatThrownBy(() -> hql(PURCHASES, eq("status", "PAID"))).isInstanceOf(QueryRuleException.class);
        assertThatThrownBy(() -> hql(PURCHASES, eq("c.taxNumber", "T1"))).isInstanceOf(QueryRuleException.class);
        assertThatThrownBy(() -> hql(PURCHASES, null, SortRequest.asc("p.note"))).isInstanceOf(QueryRuleException.class);
        assertThatThrownBy(() -> hql("select p.number as number, p.note as note from Purchase p", eq("note", "n1")))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("internal");
        assertThatThrownBy(() -> hql("select p.number as number, c.taxNumber as tax from Purchase p join p.customer c",
                eq("tax", "T1"))).isInstanceOf(QueryRuleException.class).hasMessageContaining("confidential");
        assertThatThrownBy(() -> hql("select p.customer.taxNumber from Purchase p", eq("customer.taxNumber", "T1")))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("confidential");
    }

    @Test
    void treatsValuesOfTheClientAsValues() {
        assertThat(hql(PURCHASES, eq("number", "' or 1 = 1 or '' = '")).result()).isEmpty();
        assertThat(hql(PURCHASES, contains("number", "%")).result()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "update Line l set l.quantity = 1", "delete from Line", "selec x",
            "select l.nothing as x from Line l", "select x.id as id from Nothing x"})
    void rejectsWhatIsNoSelectStatement(String hql) {
        assertThatIllegalArgumentException().isThrownBy(() -> hql(hql, null));
    }

    @Test
    void rejectsMistakesOfTheApplication() {
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> {
            query.from(Purchase.class);
            query.hqlQuery(PURCHASES);
        }));
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> query.hqlQuery(PURCHASES).hqlQuery(PURCHASES)));
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> query.hqlQuery(PURCHASES).nativeQuery("select 1 as a")));
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> {
            query.nativeQuery("select 1 as a").column("a", Integer.class);
            query.hqlQuery(PURCHASES);
        }));
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> {
            query.hqlQuery(PURCHASES);
            query.criteriaQuery().select(query.criteriaBuilder().tuple(query.path("p.id")));
        }));
        assertThatIllegalArgumentException().isThrownBy(() -> run(null, query ->
                query.hqlQuery(PURCHASES).select("buyer", query.path("p.number"))));
    }
}
