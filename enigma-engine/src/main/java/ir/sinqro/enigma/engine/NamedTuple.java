package ir.sinqro.enigma.engine;

import jakarta.persistence.Tuple;
import jakarta.persistence.TupleElement;

import java.util.List;
import java.util.Map;

/**
 * A row whose elements can also be read by the names given in stage 2. The order of the elements is
 * that of the wrapped tuple. Hibernate's own aliases are not used for the names: criteria paths are
 * cached, so two selections of one path would overwrite each other's alias.
 */
record NamedTuple(Tuple row, Map<String, Integer> names) implements Tuple {

    @Override
    public <X> X get(TupleElement<X> element) {
        return row.get(element);
    }

    @Override
    public <X> X get(String alias, Class<X> type) {
        Integer index = names.get(alias);
        return index != null ? row.get(index, type) : row.get(alias, type);
    }

    @Override
    public Object get(String alias) {
        Integer index = names.get(alias);
        return index != null ? row.get(index) : row.get(alias);
    }

    @Override
    public <X> X get(int index, Class<X> type) {
        return row.get(index, type);
    }

    @Override
    public Object get(int index) {
        return row.get(index);
    }

    @Override
    public Object[] toArray() {
        return row.toArray();
    }

    @Override
    public List<TupleElement<?>> getElements() {
        return row.getElements();
    }
}
