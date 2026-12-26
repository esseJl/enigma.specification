package ir.sinqro.enigma.processor;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.Map;

/**
 * A field, together with its accessor method if there is one; annotations count on either.
 *
 * @param owner   class that declares the field
 * @param element the field, or the getter for a property without a field
 * @param type    type as seen from the analysed class, type variables resolved
 */
record Property(String name, TypeMirror type, TypeElement owner, Element element, List<Element> annotated) {

    boolean has(String annotation) {
        return find(annotation) != null;
    }

    /** Value of an annotation attribute, {@code ""} if it is not set, {@code null} without the annotation. */
    String text(String annotation, String attribute) {
        AnnotationMirror mirror = find(annotation);
        return mirror == null ? null : text(mirror, attribute);
    }

    static String text(AnnotationMirror mirror, String attribute) {
        AnnotationValue value = value(mirror, attribute);
        return value == null ? "" : value.getValue().toString().trim();
    }

    private AnnotationMirror find(String annotation) {
        for (Element e : annotated) {
            AnnotationMirror mirror = find(e, annotation);
            if (mirror != null) {
                return mirror;
            }
        }
        return null;
    }

    static AnnotationMirror find(Element element, String annotation) {
        for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
            if (((TypeElement) mirror.getAnnotationType().asElement()).getQualifiedName().contentEquals(annotation)) {
                return mirror;
            }
        }
        return null;
    }

    static AnnotationValue value(AnnotationMirror mirror, String attribute) {
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> e : mirror.getElementValues().entrySet()) {
            if (e.getKey().getSimpleName().contentEquals(attribute)) {
                return e.getValue();
            }
        }
        return null;
    }
}
