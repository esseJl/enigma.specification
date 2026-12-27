package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.engine.QueryFields.Operand;
import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.model.LogicalOperator;
import ir.sinqro.enigma.model.SortDirection;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaQuery;
import org.hibernate.query.criteria.JpaPath;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Adds filters and orders to one criteria query, next to what the application has put there. Not
 * thread-safe: one instance per query.
 */
final class CriteriaAssembler {

    private final JpaCriteriaQuery<?> query;
    private final HibernateCriteriaBuilder cb;
    private final QueryFields fields;
    private final PathResolver paths;
    private final ComparisonBuilder comparisons;
    private final ExternalComparisons externalComparisons;
    private final CollectionSubqueries subqueries;
    private final QuerySettings settings;

    CriteriaAssembler(JpaCriteriaQuery<?> query, HibernateCriteriaBuilder cb, QueryFields fields, PathResolver paths,
                      ComparisonBuilder comparisons, ExternalComparisons externalComparisons,
                      CollectionSubqueries subqueries, QuerySettings settings) {
        this.query = query;
        this.cb = cb;
        this.fields = fields;
        this.paths = paths;
        this.comparisons = comparisons;
        this.externalComparisons = externalComparisons;
        this.subqueries = subqueries;
        this.settings = settings;
    }

    // ------------------------------------------------------------------ restrictions

    void where(Expression<Boolean> condition) {
        Predicate existing = query.getRestriction();
        query.where(existing == null ? condition : cb.and(existing, condition));
    }

    void having(Expression<Boolean> condition) {
        Predicate existing = query.getGroupRestriction();
        query.having(existing == null ? condition : cb.and(existing, condition));
    }

    /**
     * Adds a filter to {@code WHERE}, or to {@code HAVING} where it depends on an aggregate.
     *
     * @param resolver finds the operand of a condition
     */
    void restrict(Term filter, Function<Term.Condition, Operand> resolver) {
        List<Bound> rows = new ArrayList<>();
        List<Bound> groups = new ArrayList<>();
        split(bind(filter, resolver), rows, groups);
        if (!rows.isEmpty()) {
            where(predicate(new Branch(LogicalOperator.AND, rows)));
        }
        if (!groups.isEmpty()) {
            having(predicate(new Branch(LogicalOperator.AND, groups)));
        }
    }

    /** A filter whose conditions know what they apply to. */
    private sealed interface Bound {
    }

    private record Leaf(Term.Condition condition, Operand operand) implements Bound {
    }

    private record Branch(LogicalOperator operator, List<Bound> children) implements Bound {
    }

    private static Bound bind(Term term, Function<Term.Condition, Operand> resolver) {
        if (term instanceof Term.Condition condition) {
            Operand operand = resolver.apply(condition);
            if (source(operand) == QueryModel.Source.WINDOW) {
                throw new QueryRuleException("Field '" + condition.clientField()
                        + "' is calculated by a window function and cannot be used for filter");
            }
            return new Leaf(condition, operand);
        }
        Term.Group group = (Term.Group) term;
        return new Branch(group.operator(), group.children().stream().map(child -> bind(child, resolver)).toList());
    }

    /** Takes conjunctions apart, so that only what depends on an aggregate has to wait for the groups. */
    private static void split(Bound bound, List<Bound> rows, List<Bound> groups) {
        if (bound instanceof Branch branch && branch.operator() == LogicalOperator.AND) {
            branch.children().forEach(child -> split(child, rows, groups));
        } else {
            (dependsOnAggregate(bound) ? groups : rows).add(bound);
        }
    }

    private static QueryModel.Source source(Operand operand) {
        if (operand instanceof Operand.External external) {
            return source(external.key());
        }
        return operand instanceof Operand.Value value ? value.source() : QueryModel.Source.ROW;
    }

    private static boolean dependsOnAggregate(Bound bound) {
        return bound instanceof Leaf leaf
                ? source(leaf.operand()) == QueryModel.Source.GROUP
                : ((Branch) bound).children().stream().anyMatch(CriteriaAssembler::dependsOnAggregate);
    }

