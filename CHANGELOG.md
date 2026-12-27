# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/).

## [3.2.0] - unreleased

### Added
- [External attributes](docs/external-attributes.md): clients can filter and sort by state that is not in the
  database, such as which users are online. Declare them with `QueryService.externalAttributes()`, for a single query
  with `queryAs(request, dto, attributes)`, or in a query lifecycle with `FilterContext.external(…)`.
- `PageResponse.map` replaces the elements of a page.

### Fixed
- Pages of entities with an `@IdClass` could overlap or skip rows if rows were equal in all sort fields. They are now
  ordered by the attributes of the id at last, like all others.

## [3.1.0] - 2026-12-27

### Added
- [Query lifecycles](docs/lifecycle.md): an interface to control the filters, the query and the response of a
  request, while filters, order, page and total stay automatic. The query is written with Hibernate's Criteria API,
  with HQL or with native SQL.
- Conversions between the request model and the page and sort types of Jakarta Data.

### Changed
- `enigma-spring-data-jpa` is now called `enigma-spring-boot-starter`, the name Spring Boot recommends.
- The settings of the Quarkus extension start with `quarkus.enigma.` instead of `enigma.`, as Quarkus prescribes.
- The Quarkus extension is built for Quarkus 3.40 LTS and Java 17 instead of Quarkus 4.0 and Java 21. Quarkus 4.0
  contains a release candidate of Hibernate ORM 8; Enigma now uses final releases only.
- Compiled against Hibernate ORM 7.4.18 and Spring Boot 4.1.4.
- Limits named in error messages no longer carry a prefix that is wrong for Quarkus.

### Removed
- `enigma-engine-jpa4`, the engine for Hibernate ORM 8, which only the extension for Quarkus 4.0 used.

### Upgrading from 3.0.0
- **Spring:** replace the artifact `enigma-spring-data-jpa` with `enigma-spring-boot-starter`. The old name still leads
  to the new one, with a warning. Java packages and settings are unchanged.
- **Quarkus 4.0:** stay on 3.0.0, or use Quarkus 3.40 LTS. This version does not run on Quarkus 4.
- **Quarkus settings:** put `quarkus.` in front of `enigma.…`. The old names still work where the new ones are not set.

## [3.0.0] - 2026-12-26

See [Migrating from 2.x](docs/migration-3.0.md).

### Added
- `@IgnoreMapping` for DTO fields without a persistent counterpart.
- Annotation processor that generates all mapping metadata and reports invalid mappings as compile errors.
- Quarkus extension.
- Native image support for Spring. For Quarkus it is prepared but not yet tested.
- `ConversionStrategy` and the `enigma.*` settings.

### Changed
- The artifact `enigma.specification` is split into `enigma-core`, `enigma-processor`, `enigma-engine` and
  `enigma-spring-data-jpa`.
- Licensed under the Apache License 2.0.
- The total is not counted if it follows from the page.

### Removed
- All runtime reflection on DTOs and entities, and its caches.
- The bundled `application.yml` and the obsolete `spring.factories`.

### Fixed
- Rows disappeared when different entities had equal DTO values, and totals were wrong.
- SQL errors for collection filters combined with a sort, and duplicates when sorting through a collection.
- Rows could repeat or be missing across pages because the order was not unique.
- `LIKE` escaped its own wildcards.
- Nested records were not populated; a second field with the same path and `byte[]` fields stayed empty.
- `@Mapper` on a nested object was ignored for its fields.
- `@DisableSpecificationQuery` was ignored on getters and for fields of a disabled object.
- Invalid dates were adjusted silently; numbers with huge exponents could exhaust the CPU.
- Enum values were parsed depending on the default locale.
- A `ConversionService` bean was registered for the whole application, and `ResponseUtils` was not registered.
