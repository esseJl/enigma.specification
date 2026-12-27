package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.lifecycle.DisabledFilters;
import ir.sinqro.enigma.lifecycle.NativeProjection;
import ir.sinqro.enigma.lifecycle.ProjectionContext;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.model.SortDirection;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Stage 2 of one execution. Not thread-safe. */
final class ProjectionStage extends Stage implements ProjectionContext {

    private final Session session;
    private final DisabledFilters disabledFilters;
    private final ExternalAttributes external;
    private final HibernateCriteriaBuilder cb;
    private final QueryLifecycleEngine.Collaborators shared;
    private final QueryFields fields;

    private final List<Selection<?>> selections = new ArrayList<>();
    private final Map<String, Integer> names = new HashMap<>();
    private final Map<String, Object> parameters = new LinkedHashMap<>();
    private final List<Consumer<? super SelectionQuery<Tuple>>> customizers = new ArrayList<>();

    /** Created when it is needed first: empty, or from HQL. */
    private JpaCriteriaQuery<Tuple> query;
    private CriteriaAssembler assembler;
    /** What the HQL statement selects, to notice when the application replaces it. */
    private Selection<?> hqlSelection;
    private NativeStage nativeStage;

    ProjectionStage(QueryRequest request, Map<String, Object> attributes, DisabledFilters disabledFilters,
                    ExternalAttributes external, Session session, QueryLifecycleEngine.Collaborators shared) {
        super(request, attributes);
        this.session = session;
        this.disabledFilters = disabledFilters;
        this.external = external;
        this.cb = session.getCriteriaBuilder();
        this.shared = shared;
        this.fields = new QueryFields(shared.paths(), shared.registry(), external,
                shared.settings().maxJoins());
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
        return query();
    }

    @Override
    public Session session() {
        requireOpen();
        return session;
    }

    private JpaCriteriaQuery<Tuple> query() {
        requireOpen();
        if (nativeStage != null) {
            throw new IllegalStateException("A native query cannot be combined with HQL or the Criteria API");
        }
        if (query == null) {
            use(cb.createTupleQuery());
        }
        return query;
    }

    private CriteriaAssembler assembler() {
        query();
        return assembler;
    }

    private void use(JpaCriteriaQuery<Tuple> created) {
        query = created;
        assembler = new CriteriaAssembler(created, cb, fields, shared.paths(), shared.comparisons(),
                shared.externalComparisons(), shared.subqueries(), shared.settings());
    }

    // ------------------------------------------------------------------ HQL and SQL

    @Override
    public ProjectionContext hqlQuery(String hql) {
        requireStart("hqlQuery");
        use(HqlStatement.translate(hql, cb));
        QueryModel.aliases(query).forEach(fields::alias);
        for (QueryModel.Element element : QueryModel.elements(query)) {
            if (element.alias() == null) {
                selections.add(element.selection());
            } else if (element.selection() instanceof Expression<?> expression) {
                select(element.alias(), expression);
            } else { // select new ...(...) as name
                names.put(element.alias(), selections.size());
                selections.add(element.selection());
            }
        }
        hqlSelection = query.getSelection();
        return this;
    }

    @Override
    public NativeProjection nativeQuery(String sql) {
        requireStart("nativeQuery");
        nativeStage = new NativeStage(sql, parameters, external, session, shared.values(), this::requireOpen);
        return nativeStage;
    }

    private void requireStart(String method) {
        requireOpen();
        if (query != null || nativeStage != null) {
            throw new IllegalStateException(method + "(...) creates the query, so it has to be called once, before "
                    + "anything is added to the query");
        }
    }

    @Override
    public ProjectionContext parameter(String name, Object value) {
        requireOpen();
        parameters.put(NativeStage.requireParameterName(name), value);
        return this;
    }

    // ------------------------------------------------------------------ roots, joins, paths

    @Override
    public <T> JpaRoot<T> from(Class<T> entity) {
        JpaRoot<T> root = query().from(entity);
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
        findBase();
        return alias(alias, (JpaJoin<X, Y>) fields.join(path, type));
    }

    @Override
    public <F extends From<?, ?>> F alias(String alias, F from) {
        query();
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
        findBase();
        return (JpaPath<Y>) fields.path(path);
    }

    /** A root may also have been created by HQL or with {@link #criteriaQuery()}. */
    private void findBase() {
        query().getRootList().stream().findFirst().ifPresent(fields::base);
    }

    // ------------------------------------------------------------------ selection

    @Override
    public ProjectionContext select(Selection<?>... selections) {
        query();
        for (Selection<?> selection : selections) {
            this.selections.add(Objects.requireNonNull(selection, "selection must not be null"));
        }
        return this;
    }

    @Override
    public ProjectionContext select(String name, Expression<?> expression) {
        return select(name, expression, QueryModel.source(
                Objects.requireNonNull(expression, "expression must not be null")));
    }

    @Override
    public ProjectionContext aggregate(String name, Expression<?> expression) {
        return select(name, Objects.requireNonNull(expression, "expression must not be null"), QueryModel.Source.GROUP);
    }

    private ProjectionContext select(String name, Expression<?> expression, QueryModel.Source source) {
        query();
        fields.name(name, expression, source);
        names.put(name, selections.size());
        selections.add(expression);
        return this;
    }

