package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.external.ExternalAttribute;
import ir.sinqro.enigma.grouping.HierarchyGrouping;
import ir.sinqro.enigma.grouping.HierarchyNode;
import ir.sinqro.enigma.metadata.CollectionProjectionPlan;
import ir.sinqro.enigma.metadata.MetadataRegistry;
import ir.sinqro.enigma.metadata.TypeMetadata;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.PageRequest;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import ir.sinqro.enigma.model.SortDirection;
import ir.sinqro.enigma.model.SortRequest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CommonAbstractCriteria;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Executes {@link QueryRequest}s with the JPA Criteria API. This is the part shared by the framework
 * integrations; applications normally use the {@code QueryService} of their framework.
 *
 * <h2>Shape of the queries</h2>
 * Every row of a result is one root entity:
 * <ul>
 *   <li>A filter that reaches a to-many association is evaluated in a sub-query
 *       ({@code root.id IN (select ...)}). The outer query neither repeats rows nor needs
 *       {@code DISTINCT}, which most databases reject in combination with an {@code ORDER BY} on a
 *       column that is not selected.</li>
 *   <li>A sort through a to-many association uses the smallest (ascending) or largest (descending)
 *       value of each root.</li>
 *   <li>The id is appended as last sort criterion, so consecutive pages neither overlap nor skip
 *       rows.</li>
 * </ul>
 *
 * <h2>Trust</h2>
 * Fields of a client request are resolved against the metadata of the target class; anything that is
 * neither declared there nor an external attribute is rejected. The internal request is written by the
 * application against entity paths and is not restricted.
 *
 * <h2>Concurrency</h2>
 * Immutable and thread-safe, provided that the entity manager is a proxy that delegates to the
 * persistence context of the calling thread, as those injected by Spring and Quarkus do.
 */
public final class QueryEngine {

    private final EntityManager em;
    private final MetadataRegistry registry;
    private final QuerySettings settings;
    private final PathResolver paths;
    private final PredicateBuilder predicates;
    private final ExternalComparisons externalComparisons;
    private final CollectionSubqueries subqueries;
    private final CollectionProjectionLoader collections;
    private final HierarchyGroupingSupport groupings;

    public QueryEngine(EntityManager em, MetadataRegistry registry, ConversionStrategy conversions,
                       QuerySettings settings) {
        this(em, registry, new ValueConverter(conversions, settings.zone(), settings.maxInSize()), settings,
                Clock.systemDefaultZone());
    }

