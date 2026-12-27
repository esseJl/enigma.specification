package ir.sinqro.enigma.lifecycle;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The disabled conditions of an execution by field name, in the order of the request. A list, because
 * a request may contain several conditions on one field, such as a lower and an upper bound. The map
 * cannot be modified.
 */
public interface DisabledFilters extends Map<String, List<DisabledFilter>> {

    /** The first condition on {@code field}. */
    Optional<DisabledFilter> first(String field);

    /**
     * The value of the first condition on {@code field}, converted like the value of an automatic
     * filter. Empty if the client did not send the field.
     *
     * @throws ir.sinqro.enigma.exception.QueryRuleException if the condition has no single value, or
     *         one that cannot be converted to {@code type}
     */
    <T> Optional<T> value(String field, Class<T> type);

    /**
     * The values of the first condition on {@code field}: those of an {@code IN} list, or its only
     * one. Empty if the client did not send the field.
     *
     * @throws ir.sinqro.enigma.exception.QueryRuleException if a value cannot be converted to
     *         {@code type}
     */
    <T> List<T> values(String field, Class<T> type);
}
