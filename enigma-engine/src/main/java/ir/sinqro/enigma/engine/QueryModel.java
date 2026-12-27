package ir.sinqro.enigma.engine;

import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Selection;
import org.hibernate.query.sqm.DiscriminatorSqmPath;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaQuery;
import org.hibernate.query.criteria.JpaExpression;
import org.hibernate.query.criteria.JpaRoot;
import org.hibernate.query.criteria.JpaSelection;
import org.hibernate.query.sqm.NodeBuilder;
import org.hibernate.query.sqm.SqmQuerySource;
import org.hibernate.query.sqm.spi.BaseSemanticQueryWalker;
import org.hibernate.query.sqm.tree.SqmCopyContext;
import org.hibernate.query.sqm.tree.SqmQuery;
import org.hibernate.query.sqm.tree.cte.SqmCteStatement;
import org.hibernate.query.sqm.tree.domain.NonAggregatedCompositeSimplePath;
import org.hibernate.query.sqm.tree.domain.SqmAnyValuedSimplePath;
import org.hibernate.query.sqm.tree.domain.SqmBasicValuedSimplePath;
import org.hibernate.query.sqm.tree.domain.SqmEmbeddedValuedSimplePath;
import org.hibernate.query.sqm.tree.domain.SqmEntityValuedSimplePath;
import org.hibernate.query.sqm.tree.domain.SqmIndexedCollectionAccessPath;
import org.hibernate.query.sqm.tree.domain.SqmPath;
import org.hibernate.query.sqm.tree.domain.SqmPluralValuedSimplePath;
import org.hibernate.query.sqm.tree.domain.SqmTreatedPath;
import org.hibernate.query.sqm.tree.expression.SqmAggregateFunction;
import org.hibernate.query.sqm.tree.expression.SqmAliasedNodeRef;
import org.hibernate.query.sqm.tree.expression.SqmExpression;
import org.hibernate.query.sqm.tree.expression.SqmFunction;
import org.hibernate.query.sqm.tree.expression.SqmOver;
import org.hibernate.query.sqm.tree.expression.SqmWindowFunction;
import org.hibernate.query.sqm.tree.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.from.SqmFrom;
import org.hibernate.query.sqm.tree.from.SqmJoin;
import org.hibernate.query.sqm.tree.from.SqmRoot;
import org.hibernate.query.sqm.tree.select.AbstractSqmSelectQuery;
import org.hibernate.query.sqm.tree.select.SqmDynamicInstantiation;
import org.hibernate.query.sqm.tree.select.SqmJpaCompoundSelection;
import org.hibernate.query.sqm.tree.select.SqmOrderByClause;
import org.hibernate.query.sqm.tree.select.SqmQueryGroup;
import org.hibernate.query.sqm.tree.select.SqmQueryPart;
import org.hibernate.query.sqm.tree.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.select.SqmSelectClause;
import org.hibernate.query.sqm.tree.select.SqmSelectStatement;
import org.hibernate.query.sqm.tree.select.SqmSelectableNode;
import org.hibernate.query.sqm.tree.select.SqmSelection;
import org.hibernate.query.sqm.tree.select.SqmSortSpecification;
import org.hibernate.query.sqm.tree.select.SqmSubQuery;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * What Hibernate's criteria interfaces do not tell about a query. The objects behind them are nodes of
 * Hibernate's semantic query model (SQM), into which HQL is translated as well. This class is the only one
 * that knows the model. It has no state.
 */
final class QueryModel {

    /** What an expression is calculated from, which decides where a condition on it belongs. */
    enum Source {
        /** One row: {@code WHERE}. */
        ROW,
        /** All rows of a group: {@code HAVING}. */
        GROUP,
        /** A window over the finished groups. No clause of the same query can restrict it. */
        WINDOW
    }

    private QueryModel() {
    }

    // ------------------------------------------------------------------ selection

    /** One element of a {@code select} clause. */
    record Element(Selection<?> selection, String alias) {
    }

    /** The elements of the first or only {@code select} clause, one per element of the resulting tuple. */
    static List<Element> elements(JpaCriteriaQuery<?> query) {
        List<Element> elements = new ArrayList<>();
        for (SqmSelection<?> selection : selections(part(query))) {
            if (selection.getSelectableNode() instanceof SqmJpaCompoundSelection<?> compound) { // tuple(...)
                compound.getSelectionItems().forEach(item -> elements.add(new Element(item, item.getAlias())));
            } else {
                elements.add(new Element(selection.getSelectableNode(), selection.getAlias()));
            }
        }
        return elements;
    }

