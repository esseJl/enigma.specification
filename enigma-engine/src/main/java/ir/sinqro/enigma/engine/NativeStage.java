package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.lifecycle.NativeProjection;
import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterValue;
import ir.sinqro.enigma.model.LogicalOperator;
import ir.sinqro.enigma.model.RangeValue;
import ir.sinqro.enigma.model.SortDirection;
import jakarta.data.Sort;
import jakarta.persistence.Tuple;
import org.hibernate.Session;
import org.hibernate.query.NativeQuery;
import org.hibernate.query.SelectionQuery;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The native variant of stage 2. Only names declared by the application get into the statement, and
 * all values are bound as parameters. Not thread-safe.
 */
final class NativeStage implements NativeProjection {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final String TABLE = "enigma_q";
    private static final String PARAMETER = "enigma_p";
    /** Not a backslash, which some databases also treat specially inside of string literals. */
    private static final char ESCAPE = '!';

    private final String sql;
    private final Session session;
    private final ValueConverter values;
    private final Runnable requireOpen;

    private final Map<String, Class<?>> columns = new LinkedHashMap<>();
    private final Map<String, Object> parameters;
    /** Terms of the order by name; each adds its parameters to the given map and is {@code null} if not needed. */
    private final Map<String, Function<Map<String, Object>, String>> orders = new LinkedHashMap<>();
    private final ExternalAttributes external;
    private final List<String> key = new ArrayList<>();
    private final List<Class<?>> entities = new ArrayList<>();
    private int generated;

