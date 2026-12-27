package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.model.SortDirection;
import jakarta.persistence.criteria.CommonAbstractCriteria;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

import java.util.Optional;
import java.util.function.Function;

/**
 * Sub-queries that evaluate conditions and orders through to-many associations, so that the outer
 * query does not repeat its rows. Immutable and thread-safe.
 */
final class CollectionSubqueries {

    private final PathResolver paths;
    private final QuerySettings settings;

    CollectionSubqueries(PathResolver paths, QuerySettings settings) {
        this.paths = paths;
        this.settings = settings;
    }

    /**
     * Whether {@code owner} is one of the entities that satisfy {@code filter}.
     *
     * @param filter creates the condition for the root of the sub-query
     */
    Predicate matching(From<?, ?> owner, Class<?> entityClass, CommonAbstractCriteria query, CriteriaBuilder cb,
                       Function<Root<?>, Predicate> filter) {
        Optional<String> id = paths.idAttribute(entityClass);
        if (id.isPresent()) {
            return matchingIds(owner, entityClass, id.get(), query, filter);
        }
        Subquery<Integer> matching = query.subquery(Integer.class);
        Root<?> candidate = matching.from(entityClass);
        matching.select(cb.literal(1));
        matching.where(cb.equal(candidate, owner), filter.apply(candidate));
        return cb.exists(matching);
    }

    // The sub-query needs the real id type: Hibernate rejects "Long IN (select Object)".
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Predicate matchingIds(From<?, ?> owner, Class<?> entityClass, String id, CommonAbstractCriteria query,
                                  Function<Root<?>, Predicate> filter) {
        Subquery<Object> ids = query.subquery((Class) paths.idType(entityClass));
        Root<?> candidate = ids.from(entityClass);
        ids.select(candidate.get(id));
        ids.where(filter.apply(candidate));
        return owner.get(id).in(ids);
    }

    /** The smallest (ascending) or greatest (descending) value that {@code path} reaches from {@code owner}. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    Expression<?> extremeValue(From<?, ?> owner, Class<?> entityClass, CommonAbstractCriteria query,
                               CriteriaBuilder cb, String path, SortDirection direction) {
        // The result type of a sub-query is fixed at creation, so the type is looked up first.
        Class<?> valueType = Types.wrap(paths.resolve(cb.createQuery().from(entityClass), path,
                new JoinContext(settings.maxJoins())).getJavaType());
        if (!Comparable.class.isAssignableFrom(valueType)) {
            throw new QueryRuleException("Cannot sort by '" + path + "': its values have no order");
        }
        Subquery sub = query.subquery((Class) valueType);
        Root<?> candidate = sub.from(entityClass);
        Expression value = paths.resolve(candidate, path, new JoinContext(settings.maxJoins()));
        sub.select(direction == SortDirection.ASC ? cb.least(value) : cb.greatest(value));
        Optional<String> id = paths.idAttribute(entityClass);
        sub.where(id.isPresent()
                ? cb.equal(candidate.get(id.get()), owner.get(id.get()))
                : cb.equal(candidate, owner));
        return sub;
    }
}
