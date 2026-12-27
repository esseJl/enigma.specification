package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.lifecycle.DisabledFilter;
import ir.sinqro.enigma.lifecycle.DisabledFilters;
import ir.sinqro.enigma.model.FilterValue;
import ir.sinqro.enigma.model.MultiValue;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Immutable. */
final class DisabledFilterMap extends AbstractMap<String, List<DisabledFilter>> implements DisabledFilters {

    private final Map<String, List<DisabledFilter>> filters;
    private final ValueConverter values;

    DisabledFilterMap(List<DisabledFilter> disabled, ValueConverter values) {
        Map<String, List<DisabledFilter>> byField = new LinkedHashMap<>();
        for (DisabledFilter filter : disabled) {
            byField.computeIfAbsent(filter.field(), field -> new ArrayList<>()).add(filter);
        }
        byField.replaceAll((field, list) -> List.copyOf(list));
        this.filters = Collections.unmodifiableMap(byField);
        this.values = values;
    }

    @Override
    public Set<Entry<String, List<DisabledFilter>>> entrySet() {
        return filters.entrySet();
    }

    @Override
    public List<DisabledFilter> get(Object field) {
        return filters.get(field);
    }

    @Override
    public boolean containsKey(Object field) {
        return filters.containsKey(field);
    }

    @Override
    public Optional<DisabledFilter> first(String field) {
        return Optional.ofNullable(filters.get(field)).map(list -> list.get(0));
    }

    @Override
    public <T> Optional<T> value(String field, Class<T> type) {
        return first(field).map(filter -> single(filter, type));
    }

    @Override
    public <T> List<T> values(String field, Class<T> type) {
        Optional<DisabledFilter> filter = first(field);
        if (filter.isEmpty()) {
            return List.of();
        }
        if (!(filter.get().value() instanceof MultiValue multi)) {
            return List.of(single(filter.get(), type));
        }
        try {
            @SuppressWarnings("unchecked") // the converter returns the requested type
            Collection<T> converted = (Collection<T>) values.convertMulti(multi, type);
            return List.copyOf(converted);
        } catch (RuntimeException ex) {
            throw ComparisonBuilder.rejected(filter.get().clientField(), filter.get().operator(), ex);
        }
    }

    @SuppressWarnings("unchecked") // the converter returns the requested type
    private <T> T single(DisabledFilter filter, Class<T> type) {
        FilterValue value = filter.value();
        if (value == null) {
            throw new QueryRuleException("Field '" + filter.clientField() + "' needs an operator with a value, not "
                    + filter.operator());
        }
        try {
            return (T) values.convertSingle(value, type);
        } catch (RuntimeException ex) {
            throw ComparisonBuilder.rejected(filter.clientField(), filter.operator(), ex);
        }
    }
}
