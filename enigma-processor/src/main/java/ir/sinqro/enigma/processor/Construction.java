package ir.sinqro.enigma.processor;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;

/**
 * Decides how generated code creates a DTO and writes its fields.
 * <p>
 * Lombok adds constructors, builders and setters to the syntax tree behind the back of other
 * processors, so its annotations are taken as a promise that these members will exist.
 */
final class Construction {

    private final TypeModel model;
    private final PackageElement from;

    /** @param from package of the generated class */
    Construction(TypeModel model, PackageElement from) {
        this.model = model;
        this.from = from;
    }

    static boolean isRecord(TypeElement type) {
        return type.getKind() == ElementKind.RECORD;
    }

    /** Expression that creates an empty instance. */
    String newInstance(TypeElement type) {
        String name = type.getQualifiedName().toString();
        boolean lombokConstructor = lombok(type, "AllArgsConstructor") || lombok(type, "Value")
                || lombok(type, "Builder") || lombok(type, "experimental.SuperBuilder");
        if (lombok(type, "NoArgsConstructor")) {
            return "new " + name + "()";
        }
        for (ExecutableElement constructor : ElementFilter.constructorsIn(type.getEnclosedElements())) {
            boolean implicit = model.elements.getOrigin(constructor) == Elements.Origin.MANDATED;
            if (constructor.getParameters().isEmpty() && !(implicit && lombokConstructor)
                    && model.isMemberAccessible(constructor, from)) {
                return "new " + name + "()";
            }
        }
        if (lombok(type, "Builder") || lombok(type, "experimental.SuperBuilder") || hasBuilder(type)) {
            return name + ".builder().build()";
        }
        throw new MappingException(type, "DTO " + type.getSimpleName() + " has neither a no-argument constructor"
                + " accessible from package " + from + " nor a static builder() method. Add one, or make it a record.");
    }

    private boolean hasBuilder(TypeElement type) {
        for (ExecutableElement method : ElementFilter.methodsIn(type.getEnclosedElements())) {
            if (method.getSimpleName().contentEquals("builder") && method.getParameters().isEmpty()
                    && method.getModifiers().contains(Modifier.STATIC) && model.isMemberAccessible(method, from)) {
                return true;
            }
        }
        return false;
    }

    /** Statement that assigns {@code value} to a field of {@code target}. */
    String assign(String target, TypeElement type, Property p, String value) {
        if (p.element().getModifiers().contains(Modifier.FINAL)) {
            throw new MappingException(p.element(), "DTO field " + p.owner().getSimpleName() + "." + p.name()
                    + " is final and cannot be populated. Make the DTO a record, or annotate the field with"
                    + " @IgnoreMapping.");
        }
        if (model.isMemberAccessible(p.element(), from)) {
            // The cast selects the declaring class in case a subclass hides the field.
            return "((" + p.owner().getQualifiedName() + ") " + target + ")." + p.name() + " = " + value + ";";
        }
        String setter = setter(type, p);
        if (setter == null) {
            throw new MappingException(p.element(), "DTO field " + p.owner().getSimpleName() + "." + p.name()
                    + " cannot be populated: it is not accessible from package " + from + " and has no setter."
                    + " Add a setter, make the DTO a record, or annotate the field with @IgnoreMapping.");
        }
        return target + "." + setter + "(" + value + ");";
    }

    private String setter(TypeElement type, Property p) {
        String standard = "set" + TypeModel.capitalize(p.name());
        String withoutIs = isBooleanWithIs(p) ? "set" + p.name().substring(2) : standard;
        for (TypeElement c = type; c != null; c = model.asElement(c.getSuperclass())) {
            for (ExecutableElement method : ElementFilter.methodsIn(c.getEnclosedElements())) {
                String name = method.getSimpleName().toString();
                if ((name.equals(standard) || name.equals(withoutIs)) && method.getParameters().size() == 1
                        && model.isAssignable(p.type(), method.getParameters().get(0).asType())
                        && model.isMemberAccessible(method, from)) {
                    return name;
                }
            }
        }
        return lombokSetter(p) ? lombokName(p, withoutIs) : null;
    }

    private static boolean isBooleanWithIs(Property p) {
        return p.type().getKind() == TypeKind.BOOLEAN && p.name().length() > 2 && p.name().startsWith("is")
                && !Character.isLowerCase(p.name().charAt(2));
    }

    private boolean lombokSetter(Property p) {
        AnnotationMirror setter = Property.find(p.element(), "lombok.Setter");
        if (setter == null) {
            setter = Property.find(p.owner(), "lombok.Setter");
        }
        if (setter == null) {
            return lombok(p.owner(), "Data");
        }
        String access = Property.text(setter, "value");
        return access.isEmpty() || access.endsWith("PUBLIC")
                || (access.endsWith("PACKAGE") || access.endsWith("PROTECTED")) && model.packageOf(p.owner()).equals(from);
    }

    private static String lombokName(Property p, String standard) {
        AnnotationMirror accessors = Property.find(p.element(), "lombok.experimental.Accessors");
        if (accessors == null) {
            accessors = Property.find(p.owner(), "lombok.experimental.Accessors");
        }
        return accessors != null && Property.text(accessors, "fluent").equals("true") ? p.name() : standard;
    }

    private static boolean lombok(Element element, String annotation) {
        return Property.find(element, "lombok." + annotation) != null;
    }
}
