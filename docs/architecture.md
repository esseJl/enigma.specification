# Architecture

| Module | Contents | Depends on |
|---|---|---|
| `enigma-core` | Annotations, request model, `Filters`, metadata contracts | Jakarta Persistence API, Jakarta Data API, Jackson annotations |
| `enigma-processor` | Annotation processor | nothing |
| `enigma-engine` | Queries, query lifecycles, collections, grouping, value conversion | core, Hibernate ORM 7 |
| `enigma-spring-boot-starter` | `QueryService`, `QueryLifecycleExecutor`, `GenericRepository`, auto-configuration | engine, Spring Data JPA |
| `enigma-spring-data-jpa` | Only a POM that leads to `enigma-spring-boot-starter`, its new name | nothing |
| `enigma-quarkus/runtime`, `/deployment` | Quarkus extension | engine, Quarkus |
| `integration-tests/contract` | Entities, DTOs, query lifecycles and HTTP tests used by both sample applications | engine |

No module below the two integrations knows a framework. The BOM of Spring Boot is imported only by the modules
for Spring, and the build of `enigma-quarkus` fails if Spring, or one of the Spring compatibility extensions of
Quarkus, becomes a dependency.

The names follow the rules of the frameworks: a module that combines auto-configuration and starter is called
`<name>-spring-boot-starter`, and a Quarkus extension consists of `<name>` and `<name>-deployment`, with a
processor called `<Name>Processor` and settings below `quarkus.<name>`.

`enigma-quarkus` is a separate Maven project because it needs its own dependency management.

Only final releases of Hibernate ORM and Jakarta Persistence are supported, which today are versions 7.4 and 3.2.
Hibernate ORM 8 and Jakarta Persistence 4 change the signatures of criteria methods, so they will need artifacts of
their own.

## Metadata

For each `@DtoMapper` class and each entity, the processor writes a class
`<package>.<Outer>_<Type>_EnigmaMetadata`. It contains

- a table from field name to entity path, type and permission,
- a method that creates the DTO from a tuple with constructor and setter calls,
- the plan of its projected collections,
- for entities, the names that may not be queried.

The classes are listed in `META-INF/services/ir.sinqro.enigma.metadata.TypeMetadata`. Spring loads them
once with `ServiceLoader`. The Quarkus extension reads the list during the build and records code that
creates the registry during static initialization, so the application does not search for anything.

There is deliberately no reflective fallback. It would hide a missing processor until production, and it
would not work in a native image without configuration.

The processor sees `@DisableSpecificationQuery` on an entity only if the entity is source code or class
files it can read. Entities of a dependency are analysed from their class files. Set
`-Aenigma.entities=false` to generate no metadata for entities; they can then not be used as result types.

## A request

1. `QueryService` passes the request, the internal filter and the grouping to `QueryEngine`.
2. Field names are looked up in the metadata of the result type; anything unknown or disabled is rejected.
3. `PathResolver` creates each join once and reuses it for selection, filter and sort.
4. If a filter needs a to-many join, entities are selected by id in a subquery, so rows are neither
   duplicated nor merged.
5. Conditions and orders on external attributes are evaluated on a copy of their values, made once per request. The
   query only compares keys.
6. The page is read as tuples and mapped by the generated code. The total is counted only if it does not
   follow from the page.
7. Collections are loaded in batches and attached.

Everything created for a request is confined to its thread. Everything shared is immutable.

## A query lifecycle

`QueryLifecycleEngine` runs the stages of a [query lifecycle](lifecycle.md). Each stage has an object of its own,
created per execution and closed when the stage ends:

1. `FilterStage` copies the filter tree into mutable conditions and enforces the limits. Its result, `RequestPlan`,
   is immutable: enabled conditions, sorts, the page, permitted fields and disabled filters. It records which
   field names were chosen by the application, because only those are trusted as paths.
2. `ProjectionStage` lets the application build one `JpaCriteriaQuery<Tuple>`. Then `QueryFields` finds out what
   each field of the plan stands for, and `CriteriaAssembler` adds the conditions to `WHERE` or `HAVING` and
   completes the order. `HqlStatement` lets Hibernate translate HQL into such a query, so everything after it is the
   same. `NativeStage` does the work for SQL.
3. `PreparedQuery` reads the page and, if necessary, the total. The tuples go to the application in the order
   returned by the database.

`QueryModel` is the only class that uses the query model behind Hibernate's criteria interfaces, the SQM. It answers
what the interfaces do not: which joins a statement contains, whether a value is an aggregate, and how many rows a
query has if some of its joins only follow from what it selects.

Comparisons, sub-queries for to-many associations, joins and pagination are the same classes that simple queries
use, so both kinds of query give a filter the same meaning.
