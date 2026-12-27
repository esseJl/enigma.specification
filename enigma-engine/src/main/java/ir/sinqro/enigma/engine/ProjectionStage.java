package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.lifecycle.DisabledFilters;
import ir.sinqro.enigma.lifecycle.NativeProjection;
import ir.sinqro.enigma.lifecycle.ProjectionContext;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.QueryRequest;
import jakarta.data.Sort;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Selection;
import org.hibernate.Session;
import org.hibernate.query.SelectionQuery;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaQuery;
import org.hibernate.query.criteria.JpaJoin;
import org.hibernate.query.criteria.JpaPath;
import org.hibernate.query.criteria.JpaRoot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** Stage 2 of one execution. Not thread-safe. */
final class ProjectionStage extends Stage implements ProjectionContext {

    private final Session session;
    private final DisabledFilters disabledFilters;
    private final HibernateCriteriaBuilder cb;
    private final JpaCriteriaQuery<Tuple> query;
    private final QueryFields fields;
    private final CriteriaAssembler assembler;
    private final ValueConverter values;

    private final List<Selection<?>> selections = new ArrayList<>();
    private final Map<String, Integer> names = new HashMap<>();
    private final List<Consumer<? super SelectionQuery<Tuple>>> customizers = new ArrayList<>();
    private NativeStage nativeStage;

    ProjectionStage(QueryRequest request, Map<String, Object> attributes, DisabledFilters disabledFilters,
                    Session session, QueryLifecycleEngine.Collaborators shared) {
        super(request, attributes);
        this.session = session;
        this.disabledFilters = disabledFilters;
        this.cb = session.getCriteriaBuilder();
        this.query = cb.createTupleQuery();
        this.values = shared.values();
        this.fields = new QueryFields(shared.paths(), shared.registry(), shared.settings().maxJoins());
        this.assembler = new CriteriaAssembler(query, cb, fields, shared.paths(), shared.comparisons(),
                shared.subqueries(), shared.settings());
    }

    // ------------------------------------------------------------------ access

    @Override
    public DisabledFilters disabledFilters() {
        return disabledFilters;
    }

    @Override
    public HibernateCriteriaBuilder criteriaBuilder() {
        requireOpen();
        return cb;
    }

    @Override
    public JpaCriteriaQuery<Tuple> criteriaQuery() {
        requireOpen();
        return query;
    }

    @Override
    public Session session() {
        requireOpen();
        return session;
    }

    // ------------------------------------------------------------------ roots, joins, paths

    @Override
    public <T> JpaRoot<T> from(Class<T> entity) {
        requireOpen();
        JpaRoot<T> root = query.from(entity);
        fields.base(root);
        return root;
    }

    @Override
    public <T> JpaRoot<T> from(Class<T> entity, String alias) {
        return alias(alias, from(entity));
    }

    @Override
    public <X, Y> JpaJoin<X, Y> join(String path, String alias) {
        return join(path, alias, JoinType.INNER);
    }

    @Override
    @SuppressWarnings("unchecked") // the caller states the types, as with From.join(String)
    public <X, Y> JpaJoin<X, Y> join(String path, String alias, JoinType type) {
        requireOpen();
        findBase();
        return alias(alias, (JpaJoin<X, Y>) fields.join(path, type));
    }

    @Override
    public <F extends From<?, ?>> F alias(String alias, F from) {
        requireOpen();
        fields.alias(alias, Objects.requireNonNull(from, "from must not be null"));
        return from;
    }

    @Override
    public From<?, ?> from(String alias) {
        requireOpen();
        return fields.aliased(alias);
    }

    @Override
    @SuppressWarnings("unchecked") // the caller states the type, as with Path.get(String)
    public <Y> JpaPath<Y> path(String path) {
        requireOpen();
        findBase();
        return (JpaPath<Y>) fields.path(path);
    }

    /** A root may also have been created with {@link #criteriaQuery()}. */
    private void findBase() {
        if (!fields.hasBase()) {
            query.getRoots().stream().findFirst().ifPresent(fields::base);
        }
    }

    // ------------------------------------------------------------------ selection

    @Override
    public ProjectionContext select(Selection<?>... selections) {
        requireOpen();
        for (Selection<?> selection : selections) {
            this.selections.add(Objects.requireNonNull(selection, "selection must not be null"));
        }
        return this;
    }

    @Override
    public ProjectionContext select(String name, Expression<?> expression) {
        return select(name, expression, false);
    }

    @Override
    public ProjectionContext aggregate(String name, Expression<?> expression) {
        return select(name, expression, true);
    }

