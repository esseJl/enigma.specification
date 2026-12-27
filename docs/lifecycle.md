# Query lifecycles

A [`QueryService`](usage.md) covers queries that a DTO can describe. For everything else, such as reports,
aggregates, sub-queries or native SQL, implement `QueryLifecycle`. You write the query with Hibernate's
Criteria API; Enigma still applies the filters, the order and the page of the request, counts the total and
manages the execution.

```java
public interface QueryLifecycle<D, R> {
    default void filter(FilterContext filters) { }          // 1. change what the client asked for
    void project(ProjectionContext query);                  // 2. build the query
    D map(Tuple row);                                       // 3. one row
    default List<D> mapAll(List<Tuple> rows, ResultContext context) { … }   //    all rows
    R respond(PageResponse<D> page, ResultContext context); //    the response
}
```

If the response is a plain `PageResponse<D>`, implement `PageQueryLifecycle<D>`, which leaves you two methods:
`project` and `map`.

## Example

```java
public record PublisherSales(String publisher, long books, BigDecimal revenue) {
}

@Component                      // Quarkus: @ApplicationScoped
class PublisherSalesQuery implements PageQueryLifecycle<PublisherSales> {

    @Override
    public void filter(FilterContext filters) {
        filters.rename("name", "p.name");       // "name" of the client is an attribute of the alias p
        filters.disable("minRevenue");          // not applied automatically, see below
    }

    @Override
    public void project(ProjectionContext query) {
        var cb = query.criteriaBuilder();       // HibernateCriteriaBuilder
        var book = query.from(Book.class, "b");
        var publisher = query.join("b.publisher", "p", JoinType.LEFT);
        Expression<BigDecimal> revenue = cb.sum(query.<BigDecimal>path("b.price.amount"));

        query.select("publisher", publisher.get("name"));
        query.aggregate("books", cb.count(book));
        query.aggregate("revenue", revenue);
        query.groupBy(publisher.get("name"));
        query.orderBy(Sort.desc("revenue"));    // jakarta.data.Sort; applied after the order of the client

        query.disabledFilters().value("minRevenue", BigDecimal.class)
                .ifPresent(min -> query.having(cb.greaterThanOrEqualTo(revenue, min)));
    }

    @Override
    public PublisherSales map(Tuple row) {
        return new PublisherSales(row.get(0, String.class), row.get(1, Long.class), row.get("revenue", BigDecimal.class));
    }
}
```

Run it with the `QueryLifecycleExecutor` bean, which is in `ir.sinqro.enigma.service` for Spring and in
`ir.sinqro.enigma.quarkus` for Quarkus:

```java
PageResponse<PublisherSales> page = executor.execute(request, publisherSalesQuery);
```

A client can now filter by `name`, `publisher`, `books`, `revenue` and `minRevenue`, and sort by the first
four. Everything else is rejected.

## Stage 1: filters

`FilterContext` shows every condition of the filter tree as a `FilterCondition`.

| To | Use |
|---|---|
| Map a field to another path, for filters and sorts | `rename("name", "p.name")` |
| Inspect or change single conditions | `conditions()`, `conditions("name")`, `condition.compare(…)`, `condition.rename(…)` |
| Not apply a condition | `disable("minRevenue")`, or `condition.setDisabled(true)`; the default is `false` |
| Add a restriction the client cannot see | `add(Filters.eq("tenant.id", tenant))` |
| Change the order or the page | `sort(…)`, `page(…)` |
| Permit more fields | `allow("p.city")`, `allowFieldsOf(BookDto.class)` |

A disabled condition is taken out of the tree, and a group that becomes empty disappears. It is not lost: the
next stages find it in `disabledFilters()`, a `Map<String, List<DisabledFilter>>` with the shortcuts
`first(field)`, `value(field, type)` and `values(field, type)`. The key is the field name at the end of this
stage. The values are converted like those of automatic filters, and a value that does not fit is an error of
the client.

### Which fields a client may use

A field name from a request is **not** taken as an entity path. Otherwise a client could find out values your
query does not return, for example by filtering with `customer.passwordHash` and looking at the total. A filter
or sort is applied if its field

- was renamed by you,
- is selected by the query, either under the name you gave it or as a path from the first root through to-one
  associations, such as `publisher.name`,
- was permitted with `allow` or `allowFieldsOf`.

All others raise `QueryRuleException`, as does an attribute annotated with `@DisableSpecificationQuery`, unless
you renamed a field to it or permitted its path.

