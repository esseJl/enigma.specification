package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import ir.sinqro.enigma.model.ComparisonOperator;
import ir.sinqro.enigma.model.FilterValue;
import ir.sinqro.enigma.model.RangeValue;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;

import java.util.Locale;
import java.util.function.Supplier;

/** Translates single comparisons of a filter to criteria predicates. Immutable and thread-safe. */
final class ComparisonBuilder {

    private static final char ESCAPE = '\\';

    private final ValueConverter values;

    ComparisonBuilder(ValueConverter values) {
        this.values = values;
    }

    /**
     * @param field      name of the field for error messages
     * @param expression left-hand side; its errors are reported as errors of the field
     */
    Predicate compare(String field, Supplier<? extends Expression<?>> expression, ComparisonOperator operator,
                      FilterValue value, CriteriaBuilder cb) {
        try {
            return new Run(cb).compare(expression.get(), operator, value);
        } catch (RuntimeException ex) {
            throw rejected(field, operator, ex);
        }
    }

    static QueryRuleException rejected(String field, ComparisonOperator operator, RuntimeException cause) {
        return cause instanceof QueryRuleException rule ? rule : new QueryRuleException(
                "Invalid filter for field: '" + field + "' with operator " + operator + " - " + cause.getMessage(),
                cause);
    }

    private final class Run {
        private final CriteriaBuilder cb;

        Run(CriteriaBuilder cb) {
            this.cb = cb;
        }

        Predicate compare(Expression<?> expression, ComparisonOperator operator, FilterValue value) {
            Class<?> type = expression.getJavaType();
            if (type == null && operator != ComparisonOperator.IS_NULL && operator != ComparisonOperator.IS_NOT_NULL) {
                throw new IllegalArgumentException("The type of the expression is unknown");
            }
            return switch (operator) {
                case IS_NULL -> cb.isNull(expression);
                case IS_NOT_NULL -> cb.isNotNull(expression);
                case EQ -> cb.equal(expression, values.convertSingle(value, type));
                case NEQ -> cb.notEqual(expression, values.convertSingle(value, type));
                case GT, GTE, LT, LTE -> ordered(expression, values.convertSingle(value, type), operator);
                case LIKE -> like(expression, userPattern(text(value)));
                case NOT_LIKE -> cb.not(like(expression, userPattern(text(value))));
                case CONTAINS -> like(expression, "%" + literal(text(value)) + "%");
                case NOT_CONTAINS -> cb.not(like(expression, "%" + literal(text(value)) + "%"));
                case STARTS_WITH -> like(expression, literal(text(value)) + "%");
                case ENDS_WITH -> like(expression, "%" + literal(text(value)));
                case IN -> expression.in(values.convertMulti(value, type));
                case NOT_IN -> cb.not(expression.in(values.convertMulti(value, type)));
                case BETWEEN -> between(expression, values.requireRange(value), type);
            };
        }

        private Predicate between(Expression<?> expression, RangeValue range, Class<?> type) {
            // RangeValue guarantees at least one bound.
            if (range.lower() == null) {
                return ordered(expression, values.convertValue(range.upper(), type), ComparisonOperator.LTE);
            }
            if (range.upper() == null) {
                return ordered(expression, values.convertValue(range.lower(), type), ComparisonOperator.GTE);
            }
            return cb.and(ordered(expression, values.convertValue(range.lower(), type), ComparisonOperator.GTE),
                    ordered(expression, values.convertValue(range.upper(), type), ComparisonOperator.LTE));
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private Predicate ordered(Expression<?> expression, Object value, ComparisonOperator operator) {
            if (!(value instanceof Comparable comparable)) {
                throw new IllegalArgumentException("Values of type " + value.getClass().getName() + " have no order");
            }
            Expression<Comparable> ordered = (Expression<Comparable>) expression;
            return switch (operator) {
                case GT -> cb.greaterThan(ordered, comparable);
                case GTE -> cb.greaterThanOrEqualTo(ordered, comparable);
                case LT -> cb.lessThan(ordered, comparable);
                default -> cb.lessThanOrEqualTo(ordered, comparable);
            };
        }

        private Predicate like(Expression<?> expression, String pattern) {
            if (expression.getJavaType() != String.class) {
                throw new IllegalArgumentException("String operator can only be applied to String fields");
            }
            @SuppressWarnings("unchecked")
            Expression<String> text = (Expression<String>) expression;
            return cb.like(cb.lower(text), pattern.toLowerCase(Locale.ROOT), ESCAPE);
        }

        private String text(FilterValue value) {
            return (String) values.convertSingle(value, String.class);
        }
    }

    private static String literal(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * {@code %} and {@code _} are wildcards and a backslash makes them literal. Any other backslash
     * is doubled, because databases reject an escape character in front of ordinary characters.
     */
    static String userPattern(String raw) {
        StringBuilder pattern = new StringBuilder(raw.length() + 4);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            pattern.append(c);
            if (c == ESCAPE) {
                char next = i + 1 < raw.length() ? raw.charAt(i + 1) : 0;
                if (next == '%' || next == '_' || next == ESCAPE) {
                    pattern.append(next);
                    i++;
                } else {
                    pattern.append(ESCAPE);
                }
            }
        }
        return pattern.toString();
    }
}
