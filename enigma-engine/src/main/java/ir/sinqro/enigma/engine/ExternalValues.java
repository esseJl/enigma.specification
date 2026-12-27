package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.external.ExternalAttribute;
import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterValue;
import ir.sinqro.enigma.model.RangeValue;
import ir.sinqro.enigma.model.SortDirection;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.BiPredicate;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

/**
 * The values an {@link ExternalAttribute} has during one request. Conditions and orders are evaluated here
 * for each different value, so that the query only has to compare keys. Immutable and thread-safe.
 */
final class ExternalValues {

    /** From here on, numbers are written into the statement: databases limit the number of parameters. */
    private static final int MAX_PARAMETERS = 500;

    private final ExternalAttribute<Object> attribute;
    /** Keys by value, without those that have the default value anyway. */
    private final Map<Object, List<Object>> keysByValue;
    private final boolean large;

    @SuppressWarnings("unchecked")
    ExternalValues(ExternalAttribute<?> attribute) {
        this.attribute = (ExternalAttribute<Object>) attribute;
        Map<Object, List<Object>> keys = new HashMap<>();
        int count = 0;
        for (Map.Entry<Object, Object> entry : this.attribute.snapshot().values().entrySet()) {
            if (!entry.getValue().equals(attribute.defaultValue())) {
                keys.computeIfAbsent(entry.getValue(), value -> new ArrayList<>()).add(entry.getKey());
                count++;
            }
        }
        this.keysByValue = keys;
        this.large = count > MAX_PARAMETERS;
    }

    String name() {
        return attribute.name();
    }

    /** {@code null} for the id. */
    String keyPath() {
        return attribute.keyPath();
    }

    /** Whether a key of the given type is written into the statement instead of being a parameter. */
    boolean inline(Object key) {
        return large && (key instanceof Long || key instanceof Integer || key instanceof Short);
    }

    /** Keys in the type of the attribute they are compared with. */
    List<Object> convert(List<Object> keys, Class<?> type, ValueConverter converter) {
        List<Object> converted = new ArrayList<>(keys.size());
        try {
            for (Object key : keys) {
                converted.add(converter.convertValue(key, type));
            }
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("The keys of " + attribute + " do not fit "
                    + (keyPath() == null ? "the id of the entity" : "'" + keyPath() + "'") + ": " + ex.getMessage(), ex);
        }
        return converted;
    }

    // ------------------------------------------------------------------ filter

    /**
     * What satisfies a condition.
     *
     * @param except whether it is satisfied by everything <em>except</em> the keys
     */
    record Match(List<Object> keys, boolean except) {
    }

    /** @throws QueryRuleException if the condition cannot be applied to the attribute */
    Match match(String field, ComparisonOperator operator, FilterValue value, ValueConverter converter) {
        Predicate<Object> condition;
        try {
            condition = condition(operator, value, converter);
        } catch (RuntimeException ex) {
            throw ComparisonBuilder.rejected(field, operator, ex);
        }
        boolean others = condition.test(attribute.defaultValue());
        List<Object> keys = new ArrayList<>();
        keysByValue.forEach((candidate, candidateKeys) -> {
            if (condition.test(candidate) != others) {
                keys.addAll(candidateKeys);
            }
        });
        return new Match(keys, others);
    }

    /** A condition on a value, which is {@code null} for an entity without one. */
    private Predicate<Object> condition(ComparisonOperator operator, FilterValue value, ValueConverter converter) {
        Class<?> type = attribute.type();
        return switch (operator) {
            case IS_NULL -> Objects::isNull;
            case IS_NOT_NULL -> Objects::nonNull;
            case EQ -> equalTo(converter.convertSingle(value, type));
            case NEQ -> equalTo(converter.convertSingle(value, type)).negate();
            case GT -> compared(converter.convertSingle(value, type), result -> result > 0);
            case GTE -> compared(converter.convertSingle(value, type), result -> result >= 0);
            case LT -> compared(converter.convertSingle(value, type), result -> result < 0);
            case LTE -> compared(converter.convertSingle(value, type), result -> result <= 0);
            case BETWEEN -> between(converter.requireRange(value), converter);
            case IN -> in(converter.convertMulti(value, type));
            case NOT_IN -> in(converter.convertMulti(value, type)).negate();
            case LIKE -> like(text(value, converter));
            case NOT_LIKE -> like(text(value, converter)).negate();
            case CONTAINS -> text(text(value, converter), String::contains);
            case NOT_CONTAINS -> text(text(value, converter), String::contains).negate();
            case STARTS_WITH -> text(text(value, converter), String::startsWith);
            case ENDS_WITH -> text(text(value, converter), String::endsWith);
        };
    }

    private static Predicate<Object> equalTo(Object expected) {
        requireValue(expected);
        if (expected instanceof BigDecimal number) { // 1.0 is 1
            return value -> value != null && number.compareTo((BigDecimal) value) == 0;
        }
        return expected::equals;
    }

