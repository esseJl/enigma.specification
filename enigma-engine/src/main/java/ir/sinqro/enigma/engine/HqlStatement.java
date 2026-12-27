package ir.sinqro.enigma.engine;

import jakarta.persistence.Tuple;
import org.hibernate.QueryException;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaQuery;

/** Translates HQL into a criteria query, to which filters, orders and pages can be added. */
final class HqlStatement {

    private HqlStatement() {
    }

    /**
     * @param hql a {@code select} statement
     * @return a query of its own; it shares nothing with other translations of the same statement
     * @throws IllegalArgumentException if the statement cannot be used, like {@code EntityManager.createQuery}
     */
    static JpaCriteriaQuery<Tuple> translate(String hql, HibernateCriteriaBuilder cb) {
        if (hql == null || hql.isBlank()) {
            throw new IllegalArgumentException("hql must not be blank");
        }
        JpaCriteriaQuery<Tuple> query;
        try {
            query = QueryModel.asTupleQuery(cb.createQuery(hql, Tuple.class));
        } catch (QueryException e) {
            throw new IllegalArgumentException("Not a valid HQL query: " + e.getMessage(), e);
        }
        if (query.getParameters().stream().anyMatch(parameter -> parameter.getPosition() != null)) {
            throw new IllegalArgumentException("Use named parameters such as ':name' instead of positional ones");
        }
        // A condition cannot be added to a union, and one that is added to a query with a limit changes which
        // rows the limit applies to. As a derived table, both are complete before the request is applied.
        return QueryModel.isSetOperation(query) || QueryModel.isLimited(query)
                ? QueryModel.asDerivedTable(query) : query;
    }
}
