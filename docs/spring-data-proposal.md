# Proposal: declarative client queries and compile-time DTO projections for Spring Data JPA

**Status: draft. It has not been submitted to, discussed with or accepted by the Spring Data team.**

Author: [@esseJl](https://github.com/esseJl) · Reference implementation: this repository

## Problem

Applications with list views need an endpoint that filters, sorts and pages by whatever the user chooses.
With Spring Data JPA, `Pageable` covers sorting and paging, but filtering is left to the application:

- `Specification`s are written by hand for each combination of field and operator.
- Clients must be prevented from sorting or filtering by attributes they should not know. `Sort` accepts any
  path of the entity.
- `findBy(specification, q -> q.as(Projection.class))` maps to DTOs, but nested to-one objects, collections
  and different names need further code, and projections are analysed at runtime.
- A specification that joins a to-many association returns an entity several times. `distinct` changes the
  meaning of the total and conflicts with ordering by a joined column in some databases.

Querydsl web support solves part of this, but it needs generated query types and binds only request
parameters.

## Proposal

A DTO is the single declaration of what a client may read, filter and sort by. An annotation processor turns
it into code. The proposal has three parts, and each is useful without the next:

| Part | Content | Corresponds to |
|---|---|---|
| A | A field allow-list for `Sort` and filters, derived from a DTO | `@DtoMapper`, `@Mapper`, `@DisableSpecificationQuery`, `@IgnoreMapping` |
| B | A filter model with a `Specification` for it, correct for to-many associations | `QueryRequest`, `SpecificationBuilder` |
| C | DTO projections generated at build time, including batched collections | processor, `@ProjectedCollection` |

A `Specification` is already the extension point for part B, so repositories need no change:

```java
Page<Book> page = repository.findAll(specifications.build(request, BookDto.class), pageable);
```

### What would change on the way

Names and packages of this project would not be kept. Likely changes are:

- `org.springframework.data.jpa` packages, and names that fit the existing ones,
- `Pageable` and `Page` instead of `PageRequest` and `PageResponse`,
- generation through Spring Data's ahead-of-time infrastructure instead of, or next to, an annotation
  processor; the team already generates repository implementations that way,
- no base class for services: Spring Data offers repositories, so the entry point would be a repository
  fragment,
- hierarchy grouping stays outside. It is too specific.

### Questions for the team

1. Is a filter model that clients can send in scope for Spring Data, or should it remain a separate project?
2. If it is, would part A or part B be the better start?
3. Is an annotation processor acceptable, or must generation happen in the ahead-of-time phase?
4. Should the model live in Spring Data Commons so that other stores can use it?

A likely answer to the first question is no. In that case the project stays useful as an independent library
on top of public API, which is how it works today.

## Evidence

- The library implements all three parts on Spring Data JPA's public API without patches.
- The same HTTP tests run on Spring and on Quarkus.
- There is no runtime reflection on DTOs or entities, so native images need no configuration by the user.

## Compatibility and risk

- Everything is opt-in; existing repositories behave as before.
- The JSON format of requests would become an API that must stay stable.
- Limits on depth, nodes, joins and `IN` values are part of the design, because filters come from clients.
- Maintenance: the author offers to maintain the contributed code and its documentation.

## How to submit it

The [contribution guidelines of Spring Data](https://github.com/spring-projects/spring-data-build/blob/main/CONTRIBUTING.adoc)
ask for an issue before any code for a change of the API. So the order is:

1. Read this document and the code until you can defend every part. The guidelines accept contributions made
   with AI tools only from a person who has reviewed and understood them, and none from automated accounts.
2. Publish a stable version, so the team can try it.
3. Open an issue in [spring-data-jpa](https://github.com/spring-projects/spring-data-jpa/issues) with the
   sections *Problem*, *Proposal* and *Questions for the team*. Wait for the answer.
4. Only if the team agrees: prepare one pull request for the agreed part, from a branch of `main`, with
   - commits that carry a `Signed-off-by` line (Developer Certificate of Origin),
   - the Apache license header and `@author` and `@since` tags,
   - the code format of the project,
   - tests that refer to the issue, such as `@Test // GH-1234`,
   - reference documentation in Antora.

## Milestones

Spring Data releases a generation in May and in November, with milestones before each. New API can only
enter through a milestone, not through a service release.

| Generation | Observed | Meaning for this proposal |
|---|---|---|
| 2026.0 | M1 in February 2026, GA before May's Spring Boot release | closed |
| 2026.1 | GA in November 2026 | closed for new API |
| next (spring-data-jpa `main` is `4.3.0-SNAPSHOT`) | not announced | earliest possible target |

If the next generation follows the rhythm of the last ones, its first milestone comes around February 2027
and its release in May 2027. This is an extrapolation; check the
[milestones](https://github.com/spring-projects/spring-data-jpa/milestones). A discussion that starts in
January 2027 could at best lead to part A or B in that generation. The one after it is more realistic.
