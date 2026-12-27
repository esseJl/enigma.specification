package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.model.PageRequest;
import jakarta.persistence.Tuple;
import org.hibernate.query.SelectionQuery;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * A query with everything applied, ready to read a page.
 *
 * @param names index of the selected elements that have a name
 * @param count counts the rows of all pages
 */
record PreparedQuery(SelectionQuery<Tuple> query, Map<String, Integer> names,
                     List<Consumer<? super SelectionQuery<Tuple>>> customizers, LongSupplier count) {

    /** The rows in the order returned by the database. */
    List<Tuple> fetch(PageRequest page) {
        for (Consumer<? super SelectionQuery<Tuple>> customizer : customizers) {
            customizer.accept(query);
        }
        query.setFirstResult(Paging.offset(page));
        query.setMaxResults(page.size());
        return query.getResultList().stream().<Tuple>map(row -> new NamedTuple(row, names)).toList();
    }
}
