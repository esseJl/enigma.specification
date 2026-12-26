package ir.sinqro.enigma.exception;

/**
 * A query request, or the mapping it targets, breaks a rule of the library: an unknown or disabled
 * field, a value of the wrong type, an exceeded limit.
 * <p>
 * It is an {@link IllegalArgumentException}, so one handler covers these errors and the ones the
 * request model raises while it is being built.
 */
public class QueryRuleException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    public QueryRuleException(String message) {
        super(message);
    }

    public QueryRuleException(String message, Throwable cause) {
        super(message, cause);
    }
}
