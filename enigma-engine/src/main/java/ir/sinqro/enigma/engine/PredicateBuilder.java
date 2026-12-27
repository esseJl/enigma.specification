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

/** Translates filter trees to criteria predicates. Immutable and thread-safe. */
final class PredicateBuilder {

    private final MetadataRegistry registry;
    private final PathResolver paths;
    private final ComparisonBuilder comparisons;
    private final QuerySettings settings;

    PredicateBuilder(MetadataRegistry registry, PathResolver paths, ComparisonBuilder comparisons,
                     QuerySettings settings) {
        this.registry = registry;
        this.paths = paths;
        this.comparisons = comparisons;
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
            return comparisons.compare(predicate.field(), () -> paths.resolve(root, entityPath, joins),
                    predicate.operator(), predicate.value(), cb);
        }
    }
}
