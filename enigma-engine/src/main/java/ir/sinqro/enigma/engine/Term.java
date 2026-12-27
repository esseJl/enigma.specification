package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterGroup;
import ir.sinqro.enigma.model.FilterNode;
import ir.sinqro.enigma.model.FilterPredicate;
import ir.sinqro.enigma.model.FilterValue;
import ir.sinqro.enigma.model.LogicalOperator;

import java.util.List;

/** The filter of a lifecycle query after stage 1. Immutable. */
sealed interface Term {

    /**
     * @param field       name, alias path or entity path the condition applies to
     * @param clientField name to use in error messages
     * @param trusted     whether {@code field} was chosen by the application instead of the client
     */
    record Condition(String field, String clientField, boolean trusted, ComparisonOperator operator,
                     FilterValue value) implements Term {
    }

    record Group(LogicalOperator operator, List<Term> children) implements Term {
        public Group {
            children = List.copyOf(children);
        }
    }

    /** A filter written by the application. */
    static Term trusted(FilterNode node) {
        if (node instanceof FilterPredicate p) {
            return new Condition(p.field(), p.field(), true, p.operator(), p.value());
        }
        FilterGroup group = (FilterGroup) node;
        return new Group(group.operator(), group.children().stream().map(Term::trusted).toList());
    }

    /** {@code null} for no terms, and no group around a single one. */
    static Term of(LogicalOperator operator, List<Term> terms) {
        if (terms.isEmpty()) {
            return null;
        }
        return terms.size() == 1 && operator != LogicalOperator.NOT ? terms.get(0) : new Group(operator, terms);
    }
}
