package ir.sinqro.enigma.processor;

import javax.lang.model.type.TypeMirror;

/**
 * What following a dotted path through an entity class leads to.
 *
 * @param problem           why the path cannot be queried, or {@code null}
 * @param isTransient       whether {@code problem} is a transient attribute
 * @param disabledReason    reason given on the first disabled attribute along the path, or {@code null}
 * @param type              declared type of the last attribute, or {@code null} if unknown
 * @param crossesCollection whether an attribute before the last one is a collection
 */
record EntityPath(String problem, boolean isTransient, String disabledReason, TypeMirror type,
                  boolean crossesCollection) {

    boolean exists() {
        return problem == null;
    }

    static EntityPath resolve(TypeModel model, TypeMirror entity, String path) {
        String disabled = null;
        boolean crosses = false;
        TypeMirror current = entity;
        String[] segments = path.split("\\.", -1);
        for (int i = 0; i < segments.length; i++) {
            Property attribute = current == null ? null : model.attribute(current, segments[i]);
            if (attribute == null) {
                return new EntityPath("there is no attribute '" + segments[i] + "' on "
                        + (current == null ? "an unknown type" : simpleName(model, current)), false, disabled, null, crosses);
            }
            if (disabled == null && attribute.has(Names.DISABLE)) {
                disabled = reason(attribute);
            }
            if (model.isTransient(attribute)) {
                return new EntityPath("the entity attribute " + attribute.owner().getSimpleName() + "."
                        + attribute.name() + " is transient", true, disabled, null, crosses);
            }
            if (i == segments.length - 1) {
                return new EntityPath(null, false, disabled, attribute.type(), crosses);
            }
            crosses |= model.isCollectionLike(attribute.type());
            current = model.elementType(attribute.type());
        }
        throw new AssertionError();
    }

    static String reason(Property disabled) {
        String reason = disabled.text(Names.DISABLE, "reason");
        return reason.isEmpty() ? "Field is not allowed in dynamic queries" : reason;
    }

    private static String simpleName(TypeModel model, TypeMirror type) {
        return model.asElement(type) != null ? model.asElement(type).getSimpleName().toString() : type.toString();
    }
}