    private ProjectionContext select(String name, Expression<?> expression, boolean aggregate) {
        requireOpen();
        Objects.requireNonNull(expression, "expression must not be null");
        fields.name(name, expression, aggregate);
        names.put(name, selections.size());
        selections.add(expression);
        return this;
    }

    @Override
    public ProjectionContext distinct(boolean distinct) {
        requireOpen();
        query.distinct(distinct);
        return this;
    }

    // ------------------------------------------------------------------ restrictions

    @Override
    public ProjectionContext where(Predicate... predicates) {
        requireOpen();
        for (Predicate predicate : predicates) {
            assembler.where(predicate);
        }
        return this;
    }

    @Override
    public ProjectionContext where(Expression<Boolean> condition) {
        requireOpen();
        assembler.where(condition);
        return this;
    }

    @Override
    public ProjectionContext where(FilterNode filter) {
        requireOpen();
        findBase();
        assembler.restrict(Term.trusted(filter), condition -> fields.trusted(condition.field()));
        return this;
    }

    @Override
    public ProjectionContext groupBy(Expression<?>... expressions) {
        requireOpen();
        List<Expression<?>> all = new ArrayList<>(query.getGroupList());
        all.addAll(List.of(expressions));
        query.groupBy(all);
        return this;
    }

    @Override
    public ProjectionContext having(Predicate... predicates) {
        requireOpen();
        for (Predicate predicate : predicates) {
            assembler.having(predicate);
        }
        return this;
    }

    @Override
    public ProjectionContext having(Expression<Boolean> condition) {
        requireOpen();
        assembler.having(condition);
        return this;
    }

    @Override
    public ProjectionContext orderBy(Order... orders) {
        requireOpen();
        List<Order> all = new ArrayList<>(query.getOrderList());
        all.addAll(List.of(orders));
        query.orderBy(all);
        return this;
    }

    @Override
    @SuppressWarnings("unchecked") // checked against the type of the expression
    public ProjectionContext orderBy(Sort<?>... sorts) {
        requireOpen();
        findBase();
        for (Sort<?> sort : sorts) {
            Expression<?> expression = fields.expression(fields.trusted(sort.property()));
            if (sort.ignoreCase() && expression.getJavaType() == String.class) {
                expression = cb.lower((Expression<String>) expression);
            }
            orderBy(sort.isAscending() ? cb.asc(expression) : cb.desc(expression));
        }
        return this;
    }

    // ------------------------------------------------------------------ execution

    @Override
    public NativeProjection nativeQuery(String sql) {
        requireOpen();
        if (nativeStage != null) {
            throw new IllegalStateException("The query already has a native statement");
        }
        nativeStage = new NativeStage(sql, session, values, this::requireOpen);
        return nativeStage;
    }

    @Override
    public ProjectionContext customize(Consumer<? super SelectionQuery<Tuple>> customizer) {
        requireOpen();
        customizers.add(Objects.requireNonNull(customizer, "customizer must not be null"));
        return this;
    }

    /** Applies the request and ends the stage. */
    PreparedQuery finish(RequestPlan plan) {
        findBase();
        close();
        if (nativeStage != null) {
            if (fields.hasBase() || !selections.isEmpty()) {
                throw new IllegalStateException("A native query cannot be combined with roots or selections");
            }
            return nativeStage.finish(plan, customizers);
        }
        fields.requireBase();
        completeSelection();
        fields.selected(CriteriaAssembler.selections(query.getSelection()));
        if (plan.filter() != null) {
            assembler.restrict(plan.filter(), condition -> condition.trusted()
                    ? fields.trusted(condition.field()) : fields.checked(condition.field(), plan, "filter"));
        }
        assembler.order(plan.sorts(), sorting -> sorting.trusted()
                ? fields.trusted(sorting.field()) : fields.checked(sorting.field(), plan, "sorting"));
        return new PreparedQuery(session.createSelectionQuery(query), Map.copyOf(names), List.copyOf(customizers),
                () -> session.createSelectionQuery(query.createCountQuery()).getSingleResult());
    }

    private void completeSelection() {
        if (selections.isEmpty()) {
            if (query.getSelection() == null) {
                query.select(cb.tuple(List.<Selection<?>>of(fields.requireBase())));
            }
        } else if (query.getSelection() != null) {
            throw new IllegalStateException(
                    "Select either with the lifecycle context or with criteriaQuery(), not with both");
        } else {
            query.select(cb.tuple(selections));
        }
    }
}
