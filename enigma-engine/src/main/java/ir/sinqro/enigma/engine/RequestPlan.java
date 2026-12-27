package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.lifecycle.DisabledFilter;
import ir.sinqro.enigma.model.PageRequest;
import ir.sinqro.enigma.model.SortDirection;

import java.util.List;
import java.util.Set;

/**
 * Outcome of stage 1: what is to be applied to the query. Belongs to one execution.
 *
 * @param filter       {@code null} if there is none
 * @param allowed      paths the client may use in addition to what the query selects
 * @param allowedTypes DTOs and entities whose fields the client may use
 * @param external     attributes that are not in the database
 */
record RequestPlan(Term filter, List<Sorting> sorts, PageRequest page, Set<String> allowed,
                   List<Class<?>> allowedTypes, List<DisabledFilter> disabled,
                   ExternalAttributes external) {

    RequestPlan {
        sorts = List.copyOf(sorts);
        allowed = Set.copyOf(allowed);
        allowedTypes = List.copyOf(allowedTypes);
        disabled = List.copyOf(disabled);
    }

    /** @param trusted whether the field was chosen by the application instead of the client */
    record Sorting(String field, boolean trusted, SortDirection direction) {
    }
}
