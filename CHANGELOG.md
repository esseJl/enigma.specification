# Changelog

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/).

## [Unreleased] 3.0.0

See [Migrating from 2.x](docs/migration-3.0.md).

### Added
- [Query lifecycles](docs/lifecycle.md): an interface to control the filters, the query and the response of a
  request, with Hibernate's Criteria API or native SQL, while filters, order, page and total stay automatic.
- Conversions between the request model and the page and sort types of Jakarta Data.
- `@IgnoreMapping` for DTO fields without a persistent counterpart.
- Annotation processor that generates all mapping metadata and reports invalid mappings as compile errors.
- Quarkus extension, without any Spring code or Spring compatibility layer.
- Native image support for Spring. For Quarkus it is prepared but not yet tested.
- `ConversionStrategy` and the settings `enigma.*` (Spring) and `quarkus.enigma.*` (Quarkus).

### Changed
- The artifact `enigma.specification` is split into `enigma-core`, `enigma-processor`, `enigma-engine` and
  `enigma-spring-boot-starter`.
- Hibernate ORM is the persistence provider. The engine uses its API directly.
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
