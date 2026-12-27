package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.model.QueryRequest;

import java.util.Map;

/** What all stages of an execution have in common. Belongs to one execution and is not thread-safe. */
public interface ExecutionContext {

    /** The request as it was received; never {@code null}, and not affected by {@link FilterContext}. */
    QueryRequest request();

    /** Values the application passes from one stage to the next. Empty at the start of an execution. */
    Map<String, Object> attributes();
}