    private static Predicate<Object> in(Collection<?> expected) {
        List<Predicate<Object>> any = new ArrayList<>(expected.size());
        expected.forEach(each -> any.add(equalTo(each)));
        return value -> any.stream().anyMatch(each -> each.test(value));
    }

    private Predicate<Object> between(RangeValue range, ValueConverter converter) {
        // RangeValue guarantees at least one bound.
        Predicate<Object> lower = range.lower() == null ? Objects::nonNull
                : compared(converter.convertValue(range.lower(), attribute.type()), result -> result >= 0);
        return range.upper() == null ? lower
                : lower.and(compared(converter.convertValue(range.upper(), attribute.type()), result -> result <= 0));
    }

    private Predicate<Object> compared(Object bound, IntPredicate result) {
        requireValue(bound);
        Comparator<Object> order = requireOrder();
        return value -> value != null && result.test(order.compare(value, bound));
    }

    @SuppressWarnings("unchecked")
    private Comparator<Object> requireOrder() {
        if (attribute.order() == null) {
            throw new IllegalArgumentException("Values of type " + attribute.type().getSimpleName() + " have no order");
        }
        return (Comparator<Object>) attribute.order();
    }

    private static void requireValue(Object value) {
        if (value == null) {
            throw new IllegalArgumentException("value must not be null");
        }
    }

    // ------------------------------------------------------------------ text, ignoring case as in the database

    private String text(FilterValue value, ValueConverter converter) {
        Class<?> type = attribute.type();
        if (type != String.class) {
            throw new IllegalArgumentException("String operator can only be applied to String fields");
        }
        Object text = converter.convertSingle(value, String.class);
        requireValue(text);
        return ((String) text).toLowerCase(Locale.ROOT);
    }

    private static Predicate<Object> text(String expected, BiPredicate<String, String> test) {
        return value -> value != null && test.test(((String) value).toLowerCase(Locale.ROOT), expected);
    }

    private static Predicate<Object> like(String pattern) {
        // Character and whether it is a wildcard. A backslash makes a wildcard or another backslash literal.
        StringBuilder characters = new StringBuilder();
        List<Boolean> wildcards = new ArrayList<>();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            char next = i + 1 < pattern.length() ? pattern.charAt(i + 1) : 0;
            boolean escaped = c == '\\' && (next == '%' || next == '_' || next == '\\');
            characters.append(escaped ? next : c);
            wildcards.add(!escaped && (c == '%' || c == '_'));
            i += escaped ? 1 : 0;
        }
        return text(characters.toString(), (value, expected) -> matches(value, expected, wildcards));
    }

    /** Takes time proportional to the lengths, unlike a regular expression, because clients choose the pattern. */
    private static boolean matches(String value, String pattern, List<Boolean> wildcards) {
        int v = 0;
        int p = 0;
        int lastMany = -1;
        int resume = 0;
        while (v < value.length()) {
            boolean wildcard = p < pattern.length() && wildcards.get(p);
            if (wildcard && pattern.charAt(p) == '%') {
                lastMany = p++;
                resume = v;
            } else if (p < pattern.length() && (wildcard || pattern.charAt(p) == value.charAt(v))) {
                p++;
                v++;
            } else if (lastMany >= 0) {
                p = lastMany + 1;
                v = ++resume;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && wildcards.get(p) && pattern.charAt(p) == '%') {
            p++;
        }
        return p == pattern.length();
    }

    // ------------------------------------------------------------------ order

    /**
     * Positions of the keys in the requested order.
     *
     * @param others position of everything that is not listed
     */
    record Ranking(SortedMap<Integer, List<Object>> keys, int others) {
        /** Whether all entities have the same position, so that there is nothing to sort by. */
        boolean isTrivial() {
            return keys.isEmpty();
        }
    }

    Ranking ranking(SortDirection direction) {
        Comparator<Object> order;
        try {
            order = requireOrder();
        } catch (IllegalArgumentException ex) {
            throw new QueryRuleException("Cannot sort by '" + name() + "': " + ex.getMessage(), ex);
        }
        if (direction == SortDirection.DESC) {
            order = order.reversed();
        }
        Object defaultValue = attribute.defaultValue();
        List<Object> values = new ArrayList<>(keysByValue.keySet());
        if (defaultValue != null) {
            values.add(defaultValue);
        }
        values.sort(order);

        Map<Object, Integer> ranks = new HashMap<>();
        int rank = 0;
        for (int i = 0; i < values.size(); i++) {
            if (i > 0 && order.compare(values.get(i - 1), values.get(i)) != 0) {
                rank++;
            }
            ranks.put(values.get(i), rank);
        }
        int others = defaultValue == null ? rank + 1 : ranks.get(defaultValue);
        SortedMap<Integer, List<Object>> keys = new TreeMap<>();
        keysByValue.forEach((value, valueKeys) -> {
            int position = ranks.get(value);
            if (position != others) {
                keys.computeIfAbsent(position, p -> new ArrayList<>()).addAll(valueKeys);
            }
        });
        return new Ranking(Collections.unmodifiableSortedMap(keys), others);
    }
}
