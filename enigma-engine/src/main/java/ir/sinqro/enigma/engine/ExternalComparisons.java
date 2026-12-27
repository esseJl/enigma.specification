package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterValue;
import ir.sinqro.enigma.model.SortDirection;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;

import java.util.List;

/** Translates conditions and orders on external attributes to criteria. Immutable and thread-safe. */
final class ExternalComparisons {

    private final ValueConverter converter;

    ExternalComparisons(ValueConverter converter) {
        this.converter = converter;
    }

    /**
     * A condition that is never unknown, so that it can be negated.
     *
     * @param nullable whether the key may be missing; the entity then has the default value
     */
    Predicate compare(String field, ExternalValues values, Expression<?> key, boolean nullable,
                      ComparisonOperator operator, FilterValue value, CriteriaBuilder cb) {
        ExternalValues.Match match = values.match(field, operator, value, converter);
        if (match.keys().isEmpty()) {
            return match.except() ? cb.conjunction() : cb.disjunction();
        }
        Predicate listed = in(values, key, match.keys(), cb);
        if (match.except()) {
            return nullable ? cb.or(cb.isNull(key), cb.not(listed)) : cb.not(listed);
        }
        return nullable ? cb.and(cb.isNotNull(key), listed) : listed;
    }

    /** What to sort by, ascending; {@code null} if all entities are equal. */
    Expression<Integer> rank(ExternalValues values, Expression<?> key, SortDirection direction, CriteriaBuilder cb) {
        ExternalValues.Ranking ranking = values.ranking(direction);
        if (ranking.isTrivial()) {
            return null;
        }
        CriteriaBuilder.Case<Integer> rank = cb.selectCase();
        ranking.keys().forEach((position, keys) -> rank.when(in(values, key, keys, cb), cb.literal(position)));
        return rank.otherwise(cb.literal(ranking.others()));
    }

    private Predicate in(ExternalValues values, Expression<?> key, List<Object> keys, CriteriaBuilder cb) {
        @SuppressWarnings("unchecked")
        CriteriaBuilder.In<Object> in = cb.in((Expression<Object>) key);
        for (Object each : values.convert(keys, Types.wrap(key.getJavaType()), converter)) {
            if (values.inline(each)) {
                in.value(cb.literal(each));
            } else {
                in.value(each);
            }
        }
        return in;
    }
}
