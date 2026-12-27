package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterValue;

/**
 * One condition of the request during stage 1. Changes affect the current execution only; the request
 * itself is immutable.
 */
public interface FilterCondition {

    /** The field name sent by the client. */
    String clientField();

    /** The field the condition applies to: {@link #clientField()}, unless it was renamed. */
    String field();

    ComparisonOperator operator();

    /** {@code null} for {@code IS_NULL} and {@code IS_NOT_NULL}. */
    FilterValue value();

    /** Whether the condition is left out of the query; {@code false} by default. */
    boolean isDisabled();

    /**
     * A disabled condition is taken out of the filter tree; a group that loses all of its conditions
     * disappears. It stays available through {@link ProjectionContext#disabledFilters()}.
     */
    FilterCondition setDisabled(boolean disabled);

    /** Like {@link FilterContext#rename}, for this condition only. */
    FilterCondition rename(String target);

    /**
     * Replaces the comparison.
     *
     * @throws IllegalArgumentException if the operator needs a value and there is none, or vice versa
     */
    FilterCondition compare(ComparisonOperator operator, FilterValue value);
}
