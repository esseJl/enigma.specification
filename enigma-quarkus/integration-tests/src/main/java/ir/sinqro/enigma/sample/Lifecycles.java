package ir.sinqro.enigma.sample;

import ir.sinqro.enigma.contract.Dtos.CategoryStats;
import ir.sinqro.enigma.contract.Dtos.PublisherStats;
import ir.sinqro.enigma.contract.Dtos.StatsReport;
import ir.sinqro.enigma.contract.Library.Book;
import ir.sinqro.enigma.contract.Library.Category;
import ir.sinqro.enigma.contract.Library.Publisher;
import ir.sinqro.enigma.lifecycle.FilterContext;
import ir.sinqro.enigma.lifecycle.PageQueryLifecycle;
import ir.sinqro.enigma.lifecycle.ProjectionContext;
import ir.sinqro.enigma.lifecycle.QueryLifecycle;
import ir.sinqro.enigma.lifecycle.ResultContext;
import ir.sinqro.enigma.model.PageResponse;
import jakarta.data.Sort;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;

import java.math.BigDecimal;
import java.util.List;

/**
 * The query lifecycles of the sample. They are written once per sample, because the Criteria API of
 * Hibernate ORM 7 and 8 is source compatible, but not binary compatible.
 */
final class Lifecycles {

    private Lifecycles() {
    }

    /** Criteria API: joins, a sub-query, groups, aggregates and a response of its own. */
    @ApplicationScoped
    static class PublisherStatistics implements QueryLifecycle<PublisherStats, StatsReport> {

        @Override
        public void filter(FilterContext filters) {
            filters.rename("name", "p.name");
            filters.rename("category", "b.categories.name");
            filters.disable("minRevenue");
        }

        @Override
        public void project(ProjectionContext query) {
            var cb = query.criteriaBuilder();
            var book = query.from(Book.class, "b");
            Join<Book, Publisher> publisher = query.join("b.publisher", "p", JoinType.LEFT);
            Expression<BigDecimal> revenue = cb.sum(query.<BigDecimal>path("b.price.amount"));

            query.select("publisher", publisher.get("name"));
            query.aggregate("books", cb.count(book));
            query.aggregate("revenue", revenue);
            query.select(firstTitle(query, publisher));
            query.groupBy(publisher.get("name"));
            query.disabledFilters().value("minRevenue", BigDecimal.class)
                    .ifPresent(min -> query.having(cb.greaterThanOrEqualTo(revenue, min)));
            query.orderBy(Sort.desc("revenue"));
        }

        /** The alphabetically first title of the publisher. */
        private static Expression<String> firstTitle(ProjectionContext query, Join<Book, Publisher> outer) {
            var cb = query.criteriaBuilder();
            var title = query.criteriaQuery().subquery(String.class);
            var publisher = title.correlate(outer);
            var other = title.from(Book.class);
            title.select(cb.least(other.<String>get("title")));
            title.where(cb.notDistinctFrom(other.join("publisher", JoinType.LEFT).get("name"), publisher.get("name")));
            return title;
        }

        @Override
        public PublisherStats map(Tuple row) {
            return new PublisherStats(row.get("publisher", String.class), row.get(1, Long.class),
                    row.get("revenue", BigDecimal.class), row.get(3, String.class));
        }

        @Override
        public StatsReport respond(PageResponse<PublisherStats> page, ResultContext context) {
            return new StatsReport(page.result(), page.count(), page.hasNext(),
                    List.copyOf(context.disabledFilters().keySet()));
        }
    }

    /** Native SQL: a recursive query, which counts the books of a category and of all categories below it. */
    @ApplicationScoped
    static class CategoryStatistics implements PageQueryLifecycle<CategoryStats> {

        @Override
        public void filter(FilterContext filters) {
            filters.disable("currency");
        }

        @Override
        public void project(ProjectionContext query) {
            query.nativeQuery("""
                            with recursive tree(root_id, id) as (
                                select id, id from ct_category
                                union all
                                select tree.root_id, c.id from tree join ct_category c on c.parent_id = tree.id
                            )
                            select c.id as id, c.name as name, count(distinct b.id) as books
                              from ct_category c
                              join tree on tree.root_id = c.id
                              left join ct_book_category bc on bc.categories_id = tree.id
                              left join ct_book b on b.id = bc.book_id and b.price_currency = :currency
                             group by c.id, c.name""")
                    .column("id", Long.class)
                    .column("name", String.class)
                    .column("books", Long.class)
                    .key("id")
                    .parameter("currency", query.disabledFilters().value("currency", String.class).orElse("EUR"))
                    .synchronize(Book.class, Category.class);
        }

        @Override
        public CategoryStats map(Tuple row) {
            return new CategoryStats(row.get(0, Long.class), row.get(1, String.class), row.get(2, Long.class));
        }
    }
}
