package ir.sinqro.enigma.processor;

/** A referenced type does not exist (yet): another processor may generate it in this round. */
final class UnresolvedTypeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    UnresolvedTypeException(String message) {
        super(message, null, false, false);
    }
}
