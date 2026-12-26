# Architecture

| Module | Contents | Depends on |
|---|---|---|
| `enigma-core` | Annotations, request model, `Filters`, metadata contracts | Jakarta Persistence API, Jackson annotations |
| `enigma-processor` | Annotation processor | nothing |
| `enigma-engine` | Criteria queries, collections, grouping, value conversion | core, Jakarta Persistence 3.2 |
| `enigma-spring-data-jpa` | `QueryService`, `GenericRepository`, auto-configuration | engine, Spring Data JPA |
| `enigma-quarkus/engine` (`enigma-engine-jpa4`) | The sources of `enigma-engine`, compiled against Jakarta Persistence 4 | core |
| `enigma-quarkus/runtime`, `/deployment` | Quarkus extension | engine for JPA 4, Quarkus |
| `integration-tests/contract` | Entities, DTOs and HTTP tests used by both sample applications | core |

`enigma-quarkus` is a separate Maven project because it needs Java 21 and its own dependency management.
Jakarta Persistence 4 changes the signatures of criteria methods. The engine compiles against both
versions, but one set of class files cannot run on both, hence the second artifact.

## Metadata

For each `@DtoMapper` class and each entity, the processor writes a class
`<package>.<Outer>_<Type>_EnigmaMetadata`. It contains

- a table from field name to entity path, type and permission,
- a method that creates the DTO from a tuple with constructor and setter calls,
- the plan of its projected collections,
- for entities, the names that may not be queried.

The classes are listed in `META-INF/services/ir.sinqro.enigma.metadata.TypeMetadata`. Spring loads them
once with `ServiceLoader`. The Quarkus extension reads the list during the build and records the creation
of the registry, so the application does not search for anything.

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
5. The page is read as tuples and mapped by the generated code. The total is counted only if it does not
   follow from the page.
6. Collections are loaded in batches and attached.

Everything created for a request is confined to its thread. Everything shared is immutable.
