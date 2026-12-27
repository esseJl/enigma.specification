package ir.sinqro.enigma.model;

import jakarta.data.Sort;

import java.util.Objects;

public record SortRequest(String field, SortDirection direction) {

    public SortRequest {
        Objects.requireNonNull(field);
        Objects.requireNonNull(direction);

        if (field.isBlank()) {
            throw new IllegalArgumentException(
                    "field must not be blank");
        }
    }

    public static SortRequest asc(
            String field) {
        return new SortRequest(
                field,
                SortDirection.ASC);
    }

    public static SortRequest desc(
            String field) {
        return new SortRequest(
                field,
                SortDirection.DESC);
    }

    /** @throws IllegalArgumentException if {@code sort} ignores case, which a request cannot express */
    public static SortRequest from(Sort<?> sort) {
        if (sort.ignoreCase()) {
            throw new IllegalArgumentException("Sorting by '" + sort.property() + "' cannot ignore case");
        }
        return new SortRequest(sort.property(), sort.isAscending() ? SortDirection.ASC : SortDirection.DESC);
    }

    public <T> Sort<T> toJakartaData() {
        return direction == SortDirection.ASC ? Sort.asc(field) : Sort.desc(field);
    }
}
