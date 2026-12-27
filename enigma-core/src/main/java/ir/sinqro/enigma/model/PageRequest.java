package ir.sinqro.enigma.model;

/**
 * Page of a request, counted from 0.
 * <p>
 * Jakarta Data counts pages from 1; {@link #from} and {@link #toJakartaData} translate between the two.
 */
public record PageRequest(int page, int size) {

    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 1000;

    public PageRequest {
        if (page < 0) {
            throw new IllegalArgumentException("page must be >= 0");
        }

        if (size <= 0) {
            throw new IllegalArgumentException("size must be > 0");
        }

        if (size > MAX_SIZE) {
            throw new IllegalArgumentException("size must be <= " + MAX_SIZE);
        }
    }

    public static PageRequest firstPage() {
        return new PageRequest(0, DEFAULT_SIZE);
    }

    /** The same page as a Jakarta Data page request. The mode must be offset pagination. */
    public static PageRequest from(jakarta.data.page.PageRequest request) {
        if (request.mode() != jakarta.data.page.PageRequest.Mode.OFFSET) {
            throw new IllegalArgumentException("Only offset pagination is supported, not " + request.mode());
        }
        return new PageRequest(Math.toIntExact(request.page() - 1), request.size());
    }

    public jakarta.data.page.PageRequest toJakartaData() {
        return jakarta.data.page.PageRequest.ofPage(page + 1L, size, true);
    }

    public int offset() {
        return Math.multiplyExact(page, size);
    }
}
