package ir.sinqro.enigma.lifecycle;

import ir.sinqro.enigma.model.FilterNode;
import jakarta.data.Sort;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Selection;
import org.hibernate.Session;
import org.hibernate.query.SelectionQuery;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaQuery;
import org.hibernate.query.criteria.JpaJoin;
import org.hibernate.query.criteria.JpaPath;
import org.hibernate.query.criteria.JpaRoot;

import java.util.function.Consumer;

/**
 * Stage 2: the query. There are three ways to write it:
 * <ul>
 *   <li>With Hibernate's Criteria API. The methods here are shortcuts for frequent steps and add to
 *       {@link #criteriaQuery()}; everything else is available on that object and on
 *       {@link #criteriaBuilder()}, and both ways can be mixed.</li>
 *   <li>With HQL. {@link #hqlQuery} translates a statement into the same criteria query, so all methods
 *       here can be used to extend it.</li>
 *   <li>With SQL, see {@link #nativeQuery}.</li>
 * </ul>
 *
 * <h2>Paths</h2>
 * A path is a chain of attributes such as {@code "publisher.name"}. It starts at an alias if its first
 * segment is one, and at the first root otherwise. Missing to-one associations on the way are joined
 * with {@code LEFT JOIN}.
 *
 * <h2>What is added after this stage</h2>
 * <ul>
 *   <li>The enabled filters of the request. As in a simple query, a filter through a to-many
 *       association selects the entities of which any element matches, and does not depend on joins of
 *       this query. To restrict the rows of such a join, rename the field to a path that starts with
 *       its alias.</li>
 *   <li>The order of the client, followed by the one given here and by whatever makes the order
 *       unique: the grouped expressions, the selection of a {@code distinct} query, or the ids of the
 *       roots and of the joined collections.</li>
 *   <li>The page, and the total if it does not follow from the page.</li>
 * </ul>
 */
public interface ProjectionContext extends ExecutionContext {

    /** The conditions that were disabled in stage 1. */
    DisabledFilters disabledFilters();

    HibernateCriteriaBuilder criteriaBuilder();

    /** The query that everything here adds to. After {@link #hqlQuery} it contains the HQL statement. */
    JpaCriteriaQuery<Tuple> criteriaQuery();

    /** The session of the current transaction. */
    Session session();

    // ------------------------------------------------------------------ HQL and SQL

    /**
     * Starts with an HQL statement instead of an empty query:
     * <pre>{@code
     * query.hqlQuery("""
     *         select p.name as publisher, count(b) as books
     *           from Book b left join b.publisher p
     *          where b.price > :least
     *          group by p.name""")
     *      .parameter("least", 10);
     * }</pre>
     * The rest of this context then refers to that statement. Its aliases can be used in paths, such as
     * {@code "p.name"}, and the client can filter and sort by what it selects, under the alias given with
     * {@code as}. {@link #select}, {@link #where}, {@link #join} and the other methods extend it.
     * <p>
     * A set operation such as {@code union}, and a statement with its own {@code limit}, {@code offset} or
     * {@code fetch}, becomes a derived table: the request, and whatever is added here, applies to its
     * result. All elements it selects need an alias then, and its aliases cannot be used in paths. The
     * order of a set operation has to be written after parentheses: {@code (... union ...) order by name}.
     * <p>
     * A path such as {@code b.publisher.name} is an inner join in HQL and leaves out books without a
     * publisher; use {@code left join} to keep them. Collections cannot be fetched together with a page.
     * <p>
     * Values belong into {@linkplain #parameter parameters}, never into the text of the statement.
     *
     * @param hql a {@code select} statement with named parameters; without a {@code select} clause, it
     *            selects its entity
     * @throws IllegalArgumentException if the statement is not valid
     * @throws IllegalStateException if something was added to the query before
     */
    ProjectionContext hqlQuery(String hql);

    /**
     * Uses native SQL. Cannot be combined with HQL or the Criteria API.
     *
     * @param sql a {@code select} statement without a trailing semicolon
     */
    NativeProjection nativeQuery(String sql);

    /**
     * Sets the named parameter {@code :name} of an HQL or SQL statement, or one created with
     * {@code criteriaBuilder().parameter(type, name)}, for the page and for the total.
     *
     * @param value the value, or a collection for an {@code in} condition
     */
    ProjectionContext parameter(String name, Object value);

    // ------------------------------------------------------------------ roots, joins, paths

    /** Adds a root. The first one is the base of the query: paths without an alias start there. */
    <T> JpaRoot<T> from(Class<T> entity);

    /** Adds a root with an alias. */
    <T> JpaRoot<T> from(Class<T> entity, String alias);

    /** Inner join along a path, for example {@code join("b.publisher", "p")}. */
    <X, Y> JpaJoin<X, Y> join(String path, String alias);

    /** Joins the last segment of a path. */
    <X, Y> JpaJoin<X, Y> join(String path, String alias, JoinType type);

    /** Gives an alias to a root or join that was created with the Criteria API itself. */
    <F extends From<?, ?>> F alias(String alias, F from);

    /** The root or join with the given alias. */
    From<?, ?> from(String alias);

    /** The attribute at the end of a path, for example {@code path("user.name")}. */
    <Y> JpaPath<Y> path(String path);

    // ------------------------------------------------------------------ selection

    /** Adds to the selection. Without any selection, the first root is selected. */
    ProjectionContext select(Selection<?>... selections);

    /**
     * Adds to the selection under a name, by which the row can be read and the client can filter and
     * sort.
     */
    ProjectionContext select(String name, Expression<?> expression);

    /**
     * Like {@link #select(String, Expression)}, and states that the expression is an aggregate, so that
     * filters on it become part of the {@code HAVING} clause. Aggregates known to Hibernate, such as
     * {@code cb.count(book)}, are recognized by {@code select} too; those of the database, called with
     * {@code cb.function(...)}, are not.
     */
    ProjectionContext aggregate(String name, Expression<?> expression);

    ProjectionContext distinct(boolean distinct);

    // ------------------------------------------------------------------ restrictions

    /** Adds conditions, combined with {@code AND}. */
    ProjectionContext where(Predicate... predicates);

    /** Adds a condition, combined with {@code AND}. */
    ProjectionContext where(Expression<Boolean> condition);

    /**
     * Adds conditions written with {@link ir.sinqro.enigma.query.Filters}, combined with {@code AND}.
     * Fields are selected names or paths.
     */
    ProjectionContext where(FilterNode filter);

    ProjectionContext groupBy(Expression<?>... expressions);

    /** Adds conditions on groups, combined with {@code AND}. */
    ProjectionContext having(Predicate... predicates);

    /** Adds a condition on groups, combined with {@code AND}. */
    ProjectionContext having(Expression<Boolean> condition);

    /** Default order, applied after the one of the client. */
    ProjectionContext orderBy(Order... orders);

    /** Default order by selected names or paths, applied after the one of the client. */
    ProjectionContext orderBy(Sort<?>... sorts);

    // ------------------------------------------------------------------ execution

    /**
     * Sets options of the query that reads the page, such as a timeout, a fetch size or a comment. Values
     * of parameters are set with {@link #parameter}, because the total needs them too.
     */
    ProjectionContext customize(Consumer<? super SelectionQuery<Tuple>> customizer);
}
