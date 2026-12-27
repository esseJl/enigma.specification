package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.metadata.CollectionProjectionPlan;
import ir.sinqro.enigma.metadata.CollectionProjectionPlan.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.*;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.function.BiFunction;

/**
 * Loads the collections declared with {@code @ProjectedCollection} for a page of parent rows.
 *
 * <h2>Strategy</h2>
 * One query per collection per chunk of parent ids ({@code WHERE owner.id IN (...)}), never one
 * per parent row. Nested collections are loaded breadth-first using the element ids of the
 * previous level. Self-referencing / mutually recursive DTOs are
 * loaded one query per tree level, each (collection, owner) at most once per request, so
 * loading terminates even on cyclic data. Traversal, cycle handling and limits live in
 * {@link CollectionGraphAssembler}; this class only builds and runs the JPA queries.
 *
 * <h2>Limits (fail closed)</h2>
 * {@code maxRows} child rows read, {@code maxDepth} nested levels holding elements and
 * {@code maxElements} element DTOs produced, per request.
 *
 * <h2>Concurrency</h2>
 * Immutable; all per-call state is local to the calling thread. Queries run sequentially on that
 * thread because a persistence context and its connection must not be used concurrently. Returned
 * containers are unmodifiable.
 * <p>
 * Child queries are separate statements in the caller's transaction; under READ COMMITTED a
 * concurrent commit may become visible between the parent page and its collections. Use a
 * snapshot isolation level where strict point-in-time consistency is required.
 */
final class CollectionProjectionLoader {

    private final EntityManager em;
    private final PathResolver paths;
    private final ValueConverter values;
    private final QuerySettings settings;
    private final Clock clock;

