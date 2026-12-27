package ir.sinqro.enigma.service;

import ir.sinqro.enigma.engine.QueryLifecycleEngine;
import ir.sinqro.enigma.lifecycle.QueryLifecycle;
import ir.sinqro.enigma.model.QueryRequest;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * Executes {@link QueryLifecycle}s, each in a read-only transaction. A bean of this type is
 * auto-configured; inject it where the query is needed:
 * <pre>{@code
 * @Service
 * class SalesService {
 *     private final QueryLifecycleExecutor executor;
 *     private final PublisherSales publisherSales = new PublisherSales(); // or a bean
 *
 *     PageResponse<PublisherSalesDto> sales(QueryRequest request) {
 *         return executor.execute(request, publisherSales);
 *     }
 * }
 * }</pre>
 * Thread-safe; an execution shares nothing with others. It joins the transaction of the caller if
 * there is one.
 */
public class QueryLifecycleExecutor {

    private final QueryLifecycleEngine engine;

    public QueryLifecycleExecutor(QueryLifecycleEngine engine) {
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
    }

    /**
     * Runs all stages of {@code lifecycle}.
     *
     * @param request request of the client; {@code null} for the first page of everything
     * @throws ir.sinqro.enigma.exception.QueryRuleException if the client asks for something that is
     *         not allowed or cannot be understood
     */
    @Transactional(readOnly = true)
    public <D, R> R execute(QueryRequest request, QueryLifecycle<D, R> lifecycle) {
        return engine.execute(request, lifecycle);
    }
}
