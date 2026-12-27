package ir.sinqro.enigma.quarkus;

import ir.sinqro.enigma.engine.QueryEngine;
import ir.sinqro.enigma.external.ExternalAttribute;
import ir.sinqro.enigma.grouping.HierarchyGrouping;
import ir.sinqro.enigma.model.FilterGroup;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.LogicalOperator;
import ir.sinqro.enigma.model.PageResponse;
import ir.sinqro.enigma.model.QueryRequest;
import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Base class of a bean that answers {@link QueryRequest}s for one entity.
 * <pre>{@code
 * @ApplicationScoped
 * public class PersonQueryService extends QueryService<Person, Long, PersonDto> {
 *     public PersonQueryService() {
 *         super(PersonDto.class);
 *     }
 * }
 * }</pre>
 * The entity is known from the DTO, so no repository is needed. Queries use the default persistence
 * unit.
 *
 * @param <T>  entity
 * @param <ID> id of the entity
 * @param <D>  default result type: a DTO annotated with {@code @DtoMapper}, or the entity
 */
public abstract class QueryService<T, ID, D> {

    private final Class<D> dtoClass;

    @Inject
    QueryEngine engine;

    @Inject
    ResponseUtils responseUtils;

    protected QueryService(Class<D> dtoClass) {
        this.dtoClass = Objects.requireNonNull(dtoClass, "dtoClass must not be null");
    }

    /** Fails when the bean is created if the DTO was compiled without the annotation processor. */
    @PostConstruct
    void requireMetadata() {
        engine.requireMetadata(dtoClass);
    }

    /**
     * Restriction and default order that apply to every query, e.g. a soft-delete flag or a tenant.
     * It is evaluated per request, uses entity paths, and is not limited to the fields of the DTO.
     */
    protected QueryRequest internalFilter() {
        return QueryRequest.of(null);
    }

    /**
     * Hierarchy every page is grouped by (see {@link HierarchyGrouping}); {@code null} (default) for
     * no grouping. With a grouping, rows are ordered by the group path first, then by the client
     * sort, the {@link #internalFilter() internal} sort and the entity id. Sorting through a to-many
     * association is rejected in this mode.
     */
    protected HierarchyGrouping grouping() {
        return null;
    }

    /**
     * Attributes that are not in the database, by which clients can filter and sort as if they were fields:
     * <pre>{@code
     * @Override
     * protected Collection<ExternalAttribute<?>> externalAttributes() {
     *     return List.of(ExternalAttribute.flag("online", sessions::keySet));
     * }
     * }</pre>
     * {@link #internalFilter()} can use them too. They hide fields of the same name.
     */
    protected Collection<ExternalAttribute<?>> externalAttributes() {
        return List.of();
    }

    /** Runs a client request; {@code null} returns the first page of everything. */
    @Transactional
    public PageResponse<D> query(QueryRequest request) {
        return queryAs(request, dtoClass);
    }

    /** {@link #query} in the shape defined by the {@link ResponseUtils} bean. */
    @Transactional
    public Map<String, Object> queryPageable(QueryRequest request) {
        return responseUtils.getResponsePageable(query(request));
    }

    /**
     * Runs a client request with another result type.
     *
     * @param dtoOrEntity a DTO annotated with {@code @DtoMapper}, or the entity class. It declares
     *                    the fields a client may filter and sort by, so it is never optional.
     */
    @Transactional
    public <X> PageResponse<X> queryAs(QueryRequest request, Class<X> dtoOrEntity) {
        return execute(request, dtoOrEntity, externalAttributes());
    }

    /**
     * {@link #queryAs(QueryRequest, Class)} with further external attributes, which replace those of
     * {@link #externalAttributes()} with the same name. Use it with an {@link ExternalAttribute#snapshot()}
     * where the response, or the next page, has to agree with the query.
     */
    @Transactional
    public <X> PageResponse<X> queryAs(QueryRequest request, Class<X> dtoOrEntity,
                                       Collection<? extends ExternalAttribute<?>> attributes) {
        List<ExternalAttribute<?>> all = new ArrayList<>(externalAttributes());
        all.addAll(attributes);
        return execute(request, dtoOrEntity, all);
    }

    private <X> PageResponse<X> execute(QueryRequest request, Class<X> dtoOrEntity,
                                        Collection<ExternalAttribute<?>> external) {
        Objects.requireNonNull(dtoOrEntity, "dtoOrEntity must not be null: it declares the fields a client may use");
        return engine.query(request, internalFilter(), grouping(), dtoOrEntity, external);
    }

    /** {@code AND} of all given filters; {@code null} if there is none. */
    protected FilterNode mergeFilters(FilterNode original, List<FilterNode> extras) {
        List<FilterNode> all = new ArrayList<>(extras);
        if (original != null) {
            all.add(original);
        }
        if (all.isEmpty()) {
            return null;
        }
        return all.size() == 1 ? all.get(0) : new FilterGroup(LogicalOperator.AND, all);
    }

    /** {@code request} with an additional condition. */
    protected QueryRequest mergeFilter(QueryRequest request, FilterNode extra) {
        return new QueryRequest(mergeFilters(request.filter(), List.of(extra)), request.sort(), request.page());
    }
}