    /**
     * Replaces the selection. {@code select(tuple(...))} rejects an expression that is selected twice,
     * because HQL uses the same object for both and gives it the alias of the last one.
     */
    static void select(JpaCriteriaQuery<Tuple> query, List<Selection<?>> selections) {
        NodeBuilder nodes = part(query).nodeBuilder();
        List<SqmSelectableNode<?>> elements = new ArrayList<>();
        selections.forEach(selection -> elements.add((SqmSelectableNode<?>) selection));
        query.select(new SqmJpaCompoundSelection<>(elements,
                nodes.getTypeConfiguration().getJavaTypeRegistry().resolveDescriptor(Tuple.class), nodes));
    }

    private static List<SqmSelection<?>> selections(SqmQueryPart<?> part) {
        return part.getFirstQuerySpec().getSelectClause().getSelections();
    }

    private static SqmQueryPart<?> part(JpaCriteriaQuery<?> query) {
        return (SqmQueryPart<?>) query.getQueryPart();
    }

    static Source source(Selection<?> selection) {
        SourceFinder finder = new SourceFinder();
        ((SqmSelectableNode<?>) selection).accept(finder);
        return finder.window ? Source.WINDOW : finder.aggregate ? Source.GROUP : Source.ROW;
    }

    private static final class SourceFinder extends BaseSemanticQueryWalker {
        private boolean aggregate;
        private boolean window;

        @Override
        public Object visitFunction(SqmFunction<?> function) {
            aggregate |= function instanceof SqmAggregateFunction<?>;
            window |= function instanceof SqmWindowFunction<?>;
            return super.visitFunction(function);
        }

        @Override
        public Object visitOver(SqmOver<?> over) {
            window = true;
            return over;
        }

        /** A sub-query aggregates its own rows. */
        @Override
        public Object visitSubQueryExpression(SqmSubQuery<?> expression) {
            return expression;
        }
    }

    // ------------------------------------------------------------------ roots and joins

    /**
     * All joins that start at {@code from}. {@link From#getJoins()} leaves out those that do not follow
     * an association, such as joins of an entity. Fetch joins are not included.
     */
    static List<From<?, ?>> joins(From<?, ?> from) {
        List<From<?, ?>> joins = new ArrayList<>();
        for (SqmJoin<?, ?> join : ((SqmFrom<?, ?>) from).getSqmJoins()) {
            if (!(join instanceof SqmAttributeJoin<?, ?> attributeJoin) || !attributeJoin.isFetched()) {
                joins.add(join);
            }
        }
        return joins;
    }

    /** The roots and joins that HQL gives an alias, in the order of the statement. */
    static Map<String, From<?, ?>> aliases(JpaCriteriaQuery<?> query) {
        Map<String, From<?, ?>> aliases = new LinkedHashMap<>();
        query.getRootList().forEach(root -> collectAliases((SqmFrom<?, ?>) root, aliases));
        return aliases;
    }

    private static void collectAliases(SqmFrom<?, ?> from, Map<String, From<?, ?>> aliases) {
        if (from.getExplicitAlias() != null) {
            aliases.put(from.getExplicitAlias(), from);
        }
        from.getSqmJoins().forEach(join -> collectAliases(join, aliases));
    }

    /** Whether a collection is loaded together with its owner, which repeats the row of the owner. */
    static boolean fetchesCollection(JpaCriteriaQuery<?> query) {
        return part(query) instanceof SqmQuerySpec<?> spec && spec.containsCollectionFetches();
    }

    // ------------------------------------------------------------------ number of rows

