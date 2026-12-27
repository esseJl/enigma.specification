# Attributes that are not in the database

Some state of an entity is not stored: which users have a session, which devices are connected, what a cache or
another service says. Declare it as an `ExternalAttribute`, and clients can filter and sort by it as if it were a
field. Filters, order, pages and totals stay automatic.

## Example

Products register themselves with the application, which keeps them in a `ConcurrentHashMap`:

```java
@Component
public class ConnectedProducts {
    private final Map<Long, Instant> connections = new ConcurrentHashMap<>();

    public void connected(long productId)    { connections.put(productId, Instant.now()); }
    public void disconnected(long productId) { connections.remove(productId); }

    public ExternalAttribute<Boolean> online() {
        return ExternalAttribute.flag("online", connections::keySet);
    }
}
```

```java
@DtoMapper(Product.class)
public record ProductDto(Long id, String name, @IgnoreMapping Boolean online) {
    ProductDto withOnline(boolean online) {
        return new ProductDto(id, name, online);
    }
}
```

```java
@Service
public class ProductService extends QueryService<Product, Long, ProductDto> {
    private final ConnectedProducts connected;

    public ProductService(ProductRepository repository, ConnectedProducts connected) {
        super(repository, ProductDto.class);
        this.connected = connected;
    }

    @Transactional(readOnly = true)
    public PageResponse<ProductDto> products(QueryRequest request) {
        ExternalAttribute.Snapshot<Boolean> online = connected.online().snapshot();
        return queryAs(request, ProductDto.class, List.of(online))
                .map(product -> product.withOnline(online.valueOf(product.id())));
    }
}
```

The client asks for the products that are online, or for all of them with those first:

```json
{ "filter": { "type": "PREDICATE", "field": "online", "operator": "EQ", "value": { "type": "SINGLE", "value": true } } }
```

```json
{ "sort": [ { "field": "online", "direction": "DESC" }, { "field": "name", "direction": "ASC" } ] }
```

`DESC` puts online first and `ASC` offline first, because `false` is less than `true`.

The snapshot makes the query and the field `online` of the response agree. If the response does not contain the
state, no method is needed at all; declare the attribute for every query of the service instead:

```java
@Override
protected Collection<ExternalAttribute<?>> externalAttributes() {
    return List.of(connected.online());
}
```

Everything here is the same for Quarkus, with the `QueryService` of the extension.

## Declaring attributes

| To | Use |
|---|---|
| Say which entities have a property | `ExternalAttribute.flag("online", ids)` with a `Supplier` of their ids |
| Give entities one of several values | `ExternalAttribute.of("health", Health.class, values)` with a `Supplier` of a map by id |
| Give a value to entities that are not in the map | `.otherwise(Health.UNKNOWN)` |
| Look values up by something else than the id | `.keyedBy("serialNumber")`, `.keyedBy("owner.id")` |
| Define what comes first | `.priority(Health.FAILED, Health.POOR, Health.GOOD)` or `.orderedBy(comparator)` |

`ASC` starts with the first value of the order. Without `priority` or `orderedBy`, values have their natural order;
for an enum, that is the order of its constants.

`internalFilter()` can use the attributes too, for a restriction or a default order that the client does not have
to ask for:

```java
@Override
protected QueryRequest internalFilter() {
    return new QueryRequest(Filters.neq("health", "FAILED"), List.of(SortRequest.desc("online")), null);
}
```

An attribute hides a field of the same name. A name that is neither is rejected, as always.

## Filters

All [operators](usage.md#requests) work, also within `AND`, `OR` and `NOT`, with the values converted to the type of
the attribute. Which values satisfy the condition is decided in memory; the query receives `id in (…)` or
`id not in (…)`, whichever follows from the ids you supplied.

An entity without a value differs from every value. Unlike a column that is `NULL`, it therefore satisfies `NEQ`,
`NOT_IN` and a negated `EQ`. Every entity is either online or offline, and none gets lost in between. That also
holds if the key is missing, for example the `owner.id` of a product without an owner.

## Order and pages

The database sorts by the position of the value, then by the other sort fields and finally by the id. Pages of the
same state neither overlap nor skip rows, however many entities share a value. Entities without a value come last in
both directions.

**One request always sees one state.** The values are copied once, before the query runs, for the page and the total.

**Two requests may see different ones.** If a product goes offline between page 1 and page 2, it moves in the order,
and a row may appear twice or not at all, just as if a column had changed. Where that matters, keep the snapshot and
use it for the following pages:

```java
Snapshot<Boolean> online = snapshots.computeIfAbsent(listId, id -> connected.online().snapshot());
return queryAs(request, ProductDto.class, List.of(online));
```

`snapshots` stands for a cache of yours. Limit its size and the age of its entries, because the client decides how
many lists it opens.

## Query lifecycles

Declare the attributes in the first stage of a [query lifecycle](lifecycle.md):

```java
@Override
public void filter(FilterContext filters) {
    filters.external(connected.online());
}
```

They work with the Criteria API, HQL and native SQL. The key is the id of the first root, unless `keyedBy` names a
selected field or a path. Native SQL needs `keyedBy` with a declared column. A query with groups can be sorted by an
attribute only if it is grouped by the key.

With a `Specification` of your own, pass them to
`SpecificationBuilder.buildSpecification(request, ProductDto.class, List.of(connected.online()))`.

## Threads

An `ExternalAttribute` is immutable and can be shared. Its supplier is called by the threads of the requests, so it
has to return something that may be read while others change it: a view of a `ConcurrentHashMap`, a
`CopyOnWriteArraySet` or a copy. With a plain `HashMap` that other threads change, it fails.

The view of a `ConcurrentHashMap` reflects changes made while it is copied or not, as its documentation says. What
was copied is then used unchanged for the whole request.

## Size and speed

- The values are copied for each request that uses the attribute, and for no other.
- Up to 500 ids are parameters of the statement. More are written into it if they are numbers of type `Long`,
  `Integer` or `Short`, because databases limit the number of parameters (PostgreSQL to 65,535, SQL Server to 2,100). This was
  tested with 70,000 ids. Other keys, such as text or `UUID`, always are parameters and subject to that limit.
- Sorting by an attribute cannot use an index: the database determines the position of every row that passes the
  filter. Combine it with a selective filter on large tables.
- Sorting adds a branch to the statement for each different value. Use it for states, not for values that differ from
  entity to entity.

## What is not possible

- The key cannot lead through a to-many association.
- An entity with an `@IdClass` needs `keyedBy` with a single attribute. An `@EmbeddedId` can be a key.
- Sorting cannot be combined with a `distinct` query, or with a DTO field that is mapped straight through a to-many
  association. Use `@ProjectedCollection` for that field.
