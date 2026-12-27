package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.metadata.MetadataRegistry;
import ir.sinqro.enigma.model.FilterGroup;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.FilterPredicate;
import ir.sinqro.enigma.model.LogicalOperator;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Predicate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Translates filter trees to criteria predicates. Immutable and thread-safe. */
final class PredicateBuilder {

    private final MetadataRegistry registry;
    private final PathResolver paths;
    private final ComparisonBuilder comparisons;
    private final ExternalComparisons externalComparisons;
    private final QuerySettings settings;

    PredicateBuilder(MetadataRegistry registry, PathResolver paths, ComparisonBuilder comparisons,
                     ExternalComparisons externalComparisons, QuerySettings settings) {
        this.registry = registry;
        this.paths = paths;
        this.comparisons = comparisons;
        this.externalComparisons = externalComparisons;
        this.settings = settings;
    }

    /**
     * @param target class whose declared fields the filter may use, or {@code null} for a trusted
     *               filter written against entity paths
     * @param external the external attributes that the filter uses, by name
     */
    Predicate build(FilterNode filter, Class<?> target, Map<String, ExternalValues> external, From<?, ?> root,
                    CriteriaBuilder cb, JoinContext joins) {
        return new Run(target, external, root, cb, joins).node(filter, 0);
    }

    /** Whether evaluating the filter joins a to-many association. Also enforces the size limits. */
    boolean crossesCollection(FilterNode filter, Class<?> target, ExternalAttributes external, Class<?> entityClass) {
        return crossesCollection(filter, target, external, entityClass, 0, new int[]{settings.maxFilterNodes()});
    }

    private boolean crossesCollection(FilterNode node, Class<?> target, ExternalAttributes external,
                                      Class<?> entityClass, int depth, int[] budget) {
        checkLimits(depth, budget);
        if (node instanceof FilterPredicate predicate) {
            if (external.find(predicate.field()) != null) {
                return false;
            }
            return paths.crossesCollection(entityClass, entityPath(predicate.field(), target));
        }
        boolean crosses = false;
        for (FilterNode child : ((FilterGroup) node).children()) {
            crosses |= crossesCollection(child, target, external, entityClass, depth + 1, budget);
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
        private final Map<String, ExternalValues> external;
        private final From<?, ?> root;
        private final CriteriaBuilder cb;
        private final JoinContext joins;
        private final int[] budget = {settings.maxFilterNodes()};

        Run(Class<?> target, Map<String, ExternalValues> external, From<?, ?> root, CriteriaBuilder cb,
            JoinContext joins) {
            this.target = target;
            this.external = external;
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
            ExternalValues values = external.get(predicate.field());
            if (values != null) {
                String key = paths.keyPath(values, root.getJavaType());
                return externalComparisons.compare(predicate.field(), values, paths.resolve(root, key, joins),
                        values.keyPath() != null, predicate.operator(), predicate.value(), cb);
            }
            String entityPath = entityPath(predicate.field(), target);
            return comparisons.compare(predicate.field(), () -> paths.resolve(root, entityPath, joins),
                    predicate.operator(), predicate.value(), cb);
        }
    }
}
