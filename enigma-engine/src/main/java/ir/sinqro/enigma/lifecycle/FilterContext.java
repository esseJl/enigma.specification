package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.external.ExternalAttribute;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.PageRequest;
import ir.sinqro.enigma.model.SortRequest;

import java.util.List;

/**
 * Stage 1: the filters, the order and the page of the request, before they are applied.
 *
 * <h2>Which fields a client may use</h2>
 * The request comes from a client, so a field name is not simply taken as an entity path; otherwise a
 * client could probe attributes that the query does not return. A filter or sort is applied if its
 * field
 * <ul>
 *   <li>was mapped by {@link #rename} or {@link FilterCondition#rename},</li>
 *   <li>is selected by the query: by name, or as a path from the first root through to-one
 *       associations,</li>
 *   <li>is the name of an {@link #external external attribute},</li>
 *   <li>is listed in {@link #allow}, or belongs to a class given to {@link #allowFieldsOf}.</li>
 * </ul>
 * Any other field is rejected with a {@code QueryRuleException}. Disabled filters are not checked.
 */
public interface FilterContext extends ExecutionContext {

    /**
     * All conditions of the filter tree, from left to right. The objects are live: changing one
     * changes what is applied.
     */
    List<FilterCondition> conditions();

    /** The conditions on {@code field}; empty if there is none. */
    List<FilterCondition> conditions(String field);

    /**
     * Makes every condition and sort on {@code field} refer to {@code target}: a selected name, an
     * entity path such as {@code "publisher.name"}, or a path that starts with an alias such as
     * {@code "p.name"}. Has no effect if the request does not use the field.
     */
    FilterContext rename(String field, String target);

    /**
     * Disables every condition on the given fields. They are not applied, but can be read in the next
     * stages through {@link ProjectionContext#disabledFilters()}. Has no effect on fields the request
     * does not use.
     */
    FilterContext disable(String... fields);

    /** Lets the client filter and sort by the given entity paths, or paths that start with an alias. */
    FilterContext allow(String... paths);

    /**
     * Lets the client filter and sort by the fields of a class annotated with {@code @DtoMapper}, or of
     * an entity, under the same rules as in a simple query: names are mapped to paths and disabled
     * fields are rejected.
     */
    FilterContext allowFieldsOf(Class<?> dtoOrEntity);

    /**
     * Declares attributes that are not in the database. The client can filter and sort by their names, and so
     * can {@link #add}, {@link #rename} and the next stage. They hide fields of the same name; of several
     * attributes with the same name, the last one counts.
     * <p>
     * Without {@code keyedBy}, the key is the id of the first root. With native SQL, {@code keyedBy} has to name a
     * declared column. If the query groups its rows, sorting requires a key that is grouped.
     */
    FilterContext external(ExternalAttribute<?>... attributes);

    /**
     * Adds a restriction of the application, combined with {@code AND}. Its fields are names or paths
     * as in {@link #rename}, without any check.
     */
    FilterContext add(FilterNode restriction);

    /** Sort fields of the request, after any {@link #rename}. */
    List<SortRequest> sort();

    /** Replaces the sort fields of the request. */
    FilterContext sort(List<SortRequest> sort);

    PageRequest page();

    /** Replaces the page of the request. */
    FilterContext page(PageRequest page);
}