    /**
     * A query that counts the rows of another one. The count query of Hibernate leaves out what is selected
     * and ordered by, and with it the inner joins that only follow from there: {@code select p.customer.name
     * from Purchase p} has no row for a purchase without a customer. Such expressions are kept here.
     */
    static JpaCriteriaQuery<Long> countQuery(JpaCriteriaQuery<Tuple> query, HibernateCriteriaBuilder cb) {
        if (query.isDistinct() || !followsImplicitJoin((SqmQuerySpec<?>) part(query))) {
            return query.createCountQuery();
        }
        SqmSelectStatement<Tuple> copy =
                ((SqmSelectStatement<Tuple>) query).copy(SqmCopyContext.noParamCopyContext());
        SqmQuerySpec<Tuple> spec = copy.getQuerySpec();
        spec.getRootList().forEach(SqmRoot::removeLeftFetchJoins);
        SqmSelectClause clause = new SqmSelectClause(false, copy.nodeBuilder());
        clause.add((SqmExpression<?>) cb.literal(1), "c0");
        for (SqmExpression<?> expression : selectedExpressions(spec)) {
            if (expression instanceof SqmEntityValuedSimplePath<?>) { // a derived table only reads the foreign key
                Predicate exists = cb.isNotNull(expression);
                copy.where(copy.getRestriction() == null ? exists : cb.and(copy.getRestriction(), exists));
            } else if (followsImplicitJoin(expression)) {
                clause.add(expression, "c" + clause.getSelections().size());
            }
        }
        for (SqmSortSpecification sort : spec.getSortSpecifications()) {
            if (followsImplicitJoin(sort.getSortExpression())) {
                clause.add(sort.getSortExpression(), "c" + clause.getSelections().size());
            }
        }
        spec.setSelectClause(clause);
        spec.setOrderByClause(null);
        SqmSelectStatement<Long> count = new SqmSelectStatement<>(new SqmQuerySpec<>(copy.nodeBuilder()), Long.class,
                commonTables(copy), SqmQuerySource.CRITERIA, copy.nodeBuilder());
        empty(copy);
        SqmSubQuery<Tuple> rows = new SqmSubQuery<>(count, copy.nodeBuilder());
        rows.setQueryPart(spec);
        count.from(rows);
        count.select(cb.count());
        return count;
    }

    private static boolean followsImplicitJoin(SqmQuerySpec<?> spec) {
        return selectedExpressions(spec).stream().anyMatch(QueryModel::followsImplicitJoin)
                || spec.getSortSpecifications().stream().anyMatch(sort -> followsImplicitJoin(sort.getSortExpression()));
    }

    /** Whether an expression follows an association that the query does not join. */
    private static boolean followsImplicitJoin(SqmExpression<?> expression) {
        ImplicitJoinFinder finder = new ImplicitJoinFinder();
        expression.accept(finder);
        return finder.found;
    }

    /** What is selected, including the arguments of constructors. */
    private static List<SqmExpression<?>> selectedExpressions(SqmQuerySpec<?> spec) {
        List<SqmExpression<?>> expressions = new ArrayList<>();
        spec.getSelectClause().getSelections()
                .forEach(selection -> collectExpressions(selection.getSelectableNode(), expressions));
        return expressions;
    }

    private static void collectExpressions(JpaSelection<?> selection, List<SqmExpression<?>> expressions) {
        if (selection.isCompoundSelection() || selection instanceof SqmDynamicInstantiation<?>) {
            selection.getSelectionItems().forEach(item -> collectExpressions(item, expressions));
        } else if (selection instanceof SqmExpression<?> expression) {
            expressions.add(expression);
        }
    }

    private static final class ImplicitJoinFinder extends BaseSemanticQueryWalker {
        private boolean found;

        private Object check(SqmPath<?> path) {
            for (SqmPath<?> current = path; current != null; current = current.getLhs()) {
                found |= current instanceof SqmEntityValuedSimplePath<?>;
            }
            return path;
        }

        @Override
        public Object visitBasicValuedPath(SqmBasicValuedSimplePath<?> path) {
            return check(path);
        }

        @Override
        public Object visitEmbeddableValuedPath(SqmEmbeddedValuedSimplePath<?> path) {
            return check(path);
        }

        @Override
        public Object visitAnyValuedValuedPath(SqmAnyValuedSimplePath<?> path) {
            return check(path);
        }

        @Override
        public Object visitNonAggregatedCompositeValuedPath(NonAggregatedCompositeSimplePath<?> path) {
            return check(path);
        }

        @Override
        public Object visitEntityValuedPath(SqmEntityValuedSimplePath<?> path) {
            return check(path);
        }

        @Override
        public Object visitPluralValuedPath(SqmPluralValuedSimplePath<?> path) {
            return check(path);
        }

        @Override
        public Object visitDiscriminatorPath(DiscriminatorSqmPath<?> path) {
            return check(path);
        }

        @Override
        public Object visitIndexedPluralAccessPath(SqmIndexedCollectionAccessPath<?> path) {
            return check(path);
        }

        @Override
        public Object visitTreatedPath(SqmTreatedPath<?, ?> path) {
            return check(path);
        }
    }

    // ------------------------------------------------------------------ statements

    static boolean isSetOperation(JpaCriteriaQuery<?> query) {
        return part(query) instanceof SqmQueryGroup<?>;
    }

    static boolean isLimited(JpaCriteriaQuery<?> query) {
        return isLimited(part(query));
    }