    @Override
    public ProjectionContext distinct(boolean distinct) {
        query().distinct(distinct);
        return this;
    }

    // ------------------------------------------------------------------ restrictions

    @Override
    public ProjectionContext where(Predicate... predicates) {
        for (Predicate predicate : predicates) {
            assembler().where(predicate);
        }
        return this;
    }

    @Override
    public ProjectionContext where(Expression<Boolean> condition) {
        assembler().where(condition);
        return this;
    }

    @Override
    public ProjectionContext where(FilterNode filter) {
        findBase();
        assembler.restrict(Term.trusted(filter), condition -> fields.trusted(condition.field()));
        return this;
    }

    @Override
    public ProjectionContext groupBy(Expression<?>... expressions) {
        List<Expression<?>> all = new ArrayList<>(query().getGroupList());
        all.addAll(List.of(expressions));
        query.groupBy(all);
        return this;
    }

    @Override
    public ProjectionContext having(Predicate... predicates) {
        for (Predicate predicate : predicates) {
            assembler().having(predicate);
        }
        return this;
    }

    @Override
    public ProjectionContext having(Expression<Boolean> condition) {
        assembler().having(condition);
        return this;
    }

    @Override
    public ProjectionContext orderBy(Order... orders) {
        List<Order> all = new ArrayList<>(query().getOrderList());
        all.addAll(List.of(orders));
        query.orderBy(all);
        return this;
    }

    @Override
    @SuppressWarnings("unchecked") // checked against the type of the expression
    public ProjectionContext orderBy(Sort<?>... sorts) {
        findBase();
        for (Sort<?> sort : sorts) {
            QueryFields.Operand operand = fields.trusted(sort.property());
            if (operand instanceof QueryFields.Operand.External values) {
                Expression<Integer> rank = shared.externalComparisons().rank(values.values(),
                        fields.expression(values.key()), sort.isAscending() ? SortDirection.ASC : SortDirection.DESC, cb);
                if (rank != null) {
                    orderBy(cb.asc(rank));
                }
                continue;
            }
            Expression<?> expression = fields.expression(operand);
            if (sort.ignoreCase() && expression.getJavaType() == String.class) {
                expression = cb.lower((Expression<String>) expression);
            }
            orderBy(sort.isAscending() ? cb.asc(expression) : cb.desc(expression));
        }
        return this;
    }

    // ------------------------------------------------------------------ execution

    @Override
    public ProjectionContext customize(Consumer<? super SelectionQuery<Tuple>> customizer) {
        requireOpen();
        customizers.add(Objects.requireNonNull(customizer, "customizer must not be null"));
        return this;
    }

    /** Applies the request and ends the stage. */
    PreparedQuery finish(RequestPlan plan) {
        if (nativeStage != null) {
            close();
            return nativeStage.finish(plan, customizers);
        }
        findBase();
        close();
        fields.requireBase();
        completeSelection();
        if (QueryModel.fetchesCollection(query)) {
            throw new IllegalStateException("A page cannot be read together with a fetched collection: the rows of its "
                    + "owner are repeated, and Hibernate would read the whole result to find the page. Read the "
                    + "collection of the entities on the page instead, for example with @BatchSize");
        }
        List<Selection<?>> elements = QueryModel.elements(query).stream().<Selection<?>>map(QueryModel.Element::selection)
                .toList();
        fields.selected(elements);
        if (plan.filter() != null) {
            assembler.restrict(plan.filter(), condition -> condition.trusted()
                    ? fields.trusted(condition.field()) : fields.checked(condition.field(), plan, "filter"));
        }
        // One row, calculated from all others. Hibernate would count those others.
        boolean singleRow = !assembler.isGrouped() && (fields.hasAggregate()
                || elements.stream().anyMatch(each -> QueryModel.source(each) == QueryModel.Source.GROUP));
        assembler.order(plan.sorts(), sorting -> sorting.trusted()
                ? fields.trusted(sorting.field()) : fields.checked(sorting.field(), plan, "sorting"), singleRow);
        LongSupplier count = singleRow
                ? () -> bind(session.createSelectionQuery(query)).getResultList().size()
                : () -> bindKnown(session.createSelectionQuery(QueryModel.countQuery(query, cb))).getSingleResult();
        return new PreparedQuery(bind(session.createSelectionQuery(query)), Map.copyOf(names),
                List.copyOf(customizers), count);
    }

    private void completeSelection() {
        if (hqlSelection == null && selections.isEmpty() && query.getSelection() != null) {
            return; // selected with criteriaQuery()
        }
        if (query.getSelection() != hqlSelection) {
            throw new IllegalStateException(hqlSelection == null
                    ? "Select either with the lifecycle context or with criteriaQuery(), not with both"
                    : "What an HQL query selects can be extended with select(...), but not replaced");
        }
        QueryModel.select(query, selections.isEmpty() ? List.of(fields.requireBase()) : selections);
    }

    private <T> SelectionQuery<T> bind(SelectionQuery<T> target) {
        parameters.forEach(target::setParameter);
        return target;
    }

    /** Rows are counted without what is selected, and so without the parameters that occur only there. */
    private <T> SelectionQuery<T> bindKnown(SelectionQuery<T> target) {
        parameters.forEach((name, value) -> {
            if (target.getParameterMetadata().findQueryParameter(name) != null) {
                target.setParameter(name, value);
            }
        });
        return target;
    }
}
