package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.model.PageResponse;
import jakarta.persistence.Tuple;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A query whose stages are written by the application, while the filters, the order and the page of
 * the request are still applied automatically. Implement {@link PageQueryLifecycle} instead if the
 * response is a plain {@link PageResponse}.
 * <p>
 * An execution calls the methods once each, in this order and on one thread, in one transaction:
 * <ol>
 *   <li>{@link #filter}: inspect the filters of the request; rename, change or disable them.</li>
 *   <li>{@link #project}: build the query with Hibernate's Criteria API, with HQL or with native SQL.</li>
 *   <li>{@link #mapAll}, which calls {@link #map} for every row, and {@link #respond}.</li>
 * </ol>
 * <pre>{@code
 * class PublisherSales implements PageQueryLifecycle<PublisherSalesDto> {
 *
 *     public void filter(FilterContext filters) {
 *         filters.rename("name", "p.name");                 // another path
 *         filters.disable("minBooks");                      // handled below
 *     }
 *
 *     public void project(ProjectionContext query) {
 *         var cb = query.criteriaBuilder();
 *         var book = query.from(Book.class, "b");
 *         var publisher = query.join("b.publisher", "p");
 *         var books = cb.count(book);
 *         query.select("publisher", publisher.get("name"));
 *         query.select("books", books);
 *         query.groupBy(publisher.get("name"));
 *         query.disabledFilters().value("minBooks", Long.class)
 *                 .ifPresent(min -> query.having(cb.ge(books, min)));
 *     }
 *
 *     public PublisherSalesDto map(Tuple row) {
 *         return new PublisherSalesDto(row.get(0, String.class), row.get(1, Long.class));
 *     }
 * }
 * }</pre>
 *
 * <h2>Thread safety</h2>
 * One instance serves any number of concurrent executions, so implementations must not keep state of
 * an execution in fields. Everything that belongs to an execution is reached through the contexts;
 * use their {@code attributes()} to pass values from one stage to the next. A context can only be used
 * during its stage.
 *
 * @param <D> type of one element of the result
 * @param <R> type of the response
 */
public interface QueryLifecycle<D, R> {

    /** Stage 1. Changes nothing by default. */
    default void filter(FilterContext filters) {
    }

    /** Stage 2. Must define at least one root, an HQL query or a native query. */
    void project(ProjectionContext query);

    /**
     * Stage 3, for one row.
     *
     * @param row the selected values, in the order in which they were selected. Values that were
     *            selected with a name can be read by that name too.
     * @return the element; not {@code null}
     */
    D map(Tuple row);

    /**
     * Stage 3, for all rows of the page. Override it to work on the page as a whole, for example to
     * load further data for all rows with one query.
     *
     * @param rows the rows in the order returned by the database
     */
    default List<D> mapAll(List<Tuple> rows, ResultContext context) {
        List<D> content = new ArrayList<>(rows.size());
        for (Tuple row : rows) {
            content.add(Objects.requireNonNull(map(row), "map(Tuple) must not return null"));
        }
        return content;
    }

    /** The response for a page of elements. Called within the transaction of the query. */
    R respond(PageResponse<D> page, ResultContext context);
}
