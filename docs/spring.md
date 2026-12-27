# Spring Boot

Requires Spring Boot 4.1 or later and Java 17 or later. In version 3.0.0 the starter was called
`enigma-spring-data-jpa`; that name still leads to it.

## Setup

```xml
<properties>
    <enigma.version>3.2.0</enigma.version>
</properties>

<dependency>
    <groupId>ir.sinqro.enigma</groupId>
    <artifactId>enigma-spring-boot-starter</artifactId>
    <version>${enigma.version}</version>
</dependency>

<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-compiler-plugin</artifactId>
    <configuration>
        <annotationProcessorPaths>
            <!-- Lombok first, if you use it -->
            <path>
                <groupId>ir.sinqro.enigma</groupId>
                <artifactId>enigma-processor</artifactId>
                <version>${enigma.version}</version>
            </path>
        </annotationProcessorPaths>
    </configuration>
</plugin>
```

Gradle:

```kotlin
implementation("ir.sinqro.enigma:enigma-spring-boot-starter:3.2.0")
annotationProcessor("ir.sinqro.enigma:enigma-processor:3.2.0")
```

Every module that contains `@DtoMapper` classes or entities needs the processor. A service whose DTO was
compiled without it stops the application at startup with a message that says so.

## A service

```java
public interface BookRepository extends GenericRepository<Book, Long> {
}

@Service
public class BookQueryService extends QueryService<Book, Long, BookDto> {
    public BookQueryService(BookRepository repository) {
        super(repository, BookDto.class);
    }
}
```

`GenericRepository` is a `JpaRepository` with `JpaSpecificationExecutor`. The service offers

- `query(request)`: a page of the DTO given to the constructor,
- `queryAs(request, OtherDto.class)`: a page of another DTO or of the entity,
- `queryPageable(request)`: the same in the shape of the `ResponseUtils` bean, a map by default.

Clients can also filter and sort by [attributes that are not in the database](external-attributes.md).

Queries run in a read-only transaction, or in the one that is already active.

## A query lifecycle

Inject the auto-configured `QueryLifecycleExecutor` to run a [query lifecycle](lifecycle.md):

```java
@RestController
class SalesController {
    private final QueryLifecycleExecutor executor;
    private final PublisherSalesQuery publisherSales;   // a bean that implements PageQueryLifecycle<PublisherSales>

    SalesController(QueryLifecycleExecutor executor, PublisherSalesQuery publisherSales) {
        this.executor = executor;
        this.publisherSales = publisherSales;
    }

    @PostMapping("/sales/search")
    PageResponse<PublisherSales> search(@RequestBody QueryRequest request) {
        return executor.execute(request, publisherSales);
    }
}
```

An execution runs in a read-only transaction, or in the one that is already active.

## Customizing

Settings are listed in [Usage](usage.md#limits). The auto-configuration backs off for beans you define:

- `ResponseUtils`: the shape of `queryPageable`.
- `QuerySettings`, `ValueConverter`, `QueryEngine`, `QueryLifecycleEngine`, `QueryLifecycleExecutor`: rarely needed.

Attribute types that Enigma does not know are converted with the `ConversionService` of the application,
so a registered `Converter<String, MyType>` makes `MyType` filterable.

## Turning errors into responses

```java
@RestControllerAdvice
class QueryErrors {
    @ExceptionHandler
    ProblemDetail rejected(QueryRuleException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }
}
```

## Native images

Nothing has to be registered for Enigma. Build your application as described in the Spring Boot
documentation. If your entities have lazy to-one associations and you load entities rather than DTOs, enhance
them with `hibernate-maven-plugin`, because Hibernate cannot generate proxies in a native executable.
[integration-tests/spring](../integration-tests/spring) is an example:
# JAVA_HOME = GraalVM 25
```sh
mvn -Pnative -DskipTests package -pl integration-tests/spring     
integration-tests/spring/target/enigma-spring-sample &
mvn surefire:test -pl integration-tests/spring -Dtest=NativeExecutableTest -Denigma.url=http://localhost:8080
```
