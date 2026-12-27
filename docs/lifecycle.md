# Query lifecycles

A [`QueryService`](usage.md) covers queries that a DTO can describe. For everything else, such as reports,
aggregates or sub-queries, implement `QueryLifecycle`. You write the query with Hibernate's
[Criteria API](#stage-2-the-query), with [HQL](#hql) or with [native SQL](#native-sql); Enigma still applies the
filters, the order and the page of the request, counts the total and manages the execution.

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
| Filter and sort by state kept in memory | `external(…)`, see [external attributes](external-attributes.md) |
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
- is an [external attribute](external-attributes.md) you declared,
- was permitted with `allow` or `allowFieldsOf`.

All others raise `QueryRuleException`, as does an attribute annotated with `@DisableSpecificationQuery`, unless
you renamed a field to it or permitted its path.

## Stage 2: the query

Choose one way per query:

| Way | Start with | Good for |
|---|---|---|
| Criteria API | `from(Book.class, "b")` | Queries whose structure depends on the request |
| HQL | `hqlQuery("select … from Book b …")` | Queries that are easier to read as text; code can still extend them |
| Native SQL | `nativeQuery("select … from book …")` | Features of the database that Hibernate does not offer |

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
| Set the value of a parameter | `parameter("tenant", tenant)`, for `cb.parameter(String.class, "tenant")` |
| Set a timeout, fetch size or comment | `customize(q -> q.setTimeout(5))` |

A path starts at an alias if its first segment is one, otherwise at the first root. To-one associations on the
way are joined with `LEFT JOIN`, once each.

Things to know:

- **Filters on aggregates** become part of `HAVING`. Aggregates known to Hibernate, such as `cb.count(book)`, are
  recognized. Select those of the database, called with `cb.function(…)`, with `aggregate` instead of `select`.
- **Window functions** can be selected and sorted by, but not filtered, because SQL has no clause for that. Write
  the query as a derived table, or in native SQL, to filter by them.
- **Paths without a join:** in the Criteria API and in HQL, `book.get("publisher").get("name")` or
  `b.publisher.name` is an *inner* join, so books without a publisher disappear. `path("publisher.name")` and
  `join("b.publisher", "p", JoinType.LEFT)` keep them.
- **Collections cannot be fetched** together with a page: the database would repeat the row of the owner for each
  element. Read them for the entities of the page, for example in `mapAll` or with `@BatchSize`. Associations to
  one entity can be fetched.
- **A filter through a to-many association** selects the entities of which any element matches, as in a simple
  query, and does not touch your joins. To restrict the joined rows themselves, rename the field to the alias of
  the join: `join("lines", "l")` and `rename("product", "l.product")`.
- **Joins in sub-queries:** call `subquery.correlate(join)` and use its result. If you use an outer `LEFT JOIN`
  directly, Hibernate joins the table again in the sub-query with an inner join, and rows without a partner
  yield `null`.
- **The order is always completed** so that it is unique and pages do not overlap: by the groups, by the
  selection of a `distinct` query, or by the ids of the roots and of joined collections.
- **The total** is counted with a query derived from yours, and only if it does not follow from the page.

### HQL

```java
@Override
public void filter(FilterContext filters) {
    filters.rename("category", "b.categories.name");     // aliases of the statement can be used in paths
    filters.disable("currency").disable("publishedAfter");
}

@Override
public void project(ProjectionContext query) {
    query.hqlQuery("""
                    select b.id as id, b.title as title, p.name as publisher, count(c) as categories
                      from Book b left join b.publisher p left join b.categories c
                     where b.price.currency = :currency
                     group by b.id, b.title, p.name""")
            .parameter("currency", query.disabledFilters().value("currency", String.class).orElse("EUR"));

    // Optional: go on in code.
    query.disabledFilters().value("publishedAfter", LocalDate.class).ifPresent(date ->
            query.where(query.criteriaBuilder().greaterThan(query.path("b.published"), date)));
    query.orderBy(Sort.desc("categories"));
}
```

Hibernate translates the statement into the same query model that the Criteria API uses, so nothing is pasted
into its text. Filters of the client are added to its `where` or `having` clause, an `order by` of the statement
follows the order of the client, and every method of `ProjectionContext` can add to it: joins, conditions, groups,
selected values.

- **Give an alias to everything you select** (`as publisher`). It is the name under which the client can filter and
  sort, and under which the tuple can be read.
- **Values belong in parameters.** Set `:name` with `parameter(name, value)`; a collection fits `in :names`.
  Positional parameters such as `?1` are not supported. Never put a value of a request into the text.
- **Set operations and limits:** a statement with `union`, `intersect` or `except`, or with its own `limit`,
  `offset` or `fetch`, becomes a derived table, and the request applies to its result. Everything it selects needs
  an alias then, and its aliases cannot be used in paths.
- **The order of a set operation** needs parentheses: `(select … union select …) order by name`. Without them HQL
  assigns the order to the last query, where it would have no effect; Enigma rejects that.
- **Mistakes in the statement** raise an `IllegalArgumentException` when the query is executed, not the
  `QueryRuleException` for errors of the client. Do not send its message to clients.
- **Common table expressions** (`with …`) work. On H2, Hibernate cannot combine them with a derived table, so a
  `with` in a statement that also has a limit or a set operation may fail there; PostgreSQL has no such restriction.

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