## Stage 2: the query

`ProjectionContext` has shortcuts for the usual steps. They write into `criteriaQuery()`, a
`JpaCriteriaQuery<Tuple>`, so you can use it and `criteriaBuilder()` directly at any point: sub-queries, window
functions, common table expressions, set-returning functions and everything else Hibernate offers.

| To | Use |
|---|---|
| Choose the entity, with an alias | `from(Book.class, "b")` |
| Join along a path | `join("b.publisher", "p")`, `join("b.publisher.address", "a", JoinType.LEFT)` |
| Give an alias to a join of the Criteria API | `alias("p", book.join(…))` |
| Read an attribute | `path("p.name")`, `path("publisher.address.city")` |
| Select | `select(…)`, `select("name", expression)`, `aggregate("books", cb.count(book))` |
| Restrict | `where(predicate)`, `where(Filters.eq("p.city", "Paris"))`, `having(…)` |
| Group, order | `groupBy(…)`, `orderBy(Sort.desc("books"))`, `orderBy(cb.desc(…))` |
| Set a timeout, fetch size or comment | `customize(q -> q.setTimeout(5))` |

A path starts at an alias if its first segment is one, otherwise at the first root. To-one associations on the
way are joined with `LEFT JOIN`, once each.

Things to know:

- **Select aggregates with `aggregate`,** not `select`. That is how Enigma knows that a filter on them belongs in
  `HAVING`.
- **A filter through a to-many association** selects the entities of which any element matches, as in a simple
  query, and does not touch your joins. To restrict the joined rows themselves, rename the field to the alias of
  the join: `join("lines", "l")` and `rename("product", "l.product")`.
- **Joins in sub-queries:** call `subquery.correlate(join)` and use its result. If you use an outer `LEFT JOIN`
  directly, Hibernate joins the table again in the sub-query with an inner join, and rows without a partner
  yield `null`.
- **The order is always completed** so that it is unique and pages do not overlap: by the groups, by the
  selection of a `distinct` query, or by the ids of the roots and of joined collections.
- **The total** is counted with a query derived from yours, and only if it does not follow from the page.

### Native SQL

```java
@Override
public void project(ProjectionContext query) {
    query.nativeQuery("""
                    select c.id as id, c.name as name, count(*) as books
                      from category c join book_category bc on bc.category_id = c.id
                     where c.tenant = :tenant
                     group by c.id, c.name""")
            .column("id", Long.class)
            .column("name", String.class)
            .column("books", Long.class)
            .key("id")
            .parameter("tenant", currentTenant());
}
```

The statement becomes a derived table, `select … from ( your SQL ) enigma_q where … order by …`. The declared
columns form the tuple, and they are what the client may filter and sort by, including computed ones such as
`books`. Values are always bound as parameters. Never put a value of a request into the text of the statement.

Declare a `key` of columns that identify a row; without one, all columns are used to make the order unique. If the
transaction may contain unsaved changes, `synchronize(Book.class)` limits what Hibernate writes to the database
before the query.

## Stage 3: the result

The elements of a `Tuple` have the order in which you selected them: `row.get(0, String.class)`. Named ones can
also be read by name.

Override `mapAll` to work on the page as a whole, for example to load details for all rows with one query through
`context.session()`. Implement `QueryLifecycle` instead of `PageQueryLifecycle` to return a response of your own:

```java
class SalesReportQuery implements QueryLifecycle<PublisherSales, SalesReport> {
    …
    @Override
    public SalesReport respond(PageResponse<PublisherSales> page, ResultContext context) {
        return new SalesReport(page.result(), page.count(), context.disabledFilters().keySet());
    }
}
```

`PageResponse.toJakartaData()` converts a page to `jakarta.data.page.Page`, and
`QueryRequest.of(filter, pageRequest, order)` creates a request from the types of Jakarta Data. Jakarta Data
counts pages from 1, Enigma from 0; the methods translate.

## Threads and transactions

One instance of a lifecycle serves all requests, so do not keep anything about an execution in its fields. Use
`attributes()`, a map that belongs to the execution, to pass values from one stage to the next. Contexts, criteria
objects and filters are created for each execution, and a context throws an `IllegalStateException` if it is used
after its stage.

All stages run on the thread of the caller in one transaction, or in the caller's if there is one. Spring starts
a read-only transaction. Entities are managed during the stages, so map them to DTOs before you return.

The [limits](usage.md#limits) of a request apply here too.
