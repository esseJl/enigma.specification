# Quarkus

Requires Quarkus 4.0 and Java 21 or later. Quarkus 4.0 contains Hibernate ORM 8, which implements a
milestone of Jakarta Persistence 4. The extension therefore has the status *preview*, and a new Quarkus
minor version may need a new version of Enigma. Quarkus 3 is not supported.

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

Add a JDBC driver extension and, for JSON, `quarkus-rest-jackson`. The Quarkus build fails if a
`@DtoMapper` class was compiled without the processor.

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

## Customizing

The settings in [Usage](usage.md#limits) have the same names and are read at runtime. Declare a bean to
replace a default:

- `ResponseUtils`: the shape of `queryPageable`.
- `ConversionStrategy`: conversion of attribute types that Enigma does not know.

## Native executables

The extension registers what is needed for the metadata and for JSON.

> The native executable has not been tested yet. The tests below exist and pass on the JVM.

[enigma-quarkus/integration-tests](../enigma-quarkus/integration-tests)
runs the same HTTP tests on the JVM and against the executable:

```sh
mvn install                                          # in the root directory
cd enigma-quarkus
mvn install
mvn verify -Dnative -pl integration-tests            # GRAALVM_HOME = a GraalVM that your Quarkus supports
```
