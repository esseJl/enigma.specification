package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.metadata.MetadataRegistry;
import ir.sinqro.enigma.metadata.TypeMetadata;
import ir.sinqro.enigma.model.FieldMeta;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Selection;
import jakarta.persistence.metamodel.Attribute;
import org.hibernate.query.criteria.JpaPath;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** What names and paths stand for in one criteria query. Not thread-safe: one instance per query. */
final class QueryFields {

    /** What a condition or an order applies to. */
    sealed interface Operand {

        /** An expression of the query. */
        record Value(Expression<?> expression, QueryModel.Source source) implements Operand {
        }

        /** An attribute that is reached from a root or join. */
        record Reached(From<?, ?> owner, String path, boolean crossesCollection) implements Operand {
        }

        /**
         * An attribute that is not in the database.
         *
         * @param nullable whether the key may be missing
         */
        record External(ExternalValues values, Operand key, boolean nullable) implements Operand {
        }
    }

    private final PathResolver paths;
    private final MetadataRegistry registry;
    private final ExternalAttributes external;
    private final int maxJoins;

    private final Map<String, From<?, ?>> aliases = new HashMap<>();
    private final Map<String, Operand.Value> names = new HashMap<>();
    /** Selected attributes by their path from the base. */
    private final Map<String, Operand.Value> selected = new HashMap<>();
    private final Map<From<?, ?>, JoinContext> joins = new IdentityHashMap<>();
    private From<?, ?> base;

    QueryFields(PathResolver paths, MetadataRegistry registry, ExternalAttributes external, int maxJoins) {
        this.paths = paths;
        this.registry = registry;
        this.external = external;
        this.maxJoins = maxJoins;
    }

    // ------------------------------------------------------------------ definitions

    /** Only the first call has an effect. */
    void base(From<?, ?> from) {
        if (base == null) {
            base = from;
        }
    }

    From<?, ?> requireBase() {
        if (base == null) {
            throw new IllegalStateException("The query has no root yet; call from(...) first");
        }
        return base;
    }

    void alias(String alias, From<?, ?> from) {
        if (alias == null || alias.isBlank() || alias.indexOf('.') >= 0) {
            throw new IllegalArgumentException("Not an alias: '" + alias + "'");
        }
        if (aliases.putIfAbsent(alias, from) != null) {
            throw new IllegalArgumentException("Alias '" + alias + "' is already in use");
        }
    }

    From<?, ?> aliased(String alias) {
        From<?, ?> from = aliases.get(alias);
        if (from == null) {
            throw new IllegalArgumentException("Unknown alias '" + alias + "'");
        }
        return from;
    }