    /** @param parameters shared with the context that this stage belongs to */
    NativeStage(String sql, Map<String, Object> parameters, ExternalAttributes external, Session session,
                ValueConverter values, Runnable requireOpen) {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("sql must not be blank");
        }
        this.sql = sql;
        this.parameters = parameters;
        this.external = external;
        this.session = session;
        this.values = values;
        this.requireOpen = requireOpen;
    }

    // ------------------------------------------------------------------ NativeProjection

    @Override
    public NativeProjection column(String name, Class<?> type) {
        requireOpen.run();
        if (name == null || !IDENTIFIER.matcher(name).matches()) {
            throw new IllegalArgumentException("Not an SQL identifier: '" + name + "'");
        }
        Objects.requireNonNull(type, "type must not be null");
        if (columns.putIfAbsent(name, Types.wrap(type)) != null) {
            throw new IllegalArgumentException("Column '" + name + "' is already declared");
        }
        return this;
    }

    @Override
    public NativeProjection parameter(String name, Object value) {
        requireOpen.run();
        parameters.put(requireParameterName(name), value);
        return this;
    }

    static String requireParameterName(String name) {
        if (name == null || name.isBlank() || name.startsWith(PARAMETER)) {
            throw new IllegalArgumentException("Not a valid parameter name: '" + name + "'");
        }
        return name;
    }

    @Override
    public NativeProjection orderBy(Sort<?>... sorts) {
        requireOpen.run();
        for (Sort<?> sort : sorts) {
            ExternalValues attribute = external.find(sort.property());
            if (attribute != null) {
                orders.putIfAbsent(sort.property(), bound -> rank(attribute,
                        sort.isAscending() ? SortDirection.ASC : SortDirection.DESC, bound));
                continue;
            }
            String column = reference(requireColumn(sort.property()));
            boolean lower = sort.ignoreCase() && columns.get(sort.property()) == String.class;
            String term = (lower ? "lower(" + column + ")" : column) + (sort.isAscending() ? " asc" : " desc");
            orders.putIfAbsent(sort.property(), bound -> term);
        }
        return this;
    }

    @Override
    public NativeProjection key(String... columns) {
        requireOpen.run();
        for (String column : columns) {
            key.add(requireColumn(column));
        }
        return this;
    }

    @Override
    public NativeProjection synchronize(Class<?>... entities) {
        requireOpen.run();
        this.entities.addAll(List.of(entities));
        return this;
    }

    private String requireColumn(String name) {
        if (!columns.containsKey(name)) {
            throw new IllegalArgumentException("Column '" + name + "' is not declared");
        }
        return name;
    }

    private static String reference(String column) {
        return TABLE + "." + column;
    }

    // ------------------------------------------------------------------ statement

    PreparedQuery finish(RequestPlan plan, List<Consumer<? super SelectionQuery<Tuple>>> customizers) {
        if (columns.isEmpty()) {
            throw new IllegalStateException("A native query needs at least one column(...)");
        }
        Map<String, Object> bound = new HashMap<>(parameters);
        // The line break ends a comment in the last line of the statement.
        String body = " from (\n" + sql + "\n) " + TABLE
                + (plan.filter() == null ? "" : " where " + condition(plan.filter(), bound));

        List<String> selected = new ArrayList<>(columns.size());
        Map<String, Integer> names = new HashMap<>();
        for (String column : columns.keySet()) {
            // Labels of our own cannot collide with keywords.
            selected.add(reference(column) + " as " + label(selected.size()));
            names.put(column, names.size());
        }
        Map<String, Object> pageBound = new HashMap<>(bound); // the total has no order and so not its parameters
        NativeQuery<Tuple> page = session.createNativeQuery(
                "select " + String.join(", ", selected) + body + " order by " + String.join(", ", order(plan, pageBound)),
                Tuple.class);
        int index = 0;
        for (Class<?> type : columns.values()) {
            page.addScalar(label(index++), type);
        }
        bind(page, pageBound);

        return new PreparedQuery(page, Map.copyOf(names), List.copyOf(customizers), () -> {
            NativeQuery<Long> count = session.createNativeQuery("select count(*) as " + label(0) + body, Long.class);
            count.addScalar(label(0), Long.class);
            bind(count, bound);
            return count.getSingleResult();
        });
    }

    private static String label(int index) {
        return "enigma_c" + index;
    }

    private void bind(NativeQuery<?> query, Map<String, Object> bound) {
        bound.forEach((name, value) -> {
            if (value instanceof Collection<?> collection) {
                query.setParameterList(name, collection);
            } else {
                query.setParameter(name, value);
            }
        });
        entities.forEach(query::addSynchronizedEntityClass);
    }

    private Collection<String> order(RequestPlan plan, Map<String, Object> bound) {
        Map<String, String> all = new LinkedHashMap<>();
        for (RequestPlan.Sorting sorting : plan.sorts()) {
            ExternalValues attribute = external.find(sorting.field());
            if (attribute != null) {
                String rank = rank(attribute, sorting.direction(), bound);
                if (rank != null) {
                    all.putIfAbsent(sorting.field(), rank);
                }
                continue;
            }
            String column = requireClientColumn(sorting.field(), "sorting");
            all.putIfAbsent(column, reference(column) + (sorting.direction() == SortDirection.ASC ? " asc" : " desc"));
        }
        orders.forEach((name, term) -> {
            String order = all.containsKey(name) ? null : term.apply(bound);
            if (order != null) {
                all.put(name, order);
            }
        });
        if (key.isEmpty()) {
            columns.forEach((column, type) -> {
                if (Comparable.class.isAssignableFrom(type)) {
                    all.putIfAbsent(column, reference(column) + " asc");
                }
            });
        } else {
            key.forEach(column -> all.putIfAbsent(column, reference(column) + " asc"));
        }
        return all.isEmpty() ? List.of(reference(columns.keySet().iterator().next())) : all.values();
    }

    private String requireClientColumn(String field, String usage) {
        if (!columns.containsKey(field)) {
            throw new QueryRuleException(
                    "Field '" + field + "' is not part of this query and cannot be used for " + usage);
        }
        return field;
    }

    // ------------------------------------------------------------------ external attributes

    private String keyColumn(ExternalValues attribute) {
        if (attribute.keyPath() == null || !columns.containsKey(attribute.keyPath())) {
            throw new IllegalStateException("External attribute '" + attribute.name()
                    + "' needs keyedBy(...) with a declared column, because the query is native");
        }
        return attribute.keyPath();
    }

    private String condition(ExternalValues attribute, Term.Condition condition, Map<String, Object> bound) {
        ExternalValues.Match match = attribute.match(condition.clientField(), condition.operator(), condition.value(),
                values);
        String column = keyColumn(attribute);
        if (match.keys().isEmpty()) {
            return match.except() ? "1 = 1" : "1 = 0";
        }
        String listed = in(attribute, column, match.keys(), bound);
        return match.except() ? "(" + reference(column) + " is null or not (" + listed + "))"
                : "(" + reference(column) + " is not null and " + listed + ")";
    }

    private String rank(ExternalValues attribute, SortDirection direction, Map<String, Object> bound) {
        ExternalValues.Ranking ranking = attribute.ranking(direction);
        String column = keyColumn(attribute);
        if (ranking.isTrivial()) {
            return null;
        }
        StringBuilder rank = new StringBuilder("case");
        ranking.keys().forEach((position, keys) -> rank.append(" when ").append(in(attribute, column, keys, bound))
                .append(" then ").append(position));
        return rank.append(" else ").append(ranking.others()).append(" end asc").toString();
    }

    private String in(ExternalValues attribute, String column, List<Object> keys, Map<String, Object> bound) {
        List<Object> converted = attribute.convert(keys, columns.get(column), values);
        return reference(column) + " in (" + (attribute.inline(converted.get(0))
                ? converted.stream().map(Object::toString).collect(Collectors.joining(", "))
                : placeholder(converted, bound)) + ")";
    }

    // ------------------------------------------------------------------ conditions

    private String condition(Term term, Map<String, Object> bound) {
        if (term instanceof Term.Condition condition) {
            ExternalValues attribute = external.find(condition.field());
            if (attribute != null) {
                return condition(attribute, condition, bound);
            }
            String column = requireClientColumn(condition.field(), "filter");
            try {
                return comparison(reference(column), columns.get(column), condition.operator(), condition.value(),
                        bound);
            } catch (RuntimeException ex) {
                throw ComparisonBuilder.rejected(condition.clientField(), condition.operator(), ex);
            }
        }
        Term.Group group = (Term.Group) term;
        List<String> children = group.children().stream().map(child -> condition(child, bound)).toList();
        return group.operator() == LogicalOperator.NOT
                ? "not (" + children.get(0) + ")"
                : "(" + String.join(group.operator() == LogicalOperator.OR ? " or " : " and ", children) + ")";
    }

    private String comparison(String column, Class<?> type, ComparisonOperator operator, FilterValue value,
                              Map<String, Object> bound) {
        return switch (operator) {
            case IS_NULL -> column + " is null";
            case IS_NOT_NULL -> column + " is not null";
            case EQ -> column + " = " + placeholder(values.convertSingle(value, type), bound);
            case NEQ -> column + " <> " + placeholder(values.convertSingle(value, type), bound);
            case GT -> column + " > " + placeholder(ordered(values.convertSingle(value, type)), bound);
            case GTE -> column + " >= " + placeholder(ordered(values.convertSingle(value, type)), bound);
            case LT -> column + " < " + placeholder(ordered(values.convertSingle(value, type)), bound);
            case LTE -> column + " <= " + placeholder(ordered(values.convertSingle(value, type)), bound);
            case LIKE -> like(column, type, pattern(text(value)), bound);
            case NOT_LIKE -> "not (" + like(column, type, pattern(text(value)), bound) + ")";
            case CONTAINS -> like(column, type, "%" + literal(text(value)) + "%", bound);
            case NOT_CONTAINS -> "not (" + like(column, type, "%" + literal(text(value)) + "%", bound) + ")";
            case STARTS_WITH -> like(column, type, literal(text(value)) + "%", bound);
            case ENDS_WITH -> like(column, type, "%" + literal(text(value)), bound);
            case IN -> column + " in (" + placeholder(values.convertMulti(value, type), bound) + ")";
            case NOT_IN -> column + " not in (" + placeholder(values.convertMulti(value, type), bound) + ")";
            case BETWEEN -> between(column, type, values.requireRange(value), bound);
        };
    }

    private String between(String column, Class<?> type, RangeValue range, Map<String, Object> bound) {
        // RangeValue guarantees at least one bound.
        List<String> bounds = new ArrayList<>(2);
        if (range.lower() != null) {
            bounds.add(column + " >= " + placeholder(ordered(values.convertValue(range.lower(), type)), bound));
        }
        if (range.upper() != null) {
            bounds.add(column + " <= " + placeholder(ordered(values.convertValue(range.upper(), type)), bound));
        }
        return "(" + String.join(" and ", bounds) + ")";
    }

    private static Object ordered(Object value) {
        if (!(value instanceof Comparable<?>)) {
            throw new IllegalArgumentException("Values of type " + value.getClass().getName() + " have no order");
        }
        return value;
    }

    private String like(String column, Class<?> type, String pattern, Map<String, Object> bound) {
        if (type != String.class) {
            throw new IllegalArgumentException("String operator can only be applied to String fields");
        }
        return "lower(" + column + ") like " + placeholder(pattern.toLowerCase(Locale.ROOT), bound)
                + " escape '" + ESCAPE + "'";
    }

    private String placeholder(Object value, Map<String, Object> bound) {
        String name = PARAMETER + generated++;
        bound.put(name, value);
        return ":" + name;
    }

    private String text(FilterValue value) {
        return (String) values.convertSingle(value, String.class);
    }

    private static String literal(String raw) {
        return raw.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    /** The pattern of a client, in which a backslash makes a wildcard literal, with the escape character of here. */
    static String pattern(String raw) {
        StringBuilder pattern = new StringBuilder(raw.length() + 4);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            char next = i + 1 < raw.length() ? raw.charAt(i + 1) : 0;
            if (c == '\\' && (next == '%' || next == '_')) {
                pattern.append(ESCAPE).append(next);
                i++;
            } else if (c == '\\' && next == '\\') {
                pattern.append(c);
                i++;
            } else if (c == ESCAPE) {
                pattern.append(ESCAPE).append(c);
            } else {
                pattern.append(c);
            }
        }
        return pattern.toString();
    }
}