    private Predicate predicate(Bound bound) {
        From<?, ?> owner = subqueryOwner(bound);
        if (owner != null) {
            return inSubquery(owner, bound);
        }
        if (bound instanceof Leaf leaf) {
            if (leaf.operand() instanceof Operand.External external) {
                Term.Condition condition = leaf.condition();
                return externalComparisons.compare(condition.clientField(), external.values(),
                        fields.expression(external.key()), external.nullable(), condition.operator(),
                        condition.value(), cb);
            }
            return compare(leaf, () -> fields.expression(leaf.operand()));
        }
        Branch branch = (Branch) bound;
        List<Predicate> predicates = new ArrayList<>(branch.children().size());
        // Siblings that start at the same entity share a sub-query and therefore refer to the same element.
        Map<From<?, ?>, List<Bound>> shared = new IdentityHashMap<>();
        List<From<?, ?>> owners = new ArrayList<>();
        for (Bound child : branch.children()) {
            From<?, ?> childOwner = subqueryOwner(child);
            if (childOwner == null) {
                predicates.add(predicate(child));
            } else {
                shared.computeIfAbsent(childOwner, from -> {
                    owners.add(from);
                    return new ArrayList<>();
                }).add(child);
            }
        }
        for (From<?, ?> each : owners) {
            List<Bound> children = shared.get(each);
            predicates.add(inSubquery(each, children.size() == 1
                    ? children.get(0) : new Branch(branch.operator(), children)));
        }
        return combine(branch.operator(), predicates);
    }

    /**
     * The entity to select with a sub-query, if every condition starts there and any of them goes
     * through a to-many association; {@code null} otherwise.
     */
    private static From<?, ?> subqueryOwner(Bound bound) {
        Set<From<?, ?>> owners = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean[] crosses = new boolean[1];
        return collectOwners(bound, owners, crosses) && crosses[0] && owners.size() == 1
                ? owners.iterator().next() : null;
    }

    private static boolean collectOwners(Bound bound, Set<From<?, ?>> owners, boolean[] crosses) {
        if (bound instanceof Leaf leaf) {
            if (!(leaf.operand() instanceof Operand.Reached reached)) {
                return false;
            }
            owners.add(reached.owner());
            crosses[0] |= reached.crossesCollection();
            return true;
        }
        for (Bound child : ((Branch) bound).children()) {
            if (!collectOwners(child, owners, crosses)) {
                return false;
            }
        }
        return true;
    }

    private Predicate inSubquery(From<?, ?> owner, Bound bound) {
        return subqueries.matching(owner, owner.getJavaType(), query, cb,
                candidate -> onCandidate(bound, candidate, new JoinContext(settings.maxJoins())));
    }

    private Predicate onCandidate(Bound bound, Root<?> candidate, JoinContext joins) {
        if (bound instanceof Leaf leaf) {
            String path = ((Operand.Reached) leaf.operand()).path();
            return compare(leaf, () -> paths.resolve(candidate, path, joins));
        }
        Branch branch = (Branch) bound;
        return combine(branch.operator(),
                branch.children().stream().map(child -> onCandidate(child, candidate, joins)).toList());
    }

    private Predicate compare(Leaf leaf, Supplier<Expression<?>> expression) {
        Term.Condition condition = leaf.condition();
        return comparisons.compare(condition.clientField(), expression, condition.operator(), condition.value(), cb);
    }

    private Predicate combine(LogicalOperator operator, List<Predicate> predicates) {
        if (operator == LogicalOperator.NOT) {
            return cb.not(predicates.get(0));
        }
        if (predicates.size() == 1) {
            return predicates.get(0);
        }
        Predicate[] all = predicates.toArray(new Predicate[0]);
        return operator == LogicalOperator.OR ? cb.or(all) : cb.and(all);
    }

    // ------------------------------------------------------------------ order

    /**
     * The order of the client, then the one of the application, then what makes the order unique.
     *
     * @param singleRow whether the query calculates one row from all others, which leaves nothing to order
     */
    void order(List<RequestPlan.Sorting> sorts, Function<RequestPlan.Sorting, Operand> resolver,
               boolean singleRow) {
        Map<Object, Order> orders = new LinkedHashMap<>();
        for (RequestPlan.Sorting sorting : sorts) {
            addSort(orders, sorting, resolver.apply(sorting));
        }
        for (Order order : query.getOrderList()) {
            orders.putIfAbsent(key(order.getExpression()), order);
        }
        if (!singleRow) {
            for (Expression<?> expression : uniqueKey()) {
                orders.putIfAbsent(key(expression), cb.asc(expression));
            }
        }
        if (!orders.isEmpty()) {
            query.orderBy(new ArrayList<>(orders.values()));
        }
    }

