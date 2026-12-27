# Migrating from 2.x to 3.0

1. **Replace the dependency** `ir.sinqro.enigma:enigma.specification` with `enigma-spring-boot-starter` and
   configure the annotation processor `enigma-processor`; see [Spring](spring.md#setup). Without the
   processor the application does not start. Java packages of the public API are unchanged.
2. **Fix the errors the processor reports.** They are paths that do not exist on the entity, or point to
   a transient attribute. In 2.x they failed, or were silently ignored, at runtime. Use `@Mapper` for the
   right path or `@IgnoreMapping` for a field that has none.
3. **Give private fields of DTO classes a setter**, or use a record or Lombok. 2.x wrote private fields
   through reflection.
4. **Rename settings** from `app.specification.*` to `enigma.*`. The old names still work and log a warning.
5. **Set `enigma.timezone`** if you relied on `Asia/Tehran`. 2.x contained an `application.yml` that applied
   it to applications without a file of their own. The default is now `UTC`.

## Changed behaviour

- Different entities with equal DTO values are no longer merged into one row, and the total counts them.
- `LIKE` and `NOT_LIKE` treat `%` and `_` as wildcards; 2.x escaped them. `CONTAINS`, `STARTS_WITH` and
  `ENDS_WITH` still search for them literally.
- Every query is ordered by the id last.
- `@DisableSpecificationQuery` also works on getters, and on a nested object it covers its fields. Requests
  that used such fields are now rejected.
- `@Mapper` on a nested object applies to the fields below it.
- Dates that do not exist, such as 30 February, are rejected instead of moved.
- `QueryRuleException` is used for sort errors too. It extends `IllegalArgumentException`.
- The library no longer registers a `ConversionService` bean. It uses the one of the application.

## Removed or renamed

| 2.x | 3.0 |
|---|---|
| `ResponseUtilsImp` | `DefaultResponseUtils` |
| `QueryService.buildSpecificationWithJoin` | `SpecificationBuilder` |
| `DtoMapperHelper`, `FieldMetaRegistry`, `CollectionProjectionPlanner` | generated code |
| Other classes of `ir.sinqro.enigma.specification` | internal, in `ir.sinqro.enigma.engine` |
