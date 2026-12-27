package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterValue;

/**
 * A condition of the request that was disabled in stage 1. Immutable.
 *
 * @param field       field at the end of stage 1
 * @param clientField field name sent by the client
 * @param operator    comparison requested by the client
 * @param value       {@code null} for {@code IS_NULL} and {@code IS_NOT_NULL}
 */
public record DisabledFilter(String field, String clientField, ComparisonOperator operator, FilterValue value) {
}
