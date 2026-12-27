package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.model.PageRequest;

/** Arithmetic of offset pagination. */
final class Paging {

    private Paging() {
    }

    static int offset(PageRequest page) {
        long offset = (long) page.page() * page.size();
        if (offset > Integer.MAX_VALUE) {
            throw new QueryRuleException("Requested page is out of range (offset " + offset + ")");
        }
        return (int) offset;
    }

    /** Whether the page itself shows where the result ends, so that nothing needs to be counted. */
    static boolean isLastPage(PageRequest page, int rows) {
        return rows < page.size() && (rows > 0 || page.page() == 0);
    }

    static long totalOfLastPage(PageRequest page, int rows) {
        return (long) page.page() * page.size() + rows;
    }
}
