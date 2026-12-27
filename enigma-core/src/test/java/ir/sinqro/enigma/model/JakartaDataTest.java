package ir.sinqro.enigma.model;

import ir.sinqro.enigma.query.Filters;
import jakarta.data.Order;
import jakarta.data.Sort;
import jakarta.data.page.Page;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The request model and Jakarta Data describe the same pages and orders. */
class JakartaDataTest {

    @Test
    void pagesAreCountedFromOneInJakartaData() {
        assertEquals(new PageRequest(0, 10), PageRequest.from(jakarta.data.page.PageRequest.ofSize(10)));
        assertEquals(new PageRequest(2, 5), PageRequest.from(jakarta.data.page.PageRequest.ofPage(3, 5, true)));

        jakarta.data.page.PageRequest page = new PageRequest(2, 5).toJakartaData();
        assertEquals(3, page.page());
        assertEquals(5, page.size());
        assertTrue(page.requestTotal());
        assertEquals(new PageRequest(2, 5), PageRequest.from(page));
    }

    @Test
    void rejectsPagesThatCannotBeExpressed() {
        jakarta.data.page.PageRequest cursor = jakarta.data.page.PageRequest.ofSize(5)
                .afterCursor(jakarta.data.page.PageRequest.Cursor.forKey(1L));
        assertThrows(IllegalArgumentException.class, () -> PageRequest.from(cursor));
        assertThrows(IllegalArgumentException.class,
                () -> PageRequest.from(jakarta.data.page.PageRequest.ofSize(100_000)));
        assertThrows(ArithmeticException.class,
                () -> PageRequest.from(jakarta.data.page.PageRequest.ofPage(Long.MAX_VALUE)));
    }

    @Test
    void convertsSorts() {
        assertEquals(SortRequest.asc("name"), SortRequest.from(Sort.asc("name")));
        assertEquals(SortRequest.desc("name"), SortRequest.from(Sort.desc("name")));
        assertEquals(Sort.desc("name"), SortRequest.desc("name").toJakartaData());
        assertThrows(IllegalArgumentException.class, () -> SortRequest.from(Sort.ascIgnoreCase("name")));
    }

    @Test
    void buildsRequests() {
        FilterNode filter = Filters.eq("name", "x");
        assertEquals(new QueryRequest(filter, List.of(SortRequest.asc("a"), SortRequest.desc("b")), new PageRequest(1, 7)),
                QueryRequest.of(filter, jakarta.data.page.PageRequest.ofPage(2, 7, true),
                        Order.by(Sort.asc("a"), Sort.desc("b"))));
        assertEquals(List.of(), QueryRequest.of(null, jakarta.data.page.PageRequest.ofSize(5), null).sort());
    }

    @Test
    void convertsResponses() {
        Page<String> page = PageResponse.of(List.of("c", "d"), 5, new PageRequest(1, 2)).toJakartaData();
        assertEquals(List.of("c", "d"), page.content());
        assertEquals(5, page.totalElements());
        assertEquals(3, page.totalPages());
        assertEquals(2, page.pageRequest().page());
        assertTrue(page.hasNext());
        assertTrue(page.hasPrevious());
        assertFalse(PageResponse.of(List.of("e"), 5, new PageRequest(2, 2)).toJakartaData().hasNext());
    }
}
