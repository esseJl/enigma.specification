package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.lifecycle.ExecutionContext;
import ir.sinqro.enigma.model.QueryRequest;

import java.util.Map;

/**
 * What the contexts of an execution share. A context is closed at the end of its stage, so that a
 * reference kept by the application fails instead of changing a query that is already running.
 */
abstract class Stage implements ExecutionContext {

    private final QueryRequest request;
    private final Map<String, Object> attributes;
    private volatile boolean closed;

    Stage(QueryRequest request, Map<String, Object> attributes) {
        this.request = request;
        this.attributes = attributes;
    }

    @Override
    public QueryRequest request() {
        return request;
    }

    @Override
    public Map<String, Object> attributes() {
        requireOpen();
        return attributes;
    }

    final void close() {
        closed = true;
    }

    final void requireOpen() {
        if (closed) {
            throw new IllegalStateException("A lifecycle context can only be used during its stage");
        }
    }
}
