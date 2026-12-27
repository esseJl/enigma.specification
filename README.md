# Enigma

[![CI](https://github.com/esseJl/enigma.specification/actions/workflows/ci.yml/badge.svg)](https://github.com/esseJl/enigma.specification/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)

Enigma answers filter, sort and page requests from a client with Jakarta Persistence criteria queries
and returns DTOs. The DTO declares which fields exist, where they come from and which of them a client
may query. An annotation processor turns that declaration into plain Java code while you compile, so
nothing is inspected through reflection at runtime and mistakes such as a misspelled path are compiler
errors.

Queries that a DTO cannot describe, such as reports or aggregates, are written as a
[query lifecycle](docs/lifecycle.md): you build the query with Hibernate's Criteria API, HQL or native SQL, and
Enigma still applies the filters, the order and the page of the request.

Hibernate ORM is the persistence provider. There are two integrations with the same features. Each one uses
only its own framework; the Quarkus extension contains no Spring code:

| You use | Add | Guide |
|---|---|---|
| Spring Data JPA (Spring Boot 4.1 or later, Java 17 or later) | `enigma-spring-boot-starter` | [docs/spring.md](docs/spring.md) |
| Quarkus 3.40 LTS (Java 17 or later) | `enigma-quarkus` | [docs/quarkus.md](docs/quarkus.md) |

> Enigma is an independent project. It is not part of, or endorsed by, Spring or Quarkus.

## Example

```java
@DtoMapper(Book.class)
public record BookDto(
        Long id,
        String title,
        @Mapper("price.amount") BigDecimal amount,
        PublisherDto publisher,                                             // nested, LEFT JOIN
        @ProjectedCollection(orderBy = "name") List<CategoryDto> categories, // one batched query per page
        @DisableSpecificationQuery(reason = "internal") String isbn,        // returned, never queried
        @IgnoreMapping BigDecimal discount) {                               // transient on the entity
}
```

```java
@Service
public class BookService extends QueryService<Book, Long, BookDto> {
    public BookService(BookRepository repository) {   // extends GenericRepository<Book, Long>
        super(repository, BookDto.class);
    }
}
```

```java
@Autowired
private BookService bookService;
@PostMapping("/list")
public PageResponse<BookDto> list(@RequestBody QueryRequest request) {
    return bookService.query(request);
}
```

```json
{
  "filter": {
    "type": "GROUP", "operator": "AND", "children": [
      { "type": "PREDICATE", "field": "categories.name", "operator": "EQ", "value": { "type": "SINGLE", "value": "Crime" } },
      { "type": "PREDICATE", "field": "amount", "operator": "BETWEEN", "value": { "type": "RANGE", "lower": 10, "upper": 30 } }
    ]
  },
  "sort": [ { "field": "publisher.name", "direction": "ASC" } ],
  "page": { "page": 0, "size": 20 }
}
```

## Documentation

- [Usage](docs/usage.md): annotations, requests, operators, grouping, limits
- [Query lifecycles](docs/lifecycle.md): your own queries, projections and responses
- [Attributes that are not in the database](docs/external-attributes.md): filter and sort by state kept in memory
- [Spring](docs/spring.md) and [Quarkus](docs/quarkus.md): setup, configuration, native images
- [Migrating from 2.x](docs/migration-3.0.md) and [upgrading from 3.0](CHANGELOG.md#upgrading-from-300)
- [Architecture](docs/architecture.md)
- [Proposal for Spring Data](docs/spring-data-proposal.md): a draft, not submitted
- [Changelog](CHANGELOG.md)

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Please report vulnerabilities as described in [SECURITY.md](SECURITY.md).

## License

[Apache License 2.0](LICENSE)
