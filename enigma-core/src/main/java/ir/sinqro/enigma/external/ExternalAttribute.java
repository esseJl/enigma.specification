package ir.sinqro.enigma.external;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * An attribute of entities whose values are not in the database, but for example in a
 * {@link java.util.concurrent.ConcurrentHashMap} or a cache. Clients can filter and sort by its name as if it
 * were a field of the DTO.
 * <pre>{@code
 * // users that have a session; all others are offline
 * ExternalAttribute.flag("online", sessions::keySet)
 *
 * // one of several values; entities that are not in the map have the value UNKNOWN
 * ExternalAttribute.of("health", Health.class, () -> healthByServerId).otherwise(Health.UNKNOWN)
 * }</pre>
 * A service declares its attributes by overriding {@code QueryService#externalAttributes()}, a query
 * lifecycle with {@code FilterContext#external}.
 *
 * <h2>One state per request</h2>
 * The values are copied once per request, before the query runs, and only if the request uses the attribute.
 * The page and the total therefore always refer to the same state. {@link #snapshot()} extends that to
 * whatever has to agree with the query, such as a field of the response or the next page.
 *
 * <h2>Comparisons</h2>
 * All operators work. Unlike a column in SQL, an entity without a value simply differs from every value: it
 * satisfies {@code NEQ}, {@code NOT_IN} and a negated {@code EQ}. {@code GT}, {@code BETWEEN} and the like use
 * the order of the attribute and are not satisfied without a value.
 *
 * <h2>Order</h2>
 * Values are sorted by their natural order, for enums that of the declaration and for flags {@code false}
 * first, or by the one given with {@link #orderedBy} or {@link #priority}. Entities without a value come last
 * in both directions.
 *
 * <h2>Thread safety</h2>
 * Immutable. The supplier is called by the threads of the requests and has to return a collection that may be
 * read while others change it, such as a concurrent one, or a copy.
 *
 * @param <V> type of the values
 */
public class ExternalAttribute<V> {

    private final String name;
    private final Class<V> type;
    private final Supplier<? extends Map<?, ? extends V>> source;
    private final String keyPath;
    private final V defaultValue;
    private final Comparator<? super V> order;

    private ExternalAttribute(String name, Class<V> type, Supplier<? extends Map<?, ? extends V>> source,
                              String keyPath, V defaultValue, Comparator<? super V> order) {
        this.name = requireText(name, "name");
        this.type = Objects.requireNonNull(type, "type must not be null");
        this.source = Objects.requireNonNull(source, "the supplier must not be null");
        this.keyPath = keyPath;
        this.defaultValue = defaultValue;
        this.order = order;
    }

    /**
     * An attribute that is {@code true} for the entities with the given ids and {@code false} for all others.
     *
     * @param name name by which requests refer to it
     * @param ids  called once per request that uses the attribute
     */
    public static ExternalAttribute<Boolean> flag(String name, Supplier<? extends Collection<?>> ids) {
        Objects.requireNonNull(ids, "the supplier must not be null");
        return new ExternalAttribute<>(name, Boolean.class, () -> {
            Map<Object, Boolean> values = new HashMap<>();
            for (Object id : required(ids.get(), name)) {
                values.put(id, Boolean.TRUE);
            }
            return values;
        }, null, Boolean.FALSE, Comparator.naturalOrder());
    }

    /**
     * An attribute with arbitrary values. Meant for few different values, such as states: sorting adds one
     * branch to the query for each of them.
     *
     * @param name   name by which requests refer to it
     * @param type   type of the values; what clients send is converted to it
     * @param values values by id, called once per request that uses the attribute
     */
    public static <V> ExternalAttribute<V> of(String name, Class<V> type,
                                              Supplier<? extends Map<?, ? extends V>> values) {
        return new ExternalAttribute<>(name, type, values, null, null, naturalOrder(type));
    }

    /**
     * The same attribute, looked up by something else than the id of the entity.
     *
     * @param path entity path of the key, such as {@code "serialNumber"} or {@code "owner.id"}; it must not lead
     *             through a to-many association. In a query lifecycle, a selected name or a path that starts with
     *             an alias.
     */
    public ExternalAttribute<V> keyedBy(String path) {
        return new ExternalAttribute<>(name, type, source, requireText(path, "path"), defaultValue, order);
    }

    /** The same attribute with a value for all entities that the supplied map does not contain. */
    public ExternalAttribute<V> otherwise(V value) {
        return new ExternalAttribute<>(name, type, source, keyPath, value, order);
    }

    /** The same attribute with another order of its values, for sorting and for {@code GT}, {@code BETWEEN} etc. */
    public ExternalAttribute<V> orderedBy(Comparator<? super V> order) {
        return new ExternalAttribute<>(name, type, source, keyPath, defaultValue,
                Objects.requireNonNull(order, "order must not be null"));
    }

    /**
     * The same attribute with its values in the given order. Sorting {@code ASC} starts with the first one;
     * values that are not listed follow the last one, as equals.
     */
    @SafeVarargs
    public final ExternalAttribute<V> priority(V... values) {
        List<V> ranking = List.copyOf(Arrays.asList(values));
        return orderedBy(Comparator.comparingInt(value -> {
            int rank = ranking.indexOf(value);
            return rank < 0 ? ranking.size() : rank;
        }));
    }

    /**
     * The attribute with the values it has now. Use it where a query has to agree with something else:
     * <pre>{@code
     * var online = ExternalAttribute.flag("online", sessions::keySet).snapshot();
     * return queryAs(request, UserDto.class, List.of(online))
     *         .map(user -> user.withOnline(online.valueOf(user.id())));
     * }</pre>
     */
    public Snapshot<V> snapshot() {
        Map<Object, V> values = new HashMap<>();
        required(source.get(), name).forEach((key, value) -> {
            if (key != null && value != null) {
                values.put(key, value);
            }
        });
        return new Snapshot<>(this, Collections.unmodifiableMap(values));
    }

    public final String name() {
        return name;
    }

    public final Class<V> type() {
        return type;
    }

    /** Path of the key, or {@code null} for the id of the entity. */
    public final String keyPath() {
        return keyPath;
    }

    /** Value of entities that have none of their own, or {@code null}. */
    public final V defaultValue() {
        return defaultValue;
    }

    /** Order of the values, or {@code null} if they have none. */
    public final Comparator<? super V> order() {
        return order;
    }

    @Override
    public String toString() {
        return "external attribute '" + name + "'";
    }

    /**
     * An attribute whose values do not change any more. Immutable, provided that the values are.
     *
     * @param <V> type of the values
     */
    public static final class Snapshot<V> extends ExternalAttribute<V> {

        private final Map<Object, V> values;

        private Snapshot(ExternalAttribute<V> attribute, Map<Object, V> values) {
            super(attribute.name, attribute.type, () -> values, attribute.keyPath, attribute.defaultValue,
                    attribute.order);
            this.values = values;
        }

        @Override
        public Snapshot<V> snapshot() {
            return this;
        }

        /** The value for a key of the same type as those of the supplied collection. */
        public V valueOf(Object key) {
            return key == null ? defaultValue() : values.getOrDefault(key, defaultValue());
        }

        /** The supplied values by key, without the default. */
        public Map<Object, V> values() {
            return values;
        }
    }

    @SuppressWarnings("unchecked")
    private static <V> Comparator<? super V> naturalOrder(Class<V> type) {
        Objects.requireNonNull(type, "type must not be null");
        return type.isPrimitive() || Comparable.class.isAssignableFrom(type)
                ? (Comparator<? super V>) Comparator.naturalOrder() : null;
    }

    private static <T> T required(T supplied, String name) {
        return Objects.requireNonNull(supplied, () -> "The supplier of external attribute '" + name + "' returned null");
    }

    private static String requireText(String text, String what) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException(what + " must not be blank");
        }
        return text;
    }
}
