package ir.sinqro.enigma.quarkus;

import io.quarkus.arc.DefaultBean;
import ir.sinqro.enigma.engine.QueryLifecycleEngine;
import ir.sinqro.enigma.lifecycle.QueryLifecycle;
import ir.sinqro.enigma.model.QueryRequest;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

/**
 * Executes {@link QueryLifecycle}s, each in a transaction. Inject it where the query is needed:
 * <pre>{@code
 * @Path("/sales")
 * public class SalesResource {
 *     @Inject
 *     QueryLifecycleExecutor executor;
 *     @Inject
 *     PublisherSales publisherSales; // @ApplicationScoped, implements PageQueryLifecycle<PublisherSalesDto>
 *
 *     @POST
 *     public PageResponse<PublisherSalesDto> sales(QueryRequest request) {
 *         return executor.execute(request, publisherSales);
 *     }
 * }
 * }</pre>
 * Thread-safe; an execution shares nothing with others. It joins the transaction of the caller if
 * there is one, and uses the default persistence unit.
 */
@Singleton
@DefaultBean
public class QueryLifecycleExecutor {

    private final QueryLifecycleEngine engine;

    public QueryLifecycleExecutor(QueryLifecycleEngine engine) {
        this.engine = engine;
    }

    /**
     * Runs all stages of {@code lifecycle}.
     *
     * @param request request of the client; {@code null} for the first page of everything
     * @throws ir.sinqro.enigma.exception.QueryRuleException if the client asks for something that is
     *         not allowed or cannot be understood
     */
    @Transactional
    public <D, R> R execute(QueryRequest request, QueryLifecycle<D, R> lifecycle) {
        return engine.execute(request, lifecycle);
    }
}
