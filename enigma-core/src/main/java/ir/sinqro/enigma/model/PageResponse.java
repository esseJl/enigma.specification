package ir.sinqro.enigma.model;

import jakarta.data.page.Page;
import jakarta.data.page.impl.PageRecord;

import java.util.List;

public record PageResponse<T>(List<T> result, long count, int page, int size, int totalPages) {

    public PageResponse {
        result = result == null ? List.of() : List.copyOf(result);
        if (count < 0) {
            throw new IllegalArgumentException("count must be >= 0");
        }
        if (page < 0) {
            throw new IllegalArgumentException("page must be >= 0");
        }
        if (size <= 0) {
            throw new IllegalArgumentException("size must be > 0");
        }
    }

    public static <T> PageResponse<T> of(List<T> content, long totalElements, PageRequest pageRequest) {
        int size = pageRequest.size();
        int page = pageRequest.page();
        int totalPages = size == 0 ? 0 : (int) Math.ceil((double) totalElements / (double) size);
        return new PageResponse<>(content, totalElements, page, size, totalPages);
    }

    /** This page as a Jakarta Data {@link Page}, for code written against that specification. */
    public Page<T> toJakartaData() {
        return new PageRecord<>(jakarta.data.page.PageRequest.ofPage(page + 1L, size, true), result, count);
    }

    public boolean hasNext() {
        return page + 1 < totalPages;
    }

    public boolean hasPrevious() {
        return page > 0;
    }
}