    /**
     * @param clock source of "now" for {@code @ProjectedCollection(activeField = ...)}
     */
    public QueryEngine(EntityManager em, MetadataRegistry registry, ValueConverter values, QuerySettings settings,
                       Clock clock) {
        this.em = Objects.requireNonNull(em, "em must not be null");
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.settings = Objects.requireNonNull(settings, "settings must not be null");
        Objects.requireNonNull(values, "values must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        this.paths = new PathResolver(em);
        this.externalComparisons = new ExternalComparisons(values);
        this.predicates = new PredicateBuilder(registry, paths, new ComparisonBuilder(values), externalComparisons,
                settings);
        this.subqueries = new CollectionSubqueries(paths, settings);
        this.collections = new CollectionProjectionLoader(em, paths, values, settings, clock);
        this.groupings = new HierarchyGroupingSupport(em);
    }

    // ------------------------------------------------------------------ public API

    /** Fails with an explanation unless {@code target} was compiled with the annotation processor. */
    public void requireMetadata(Class<?> target) {
        registry.require(target);
    }

    public boolean isProjection(Class<?> target) {
        return registry.require(target).projection();
    }

    /**
     * Runs a client request.
     *
     * @param request  untrusted request, or {@code null} for the first page of everything
     * @param internal trusted restriction and default order of the application, or {@code null}
     * @param grouping hierarchy the rows are grouped by, or {@code null}
     * @param target   class annotated with {@code @DtoMapper}, or an entity class
     */
    public <X> PageResponse<X> query(QueryRequest request, QueryRequest internal, HierarchyGrouping grouping,
                                     Class<X> target) {
        return query(request, internal, grouping, target, List.of());
    }

    /**
     * Runs a client request.
     *
     * @param external attributes that both requests may use like fields. They hide fields of the same name; of
     *                 several attributes with the same name, the last one counts.
     * @see #query(QueryRequest, QueryRequest, HierarchyGrouping, Class)
     */
    public <X> PageResponse<X> query(QueryRequest request, QueryRequest internal, HierarchyGrouping grouping,
                                     Class<X> target, Collection<? extends ExternalAttribute<?>> external) {
        TypeMetadata<X> metadata = registry.require(target);
        Criteria criteria = criteria(request, internal, target, external);
        return metadata.projection()
                ? projection(criteria, grouping, metadata)
                : entities(criteria, grouping, metadata);
    }

    /** Validates a request and prepares it for use in a criteria query built elsewhere. */
    public Criteria criteria(QueryRequest request, QueryRequest internal, Class<?> target) {
        return criteria(request, internal, target, List.of());
    }

    /**
     * Validates a request and prepares it for use in a criteria query built elsewhere. The values of the
     * external attributes are read now.
     */
    public Criteria criteria(QueryRequest request, QueryRequest internal, Class<?> target,
                             Collection<? extends ExternalAttribute<?>> external) {
        return new Criteria(request != null ? request : QueryRequest.of(null),
                internal != null ? internal : QueryRequest.of(null), registry.require(target), external);
    }

    // ------------------------------------------------------------------ execution

    private <X> PageResponse<X> projection(Criteria criteria, HierarchyGrouping grouping, TypeMetadata<X> metadata) {
        Class<?> entityClass = metadata.entityType();
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<Tuple> cq = cb.createTupleQuery();
        Root<?> root = cq.from(entityClass);
        JoinContext joins = new JoinContext(settings.maxJoins());

        List<TypeMetadata.Column> columns = metadata.columns();
        List<Selection<?>> selections = new ArrayList<>(columns.size() + 1);
        // No aliases: criteria paths are cached and alias() mutates them, so two columns with the
        // same path would clash. Tuples are read by index.
        for (TypeMetadata.Column column : columns) {
            selections.add(column.association()
                    ? joins.resolveFrom(root, column.path(), JoinType.LEFT)
                    : paths.resolve(root, column.path(), joins));
        }
        // Only for a field that is mapped straight through a to-many association.
        boolean rowsRepeat = joins.hasCollectionJoin();

        CollectionProjectionPlan plan = metadata.collections();
        int ownerIdColumn = plan.hasCollections() ? ownerIdColumn(entityClass, columns, selections, root) : -1;

        HierarchyGroupingQuery groupingQuery = grouping == null
                ? null
                : groupings.prepare(grouping, entityClass, cq, root, cb);
        int groupColumn = selections.size();
        if (groupingQuery != null) {
            selections.addAll(groupingQuery.selections());
        }
        if (selections.isEmpty()) {
            throw new QueryRuleException("No queryable fields found for projection target "
                    + metadata.type().getSimpleName());
        }

        cq.multiselect(selections);
        criteria.restrict(root, cq, cb);
        if (rowsRepeat && criteria.sortsByExternalAttribute()) {
            throw new QueryRuleException("Sorting by an external attribute cannot be combined with fields that are mapped "
                    + "through a to-many association without @ProjectedCollection");
        }
        cq.distinct(rowsRepeat);
        cq.orderBy(criteria.orders(root, cq, cb, joins, groupingQuery, !rowsRepeat));

        PageRequest page = criteria.page();
        List<Tuple> rows = fetch(em.createQuery(cq), page);
        long total = total(criteria, rows.size(), entityClass, rowsRepeat);

        Map<Object, Map<String, Object>> loaded = Map.of();
        if (ownerIdColumn >= 0) {
            Set<Object> ownerIds = new LinkedHashSet<>();
            for (Tuple row : rows) {
                ownerIds.add(row.get(ownerIdColumn));
            }
            loaded = collections.load(plan, metadata::newElement, entityClass, ownerIds);
        }

        List<X> content = new ArrayList<>(rows.size());
        for (Tuple row : rows) {
            Map<String, Object> extras = ownerIdColumn < 0
                    ? Map.of()
                    : collections.valuesFor(plan, loaded, row.get(ownerIdColumn));
            if (groupingQuery != null && !metadata.hierarchyPathFields().isEmpty()) {
                extras = new HashMap<>(extras);
                List<HierarchyNode> path = groupingQuery.pathOf(row, groupColumn);
                for (String field : metadata.hierarchyPathFields()) {
                    extras.put(field, path);
                }
            }
            content.add(metadata.map(row, extras));
        }
        return PageResponse.of(content, total, page);
    }

    private <X> PageResponse<X> entities(Criteria criteria, HierarchyGrouping grouping, TypeMetadata<X> metadata) {
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<X> cq = cb.createQuery(metadata.type());
        Root<X> root = cq.from(metadata.type());
        cq.select(root);
        HierarchyGroupingQuery groupingQuery = grouping == null
                ? null
                : groupings.prepare(grouping, metadata.type(), cq, root, cb);
        criteria.restrict(root, cq, cb);
        cq.orderBy(criteria.orders(root, cq, cb, new JoinContext(settings.maxJoins()), groupingQuery, true));

        PageRequest page = criteria.page();
        List<X> rows = fetch(em.createQuery(cq), page);
        return PageResponse.of(rows, total(criteria, rows.size(), metadata.type(), false), page);
    }

    private static <R> List<R> fetch(TypedQuery<R> query, PageRequest page) {
        return query.setFirstResult(Paging.offset(page)).setMaxResults(page.size()).getResultList();
    }

    /** Skips the count query when the page itself shows where the result ends. */
    private long total(Criteria criteria, int rows, Class<?> entityClass, boolean rowsRepeat) {
        if (!rowsRepeat && Paging.isLastPage(criteria.page(), rows)) {
            return Paging.totalOfLastPage(criteria.page(), rows);
        }
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<Long> count = cb.createQuery(Long.class);
        Root<?> root = count.from(entityClass);
        count.select(cb.count(root));
        criteria.restrict(root, count, cb);
        return em.createQuery(count).getSingleResult();
    }

    /** Index of the owner id in the select list; the id is appended unless the DTO selects it anyway. */
    private int ownerIdColumn(Class<?> entityClass, List<TypeMetadata.Column> columns,
                              List<Selection<?>> selections, Root<?> root) {
        String id = collections.requireIdAttribute(entityClass);
        for (int i = 0; i < columns.size(); i++) {
            if (id.equals(columns.get(i).path())) {
                return i;
            }
        }
        selections.add(root.get(id));
        return selections.size() - 1;
    }

    /**
     * A validated pair of client and internal request. Immutable; it can be applied to any number of
     * criteria queries, on any thread.
     */
    public final class Criteria {

        private final TypeMetadata<?> metadata;
        private final FilterNode clientFilter;
        private final FilterNode internalFilter;
        private final PageRequest page;
        private final Map<String, SortDirection> sort;
        private final boolean crossesCollection;
        /** Those that the requests use, by name. */
        private final Map<String, ExternalValues> external;

        private Criteria(QueryRequest request, QueryRequest internal, TypeMetadata<?> metadata,
                         Collection<? extends ExternalAttribute<?>> attributes) {
            ExternalAttributes external = new ExternalAttributes();
            external.add(attributes);
            this.metadata = metadata;
            this.clientFilter = request.filter();
            this.internalFilter = internal.filter();
            this.page = request.page();
            this.sort = mergeSorts(request.sort(), internal.sort(), external);
            Class<?> entityClass = metadata.entityType();
            boolean client = clientFilter != null
                    && predicates.crossesCollection(clientFilter, metadata.type(), external, entityClass);
            boolean own = internalFilter != null
                    && predicates.crossesCollection(internalFilter, null, external, entityClass);
            this.crossesCollection = client || own;
            this.external = external.used();
        }

        public PageRequest page() {
            return page;
        }

        private boolean sortsByExternalAttribute() {
            return sort.keySet().stream().anyMatch(external::containsKey);
        }

        /** Adds the filters to {@code query}, whose root is {@code root}. */
        public void restrict(Root<?> root, CriteriaQuery<?> query, CriteriaBuilder cb) {
            Predicate predicate = predicate(root, query, cb);
            if (predicate != null) {
                query.where(predicate);
            }
        }

        /** The filters as a predicate on {@code root}, or {@code null} if there are none. */
        public Predicate predicate(Root<?> root, CommonAbstractCriteria query, CriteriaBuilder cb) {
            if (!crossesCollection) {
                return filters(root, cb);
            }
            return subqueries.matching(root, metadata.entityType(), query, cb, candidate -> filters(candidate, cb));
        }

        /** Both filters share their joins, so conditions on one association refer to the same row. */
        private Predicate filters(Root<?> root, CriteriaBuilder cb) {
            JoinContext joins = new JoinContext(settings.maxJoins());
            Predicate client = clientFilter == null
                    ? null
                    : predicates.build(clientFilter, metadata.type(), external, root, cb, joins);
            Predicate own = internalFilter == null
                    ? null
                    : predicates.build(internalFilter, null, external, root, cb, joins);
            if (client == null || own == null) {
                return client == null ? own : client;
            }
            return cb.and(client, own);
        }

        /** Client sort, internal sort and id, for {@code query} whose root is {@code root}. */
        public List<Order> orders(Root<?> root, CommonAbstractCriteria query, CriteriaBuilder cb) {
            return orders(root, query, cb, new JoinContext(settings.maxJoins()), null, true);
        }

        private List<Order> orders(Root<?> root, CommonAbstractCriteria query, CriteriaBuilder cb, JoinContext joins,
                                   HierarchyGroupingQuery grouping, boolean tieBreaker) {
            List<Order> orders = new ArrayList<>(grouping == null ? List.of() : grouping.orders());
            sort.forEach((path, direction) -> {
                ExternalValues values = external.get(path);
                if (values != null) {
                    String keyPath = paths.keyPath(values, metadata.entityType());
                    Expression<Integer> rank = externalComparisons.rank(values, paths.resolve(root, keyPath, joins),
                            direction, cb);
                    if (rank != null) {
                        orders.add(cb.asc(rank));
                    }
                    return;
                }
                Expression<?> key;
                if (!paths.crossesCollection(metadata.entityType(), path)) {
                    key = paths.resolve(root, path, joins);
                } else if (grouping != null) {
                    throw new QueryRuleException(
                            "Sorting by a to-many field cannot be combined with hierarchy grouping");
                } else {
                    key = subqueries.extremeValue(root, metadata.entityType(), query, cb, path, direction);
                }
                orders.add(direction == SortDirection.ASC ? cb.asc(key) : cb.desc(key));
            });
            if (tieBreaker) {
                for (String id : paths.idAttributes(metadata.entityType())) {
                    if (!sort.containsKey(id)) {
                        orders.add(cb.asc(root.get(id)));
                    }
                }
            }
            return orders;
        }

        /**
         * Entity path, or name of an external attribute, to direction; the first mention wins, repeating it has
         * no effect.
         */
        private Map<String, SortDirection> mergeSorts(List<SortRequest> client, List<SortRequest> internal,
                                                      ExternalAttributes external) {
            if (client.size() > settings.maxSortFields()) {
                throw new QueryRuleException("Too many sort fields: " + client.size()
                        + " (max allowed: " + settings.maxSortFields() + ")");
            }
            Map<String, SortDirection> merged = new LinkedHashMap<>();
            for (SortRequest s : client) {
                merged.putIfAbsent(external.find(s.field()) != null ? s.field()
                        : registry.requireAllowed(s.field(), metadata.type(), "sorting").entityPath(), s.direction());
            }
            for (SortRequest s : internal) {
                external.find(s.field());
                merged.putIfAbsent(s.field(), s.direction());
            }
            return merged;
        }
    }
}
