package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.engine.QuerySettings;
import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.lifecycle.Shop.Customer;
import ir.sinqro.enigma.lifecycle.Shop.Line;
import ir.sinqro.enigma.lifecycle.Shop.Purchase;
import ir.sinqro.enigma.lifecycle.Shop.PurchaseDto;
import ir.sinqro.enigma.lifecycle.Shop.Slot;
import ir.sinqro.enigma.lifecycle.Shop.Status;
import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.PageRequest;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.model.SingleValue;
import ir.sinqro.enigma.model.SortRequest;
import jakarta.data.Sort;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Root;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static ir.sinqro.enigma.query.Filters.and;
import static ir.sinqro.enigma.query.Filters.contains;
import static ir.sinqro.enigma.query.Filters.eq;
import static ir.sinqro.enigma.query.Filters.gt;
import static ir.sinqro.enigma.query.Filters.gte;
import static ir.sinqro.enigma.query.Filters.in;
import static ir.sinqro.enigma.query.Filters.isNull;
import static ir.sinqro.enigma.query.Filters.lte;
import static ir.sinqro.enigma.query.Filters.not;
import static ir.sinqro.enigma.query.Filters.or;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QueryLifecycleTest extends LifecycleTestSupport {

    /** Purchases with their number and the name of the customer. */
    private static void purchases(ProjectionContext query) {
        var purchase = query.from(Purchase.class, "p");
        query.select(purchase.get("number"));
        query.select("buyer", query.path("customer.name"));
    }

    // ------------------------------------------------------------------ automatic part

    @Test
    void appliesFilterOrderAndPageOfTheRequest() {
        var page = run(request(in("number", "P-1", "P-2", "P-3"), 0, 2, SortRequest.desc("number")),
                QueryLifecycleTest::purchases);

        assertThat(page.result()).containsExactly(List.of("P-3", "Bob"), List.of("P-2", "Ada"));
        assertThat(page.count()).isEqualTo(3);
        assertThat(page.totalPages()).isEqualTo(2);
        assertThat(page.hasNext()).isTrue();
    }

    @Test
    void acceptsAMissingRequest() {
        var page = run(null, QueryLifecycleTest::purchases);

        assertThat(firsts(page)).containsExactly("P-1", "P-2", "P-3", "P-4", "P-5");
        assertThat(page.size()).isEqualTo(20);
    }

    @Test
    void countsOnlyIfThePageDoesNotShowTheTotal() {
        run(request(null, 0, 10), QueryLifecycleTest::purchases);
        assertThat(statistics().getPrepareStatementCount()).isEqualTo(1);

        assertThat(run(request(null, 1, 2), QueryLifecycleTest::purchases).count()).isEqualTo(5);
        assertThat(statistics().getPrepareStatementCount()).isEqualTo(3);
    }

    @Test
    void reportsTheTotalForAPageBehindTheEnd() {
        var page = run(request(null, 9, 10), QueryLifecycleTest::purchases);

        assertThat(page.result()).isEmpty();
        assertThat(page.count()).isEqualTo(5);
    }

    @Test
    void pagesNeitherRepeatNorSkipRowsThatLookTheSame() {
        List<Object> seen = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            run(request(null, page, 2, SortRequest.asc("product")), query -> {
                var slot = query.from(Slot.class);
                query.select(slot.get("product"), slot.get("shelf"), slot.get("position"));
            }).result().forEach(row -> seen.add(row.get(1) + "" + row.get(2)));
        }
        assertThat(seen).containsExactlyInAnyOrder("A0", "B1", "A2", "B3", "A4", "B5");
    }

    @Test
    void limitsTheFilterAndTheSort() {
        QuerySettings defaults = QuerySettings.defaults();
        FilterNode deep = eq("number", "x");
        for (int i = 0; i <= defaults.maxFilterDepth(); i++) {
            deep = not(deep);
        }
        QueryRequest tooDeep = request(deep, 0, 10);
        assertThatThrownBy(() -> run(tooDeep, QueryLifecycleTest::purchases))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("depth");

        SortRequest[] sorts = new SortRequest[defaults.maxSortFields() + 1];
        Arrays.fill(sorts, SortRequest.asc("number"));
        assertThatThrownBy(() -> run(request(null, 0, 10, sorts), QueryLifecycleTest::purchases))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("Too many sort fields");
    }

    // ------------------------------------------------------------------ stage 1

    @Test
    void renamesFieldsOfFiltersAndSorts() {
        var page = run(request(contains("name", "A"), 0, 10, SortRequest.desc("day")),
                filters -> filters.rename("name", "customer.name").rename("day", "p.placed"),
                QueryLifecycleTest::purchases);

        assertThat(firsts(page)).containsExactly("P-2", "P-1");
    }

    @Test
    void conditionsAreEnabledByDefault() {
        run(request(eq("number", "P-1"), 0, 10), filters -> {
            assertThat(filters.conditions()).singleElement().satisfies(condition -> {
                assertThat(condition.isDisabled()).isFalse();
                assertThat(condition.field()).isEqualTo("number");
                assertThat(condition.operator()).isEqualTo(ComparisonOperator.EQ);
                assertThat(condition.value()).isEqualTo(new SingleValue("P-1"));
            });
        }, QueryLifecycleTest::purchases);
    }

    @Test
    void handsDisabledFiltersToTheNextStagesWithoutApplyingThem() {
        FilterNode filter = and(eq("number", "P-1"), eq("minQuantity", "10"),
                or(gte("minQuantity", 3), in("colour", "red", "blue")));
        AtomicReference<DisabledFilters> last = new AtomicReference<>();

        PageResponse<List<Object>> page = engine(em).execute(request(filter, 0, 10), new PageQueryLifecycle<>() {
            @Override
            public void filter(FilterContext filters) {
                filters.disable("minQuantity", "unknown");
                filters.conditions("colour").forEach(c -> c.rename("color").setDisabled(true));
            }

            @Override
            public void project(ProjectionContext query) {
                purchases(query);
                DisabledFilters disabled = query.disabledFilters();
                assertThat(disabled).containsOnlyKeys("minQuantity", "color");
                assertThat(disabled.get("minQuantity")).extracting(DisabledFilter::operator)
                        .containsExactly(ComparisonOperator.EQ, ComparisonOperator.GTE);
                assertThat(disabled.value("minQuantity", Integer.class)).contains(10);
                assertThat(disabled.values("color", String.class)).containsExactly("red", "blue");
                assertThat(disabled.first("color")).get().extracting(DisabledFilter::clientField).isEqualTo("colour");
                assertThat(disabled.value("missing", String.class)).isEmpty();
                assertThat(disabled.values("missing", String.class)).isEmpty();
                assertThatThrownBy(() -> disabled.value("color", String.class)).isInstanceOf(QueryRuleException.class);
                assertThatThrownBy(() -> disabled.put("x", List.of()))
                        .isInstanceOf(UnsupportedOperationException.class);
            }

            @Override
            public List<Object> map(Tuple row) {
                return List.of(row.get(0));
            }

            @Override
            public PageResponse<List<Object>> respond(PageResponse<List<Object>> response, ResultContext context) {
                last.set(context.disabledFilters());
                return response;
            }
        });

        assertThat(firsts(page)).containsExactly("P-1");
        assertThat(last.get()).containsKey("minQuantity");
    }

    @Test
    void aGroupWithoutEnabledConditionsDisappears() {
        FilterNode filter = or(and(eq("number", "P-1"), eq("a", 1)), not(eq("a", 2)), and(eq("a", 3), eq("a", 4)));

        assertThat(firsts(run(request(filter, 0, 10), filters -> filters.disable("a"),
                QueryLifecycleTest::purchases))).containsExactly("P-1");
        assertThat(run(request(not(eq("a", 2)), 0, 10), filters -> filters.disable("a"),
                QueryLifecycleTest::purchases).count()).isEqualTo(5);
    }

    @Test
    void changesComparisonsRestrictionsOrderAndPage() {
        var page = run(request(eq("number", "p"), 3, 1, SortRequest.asc("number"), SortRequest.asc("x")), filters -> {
            filters.conditions("number").forEach(
                    c -> c.compare(ComparisonOperator.STARTS_WITH, new SingleValue("P")));
            filters.add(eq("customer.city", "Paris"));
            filters.sort(filters.sort().stream().filter(s -> !s.field().equals("x"))
                    .map(s -> SortRequest.desc(s.field())).toList());
            filters.page(new PageRequest(0, 10));
        }, QueryLifecycleTest::purchases);

        assertThat(firsts(page)).containsExactly("P-2", "P-1");
        assertThat(page.page()).isZero();
        assertThat(page.size()).isEqualTo(10);
    }

    @Test
    void leavesTheRequestUntouched() {
        QueryRequest request = request(eq("name", "Ada"), 0, 10, SortRequest.asc("name"));
        engine(em).execute(request, new Script(filters -> filters.rename("name", "customer.name"), query -> {
            purchases(query);
            assertThat(query.request()).isSameAs(request);
        }));
        assertThat(request).isEqualTo(request(eq("name", "Ada"), 0, 10, SortRequest.asc("name")));
    }

    // ------------------------------------------------------------------ what a client may use

    @ParameterizedTest
    @ValueSource(strings = {"status", "customer.city", "p.status", "customer.taxNumber", "lines.product", "nope", "p"})
    void rejectsFieldsThatAreNotPartOfTheQuery(String field) {
        assertThatThrownBy(() -> run(request(eq(field, "x"), 0, 10), QueryLifecycleTest::purchases))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("'" + field + "'");
        assertThatThrownBy(() -> run(request(null, 0, 10, SortRequest.asc(field)), QueryLifecycleTest::purchases))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("'" + field + "'");
    }

    @Test
    void allowsFurtherPaths() {
        assertThat(firsts(run(request(and(eq("status", "PAID"), eq("customer.city", "Paris")), 0, 10),
                filters -> filters.allow("status", "customer.city"), QueryLifecycleTest::purchases)))
                .containsExactly("P-1");
    }

    @Test
    void allowsTheFieldsOfADto() {
        Consumer<FilterContext> allow = filters -> filters.allowFieldsOf(PurchaseDto.class);

        assertThat(firsts(run(request(and(eq("status", "OPEN"), eq("products", "pen")), 0, 10,
                SortRequest.desc("buyer")), allow, QueryLifecycleTest::purchases))).containsExactly("P-2");
        assertThatThrownBy(() -> run(request(eq("placed", "2026-01-01"), 0, 10), allow, QueryLifecycleTest::purchases))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("not indexed");
        assertThatThrownBy(() -> run(request(eq("customer.city", "Paris"), 0, 10), allow,
                QueryLifecycleTest::purchases)).isInstanceOf(QueryRuleException.class);
    }

    @Test
    void theFieldsOfADtoMustBelongToTheBaseEntity() {
        assertThatIllegalStateException().isThrownBy(() -> run(request(eq("status", "PAID"), 0, 10),
                filters -> filters.allowFieldsOf(PurchaseDto.class),
                query -> query.select(query.from(Customer.class).get("name")))).withMessageContaining("Customer");
    }

    @Test
    void selectingADisabledAttributeDoesNotMakeItQueryable() {
        for (String field : List.of("note", "remark")) {
            assertThatThrownBy(() -> run(request(eq(field, "n1"), 0, 10), query -> {
                var purchase = query.from(Purchase.class);
                query.select(purchase.get("note"));
                query.select("remark", purchase.get("note"));
            })).isInstanceOf(QueryRuleException.class).hasMessageContaining("note").hasMessageContaining("internal");
        }
    }

    @Test
    void selectingADisabledAttributeOfAnAssociationDoesNotMakeItQueryable() {
        for (String field : List.of("purchase.customer.taxNumber", "tax")) {
            for (QueryRequest request : List.of(request(eq(field, "T1"), 0, 10),
                    request(null, 0, 10, SortRequest.asc(field)))) {
                assertThatThrownBy(() -> run(request, query -> {
                    query.from(Line.class);
                    var customer = query.join("purchase.customer", "c");
                    query.select(query.path("purchase.customer.taxNumber"));
                    query.select("tax", customer.get("taxNumber"));
                })).isInstanceOf(QueryRuleException.class).hasMessageContaining("confidential");
            }
        }
    }

    @Test
    void selectingADisabledAttributeOfAJoinDoesNotMakeItQueryable() {
        assertThatThrownBy(() -> run(request(eq("remark", "n1"), 0, 5), query -> {
            query.from(Customer.class);
            query.join("purchases", "p");
            query.select("remark", query.path("p.note"));
        })).isInstanceOf(QueryRuleException.class).hasMessageContaining("internal");
    }

    @Test
    void theApplicationMayUseADisabledAttribute() {
        assertThat(firsts(run(request(eq("remark", "n1"), 0, 10), filters -> filters.rename("remark", "note"),
                QueryLifecycleTest::purchases))).containsExactly("P-1");
    }

    @Test
    void reportsValuesThatDoNotFitWithTheNameOfTheClient() {
        assertThatThrownBy(() -> run(request(eq("state", "NOPE"), 0, 10),
                filters -> filters.rename("state", "status"), QueryLifecycleTest::purchases))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("state");
    }

    // ------------------------------------------------------------------ stage 2

    @Test
    void selectsTheRootByDefault() {
        var page = run(request(eq("name", "Ada"), 0, 10), filters -> filters.allow("name"),
                query -> query.from(Customer.class));

        assertThat(firsts(page)).singleElement().isInstanceOfSatisfying(Customer.class,
                customer -> assertThat(customer.name).isEqualTo("Ada"));
    }

    @Test
    void followsNestedPaths() {
        var page = run(request(eq("customer.referredBy.name", "Ada"), 0, 10), query -> {
            query.select(query.from(Purchase.class).get("number"));
            query.select(query.path("customer.name"), query.path("customer.referredBy.name"));
            query.orderBy(Sort.desc("customer.name"), Sort.desc("number"));
        });

        assertThat(page.result()).containsExactly(List.of("P-4", "Bob", "Ada"), List.of("P-3", "Bob", "Ada"));
    }

    @Test
    void joinsByAliasAndFiltersTheJoinedRows() {
        var page = run(request(eq("product", "ink"), 0, 10), filters -> filters.rename("product", "l.product"),
                query -> {
                    query.from(Purchase.class, "p");
                    var customer = query.join("p.customer", "c");
                    var line = query.join("p.lines", "l", JoinType.LEFT);
                    query.select(query.path("p.number"), customer.get("name"), line.get("product"));
                });

        assertThat(page.result()).containsExactly(List.of("P-1", "Ada", "ink"), List.of("P-4", "Bob", "ink"));
    }

    @Test
    void joinsTheLastSegmentOfAPath() {
        var page = run(null, query -> {
            query.from(Line.class, "l");
            query.join("l.purchase.customer", "c");
            query.select("product", query.path("l.product"));
            query.select(query.from("c").get("name"));
            query.where(eq("c.name", "Bob"));
        });

        assertThat(firsts(page)).containsExactly("desk", "ink", "desk");
    }

    @Test
    void aFilterThroughAToManyAssociationSelectsEntitiesAndNotRows() {
        FilterNode sameLine = and(eq("lines.product", "ink"), gte("lines.quantity", 2));
        var page = run(request(sameLine, 0, 10), filters -> filters.allow("lines.product", "lines.quantity"),
                query -> {
                    query.from(Purchase.class, "p");
                    query.join("lines", "l");
                    query.select(query.path("number"), query.path("l.product"));
                });

        // Both lines of the only purchase with a line of two or more inks.
        assertThat(page.result()).containsExactly(List.of("P-4", "ink"), List.of("P-4", "desk"));
        assertThat(page.count()).isEqualTo(2);
    }

    /** The meaning of the simple queries: any element for which the condition as a whole is true. */
    @Test
    void evaluatesNotAndOrPerElement() {
        assertThat(firsts(run(request(not(eq("tags", "gift")), 0, 10), filters -> filters.allow("tags"),
                QueryLifecycleTest::purchases))).containsExactly("P-2", "P-4");
        assertThat(firsts(run(request(or(eq("tags", "gift"), eq("number", "P-5")), 0, 10),
                filters -> filters.allow("tags"), QueryLifecycleTest::purchases)))
                .containsExactly("P-1", "P-2", "P-5");
    }

    @Test
    void sortsByAToManyField() {
        assertThat(firsts(run(request(null, 0, 10, SortRequest.desc("lines.price")),
                filters -> filters.add(not(isNull("lines.price"))).allow("lines.price"),
                QueryLifecycleTest::purchases))).containsExactly("P-3", "P-4", "P-1", "P-2");
    }

    /** The sub-query must refer to the joined element of the row, not to any element of the root. */
    @Test
    void toManyFieldsBelowAJoinedCollectionBelongToTheElementOfTheRow() {
        Consumer<ProjectionContext> purchasesOfCustomers = query -> {
            query.from(Customer.class);
            query.join("purchases", "p");
            query.select(query.path("p.number"));
        };
        assertThat(firsts(run(request(null, 0, 10, SortRequest.desc("p.tags")),
                filters -> filters.allow("p.tags").add(in("p.number", "P-1", "P-2", "P-4")), purchasesOfCustomers)))
                .containsExactly("P-2", "P-4", "P-1");
        assertThat(firsts(run(request(eq("p.tags", "urgent"), 0, 10), filters -> filters.allow("p.tags"),
                purchasesOfCustomers))).containsExactly("P-2", "P-4");
    }

    @Test
    void toManyFieldsWorkWithCompositeIds() {
        Consumer<ProjectionContext> children = query -> {
            query.from(Slot.class);
            query.join("children", "c", JoinType.LEFT);
            query.select(query.path("c.position"), query.path("position"));
            query.where(eq("position", 0));
        };
        assertThat(firsts(run(request(in("c.labels", "label 2", "label 5"), 0, 10),
                filters -> filters.allow("c.labels"), children))).containsExactly(2, 5);
        assertThat(firsts(run(request(null, 0, 10, SortRequest.desc("c.labels")),
                filters -> filters.allow("c.labels"), children))).containsExactly(5, 4, 3, 2, 1);
        assertThat(firsts(run(request(eq("children.labels", "label 3"), 0, 10), filters -> filters
                .allow("children.labels"), query -> query.select(query.from(Slot.class).get("position")))))
                .containsExactly(0);
    }

    @Test
    void filtersGroupsByAggregates() {
        Consumer<ProjectionContext> project = query -> {
            var cb = query.criteriaBuilder();
            var line = query.from(Line.class, "l");
            query.select("product", line.get("product"));
            query.aggregate("sold", cb.sum(line.<Integer>get("quantity")));
            query.aggregate("purchases", cb.countDistinct(query.path("purchase.id")));
            query.groupBy(line.get("product"));
        };

        var all = run(request(null, 0, 2, SortRequest.desc("sold")), project);
        assertThat(all.result()).hasSize(2);
        assertThat(all.result().get(0).get(0)).isEqualTo("pen");
        assertThat(((Number) all.result().get(0).get(1)).longValue()).isEqualTo(12);
        assertThat(all.count()).isEqualTo(3);

        // One condition for the rows, one for the groups.
        assertThat(firsts(run(request(and(in("product", "ink", "desk"), gt("sold", 2)), 0, 10), project)))
                .containsExactly("ink");
        // A condition on rows below OR with one on groups has to wait for the groups.
        assertThat(firsts(run(request(or(eq("product", "desk"), gt("sold", 11)), 0, 10), project)))
                .containsExactly("desk", "pen");
        assertThat(run(request(gt("purchases", 1), 0, 1), project).count()).isEqualTo(3);
    }

    @Test
    void appliesDisabledFiltersByHand() {
        var page = run(request(and(eq("customer.city", "Paris"), eq("minTotal", "7")), 0, 10), filters -> {
            filters.disable("minTotal").allow("customer.city");
        }, query -> {
            var cb = query.criteriaBuilder();
            var purchase = query.from(Purchase.class);
            var total = query.criteriaQuery().subquery(BigDecimal.class);
            var line = total.from(Line.class);
            total.select(cb.sum(cb.prod(line.<BigDecimal>get("price"), line.<BigDecimal>get("price"))));
            total.where(cb.equal(line.get("purchase"), purchase));
            query.select(purchase.get("number"));
            query.disabledFilters().value("minTotal", BigDecimal.class)
                    .ifPresent(min -> query.where(cb.greaterThanOrEqualTo(total, min)));
        });

        assertThat(firsts(page)).containsExactly("P-1");
    }

    @Test
    void combinesTheCriteriaApiWithTheShortcuts() {
        var page = run(request(eq("number", "P-1"), 0, 10), query -> {
            var cb = query.criteriaBuilder();
            var criteria = query.criteriaQuery();
            var purchase = criteria.from(Purchase.class);
            Join<Purchase, Customer> customer = purchase.join("customer", JoinType.LEFT);
            query.alias("c", customer);
            criteria.where(cb.equal(purchase.get("status"), Status.PAID));
            query.where(cb.isNotNull(customer.get("name")), cb.equal(query.path("c.city"), "Paris"));
            query.where(lte("placed", LocalDate.of(2026, 1, 31)));
            var rank = cb.selectCase().when(cb.equal(query.path("c.name"), "Ada"), 1).otherwise(2);
            criteria.select(cb.tuple(purchase.get("number"), rank));
        });

        assertThat(page.result()).containsExactly(List.of("P-1", 1));
    }

    @Test
    void supportsWindowFunctions() {
        var page = run(request(null, 0, 2, SortRequest.desc("rank"), SortRequest.asc("product")), query -> {
            var cb = query.criteriaBuilder();
            var line = query.from(Line.class);
            query.select("product", line.get("product"));
            query.select("rank", cb.rowNumber(cb.createWindow().partitionBy(line.get("product"))
                    .orderBy(cb.asc(line.get("id")))));
        });

        assertThat(firsts(page)).containsExactly("desk", "ink");
        assertThat(page.count()).isEqualTo(6);
    }

    @Test
    void aWindowFunctionCannotBeFiltered() {
        assertThatThrownBy(() -> run(request(eq("rank", 1), 0, 5), query -> {
            var cb = query.criteriaBuilder();
            var line = query.from(Line.class);
            query.select("rank", cb.rowNumber(cb.createWindow().orderBy(cb.asc(line.get("id")))));
        })).isInstanceOf(QueryRuleException.class).hasMessageContaining("'rank'");
    }

    @Test
    void recognizesAggregates() {
        var page = run(request(gt("lines", 1), 0, 5), query -> {
            var line = query.from(Line.class);
            query.select("number", line.get("purchase").get("number"));
            query.select("lines", query.criteriaBuilder().count(line));
            query.groupBy(line.get("purchase").get("number"));
        });

        assertThat(page.result()).containsExactly(List.of("P-1", 2L), List.of("P-4", 2L));
    }

    @Test
    void countsOneRowForAggregatesWithoutGroups() {
        List<Consumer<ProjectionContext>> variants = List.of(
                query -> query.aggregate("lines", query.criteriaBuilder().count(query.from(Line.class))),
                query -> query.select("lines", query.criteriaBuilder().count(query.from(Line.class))),
                query -> query.select(query.criteriaBuilder().count(query.from(Line.class))),
                query -> {
                    var line = query.criteriaQuery().from(Line.class);
                    query.criteriaQuery().multiselect(query.criteriaBuilder().count(line));
                });

        for (Consumer<ProjectionContext> variant : variants) {
            var page = run(request(null, 0, 1), variant);
            assertThat(page.result()).containsExactly(List.of(6L));
            assertThat(page.count()).isEqualTo(1);
            assertThat(run(request(null, 1, 1), variant).count()).isEqualTo(1);
        }
        assertThat(run(request(gt("lines", 6), 0, 1), variants.get(1)).count()).isZero();
    }

    @Test
    void theTotalMatchesTheRowsOfPathsWithoutAJoin() {
        List<Consumer<ProjectionContext>> variants = List.of(
                query -> query.select("buyer", query.from(Purchase.class).get("customer").get("name")),
                query -> query.select(query.from(Purchase.class).get("customer")),
                query -> {
                    var purchase = query.from(Purchase.class);
                    query.select("number", purchase.get("number"));
                    query.orderBy(query.criteriaBuilder().asc(purchase.get("customer").get("name")));
                });

        for (Consumer<ProjectionContext> variant : variants) {
            assertThat(run(request(null, 0, 10), variant).result()).hasSize(4);
            assertThat(run(request(null, 0, 1), variant).count()).isEqualTo(4);
        }
        assertThat(run(request(null, 0, 1), QueryLifecycleTest::purchases).count()).isEqualTo(5);
    }

    @Test
    void selectsTheSameExpressionTwice() {
        var page = run(request(eq("b", "P-2"), 0, 10), query -> {
            query.from(Purchase.class);
            query.select("a", query.path("number"));
            query.select("b", query.path("number"));
        });

        assertThat(page.result()).containsExactly(List.of("P-2", "P-2"));
    }

    @Test
    void aFetchedCollectionCannotBePaged() {
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> query.from(Purchase.class).fetch("lines")))
                .withMessageContaining("fetched collection");
    }

    @Test
    void bindsParametersForThePageAndTheTotal() {
        var page = run(request(null, 0, 1), query -> {
            var cb = query.criteriaBuilder();
            var line = query.from(Line.class);
            query.select("id", line.get("id"));
            query.select(cb.concat(cb.parameter(String.class, "prefix"), line.<String>get("product")));
            query.where(cb.gt(line.<Integer>get("quantity"), cb.parameter(Integer.class, "least")));
            query.parameter("least", 1).parameter("prefix", "x-");
        });

        assertThat(page.result()).containsExactly(List.of(1L, "x-pen"));
        assertThat(page.count()).isEqualTo(3);
        assertThatIllegalArgumentException().isThrownBy(() -> run(null, query -> {
            purchases(query);
            query.parameter("unknown", 1);
        })).withMessageContaining("unknown");
    }

    @Test
    void pagesNeitherRepeatNorSkipRowsOfJoinedEntities() {
        List<Object> rows = new ArrayList<>();
        for (int page = 0; page < 6; page++) {
            rows.addAll(run(request(null, page, 3, SortRequest.asc("city")), query -> {
                var cb = query.criteriaBuilder();
                var customer = query.from(Customer.class);
                var line = customer.join(Line.class, JoinType.INNER);
                line.on(cb.isNotNull(line.get("id")));
                query.select("city", customer.get("city"));
                query.select(customer.get("id"), line.get("id"));
            }).result());
        }

        assertThat(rows).hasSize(18).doesNotHaveDuplicates();
    }

    @Test
    void supportsCommonTableExpressionsAndDerivedRoots() {
        for (boolean cte : new boolean[]{true, false}) {
            Consumer<ProjectionContext> project = query -> {
                var cb = query.criteriaBuilder();
                var criteria = query.criteriaQuery();
                Root<Tuple> totals;
                if (cte) {
                    var inner = cb.createTupleQuery();
                    var line = inner.from(Line.class);
                    inner.select(cb.tuple(line.get("product").alias("product"),
                            cb.sumAsLong(line.<Integer>get("quantity")).alias("sold")));
                    inner.groupBy(line.get("product"));
                    totals = criteria.from(criteria.with(inner));
                } else {
                    var inner = criteria.subquery(Tuple.class);
                    var line = inner.from(Line.class);
                    inner.multiselect(line.get("product").alias("product"),
                            cb.sumAsLong(line.<Integer>get("quantity")).alias("sold"));
                    inner.groupBy(line.get("product"));
                    totals = criteria.from(inner);
                }
                query.select("product", totals.get("product"));
                query.select("sold", totals.get("sold"));
            };

            var page = run(request(gt("sold", 2), 0, 1, SortRequest.desc("sold")), project);
            assertThat(page.result()).containsExactly(List.of("pen", 12L));
            assertThat(page.count()).isEqualTo(2);
            assertThatIllegalStateException().isThrownBy(() -> run(request(eq("status", "x"), 0, 1),
                    filters -> filters.allowFieldsOf(PurchaseDto.class), project)).withMessageContaining("PurchaseDto");
        }
    }

    @Test
    void countsDistinctRows() {
        Consumer<ProjectionContext> project = query -> {
            query.from(Purchase.class);
            query.select("city", query.path("customer.city"));
            query.where(not(isNull("customer")));
            query.distinct(true);
        };

        var page = run(request(null, 0, 1), project);
        assertThat(firsts(page)).containsExactly("Berlin");
        assertThat(page.count()).isEqualTo(2);
        assertThat(firsts(run(request(null, 0, 10, SortRequest.desc("city")), project)))
                .containsExactly("Paris", "Berlin");
    }

    @Test
    void ordersByDefaultAfterTheClient() {
        Consumer<ProjectionContext> project = query -> {
            purchases(query);
            query.orderBy(Sort.descIgnoreCase("buyer"));
            query.orderBy(query.criteriaBuilder().desc(query.path("number")));
            query.where(not(isNull("customer")));
        };

        assertThat(firsts(run(request(null, 0, 10), project))).containsExactly("P-4", "P-3", "P-2", "P-1");
        assertThat(firsts(run(request(null, 0, 10, SortRequest.asc("buyer")), project)))
                .containsExactly("P-2", "P-1", "P-4", "P-3");
        assertThat(firsts(run(request(null, 0, 10, SortRequest.asc("number")), project)))
                .containsExactly("P-1", "P-2", "P-3", "P-4");
    }

    @Test
    void countsQueriesWithADefaultOrder() {
        var plain = run(request(null, 1, 2), query -> {
            purchases(query);
            query.orderBy(Sort.desc("number"));
        });
        assertThat(firsts(plain)).containsExactly("P-3", "P-2");
        assertThat(plain.count()).isEqualTo(5);

        var grouped = run(request(null, 0, 1), query -> {
            var cb = query.criteriaBuilder();
            var line = query.from(Line.class);
            query.select("product", line.get("product"));
            query.aggregate("lines", cb.count(line));
            query.groupBy(line.get("product")).orderBy(Sort.desc("lines"), Sort.desc("product"));
        });
        assertThat(firsts(grouped)).containsExactly("pen");
        assertThat(grouped.count()).isEqualTo(3);
    }

    @Test
    void fetchesAssociationsOfASelectedEntity() {
        var page = run(request(eq("status", "PAID"), 0, 1), filters -> filters.allow("status"), query ->
                query.from(Purchase.class).fetch("customer"));

        assertThat(page.count()).isEqualTo(2);
        assertThat(((Purchase) page.result().get(0).get(0)).customer)
                .satisfies(customer -> assertThat(Hibernate.isInitialized(customer)).isTrue());
    }

    @Test
    void aDistinctQueryIsOnlySortedByWhatItSelects() {
        Consumer<ProjectionContext> cities = query -> {
            query.from(Customer.class);
            query.select(query.path("city"));
            query.distinct(true);
        };
        assertThat(firsts(run(request(null, 0, 10, SortRequest.desc("city")), cities)))
                .containsExactly("Paris", "Berlin");
        assertThatThrownBy(() -> run(request(null, 0, 10, SortRequest.asc("name")),
                filters -> filters.allow("name"), cities))
                .isInstanceOf(QueryRuleException.class).hasMessageContaining("name").hasMessageContaining("distinct");
    }

    @Test
    void customizesTheQueryButNotThePage() {
        List<String> comments = new ArrayList<>();
        var page = run(request(null, 0, 2), query -> {
            purchases(query);
            query.customize(q -> q.setComment("report").setMaxResults(1));
            query.customize(q -> comments.add(q.getComment()));
        });

        assertThat(page.result()).hasSize(2);
        assertThat(comments).containsExactly("report");
    }

    @Test
    void rejectsMistakesOfTheApplication() {
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> { }));
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> query.path("name")));
        assertThatIllegalArgumentException().isThrownBy(() -> run(null, query -> {
            query.from(Purchase.class, "p");
            query.from(Customer.class, "p");
        })).withMessageContaining("'p'");
        assertThatIllegalArgumentException().isThrownBy(() -> run(null, query -> {
            purchases(query);
            query.select("buyer", query.path("number"));
        })).withMessageContaining("'buyer'");
        assertThatIllegalArgumentException().isThrownBy(() -> run(null, query -> query.from("p")));
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> {
            purchases(query);
            query.criteriaQuery().select(query.criteriaBuilder().tuple(query.path("number")));
        }));
        assertThatIllegalStateException().isThrownBy(() -> run(null, query -> {
            purchases(query);
            query.nativeQuery("select 1 as a").column("a", Integer.class);
        }));
    }

    // ------------------------------------------------------------------ stage 3

    record Summary(String number, String buyer, Object greeting) {
    }

    /** Not a page. */
    record Report(List<Summary> rows, long total, long customers) {
    }

    @Test
    void mapsTuplesInTheOrderOfTheSelectionIntoAResponseOfItsOwn() {
        Report report = engine(em).execute(request(null, 0, 2), new QueryLifecycle<Summary, Report>() {
            @Override
            public void filter(FilterContext filters) {
                filters.attributes().put("greeting", "hello");
            }

            @Override
            public void project(ProjectionContext query) {
                purchases(query);
                query.select(query.path("status"), query.path("number"));
            }

            @Override
            public Summary map(Tuple row) {
                assertThat(row.toArray()).hasSize(4);
                assertThat(row.getElements()).hasSize(4);
                assertThat(row.get(0)).isEqualTo(row.get(3));
                assertThat(row.get(2, Status.class)).isNotNull();
                assertThat(row.get("buyer")).isEqualTo(row.get(1, String.class));
                return new Summary(row.get(0, String.class), row.get("buyer", String.class), null);
            }

            @Override
            public List<Summary> mapAll(List<Tuple> rows, ResultContext context) {
                return QueryLifecycle.super.mapAll(rows, context).stream().map(summary -> new Summary(
                        summary.number(), summary.buyer(), context.attributes().get("greeting"))).toList();
            }

            @Override
            public Report respond(PageResponse<Summary> page, ResultContext context) {
                Long customers = context.session()
                        .createSelectionQuery("select count(*) from Customer", Long.class).getSingleResult();
                return new Report(page.result(), page.count(), customers);
            }
        });

        assertThat(report).isEqualTo(new Report(
                List.of(new Summary("P-1", "Ada", "hello"), new Summary("P-2", "Ada", "hello")), 5, 3));
    }

    @Test
    void contextsAreClosedAfterTheirStage() {
        AtomicReference<FilterContext> filters = new AtomicReference<>();
        AtomicReference<FilterCondition> condition = new AtomicReference<>();
        AtomicReference<ProjectionContext> projection = new AtomicReference<>();
        run(request(eq("number", "P-1"), 0, 10), context -> {
            filters.set(context);
            condition.set(context.conditions().get(0));
        }, query -> {
            assertThatIllegalStateException().isThrownBy(() -> condition.get().setDisabled(true));
            purchases(query);
            projection.set(query);
        });

        assertThatIllegalStateException().isThrownBy(() -> filters.get().rename("a", "b"));
        assertThatIllegalStateException().isThrownBy(() -> projection.get().from(Customer.class));
        assertThatIllegalStateException().isThrownBy(() -> projection.get().criteriaQuery());
    }

    @Test
    void attributesStartEmpty() {
        Consumer<FilterContext> fill = filters -> {
            Map<String, Object> attributes = filters.attributes();
            assertThat(attributes).isEmpty();
            attributes.put("seen", true);
        };
        run(null, fill, QueryLifecycleTest::purchases);
        run(null, fill, QueryLifecycleTest::purchases);
    }
}
