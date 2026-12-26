package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.metadata.MetadataRegistry;
import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterGroup;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.FilterPredicate;
import ir.sinqro.enigma.model.FilterValue;
import ir.sinqro.enigma.model.LogicalOperator;
import ir.sinqro.enigma.model.RangeValue;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Translates filter trees to criteria predicates. Immutable and thread-safe. */
final class PredicateBuilder {

    private static final char ESCAPE = '\\';

    private final MetadataRegistry registry;
    private final PathResolver paths;
    private final ValueConverter values;
    private final QuerySettings settings;

    PredicateBuilder(MetadataRegistry registry, PathResolver paths, ValueConverter values, QuerySettings settings) {
        this.registry = registry;
        this.paths = paths;
        this.values = values;
        this.settings = settings;
    }

    /**
     * @param target class whose declared fields the filter may use, or {@code null} for a trusted
     *               filter written against entity paths
     */
    Predicate build(FilterNode filter, Class<?> target, From<?, ?> root, CriteriaBuilder cb, JoinContext joins) {
        return new Run(target, root, cb, joins).node(filter, 0);
    }

    /** Whether evaluating the filter joins a to-many association. Also enforces the size limits. */
    boolean crossesCollection(FilterNode filter, Class<?> target, Class<?> entityClass) {
        return crossesCollection(filter, target, entityClass, 0, new int[]{settings.maxFilterNodes()});
    }

    private boolean crossesCollection(FilterNode node, Class<?> target, Class<?> entityClass, int depth, int[] budget) {
        checkLimits(depth, budget);
        if (node instanceof FilterPredicate predicate) {
            return paths.crossesCollection(entityClass, entityPath(predicate.field(), target));
        }
        boolean crosses = false;
        for (FilterNode child : ((FilterGroup) node).children()) {
            crosses |= crossesCollection(child, target, entityClass, depth + 1, budget);
        }
        return crosses;
    }

    private void checkLimits(int depth, int[] budget) {
        if (depth >= settings.maxFilterDepth()) {
            throw new QueryRuleException(
                    "Filter tree exceeds maximum allowed depth of " + settings.maxFilterDepth());
        }
        if (--budget[0] < 0) {
            throw new QueryRuleException(
                    "Filter tree exceeds maximum allowed number of nodes of " + settings.maxFilterNodes());
        }
    }

    private String entityPath(String field, Class<?> target) {
        return target == null ? field : registry.requireAllowed(field, target, "filter").entityPath();
    }

    /** State of one translation; confined to the calling thread. */
    private final class Run {
        private final Class<?> target;
        private final From<?, ?> root;
        private final CriteriaBuilder cb;
        private final JoinContext joins;
        private final int[] budget = {settings.maxFilterNodes()};

        Run(Class<?> target, From<?, ?> root, CriteriaBuilder cb, JoinContext joins) {
            this.target = target;
            this.root = root;
            this.cb = cb;
            this.joins = joins;
        }

        Predicate node(FilterNode node, int depth) {
            checkLimits(depth, budget);
            return node instanceof FilterGroup group ? group(group, depth + 1) : comparison((FilterPredicate) node);
        }

        private Predicate group(FilterGroup group, int depth) {
            List<Predicate> children = new ArrayList<>(group.children().size());
            for (FilterNode child : group.children()) {
                children.add(node(child, depth));
            }
            if (group.operator() == LogicalOperator.NOT) {
                return cb.not(children.get(0));
            }
            if (children.size() == 1) {
                return children.get(0);
            }
            Predicate[] all = children.toArray(new Predicate[0]);
            return group.operator() == LogicalOperator.OR ? cb.or(all) : cb.and(all);
        }

        private Predicate comparison(FilterPredicate predicate) {
            String entityPath = entityPath(predicate.field(), target);
            try {
                return compare(paths.resolve(root, entityPath, joins), predicate.operator(), predicate.value());
            } catch (QueryRuleException ex) {
                throw ex;
            } catch (RuntimeException ex) {
                throw new QueryRuleException("Invalid filter for field: '" + predicate.field() + "' with operator "
                        + predicate.operator() + " - " + ex.getMessage(), ex);
            }
        }

        private Predicate compare(Path<?> path, ComparisonOperator operator, FilterValue value) {
            Class<?> type = path.getJavaType();
            return switch (operator) {
                case IS_NULL -> cb.isNull(path);
                case IS_NOT_NULL -> cb.isNotNull(path);
                case EQ -> cb.equal(path, values.convertSingle(value, type));
                case NEQ -> cb.notEqual(path, values.convertSingle(value, type));
                case GT, GTE, LT, LTE -> ordered(path, values.convertSingle(value, type), operator);
                case LIKE -> like(path, userPattern(text(value)));
                case NOT_LIKE -> cb.not(like(path, userPattern(text(value))));
                case CONTAINS -> like(path, "%" + literal(text(value)) + "%");
                case NOT_CONTAINS -> cb.not(like(path, "%" + literal(text(value)) + "%"));
                case STARTS_WITH -> like(path, literal(text(value)) + "%");
                case ENDS_WITH -> like(path, "%" + literal(text(value)));
                case IN -> path.in(values.convertMulti(value, type));
                case NOT_IN -> cb.not(path.in(values.convertMulti(value, type)));
                case BETWEEN -> between(path, values.requireRange(value), type);
            };
        }

        private Predicate between(Path<?> path, RangeValue range, Class<?> type) {
            // RangeValue guarantees at least one bound.
            if (range.lower() == null) {
                return ordered(path, values.convertValue(range.upper(), type), ComparisonOperator.LTE);
            }
            if (range.upper() == null) {
                return ordered(path, values.convertValue(range.lower(), type), ComparisonOperator.GTE);
            }
            return cb.and(ordered(path, values.convertValue(range.lower(), type), ComparisonOperator.GTE),
                    ordered(path, values.convertValue(range.upper(), type), ComparisonOperator.LTE));
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private Predicate ordered(Path<?> path, Object value, ComparisonOperator operator) {
            if (!(value instanceof Comparable comparable)) {
                throw new IllegalArgumentException("Values of type " + value.getClass().getName() + " have no order");
            }
            Expression<Comparable> expression = (Expression<Comparable>) path;
            return switch (operator) {
                case GT -> cb.greaterThan(expression, comparable);
                case GTE -> cb.greaterThanOrEqualTo(expression, comparable);
                case LT -> cb.lessThan(expression, comparable);
                default -> cb.lessThanOrEqualTo(expression, comparable);
            };
        }

        private Predicate like(Path<?> path, String pattern) {
            if (path.getJavaType() != String.class) {
                throw new IllegalArgumentException("String operator can only be applied to String fields");
            }
            @SuppressWarnings("unchecked")
            Expression<String> text = (Expression<String>) path;
            return cb.like(cb.lower(text), pattern.toLowerCase(Locale.ROOT), ESCAPE);
        }

        private String text(FilterValue value) {
            return (String) values.convertSingle(value, String.class);
        }
    }

    private static String literal(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * {@code %} and {@code _} are wildcards and a backslash makes them literal. Any other backslash
     * is doubled, because databases reject an escape character in front of ordinary characters.
     */
    static String userPattern(String raw) {
        StringBuilder pattern = new StringBuilder(raw.length() + 4);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            pattern.append(c);
            if (c == ESCAPE) {
                char next = i + 1 < raw.length() ? raw.charAt(i + 1) : 0;
                if (next == '%' || next == '_' || next == ESCAPE) {
                    pattern.append(next);
                    i++;
                } else {
                    pattern.append(ESCAPE);
                }
            }
        }
        return pattern.toString();
    }
}
