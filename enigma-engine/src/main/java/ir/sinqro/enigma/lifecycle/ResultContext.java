package ir.sinqro.enigma.lifecycle;

import org.hibernate.Session;

/** Stage 3: what else is known when the rows are mapped. */
public interface ResultContext extends ExecutionContext {

    /** The conditions that were disabled in stage 1. */
    DisabledFilters disabledFilters();

    /** The session of the current transaction, for further queries. */
    Session session();
}
