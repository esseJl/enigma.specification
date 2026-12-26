package ir.sinqro.enigma.processor;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** Questions about classes and their fields, answered from the compiler's model. */
final class TypeModel {

    final Types types;
    final Elements elements;

    private final TypeMirror collection;
    private final TypeMirror map;
    private final TypeMirror number;
    private final TypeMirror charSequence;

    TypeModel(ProcessingEnvironment env) {
        this.types = env.getTypeUtils();
        this.elements = env.getElementUtils();
        this.collection = erased("java.util.Collection");
        this.map = erased("java.util.Map");
        this.number = erased("java.lang.Number");
        this.charSequence = erased("java.lang.CharSequence");
    }

    private TypeMirror erased(String name) {
        return types.erasure(elements.getTypeElement(name).asType());
    }

    // ------------------------------------------------------------------ properties

    /** Instance fields, those of superclasses first. */
    List<Property> properties(TypeMirror type) {
        List<Property> result = new ArrayList<>();
        if (type.getKind() == TypeKind.DECLARED) {
            collect((DeclaredType) type, (DeclaredType) type, result);
        }
        return result;
    }

    private void collect(DeclaredType viewer, DeclaredType current, List<Property> out) {
        TypeElement element = (TypeElement) current.asElement();
        if (element.getQualifiedName().contentEquals("java.lang.Object")) {
            return;
        }
        if (element.getSuperclass().getKind() == TypeKind.DECLARED) {
            collect(viewer, (DeclaredType) element.getSuperclass(), out);
        } else if (element.getSuperclass().getKind() == TypeKind.ERROR) {
            throw new UnresolvedTypeException("Superclass of " + element + " cannot be resolved");
        }
        for (VariableElement field : ElementFilter.fieldsIn(element.getEnclosedElements())) {
            if (!field.getModifiers().contains(Modifier.STATIC)) {
                out.add(property(viewer, element, field));
            }
        }
    }

    private Property property(DeclaredType viewer, TypeElement owner, VariableElement field) {
        TypeMirror type = types.asMemberOf(viewer, field);
        if (type.getKind() == TypeKind.ERROR) {
            throw new UnresolvedTypeException("Type " + type + " of " + owner + "." + field + " cannot be resolved");
        }
        List<Element> annotated = new ArrayList<>();
        annotated.add(field);
        ExecutableElement getter = getter(owner, field.getSimpleName().toString());
        if (getter != null) {
            annotated.add(getter);
        }
        return new Property(field.getSimpleName().toString(), type, owner, field, annotated);
    }

    /** Persistent attribute {@code name} of an entity: a field, or a property mapped on its getter. */
    Property attribute(TypeMirror type, String name) {
        Property found = null;
        for (Property p : properties(type)) {
            if (p.name().equals(name)) {
                found = p; // the most derived class comes last
            }
        }
        if (found != null || type.getKind() != TypeKind.DECLARED || !hasPropertyAccess(type)) {
            return found;
        }
        for (TypeElement c = asElement(type); c != null; c = asElement(c.getSuperclass())) {
            ExecutableElement getter = getter(c, name);
            if (getter != null && !getter.getSimpleName().contentEquals(name)) {
                TypeMirror returned = ((javax.lang.model.type.ExecutableType)
                        types.asMemberOf((DeclaredType) type, getter)).getReturnType();
                return new Property(name, returned, c, getter, List.of(getter));
            }
        }
        return null;
    }