    CollectionProjectionLoader(EntityManager em, PathResolver paths, ValueConverter values,
                               QuerySettings settings, Clock clock) {
        this.em = em;
        this.paths = paths;
        this.values = values;
        this.settings = settings;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ public API

    /** Name of the single identifier attribute of {@code entityClass}; fails for composite ids. */
    String requireIdAttribute(Class<?> entityClass) {
        return paths.idAttribute(entityClass).orElseThrow(() -> new QueryRuleException(entityClass.getSimpleName()
                + " has no single id attribute; collections of it cannot be projected"));
    }

    /**
     * Loads every collection of {@code plan} for the given owners.
     *
     * @return ownerId to (dtoField to container). Owners without elements are absent; use
     * {@link #valuesFor} to get empty containers for them.
     */
    Map<Object, Map<String, Object>> load(CollectionProjectionPlan plan,
                                          BiFunction<Class<?>, Map<String, Object>, Object> elementFactory,
                                          Class<?> ownerEntity,
                                          Collection<?> ownerIds) {
        if (!plan.hasCollections() || ownerIds.isEmpty()) {
            return Map.of();
        }
        requireIdAttribute(ownerEntity);
        RowBudget budget = new RowBudget(settings.maxCollectionRows());
        CollectionGraphAssembler assembler = new CollectionGraphAssembler(plan,
                (cp, element, owner, ids) -> fetchChunk(cp, element, owner, ids, budget),
                elementFactory,
                settings.collectionBatchSize(), settings.maxCollectionDepth(), settings.maxCollectionElements());
        return assembler.load(ownerEntity, ownerIds);
    }

    /** DTO-field overrides for one owner, with empty containers for collections it has none of. */
    Map<String, Object> valuesFor(CollectionProjectionPlan plan,
                                         Map<Object, Map<String, Object>> loaded,
                                         Object ownerId) {
        Map<String, Object> mine = loaded.getOrDefault(ownerId, Map.of());
        Map<String, Object> values = new HashMap<>();
        for (CollectionPlan cp : plan.collections()) {
            values.put(cp.dtoField(), mine.getOrDefault(cp.dtoField(), CollectionGraphAssembler.emptyContainer(cp.container())));
        }
        return values;
    }

    // ------------------------------------------------------------------ querying

    /**
     * Runs one batched query for {@code plan} over a chunk of owners and returns its rows grouped
     * by owner id, in query order. Does not recurse: nested collections are scheduled by
     * {@link CollectionGraphAssembler}.
     */
    private CollectionGraphAssembler.FetchedLevel fetchChunk(CollectionPlan plan, DtoElement element,
                                                             Class<?> ownerEntity, List<Object> ownerIds,
                                                             RowBudget budget) {
        String ownerIdAttr = requireIdAttribute(ownerEntity);
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<Tuple> cq = cb.createTupleQuery();
        Root<?> root = cq.from(ownerEntity);
        Path<Object> ownerIdPath = root.get(ownerIdAttr);
        JoinContext pathCtx = new JoinContext(settings.maxJoins());

        List<Selection<?>> selections = new ArrayList<>();
        List<Order> orders = new ArrayList<>();
        selections.add(ownerIdPath);
        orders.add(cb.asc(ownerIdPath));

        Map<Object, List<CollectionGraphAssembler.ElementRow>> out = new LinkedHashMap<>();

        // ---- simple values -------------------------------------------------------------
        if (element == null) {
            ScalarElement scalar = (ScalarElement) plan.element();
            Expression<?> value = resolveLeaf(pathCtx, root, plan.path());
            selections.add(value);
            orders.add(cb.asc(value));
            for (Tuple row : execute(cq, root, ownerIdPath, ownerIds, selections, orders, budget, plan, null)) {
                Object converted = adapt(row.get(1), scalar.type(), plan.dtoField());
                if (converted != null) {
                    out.computeIfAbsent(row.get(0), k -> new ArrayList<>())
                            .add(CollectionGraphAssembler.ElementRow.scalar(converted));
                }
            }
            return new CollectionGraphAssembler.FetchedLevel(null, out);
        }

        // ---- DTO elements --------------------------------------------------------------
        From<?, ?> el = pathCtx.resolveFrom(root, plan.path(), JoinType.INNER);
        requireCollectionAttribute(pathCtx, root, plan);

        Class<?> elementType = el.getJavaType();
        Optional<String> elementIdAttr = paths.idAttribute(elementType);
        if (!element.nested().isEmpty() && elementIdAttr.isEmpty()) {
            throw new QueryRuleException("Nested @ProjectedCollection under '" + plan.dtoField()
                    + "' requires the element type " + elementType.getSimpleName() + " to be an entity");
        }

        JoinContext elCtx = new JoinContext(settings.maxJoins());
        if (!plan.orderBy().isBlank()) {
            orders.add(cb.asc(resolveRelative(elCtx, el, plan.orderBy(), plan)));
        }
        int idColumn = -1;
        if (elementIdAttr.isPresent()) {
            Path<Object> elementId = el.get(elementIdAttr.get());
            idColumn = selections.size();
            selections.add(elementId);
            orders.add(cb.asc(elementId));
        }
        int firstScalarColumn = selections.size();
        for (ScalarField sf : element.scalars()) {
            selections.add(resolveRelative(elCtx, el, sf.path(), plan));
        }
        if (elCtx.hasCollectionJoin()) {
            throw new QueryRuleException("Field paths of collection '" + plan.dtoField()
                    + "' must not traverse another collection; declare it as a nested @ProjectedCollection");
        }

        // Optional "active only" filter on the element: disableDate IS NULL OR disableDate > now
        Predicate activePredicate = null;
        if (!plan.activeField().isBlank()) {
            activePredicate = stillActive(cb, resolveRelative(elCtx, el, plan.activeField(), plan), plan);
        }

        for (Tuple row : execute(cq, root, ownerIdPath, ownerIds, selections, orders, budget, plan, activePredicate)) {
            Map<String, Object> values = new HashMap<>();
            for (int i = 0; i < element.scalars().size(); i++) {
                ScalarField sf = element.scalars().get(i);
                values.put(sf.dtoField(), adapt(row.get(firstScalarColumn + i), sf.type(),
                        plan.dtoField() + "." + sf.dtoField()));
            }
            Object elementId = idColumn >= 0 ? row.get(idColumn) : null;
            out.computeIfAbsent(row.get(0), k -> new ArrayList<>())
                    .add(CollectionGraphAssembler.ElementRow.dto(elementId, values));
        }
        return new CollectionGraphAssembler.FetchedLevel(elementIdAttr.isPresent() ? elementType : null, out);
    }

    private List<Tuple> execute(CriteriaQuery<Tuple> cq, Root<?> root, Path<Object> ownerIdPath,
                                List<Object> ownerIds, List<Selection<?>> selections,
                                List<Order> orders, RowBudget budget, CollectionPlan plan,
                                Predicate extraPredicate) {
        CriteriaBuilder cb = em.getCriteriaBuilder();
        cq.multiselect(selections);
        Predicate where = ownerIdPath.in(ownerIds);
        if (extraPredicate != null) {
            where = cb.and(where, extraPredicate);
        }
        cq.where(where);
        cq.orderBy(orders);
        TypedQuery<Tuple> query = em.createQuery(cq);
        query.setMaxResults(budget.fetchLimit()); // remaining + 1, to detect overflow without reading it all
        List<Tuple> rows = query.getResultList();
        budget.consume(rows.size(), plan.dtoField());
        return rows;
    }

    // ------------------------------------------------------------------ path resolution

    /** Last segment is joined (and selected as the join itself) if it is a collection of basics. */
    private Expression<?> resolveLeaf(JoinContext ctx, From<?, ?> root, String path) {
        int dot = path.lastIndexOf('.');
        From<?, ?> parent = dot < 0 ? root : ctx.resolveFrom(root, path.substring(0, dot), JoinType.INNER);
        String last = path.substring(dot + 1);
        if (paths.attribute(parent.getJavaType(), last).isCollection()) {
            return ctx.resolveFrom(root, path, JoinType.INNER);
        }
        return parent.get(last);
    }

    private void requireCollectionAttribute(JoinContext ctx, From<?, ?> root, CollectionPlan plan) {
        String path = plan.path();
        int dot = path.lastIndexOf('.');
        From<?, ?> parent = dot < 0 ? root : ctx.resolveFrom(root, path.substring(0, dot), JoinType.INNER);
        if (!paths.attribute(parent.getJavaType(), path.substring(dot + 1)).isCollection()) {
            throw new QueryRuleException("'" + path + "' (field '" + plan.dtoField()
                    + "') is not a to-many association or element collection");
        }
    }

    private Path<?> resolveRelative(JoinContext elCtx, From<?, ?> el, String path, CollectionPlan plan) {
        try {
            return elCtx.resolve(el, path);
        } catch (IllegalArgumentException ex) {
            throw new QueryRuleException("Invalid path '" + path + "' in collection '"
                    + plan.dtoField() + "': " + ex.getMessage(), ex);
        }
    }

    /** {@code disableDate IS NULL OR disableDate > now}. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Predicate stillActive(CriteriaBuilder cb, Path<?> disableDate, CollectionPlan plan) {
        Class<?> type = disableDate.getJavaType();
        Comparable now;
        if (type == LocalDateTime.class) {
            now = LocalDateTime.now(clock);
        } else if (type == LocalDate.class) {
            now = LocalDate.now(clock);
        } else if (type == Instant.class) {
            now = clock.instant();
        } else if (type == OffsetDateTime.class) {
            now = OffsetDateTime.now(clock);
        } else if (type == ZonedDateTime.class) {
            now = ZonedDateTime.now(clock);
        } else {
            throw new QueryRuleException("activeField '" + plan.activeField() + "' of collection '"
                    + plan.dtoField() + "' must be a java.time date or date-time but is " + type.getSimpleName());
        }
        return cb.or(cb.isNull(disableDate), cb.greaterThan((Path<Comparable>) disableDate, now));
    }

    // ------------------------------------------------------------------ values

    private Object adapt(Object value, Class<?> target, String where) {
        try {
            return values.adapt(value, target);
        } catch (RuntimeException ex) {
            throw new QueryRuleException("Cannot convert " + value.getClass().getSimpleName() + " to "
                    + target.getSimpleName() + " for '" + where + "'", ex);
        }
    }

    /** Per-request, thread-confined counter of child rows read. */
    private static final class RowBudget {
        private final int max;
        private int used;

        RowBudget(int max) {
            this.max = max;
        }

        int fetchLimit() {
            return (int) Math.min(Integer.MAX_VALUE, (long) (max - used) + 1);
        }

        void consume(int rows, String field) {
            used += rows;
            if (used > max) {
                throw new QueryRuleException("Collection '" + field + "' exceeds the maximum of " + max
                        + " child rows per request (setting spec.max-collection-rows). "
                        + "Request a smaller page or narrow the filter.");
            }
        }
    }
}