    private void addSort(Map<Object, Order> orders, RequestPlan.Sorting sorting, Operand operand) {
        if (operand instanceof Operand.External external) {
            if (query.isDistinct()) {
                throw new QueryRuleException("Sorting by the external attribute '" + sorting.field()
                        + "' cannot be combined with distinct rows");
            }
            Expression<Integer> rank = externalComparisons.rank(external.values(), fields.expression(external.key()),
                    sorting.direction(), cb);
            if (rank != null) {
                orders.putIfAbsent(List.of("external", external.values().name()), cb.asc(rank));
            }
            return;
        }
        Object key;
        Expression<?> expression;
        if (operand instanceof Operand.Reached reached && reached.crossesCollection()) {
            if (isGrouped() || query.isDistinct()) {
                throw new QueryRuleException("Sorting by the to-many field '" + sorting.field()
                        + "' cannot be combined with groups or distinct rows");
            }
            key = List.of(key(reached.owner()), reached.path());
            expression = orders.containsKey(key) ? null : subqueries.extremeValue(reached.owner(),
                    reached.owner().getJavaType(), query, cb, reached.path(), sorting.direction());
        } else {
            expression = fields.expression(operand);
            key = key(expression);
            if (query.isDistinct() && !isSelected(key)) {
                throw new QueryRuleException("Field '" + sorting.field()
                        + "' is not selected and cannot be used for sorting distinct rows");
            }
        }
        if (!orders.containsKey(key)) {
            orders.put(key, sorting.direction() == SortDirection.ASC ? cb.asc(expression) : cb.desc(expression));
        }
    }

    private boolean isSelected(Object key) {
        return QueryModel.elements(query).stream().anyMatch(element ->
                element.selection() instanceof Expression<?> expression && key(expression).equals(key));
    }

    /** Some databases reject a column that occurs twice in {@code ORDER BY}. */
    private static Object key(Expression<?> expression) {
        return expression instanceof JpaPath<?> path ? path.getNavigablePath() : new Identity(expression);
    }

    private record Identity(Object object) {
        @Override
        public boolean equals(Object o) {
            return o instanceof Identity other && other.object == object;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(object);
        }
    }

    boolean isGrouped() {
        return !query.getGroupList().isEmpty();
    }

    /** Expressions that together differ for any two rows, as far as that can be known. */
    private List<Expression<?>> uniqueKey() {
        List<Expression<?>> key = new ArrayList<>();
        if (isGrouped()) {
            query.getGroupList().forEach(expression -> addIdentity(key, expression));
        } else if (query.isDistinct()) {
            addSelection(key);
        } else {
            boolean known = true;
            for (From<?, ?> root : query.getRootList()) {
                known &= addRowIdentity(key, root);
            }
            if (!known) { // a derived table: what is selected has to do
                addSelection(key);
            }
        }
        return key;
    }

    private void addSelection(List<Expression<?>> key) {
        for (QueryModel.Element element : QueryModel.elements(query)) {
            if (element.selection() instanceof Expression<?> expression) {
                addIdentity(key, expression);
            }
        }
    }

    /**
     * Adds the id of a root and of every join that may repeat its rows.
     *
     * @return whether that identifies the rows
     */
    private boolean addRowIdentity(List<Expression<?>> key, From<?, ?> from) {
        boolean toOne = from instanceof Join<?, ?> join && join.getAttribute() != null
                && !join.getAttribute().isCollection();
        boolean known = toOne || addIdentity(key, from);
        for (From<?, ?> join : QueryModel.joins(from)) {
            known &= addRowIdentity(key, join);
        }
        return known;
    }

    /** Adds what identifies the value of an expression, unless it cannot be compared. */
    private boolean addIdentity(List<Expression<?>> key, Expression<?> expression) {
        if (!(expression instanceof From<?, ?> from)) {
            key.add(expression);
            return true;
        }
        Class<?> type = from.getJavaType();
        List<String> ids = type == null ? List.of() : paths.idAttributes(type);
        if (!ids.isEmpty()) {
            ids.forEach(id -> key.add(from.get(id)));
            return true;
        }
        if (type != null && Comparable.class.isAssignableFrom(Types.wrap(type))) { // elements that are simple values
            key.add(from);
            return true;
        }
        return false;
    }
}