    private static boolean isLimited(SqmQueryPart<?> part) {
        return part.getFetchExpression() != null || part.getOffsetExpression() != null;
    }

    /**
     * Prepares a statement translated from HQL for the use as a criteria query:
     * <ul>
     *   <li>Its result are tuples. Otherwise Hibernate returns arrays or single values.</li>
     *   <li>References to selected elements, as in {@code group by publisher} or {@code order by 2}, are
     *       replaced with the elements. Hibernate accepts them only as long as a statement remains HQL.</li>
     * </ul>
     *
     * @param query is not usable afterwards
     */
    static JpaCriteriaQuery<Tuple> asTupleQuery(JpaCriteriaQuery<Tuple> query) {
        SqmSelectStatement<Tuple> translated = (SqmSelectStatement<Tuple>) query;
        requireOrdersWithEffect(translated.getQueryPart());
        SqmSelectStatement<Tuple> result = tupleQuery(translated, translated.getQueryPart());
        result.accept(new ReferenceResolver(result));
        return result;
    }

    /** Replaces {@code original}, whose common table expressions the new query takes over. */
    private static SqmSelectStatement<Tuple> tupleQuery(SqmSelectStatement<?> original, SqmQueryPart<Tuple> part) {
        empty(original);
        return new SqmSelectStatement<>(part, Tuple.class, commonTables(original), SqmQuerySource.CRITERIA,
                original.nodeBuilder());
    }

    private static Map<String, SqmCteStatement<?>> commonTables(SqmSelectStatement<?> query) {
        Map<String, SqmCteStatement<?>> tables = new LinkedHashMap<>();
        query.getCteStatements().forEach(table -> tables.put(table.getCteTable().getCteName(), table));
        return tables;
    }

    /**
     * Sub-queries keep a statement as their parent, even if their part of it was moved to another one.
     * Hibernate copies parents too, before each execution, and fails if it finds the same part in two of them.
     */
    private static <T> void empty(SqmSelectStatement<T> replaced) {
        replaced.setQueryPart(new SqmQuerySpec<>(replaced.nodeBuilder()));
    }

    private static void requireOrdersWithEffect(SqmQueryPart<?> part) {
        if (part instanceof SqmQueryGroup<?> group) {
            for (SqmQueryPart<?> member : group.getQueryParts()) {
                if (member.getOrderByClause() != null && !isLimited(member)) {
                    throw new IllegalArgumentException("In HQL, an order at the end of a set operation belongs to its "
                            + "last query, where it has no effect. Put the set operation in parentheses: "
                            + "(... union ...) order by ...");
                }
                requireOrdersWithEffect(member);
            }
        }
    }

    /**
     * A query that selects the same elements in the same order from {@code query}.
     *
     * @param query is not usable afterwards
     */
    static JpaCriteriaQuery<Tuple> asDerivedTable(JpaCriteriaQuery<Tuple> query) {
        SqmSelectStatement<Tuple> inner = (SqmSelectStatement<Tuple>) query;
        SqmQueryPart<Tuple> part = inner.getQueryPart();
        SqmSelectStatement<Tuple> outer = tupleQuery(inner, new SqmQuerySpec<>(inner.nodeBuilder()));
        List<JpaExpression<?>> columns = selectFrom(part, outer);
        List<Order> orders = new ArrayList<>();
        for (SqmSortSpecification sort : part.getSortSpecifications()) {
            int index = selections(part).stream().map(SqmSelection::getSelectableNode).toList()
                    .indexOf(sort.getSortExpression());
            if (index < 0) {
                throw new IllegalArgumentException("A statement with a limit can only be ordered by what it selects");
            }
            orders.add(sorted(sort, columns.get(index)));
        }
        outer.orderBy(orders);
        return outer;
    }

    /**
     * Makes {@code part} a derived table of {@code target} and selects all its columns.
     *
     * @return the columns
     */
    private static <T> List<JpaExpression<?>> selectFrom(SqmQueryPart<T> part, AbstractSqmSelectQuery<T> target) {
        List<String> names = selections(part).stream().map(SqmSelection::getAlias).toList();
        if (names.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException(
                    "Every element selected by a set operation, or by a statement with a limit, needs an alias");
        }
        NodeBuilder nodes = part.nodeBuilder();
        SqmSubQuery<T> query = new SqmSubQuery<>((SqmQuery<?>) target, nodes);
        query.setQueryPart(part);
        JpaRoot<T> table = target.from(query);
        List<JpaExpression<?>> columns = new ArrayList<>();
        for (String name : names) {
            JpaExpression<?> column = table.get(name);
            target.getQuerySpec().getSelectClause()
                    .addSelection(new SqmSelection<>((SqmExpression<?>) column, name, nodes));
            columns.add(column);
        }
        return columns;
    }

