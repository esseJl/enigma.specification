package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.lifecycle.DisabledFilters;
import ir.sinqro.enigma.lifecycle.QueryLifecycle;
import ir.sinqro.enigma.lifecycle.ResultContext;
import ir.sinqro.enigma.metadata.MetadataRegistry;
import ir.sinqro.enigma.model.PageRequest;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.hibernate.Session;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Executes {@link QueryLifecycle}s with Hibernate ORM. This is the part shared by the framework
 * integrations; applications normally use the {@code QueryLifecycleExecutor} of their framework, which
 * adds the transaction.
 *
 * <h2>Concurrency</h2>
 * Immutable and thread-safe, provided that the entity manager is a proxy that delegates to the
 * persistence context of the calling thread, as those injected by Spring and Quarkus do. Everything
 * that changes during an execution is created by {@link #execute} and never leaves its thread.
 */
public final class QueryLifecycleEngine {

    /** What executions share. All of it is thread-safe. */
    record Collaborators(MetadataRegistry registry, PathResolver paths, ValueConverter values,
                         ComparisonBuilder comparisons, ExternalComparisons externalComparisons,
                         CollectionSubqueries subqueries, QuerySettings settings) {
    }

    private final EntityManager em;
    private final Collaborators shared;

    public QueryLifecycleEngine(EntityManager em, MetadataRegistry registry, ValueConverter values,
                                QuerySettings settings) {
        this.em = Objects.requireNonNull(em, "em must not be null");
        Objects.requireNonNull(registry, "registry must not be null");
        Objects.requireNonNull(values, "values must not be null");
        Objects.requireNonNull(settings, "settings must not be null");
        PathResolver paths = new PathResolver(em);
        this.shared = new Collaborators(registry, paths, values, new ComparisonBuilder(values),
                new ExternalComparisons(values), new CollectionSubqueries(paths, settings), settings);
    }

    /**
     * Runs all stages. Call it within a transaction, or with an open persistence context.
     *
     * @param request untrusted request, or {@code null} for the first page of everything
     */
    public <D, R> R execute(QueryRequest request, QueryLifecycle<D, R> lifecycle) {
        Objects.requireNonNull(lifecycle, "lifecycle must not be null");
        QueryRequest received = request != null ? request : QueryRequest.of(null);
        Map<String, Object> attributes = new HashMap<>();

        FilterStage filters = new FilterStage(received, attributes, shared.settings());
        lifecycle.filter(filters);
        RequestPlan plan = filters.finish();
        DisabledFilters disabled = new DisabledFilterMap(plan.disabled(), shared.values());

        Session session = em.unwrap(Session.class);
        ProjectionStage projection = new ProjectionStage(received, attributes, disabled, plan.external(), session,
                shared);
        lifecycle.project(projection);
        PreparedQuery query = projection.finish(plan);

        PageRequest page = plan.page();
        List<Tuple> rows = query.fetch(page);
        long total = Paging.isLastPage(page, rows.size())
                ? Paging.totalOfLastPage(page, rows.size())
                : query.count().getAsLong();

        ResultStage result = new ResultStage(received, attributes, disabled, session);
        try {
            List<D> content = lifecycle.mapAll(rows, result);
            return lifecycle.respond(PageResponse.of(content, total, page), result);
        } finally {
            result.close();
        }
    }

    private static final class ResultStage extends Stage implements ResultContext {
        private final DisabledFilters disabledFilters;
        private final Session session;

        ResultStage(QueryRequest request, Map<String, Object> attributes, DisabledFilters disabledFilters,
                    Session session) {
            super(request, attributes);
            this.disabledFilters = disabledFilters;
            this.session = session;
        }

        @Override
        public DisabledFilters disabledFilters() {
            return disabledFilters;
        }

        @Override
        public Session session() {
            requireOpen();
            return session;
        }
    }
}