    /** JPA only looks at getters if the class puts its mapping annotations there. */
    private boolean hasPropertyAccess(TypeMirror type) {
        for (TypeElement c = asElement(type); c != null; c = asElement(c.getSuperclass())) {
            for (ExecutableElement method : ElementFilter.methodsIn(c.getEnclosedElements())) {
                boolean mapped = method.getAnnotationMirrors().stream().anyMatch(a -> ((TypeElement)
                        a.getAnnotationType().asElement()).getQualifiedName().toString().startsWith("jakarta.persistence."));
                if (mapped && method.getParameters().isEmpty() && method.getReturnType().getKind() != TypeKind.VOID) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ExecutableElement getter(TypeElement owner, String name) {
        String capitalized = capitalize(name);
        for (ExecutableElement method : ElementFilter.methodsIn(owner.getEnclosedElements())) {
            if (!method.getParameters().isEmpty() || method.getModifiers().contains(Modifier.STATIC)
                    || method.getReturnType().getKind() == TypeKind.VOID) {
                continue;
            }
            String n = method.getSimpleName().toString();
            if (n.equals("get" + capitalized) || n.equals("is" + capitalized) || n.equals(name)) {
                return method;
            }
        }
        return null;
    }

    boolean isTransient(Property attribute) {
        return attribute.element().getModifiers().contains(Modifier.TRANSIENT) || attribute.has(Names.TRANSIENT);
    }

    static String capitalize(String name) {
        return name.isEmpty() ? name : Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    // ------------------------------------------------------------------ types

    TypeElement asElement(TypeMirror type) {
        return type != null && type.getKind() == TypeKind.DECLARED
                ? (TypeElement) ((DeclaredType) type).asElement()
                : null;
    }

    boolean isAssignable(TypeMirror from, TypeMirror to) {
        return types.isAssignable(types.erasure(from), types.erasure(to));
    }

    boolean isSame(TypeMirror a, TypeMirror b) {
        return types.isSameType(types.erasure(a), types.erasure(b));
    }

    /** {@code byte[]} and the like are values; other arrays are treated as collections. */
    boolean isCollectionLike(TypeMirror type) {
        if (type.getKind() == TypeKind.ARRAY) {
            TypeMirror component = ((ArrayType) type).getComponentType();
            return !component.getKind().isPrimitive()
                    && !isNamed(component, "java.lang.Byte") && !isNamed(component, "java.lang.Character");
        }
        return type.getKind() == TypeKind.DECLARED && (isAssignable(type, collection) || isAssignable(type, map));
    }

    /** Element type of a collection or array, value type of a map, otherwise the type itself. */
    TypeMirror elementType(TypeMirror type) {
        if (!isCollectionLike(type)) {
            return type;
        }
        if (type.getKind() == TypeKind.ARRAY) {
            return ((ArrayType) type).getComponentType();
        }
        List<? extends TypeMirror> arguments = ((DeclaredType) type).getTypeArguments();
        if (arguments.isEmpty()) {
            return null;
        }
        return bound(arguments.get(isAssignable(type, map) ? arguments.size() - 1 : 0));
    }

    private TypeMirror bound(TypeMirror type) {
        if (type instanceof WildcardType wildcard) {
            return wildcard.getExtendsBound() == null ? null : bound(wildcard.getExtendsBound());
        }
        if (type instanceof TypeVariable variable) {
            return types.erasure(variable.getUpperBound());
        }
        return type;
    }

    /** A class with fields of its own to look into, as opposed to a value. */
    boolean isComplex(TypeMirror type) {
        TypeElement element = asElement(type);
        if (element == null || element.getKind() == ElementKind.ENUM || isCollectionLike(type)) {
            return false;
        }
        String name = element.getQualifiedName().toString();
        return !name.startsWith("java.") && !name.startsWith("javax.") && !name.startsWith("jakarta.")
                && !isAssignable(type, number) && !isAssignable(type, charSequence);
    }

    boolean isNamed(TypeMirror type, String name) {
        TypeElement element = asElement(type);
        return element != null && element.getQualifiedName().contentEquals(name);
    }

    /** Source form without type annotations; type variables are erased. */
    String render(TypeMirror type) {
        if (type.getKind().isPrimitive()) {
            return type.getKind().name().toLowerCase(java.util.Locale.ROOT);
        }
        if (type instanceof ArrayType array) {
            return render(array.getComponentType()) + "[]";
        }
        if (type instanceof TypeVariable) {
            return render(types.erasure(type));
        }
        if (type instanceof WildcardType wildcard) {
            return wildcard.getExtendsBound() != null ? "? extends " + render(wildcard.getExtendsBound())
                    : wildcard.getSuperBound() != null ? "? super " + render(wildcard.getSuperBound()) : "?";
        }
        DeclaredType declared = (DeclaredType) type;
        String name = ((TypeElement) declared.asElement()).getQualifiedName().toString();
        return declared.getTypeArguments().isEmpty() ? name : name + declared.getTypeArguments().stream()
                .map(this::render).collect(Collectors.joining(", ", "<", ">"));
    }

    /** Class literal of the raw type. */
    String classLiteral(TypeMirror type) {
        return render(types.erasure(type)) + ".class";
    }

    boolean isGeneric(TypeMirror type) {
        return type instanceof DeclaredType declared && !declared.getTypeArguments().isEmpty();
    }

    PackageElement packageOf(Element element) {
        return elements.getPackageOf(element);
    }

    /** Whether code in {@code from} can name {@code type}. */
    boolean isAccessible(TypeElement type, PackageElement from) {
        for (Element e = type; e instanceof TypeElement; e = e.getEnclosingElement()) {
            if (!isMemberAccessible(e, from)) {
                return false;
            }
        }
        return true;
    }

    boolean isMemberAccessible(Element member, PackageElement from) {
        return member.getModifiers().contains(Modifier.PUBLIC)
                || !member.getModifiers().contains(Modifier.PRIVATE) && packageOf(member).equals(from);
    }
}
