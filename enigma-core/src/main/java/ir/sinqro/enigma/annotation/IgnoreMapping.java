package ir.sinqro.enigma.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Excludes a DTO field from every Enigma operation: it is never selected, never populated and never
 * accepted as a filter or sort field.
 * <p>
 * Use it for a DTO field whose counterpart on the entity is not persistent, i.e. it is declared
 * {@code transient} or {@link jakarta.persistence.Transient}, or for a field that has no counterpart
 * at all and is filled in by application code after the query:
 * <pre>{@code
 * @Entity class Invoice {
 *     @Id Long id;
 *     @Transient BigDecimal outstanding;          // not a column
 * }
 *
 * @DtoMapper(Invoice.class)
 * class InvoiceDto {
 *     Long id;
 *     @IgnoreMapping BigDecimal outstanding;      // left untouched by the mapper
 * }
 * }</pre>
 * An ignored field of a class keeps the value given by its initializer or constructor. An ignored
 * record component receives {@code null}, or the default value of its primitive type.
 * <p>
 * Mapping a DTO field to a transient entity attribute <em>without</em> this annotation is reported as
 * a compile-time error by the annotation processor, because no query could ever read it.
 * <p>
 * The annotation applies to nested DTOs and to the element DTOs of {@link ProjectedCollection}, and
 * to fields of any type. On an accessor method it has the same effect as on the field. It cannot be
 * combined with {@link Mapper}, {@link ProjectedCollection} or {@link HierarchyPath}.
 */
@Documented
@Target({ElementType.FIELD, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface IgnoreMapping {

    /** Optional explanation, repeated in the error shown when a client filters or sorts by the field. */
    String reason() default "";
}
