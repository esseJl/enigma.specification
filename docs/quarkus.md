# Quarkus

Requires Quarkus 3.40, the current LTS release, and Java 17 or later.

> **Quarkus 4 is not supported by this version.** Quarkus 4.0 contains a release candidate of Hibernate ORM 8,
> which implements a milestone of Jakarta Persistence 4, and class files compiled for Hibernate ORM 7 do not run on
> it. Support can return once both are final. Until then, applications on Quarkus 4.0 can stay on Enigma 3.0.0,
> which has no query lifecycles.

## Setup

```xml
<dependency>
    <groupId>ir.sinqro.enigma</groupId>
    <artifactId>enigma-quarkus</artifactId>
    <version>${enigma.version}</version>
</dependency>

<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-compiler-plugin</artifactId>
    <configuration>
        <annotationProcessorPaths>
            <path>
                <groupId>ir.sinqro.enigma</groupId>
                <artifactId>enigma-processor</artifactId>
                <version>${enigma.version}</version>
            </path>
        </annotationProcessorPaths>
    </configuration>
</plugin>
```

The extension is native to Quarkus: it uses ArC, Hibernate ORM, Narayana and SmallRye Config, and neither Spring
nor the Spring compatibility extensions. Add a JDBC driver extension and, for JSON, `quarkus-rest-jackson`. The
Quarkus build fails if a `@DtoMapper` class was compiled without the processor.

## A service

```java
@ApplicationScoped
public class BookQueryService extends QueryService<Book, Long, BookDto> {
    public BookQueryService() {
        super(BookDto.class);
    }
}
```

The class has the methods of the Spring version. Differences:

- There is no repository. The entity is known from the DTO.
- Methods use `jakarta.transaction.Transactional`: they join an active transaction or start one. Jakarta
  Transactions has no read-only mode.
- Only the default persistence unit is supported.

```java
@Path("/books/search")
public class BookResource {
    @Inject BookQueryService books;

    @POST
    public PageResponse<BookDto> search(QueryRequest request) {
        return books.query(request);
    }

    @ServerExceptionMapper
    public RestResponse<String> rejected(QueryRuleException e) {
        return RestResponse.status(Status.BAD_REQUEST, e.getMessage());
    }
}
```

## A query lifecycle

Inject `ir.sinqro.enigma.quarkus.QueryLifecycleExecutor` to run a [query lifecycle](lifecycle.md):

```java
@Path("/sales/search")
public class SalesResource {
    @Inject QueryLifecycleExecutor executor;
    @Inject PublisherSalesQuery publisherSales;   // @ApplicationScoped, implements PageQueryLifecycle<PublisherSales>

    @POST
    public PageResponse<PublisherSales> search(QueryRequest request) {
        return executor.execute(request, publisherSales);
    }
}
```

Transactions and the persistence unit are the same as for a service.

## Customizing

The settings in [Usage](usage.md#limits) start with `quarkus.enigma` and are read at runtime, for example
`quarkus.enigma.spec.max-in-size=100`. The names of version 3.0.0, without `quarkus.`, still work where the new
ones are not set. Declare a bean to replace a default:

- `ResponseUtils`: the shape of `queryPageable`.
- `ConversionStrategy`: conversion of attribute types that Enigma does not know.

## Native executables

The extension registers what is needed for the metadata and for JSON.
[enigma-quarkus/integration-tests](../enigma-quarkus/integration-tests)
runs the same HTTP tests on the JVM and against the executable:

```sh
mvn install                                          # in the root directory
cd enigma-quarkus
mvn install
mvn verify -Dnative -pl integration-tests            # GRAALVM_HOME = Mandrel or GraalVM 25
```
