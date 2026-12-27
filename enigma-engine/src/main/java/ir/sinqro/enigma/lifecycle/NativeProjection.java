package ir.sinqro.enigma.lifecycle;

import jakarta.data.Sort;

/**
 * Stage 2 with native SQL. The statement of the application becomes a derived table, so that filters,
 * order, page and total are applied to its columns:
 * <pre>{@code
 * select q.id, q.sales from ( <sql> ) q where q.sales >= ? order by q.sales desc, q.id
 * }</pre>
 * Values belong into parameters, never into the text of the statement.
 */
public interface NativeProjection {

    /**
     * Declares a column of the statement. The columns form the tuple in the order of declaration, and
     * the client may filter and sort by them.
     *
     * @param name column label in the statement, an ordinary SQL identifier. It is not quoted.
     * @param type Java type of the values
     */
    NativeProjection column(String name, Class<?> type);

    /** Sets the parameter {@code :name} of the statement, like {@link ProjectionContext#parameter}. */
    NativeProjection parameter(String name, Object value);

    /** Default order, applied after the one of the client. Properties are names of columns. */
    NativeProjection orderBy(Sort<?>... sorts);

    /**
     * Columns that identify a row. They complete the order, which makes it the same for every page.
     * Without a key, all declared columns whose type is {@link Comparable} are used.
     */
    NativeProjection key(String... columns);

    /**
     * Entities whose tables the statement reads. Hibernate then writes only their pending changes to
     * the database before the query, instead of all.
     */
    NativeProjection synchronize(Class<?>... entities);
}
