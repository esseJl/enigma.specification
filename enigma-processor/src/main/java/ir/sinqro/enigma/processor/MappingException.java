package ir.sinqro.enigma.processor;

import javax.lang.model.element.Element;

/** A mapping that cannot work; reported as a compiler error on {@link #element}. */
final class MappingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    final transient Element element;

    MappingException(Element element, String message) {
        super(message);
        this.element = element;
    }
}
