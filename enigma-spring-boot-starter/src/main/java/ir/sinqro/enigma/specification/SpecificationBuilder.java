package ir.sinqro.enigma.specification;

import ir.sinqro.enigma.engine.QueryEngine;
import ir.sinqro.enigma.external.ExternalAttribute;
import ir.sinqro.enigma.model.QueryRequest;
import org.springframework.data.jpa.domain.Specification;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Turns the filter of a {@link QueryRequest} into a Spring Data {@link Specification}, for use with
 * your own repository calls:
 * <pre>{@code
 * Page<Person> page = personRepository.findAll(
 *         builder.<Person>buildSpecification(request, PersonDto.class).and(olderThan(18)), pageable);
 * }</pre>
 * Sort and page of the request are not part of a specification. Immutable and thread-safe.
 */
public final class SpecificationBuilder {

    private final QueryEngine engine;

    public SpecificationBuilder(QueryEngine engine) {
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
    }

    /**
     * @param request     client request; {@code null} or one without a filter matches everything
     * @param dtoOrEntity class that declares the fields the client may use
     */
    public <T> Specification<T> buildSpecification(QueryRequest request, Class<?> dtoOrEntity) {
        return buildSpecification(request, dtoOrEntity, List.of());
    }

    /**
     * @param external attributes that the request may use like fields; their values are read now, so build a new
     *                 specification for every request
     */
    public <T> Specification<T> buildSpecification(QueryRequest request, Class<?> dtoOrEntity,
                                                   Collection<? extends ExternalAttribute<?>> external) {
        QueryEngine.Criteria criteria = engine.criteria(request, null, dtoOrEntity, external);
        return (root, query, cb) -> criteria.predicate(root, query, cb);
    }
}
