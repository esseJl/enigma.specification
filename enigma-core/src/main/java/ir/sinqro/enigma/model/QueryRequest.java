package ir.sinqro.enigma.model;

import jakarta.data.Order;

import java.util.List;

public record QueryRequest(FilterNode filter, List<SortRequest> sort, PageRequest page) {

    public QueryRequest {
        sort = sort == null ? List.of() : List.copyOf(sort);
        page = page == null ? PageRequest.firstPage() : page;
    }

    public static QueryRequest of(FilterNode filter) {
        return new QueryRequest(
                filter,
                List.of(),
                PageRequest.firstPage());
    }

    /**
     * A request with the page and order of a Jakarta Data repository method.
     *
     * @param order sort criteria by field name, or {@code null}
     */
    public static QueryRequest of(FilterNode filter, jakarta.data.page.PageRequest page, Order<?> order) {
        List<SortRequest> sort = order == null ? List.of()
                : order.sorts().stream().map(SortRequest::from).toList();
        return new QueryRequest(filter, sort, PageRequest.from(page));
    }
}
