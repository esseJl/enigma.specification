# Usage

This page applies to both integrations. For setup see [Spring](spring.md) or [Quarkus](quarkus.md).

## Declaring a DTO

A DTO is a record, or a class with a constructor without parameters or a static `builder()`. Annotate it with
`@DtoMapper(Entity.class)`. Every field is mapped to the entity attribute of the same name unless an
annotation says otherwise.

| Annotation | Effect |
|---|---|
| `@Mapper("a.b.c")` | Reads another path. To-one associations are joined with `LEFT JOIN`, so a missing association yields `null` instead of dropping the row. On a nested object, the paths of its fields are relative to it. |
| `@ProjectedCollection` | Fills a `List`, `Set` or `Collection` from a to-many association or element collection. |
| `@IgnoreMapping` | Excludes the field from everything: it is not selected, not populated and not accepted in requests. |
| `@DisableSpecificationQuery(reason = "…")` | The field is returned, but clients may not filter or sort by it. On an entity attribute it applies to every DTO. On a nested object it covers all fields below it. |
| `@HierarchyPath` | Receives the path of the group a row belongs to; see [Grouping](#grouping-by-a-hierarchy). |

A collection without `@ProjectedCollection` stays empty (it is not loaded) but can still be used in
filters, for example `@Mapper("categories.name") List<String> categoryNames`.

Fields of a class are written through a setter or directly if they are not private. Lombok's `@Data` and
`@Setter` are understood. Records are created through their constructor.

### Fields that do not exist in the database

If an entity attribute is `transient` or `@Transient`, no query can read it. A DTO field that points to
it is a compile error that names the transient attribute. Mark the field with `@IgnoreMapping` and fill it yourself:

```java
@Entity
class Book {
    @Id Long id;
    @Transient BigDecimal discount;
}

@DtoMapper(Book.class)
class BookDto {
    private Long id;
    @IgnoreMapping(reason = "computed per customer")
    private BigDecimal discount = BigDecimal.ZERO;   // the initial value is kept
    // getters and setters
}
```

In a record, an ignored component receives `null`, or the default value of a primitive type. The reason
is repeated in the error a client gets when it tries to filter or sort by the field. `@IgnoreMapping`
cannot be combined with `@Mapper`, `@ProjectedCollection` or `@HierarchyPath`.

If the application knows the values, for example which users are online, clients can still filter and sort by them:
see [Attributes that are not in the database](external-attributes.md).

### Collections

```java
@ProjectedCollection(orderBy = "name", activeField = "disabledAt")
List<CategoryDto> categories;
```

- `orderBy`: path in the element; without it, elements are ordered by id.
- `activeField`: a nullable date-time in the element. Only elements where it is null or in the future are loaded.

A page needs one query per collection and nesting level, never one per row. An element DTO may contain
itself, for example a category with its children; such trees are loaded level by level.

## Requests

`QueryRequest(filter, sort, page)`; every part may be missing. Without a request you get the first page.

A **filter** is a tree of two node types:

- `{"type": "PREDICATE", "field": …, "operator": …, "value": …}`
- `{"type": "GROUP", "operator": "AND" | "OR" | "NOT", "children": […]}`

| Operators | Value |
|---|---|
| `EQ`, `NEQ`, `GT`, `GTE`, `LT`, `LTE` | `{"type": "SINGLE", "value": …}` |
| `IN`, `NOT_IN` | `{"type": "MULTI", "values": […]}` |
| `BETWEEN` | `{"type": "RANGE", "lower": …, "upper": …}`; either bound may be missing |
| `LIKE`, `NOT_LIKE` | `SINGLE`, with the wildcards `%` and `_` and the escape character `\` |
| `CONTAINS`, `NOT_CONTAINS`, `STARTS_WITH`, `ENDS_WITH` | `SINGLE`; `%` and `_` are ordinary characters |
| `IS_NULL`, `IS_NOT_NULL` | none |

Text operators ignore case and need a `String` attribute. Values are converted to the type of the
attribute: numbers, booleans, enums, UUIDs, `java.time` and `java.util.Date` types. Date-times without an
offset are read in the zone configured with the setting [`timezone`](#limits).

In Java, build filters with `Filters`: `Filters.and(Filters.eq("title", "Snow"), Filters.gt("amount", 10))`.

**Field names** are those of the DTO, such as `amount` or `publisher.name`. A field that the DTO does not
declare is rejected, so clients cannot probe other attributes. If you query with the entity class as the
result type, entity paths are the field names; do that only for trusted callers.

A filter through a to-many association matches if any element matches. That includes `NOT`: "not
`tags` = `gift`" selects entities with any other tag. Each entity is returned and counted once. Sorting through a to-many association uses the smallest element for `ASC` and the greatest
for `DESC`. Every query is finally ordered by the id, so rows do not move between pages.

### Errors

A request that is not allowed or cannot be understood raises `QueryRuleException`, which extends
`IllegalArgumentException`. Its message is written for the client. Map it to status 400.

## Queries of your own

If a DTO cannot describe the query, write a [query lifecycle](lifecycle.md). Requests keep the format described
here.

## Restricting every query

Override `internalFilter()`. It is combined with the request of the client, uses entity paths and is not
limited to the fields of the DTO. It is evaluated for every request, so it may depend on the current user.

```java
@Override
protected QueryRequest internalFilter() {
    return QueryRequest.of(Filters.and(
            Filters.isNull("deletedAt"),
            Filters.eq("tenant.id", currentTenant())));
}
```

## Grouping by a hierarchy

Rows can be ordered by the deepest node of a tree that they belong to, for example products by category:

```java
@Override
protected HierarchyGrouping grouping() {
    return HierarchyGrouping.of("categories", 3);   // association, number of levels
}
```

A DTO field `@HierarchyPath List<HierarchyNode> path` receives the nodes from the root to the group. Rows
without a node come last, with an empty path. See the Javadoc of `HierarchyGrouping` for the names of the
parent and label attributes.

## Limits

Requests come from clients, so their cost is bounded. A request over a limit fails with
`QueryRuleException`.

The keys start with `enigma.` in Spring and with `quarkus.enigma.` in Quarkus, for example
`enigma.spec.max-in-size` and `quarkus.enigma.spec.max-in-size`.

| Key | Default | Bounds |
|---|---|---|
| `timezone` | `UTC` | Zone of date-times without an offset |
| `spec.max-filter-depth` | 32 | Nesting of a filter |
| `spec.max-filter-nodes` | 1000 | Nodes of a filter |
| `spec.max-sort-fields` | 20 | Sort fields |
| `spec.max-joins` | 30 | Joins per query |
| `spec.max-in-size` | 500 | Values of `IN` |
| `spec.collection-batch-size` | 500 | Parent ids per collection query |
| `spec.max-collection-rows` | 10000 | Rows read for collections, per request |
| `spec.max-collection-depth` | 32 | Nested collection levels |
| `spec.max-collection-elements` | 50000 | Element DTOs created, per request |

## Thread safety

Services, the engine and the generated metadata have no mutable state and can be shared by any number of
threads, including virtual threads. A `QueryRequest` is immutable. The entity manager is the
transaction-bound proxy of the framework.