    private static SqmSortSpecification sorted(SqmSortSpecification original, Expression<?> expression) {
        return new SqmSortSpecification((SqmExpression<?>) expression, original.getSortDirection(),
                original.getNullPrecedence(), original.isIgnoreCase());
    }

    private static final class ReferenceResolver extends BaseSemanticQueryWalker {
        private final SqmSelectStatement<?> statement;
        private SqmQuery<?> current;

        ReferenceResolver(SqmSelectStatement<?> statement) {
            this.statement = statement;
        }

        @Override
        public Object visitQuerySpec(SqmQuerySpec<?> spec) {
            List<SqmExpression<?>> groups = spec.getGroupByClauseExpressions();
            if (groups.stream().anyMatch(SqmAliasedNodeRef.class::isInstance)) {
                List<SqmExpression<?>> resolved = new ArrayList<>(groups.size());
                groups.forEach(group -> resolved.add(resolve(group, spec)));
                spec.setGroupByClauseExpressions(resolved);
            }
            SqmOrderByClause order = spec.getOrderByClause();
            if (order != null && order.hasPositionalSortItem()) {
                order.setSortSpecifications(order.getSortSpecifications().stream()
                        .map(sort -> sorted(sort, resolve(sort.getSortExpression(), spec))).toList());
            }
            return super.visitQuerySpec(spec);
        }

        private static SqmExpression<?> resolve(SqmExpression<?> expression, SqmQuerySpec<?> spec) {
            return expression instanceof SqmAliasedNodeRef reference
                    ? (SqmExpression<?>) selections(spec).get(reference.getPosition() - 1).getSelectableNode()
                    : expression;
        }

        @Override
        public Object visitSelectStatement(SqmSelectStatement<?> query) {
            return resolveIn(query, () -> super.visitSelectStatement(query));
        }

        @Override
        public Object visitSubQueryExpression(SqmSubQuery<?> query) {
            if (query.getParent() instanceof SqmSelectStatement<?> parent && parent != statement) {
                empty(parent);
            }
            return resolveIn(query, () -> super.visitSubQueryExpression(query));
        }

        private <T> Object resolveIn(AbstractSqmSelectQuery<T> query, Supplier<Object> visit) {
            query.setQueryPart(orderedTable(query.getQueryPart(), (SqmQuery<?>) query));
            SqmQuery<?> outer = current;
            current = (SqmQuery<?>) query;
            try {
                return visit.get();
            } finally {
                current = outer;
            }
        }

        @Override
        public Object visitQueryGroup(SqmQueryGroup<?> group) {
            replaceOrderedMembers(group);
            return super.visitQueryGroup(group);
        }

        private <T> void replaceOrderedMembers(SqmQueryGroup<T> group) {
            group.queryParts().replaceAll(member -> orderedTable(member, current));
        }

        /**
         * The order of a set operation consists of references only, because it belongs to none of the
         * queries. If the operation becomes a derived table, its columns can be used instead.
         */
        private static <T> SqmQueryPart<T> orderedTable(SqmQueryPart<T> part, SqmQuery<?> parent) {
            if (!(part instanceof SqmQueryGroup<T> group) || group.getOrderByClause() == null) {
                return part;
            }
            SqmSubQuery<T> query = new SqmSubQuery<>(parent, group.nodeBuilder());
            List<JpaExpression<?>> columns = selectFrom(group, query);
            SqmOrderByClause order = new SqmOrderByClause();
            for (SqmSortSpecification sort : group.getSortSpecifications()) {
                if (!(sort.getSortExpression() instanceof SqmAliasedNodeRef reference)
                        || reference.getNavigablePath() != null) {
                    throw new IllegalArgumentException("A set operation can only be ordered by what it selects");
                }
                order.addSortSpecification(sorted(sort, columns.get(reference.getPosition() - 1)));
            }
            SqmQueryPart<T> result = query.getQueryPart();
            result.setOrderByClause(order);
            result.setOffsetExpression(group.getOffsetExpression());
            result.setFetchExpression(group.getFetchExpression(), group.getFetchClauseType());
            group.setOrderByClause(null);
            group.setOffsetExpression(null);
            group.setFetchExpression(null);
            return result;
        }
    }
}