    void name(String name, Expression<?> expression, QueryModel.Source source) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (names.putIfAbsent(name, new Operand.Value(expression, source)) != null) {
            throw new IllegalArgumentException("Name '" + name + "' is already in use");
        }
    }

    boolean hasAggregate() {
        return names.values().stream().anyMatch(value -> value.source() == QueryModel.Source.GROUP);
    }

    /** Lets the client use the attributes it gets to see anyway. */
    void selected(List<Selection<?>> selections) {
        for (Selection<?> selection : selections) {
            if (selection instanceof Expression<?> expression) {
                String path = pathFromBase(expression);
                if (path != null) {
                    selected.putIfAbsent(path, new Operand.Value(expression, QueryModel.Source.ROW));
                }
            }
        }
    }

    // ------------------------------------------------------------------ paths

    /** Follows a path that is not checked, joining what is missing. */
    Path<?> path(String path) {
        return (Path<?>) expression(reach(path));
    }

    /**
     * Joins the last segment of a path. The joins before it are {@code LEFT} joins and are shared with
     * other paths.
     */
    Join<?, ?> join(String path, JoinType type) {
        Operand operand = reach(path);
        if (!(operand instanceof Operand.Reached reached)) {
            throw new IllegalArgumentException("'" + path + "' is an alias and names nothing to join");
        }
        int lastDot = reached.path().lastIndexOf('.');
        From<?, ?> owner = lastDot < 0 ? reached.owner()
                : joinsOf(reached.owner()).resolveFrom(reached.owner(), reached.path().substring(0, lastDot),
                        JoinType.LEFT);
        return owner.join(reached.path().substring(lastDot + 1), type);
    }

    Expression<?> expression(Operand operand) {
        if (operand instanceof Operand.Value value) {
            return value.expression();
        }
        if (operand instanceof Operand.External values) {
            throw new IllegalStateException("External attribute '" + values.values().name() + "' has no expression");
        }
        Operand.Reached reached = (Operand.Reached) operand;
        return paths.resolve(reached.owner(), reached.path(), joinsOf(reached.owner()));
    }

    private JoinContext joinsOf(From<?, ?> owner) {
        return joins.computeIfAbsent(owner, from -> new JoinContext(maxJoins, true));
    }

    private Operand reach(String path) {
        int dot = path.indexOf('.');
        From<?, ?> aliased = aliases.get(dot < 0 ? path : path.substring(0, dot));
        if (aliased == null) {
            return reach(requireBase(), path);
        }
        return dot < 0 ? new Operand.Value(aliased, QueryModel.Source.ROW) : reach(aliased, path.substring(dot + 1));
    }

    private Operand reach(From<?, ?> owner, String path) {
        Class<?> type = owner.getJavaType();
        return new Operand.Reached(owner, path, type != null && paths.crossesCollection(type, path));
    }

    /**
     * Path of an expression from the base through to-one associations, or {@code null}. Attributes of
     * joined collections have none: a filter on such a path would select entities, not rows.
     */
    private String pathFromBase(Expression<?> expression) {
        if (!(expression instanceof JpaPath<?> path)) {
            return null;
        }
        StringBuilder result = new StringBuilder();
        for (JpaPath<?> current = path; current != base; current = current.getLhs()) {
            String segment = current instanceof Join<?, ?> join && join.getAttribute() != null
                    && join.getAttribute().isCollection() ? null : attributeName(current);
            if (segment == null) {
                return null;
            }
            result.insert(0, result.isEmpty() ? segment : segment + ".");
        }
        return result.isEmpty() ? null : result.toString();
    }

    /** Name of the attribute at the end of a path; {@code null} for roots and joins of entities. */
    private static String attributeName(JpaPath<?> path) {
        if (path instanceof Join<?, ?> join) {
            Attribute<?, ?> attribute = join.getAttribute();
            return attribute == null ? null : attribute.getName();
        }
        return path == null || path instanceof From<?, ?> ? null : path.getNavigablePath().getLocalName();
    }

    // ------------------------------------------------------------------ fields of requests

    /** {@code null} if the field is no external attribute. */
    private Operand.External external(String field) {
        ExternalValues values = external.find(field);
        if (values == null) {
            return null;
        }
        if (values.keyPath() == null) {
            return new Operand.External(values,
                    reach(requireBase(), paths.keyPath(values, requireBase().getJavaType())), false);
        }
        Operand.Value named = names.get(values.keyPath());
        Operand key = named != null ? named : reach(values.keyPath());
        PathResolver.requireSingle(values, key instanceof Operand.Reached reached && reached.crossesCollection());
        return new Operand.External(values, key, true);
    }

    /** A field chosen by the application: a name, or any path. */
    Operand trusted(String field) {
        Operand.External values = external(field);
        if (values != null) {
            return values;
        }
        Operand named = names.get(field);
        return named != null ? named : reach(field);
    }

    /**
     * A field chosen by the client.
     *
     * @param usage what the field is needed for, for the error message
     * @throws QueryRuleException if the client may not use it
     */
    Operand checked(String field, RequestPlan plan, String usage) {
        Operand.External values = external(field);
        if (values != null) {
            return values;
        }
        String declared = declaredPath(field, plan.allowedTypes(), usage);
        Operand.Value named = names.get(field);
        if (named != null) {
            requireEnabled(named.expression(), usage);
            return named;
        }
        if (declared != null) {
            return reach(requireBase(), declared);
        }
        if (plan.allowed().contains(field)) {
            return reach(field);
        }
        Operand.Value visible = selected.get(field);
        if (visible != null) {
            requireEnabled(visible.expression(), usage);
            return visible;
        }
        throw new QueryRuleException("Field '" + field + "' is not part of this query and cannot be used for " + usage);
    }

    private String declaredPath(String field, List<Class<?>> types, String usage) {
        for (Class<?> type : types) {
            TypeMetadata<?> metadata = registry.require(type);
            Class<?> root = requireBase().getJavaType(); // null for some derived roots
            if (root == null || !metadata.entityType().isAssignableFrom(root)) {
                throw new IllegalStateException(type.getSimpleName() + " describes "
                        + metadata.entityType().getSimpleName() + ", but the first root of the query is "
                        + (root == null ? "not an entity" : root.getSimpleName()));
            }
            if (metadata.fields().containsKey(field)) {
                return registry.requireAllowed(field, type, usage).entityPath();
            }
        }
        return null;
    }

    /**
     * Respects {@code @DisableSpecificationQuery} on every attribute that leads to the expression, from
     * whichever root or join it starts.
     */
    private void requireEnabled(Expression<?> expression, String usage) {
        String path = null;
        JpaPath<?> current = expression instanceof JpaPath<?> start ? start : null;
        while (current != null) {
            if (path != null) {
                requireEnabled(current.getJavaType(), path, usage);
            }
            String name = attributeName(current);
            if (name == null) {
                return;
            }
            path = path == null ? name : name + "." + path;
            current = current.getLhs();
        }
    }

    private void requireEnabled(Class<?> type, String path, String usage) {
        if (type != null && registry.contains(type)) {
            FieldMeta field = registry.require(type).fields().get(path);
            if (field != null && field.disabled()) {
                registry.requireAllowed(path, type, usage);
            }
        }
    }
}
