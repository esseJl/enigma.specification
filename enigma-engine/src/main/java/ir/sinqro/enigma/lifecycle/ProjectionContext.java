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
 * Stage 2: the query. The methods here are shortcuts for frequent steps and add to
 * {@link #criteriaQuery()}; everything else in Hibernate's Criteria API is available on that object and
 * on {@link #criteriaBuilder()}, and both ways can be mixed.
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

    JpaCriteriaQuery<Tuple> criteriaQuery();

    /** The session of the current transaction. */
    Session session();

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
     * Like {@link #select(String, Expression)}, for an aggregate such as {@code cb.count(book)}: filters
     * on it become part of the {@code HAVING} clause.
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
     * Uses native SQL instead of the Criteria API. Cannot be combined with roots and selections.
     *
     * @param sql a {@code select} statement without a trailing semicolon
     */
    NativeProjection nativeQuery(String sql);

    /** Sets options of the query that reads the page, such as a timeout, a fetch size or a comment. */
    ProjectionContext customize(Consumer<? super SelectionQuery<Tuple>> customizer);
}
