package ir.sinqro.enigma.processor;

import ir.sinqro.enigma.processor.Model.DtoObject;
import ir.sinqro.enigma.processor.Model.Member;
import ir.sinqro.enigma.processor.Model.Source;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/** Turns a DTO or entity class into a {@link Model}. */
final class Analyzer {

    /**
     * An entity can reach most of the domain through its associations, and every simple path is a
     * filterable field. The paths are cut to a depth at which their number stays reasonable.
     */
    static final int MAX_FIELDS = 2_000;
    private static final int MAX_ELEMENT_DEPTH = 3;

    private final TypeModel model;
    private final BiConsumer<Element, String> warnings;

    Analyzer(TypeModel model, BiConsumer<Element, String> warnings) {
        this.model = model;
        this.warnings = warnings;
    }

    Model analyze(TypeElement type, TypeElement entity, boolean projection) {
        for (int depth = Integer.MAX_VALUE; ; depth = depth == Integer.MAX_VALUE ? 8 : depth - 1) {
            Run run = new Run(new Model(type, entity, projection), depth);
            try {
                run.fields();
            } catch (TooManyFields e) {
                continue;
            }
            if (projection) {
                run.collections();
            }
            run.warnings.forEach(warnings);
            if (depth != Integer.MAX_VALUE && projection) {
                warnings.accept(type, type.getSimpleName() + " reaches more than " + MAX_FIELDS
                        + " fields; only paths of up to " + depth + " segments can be used for filtering and sorting."
                        + " Give its collections element DTOs instead of entities.");
            }
            return run.result;
        }
    }

    private static final class TooManyFields extends RuntimeException {
        private static final long serialVersionUID = 1L;

        TooManyFields() {
            super(null, null, false, false);
        }
    }

    private final class Run {
        private final Model result;
        private final TypeMirror entity;
        private final int maxDepth;
        private final Map<Element, String> warnings = new LinkedHashMap<>();
        private final Map<String, String> shortNames = new LinkedHashMap<>();
        private final Set<String> ambiguous = new HashSet<>();

        Run(Model result, int maxDepth) {
            this.result = result;
            this.entity = result.entity.asType();
            this.maxDepth = maxDepth;
        }

        // -------------------------------------------------------------- fields and columns

        void fields() {
            List<Member> members = result.projection ? new ArrayList<>() : null;
            if (result.projection) {
                requireInstantiable(result.type, result.type);
                result.root = new DtoObject(result.type, members);
            }
            collect(new Scope(result.type.asType(), "", "", Set.of(), false, null, 1), members);
            shortNames.forEach((shortName, name) -> {
                if (!ambiguous.contains(shortName) && !result.fields.containsKey(shortName)) {
                    result.aliases.put(shortName, name);
                }
            });
        }

        /**
         * @param type            class whose fields are collected
         * @param name            client-visible name of the enclosing field, empty at the top
         * @param path            entity path of the enclosing field, empty at the top
         * @param visited         classes entered on the way here
         * @param underCollection whether a collection was entered on the way here
         * @param disabled        reason inherited from a disabled enclosing field
         */
        private record Scope(TypeMirror type, String name, String path, Set<String> visited,
                             boolean underCollection, String disabled, int depth) {
        }

        /** @param members receives the fields to populate; {@code null} if they are only filterable */
        private void collect(Scope scope, List<Member> members) {
            Set<String> visited = new HashSet<>(scope.visited());
            visited.add(model.render(model.types.erasure(scope.type())));
            for (Property p : model.properties(scope.type())) {
                collect(p, scope, visited, members);
            }
        }

        private void collect(Property p, Scope scope, Set<String> visited, List<Member> members) {
            String name = scope.name().isEmpty() ? p.name() : scope.name() + "." + p.name();
            if (p.has(Names.IGNORE)) {
                requireAlone(p, Names.IGNORE, Names.MAPPER, Names.COLLECTION, Names.HIERARCHY);
                String reason = p.text(Names.IGNORE, "reason");
                put(new Model.Field(name, name,
                        reason.isEmpty() ? "it is excluded from the mapping with @IgnoreMapping" : reason, true));
                add(members, Member.of(p, Source.UNSET));
                return;
            }
            if (p.has(Names.HIERARCHY)) {
                hierarchyPath(p, name, scope, members);
                return;
            }

            String path = entityPath(p, scope);
            EntityPath target = EntityPath.resolve(model, entity, path);
            if (!result.projection && target.isTransient()) {
                put(new Model.Field(name, path, "it is not persistent", true));
                return;
            }

            // A basic array attribute (String[] on both sides) is a value, not a collection.
            boolean collection = model.isCollectionLike(p.type())
                    && !(p.type().getKind() == TypeKind.ARRAY && target.type() != null
                    && target.type().getKind() == TypeKind.ARRAY);
            if (p.has(Names.COLLECTION) && !collection) {
                throw new MappingException(p.element(), "@ProjectedCollection field " + where(p)
                        + " must be declared as Set, List or Collection");
            }
            String disabled = p.has(Names.DISABLE) ? EntityPath.reason(p)
                    : target.disabledReason() != null ? target.disabledReason() : scope.disabled();
            boolean through = scope.underCollection() || collection;
            put(new Model.Field(name, path, disabled, through));
            shortName(p.name(), name);

            TypeMirror nested = collection ? model.elementType(p.type()) : p.type();
            boolean complex = nested != null && model.isComplex(nested);
            boolean recursion = complex && visited.contains(model.render(model.types.erasure(nested)));

            List<Member> nestedMembers = null;
            if (members != null) {
                Member member = member(p, path, target, collection, complex, recursion, scope);
                members.add(member);
                nestedMembers = member.nested() == null ? null : member.nested().members();
            }
            if (complex && !recursion && scope.depth() < maxDepth) {
                collect(new Scope(nested, name, path, visited, through, disabled, scope.depth() + 1), nestedMembers);
                if (nestedMembers != null && nestedMembers.stream().allMatch(m -> m.source() == Source.UNSET)) {
                    throw new MappingException(p.element(), where(p) + " has type " + simple(nested)
                            + ", which has no mappable fields. Add fields to it or annotate " + p.name()
                            + " with @IgnoreMapping.");
                }
            }
        }

        private Member member(Property p, String path, EntityPath target, boolean collection, boolean complex,
                              boolean recursion, Scope scope) {
            if (collection) {
                if (!p.has(Names.COLLECTION)) {
                    return Member.of(p, Source.UNSET);
                }
                if (!scope.name().isEmpty()) {
                    warn(p, "@ProjectedCollection has no effect inside the nested object " + scope.name()
                            + "; declare the collection on the DTO itself");
                    return Member.of(p, Source.UNSET);
                }
                return Member.of(p, Source.COLLECTION);
            }
            check(p, path, target);
            if (!complex) {
                return Member.column(p, result.column(path, false));
            }
            if (target.exists() && model.isSame(p.type(), target.type())) {
                // The attribute itself: an association, an embeddable or a converted value type.
                boolean association = Property.find(model.asElement(p.type()), Names.ENTITY) != null;
                return Member.column(p, result.column(path, association));
            }
            if (recursion) {
                throw new MappingException(p.element(), where(p) + " refers back to " + simple(p.type())
                        + ". Only @ProjectedCollection fields can be recursive; annotate this field with"
                        + " @IgnoreMapping or map the attributes you need individually.");
            }
            TypeElement type = model.asElement(p.type());
            if (type.getKind() == ElementKind.INTERFACE) {
                throw new MappingException(p.element(), where(p) + " has the interface type " + simple(p.type())
                        + ", which cannot be instantiated. Use a class or record, or @IgnoreMapping.");
            }
            requireInstantiable(type, p.element());
            return Member.nested(p, new DtoObject(type, new ArrayList<>()));
        }

        private void hierarchyPath(Property p, String name, Scope scope, List<Member> members) {
            requireAlone(p, Names.HIERARCHY, Names.MAPPER, Names.COLLECTION);
            put(new Model.Field(name, name, "it is computed by the hierarchy grouping", true));
            boolean top = scope.name().isEmpty();
            if (top) {
                TypeMirror raw = model.types.erasure(p.type());
                if (!model.isAssignable(model.elements.getTypeElement("java.util.List").asType(), raw)) {
                    throw new MappingException(p.element(), "@HierarchyPath field " + where(p)
                            + " must be declared as List<HierarchyNode> or Collection<HierarchyNode>");
                }
                result.hierarchyFields.add(p.name());
            }
            add(members, Member.of(p, top ? Source.HIERARCHY : Source.UNSET));
        }

        private String entityPath(Property p, Scope scope) {
            String mapped = p.text(Names.MAPPER, "value");
            boolean hasMapper = mapped != null && !mapped.isEmpty();
            String relative = join(scope.path(), hasMapper ? mapped : p.name());
            if (!hasMapper || scope.path().isEmpty() || scope.underCollection()) {
                return relative;
            }
            // Within a nested object the path starts at the root entity; a DTO that is also used
            // as collection element has relative paths, which are accepted if the former fail.
            return !EntityPath.resolve(model, entity, mapped).exists()
                    && EntityPath.resolve(model, entity, relative).exists() ? relative : mapped;
        }

        private void check(Property p, String path, EntityPath target) {
            if (target.isTransient()) {
                throw new MappingException(p.element(), "DTO field " + where(p) + " cannot be read from '" + path
                        + "': " + target.problem() + ". Annotate the DTO field with @IgnoreMapping.");
            }
            if (!target.exists()) {
                warn(p, "DTO field " + where(p) + " is mapped to '" + path + "', but " + target.problem()
                        + ". Queries will fail; correct the path with @Mapper or exclude the field with @IgnoreMapping.");
            } else if (target.crossesCollection()) {
                warn(p, "DTO field " + where(p) + " is mapped to '" + path + "', which passes through a collection."
                        + " A row is returned per element; use @ProjectedCollection instead.");
            } else if (!model.isComplex(p.type()) && !compatible(target.type(), p.type())) {
                throw new MappingException(p.element(), "DTO field " + where(p) + " has type " + simple(p.type())
                        + ", but the entity attribute '" + path + "' has type " + simple(target.type()) + ".");
            }
        }

        /** Whether a value of the attribute type may fit; unrelated types certainly do not. */
        private boolean compatible(TypeMirror attribute, TypeMirror field) {
            if (model.isCollectionLike(attribute) && !model.isCollectionLike(field)) {
                return true; // element collection: the warning about collections covers it
            }
            return model.isAssignable(attribute, field) || model.isAssignable(field, attribute);
        }

        private void put(Model.Field field) {
            result.fields.put(field.name(), field);
            if (result.fields.size() > MAX_FIELDS && maxDepth > 1) {
                throw new TooManyFields();
            }
        }

        private void shortName(String shortName, String name) {
            String existing = shortNames.putIfAbsent(shortName, name);
            if (existing != null
                    && !result.fields.get(existing).path().equals(result.fields.get(name).path())) {
                ambiguous.add(shortName);
            }
        }

        // -------------------------------------------------------------- collections

        private final Set<String> inProgress = new LinkedHashSet<>();
        private final Set<String> referenced = new LinkedHashSet<>();

        void collections() {
            String rootName = model.render(model.types.erasure(result.type.asType()));
            inProgress.add(rootName);
            List<Model.Scalar> scalars = new ArrayList<>();
            Property unsupported = null;
            for (Property p : model.properties(result.type.asType())) {
                if (p.has(Names.IGNORE) || p.has(Names.HIERARCHY)) {
                    continue;
                }
                if (p.has(Names.COLLECTION)) {
                    result.collections.add(collection(p, entity, 1));
                } else if (!model.isCollectionLike(p.type())) {
                    if (model.isComplex(p.type())) {
                        unsupported = unsupported == null ? p : unsupported;
                    } else {
                        scalars.add(new Model.Scalar(p, path(p)));
                    }
                }
            }
            for (String name : referenced) {
                if (!name.equals(rootName)) {
                    result.recursive.put(name, result.elements.get(name));
                    continue;
                }
                if (unsupported != null) {
                    throw new MappingException(unsupported.element(), nestedObject(unsupported));
                }
                Model.Element self = new Model.Element(result.type, scalars, result.collections);
                result.elements.put(rootName, self);
                result.recursive.put(rootName, self);
            }
        }

        private Model.Collection collection(Property p, TypeMirror owner, int depth) {
            TypeMirror raw = model.types.erasure(p.type());
            boolean set = model.isNamed(raw, "java.util.Set");
            if (!set && !model.isNamed(raw, "java.util.List") && !model.isNamed(raw, "java.util.Collection")) {
                throw new MappingException(p.element(), "@ProjectedCollection field " + where(p)
                        + " must be declared as Set, List or Collection (was " + simple(raw) + ")");
            }
            TypeMirror element = model.elementType(p.type());
            if (element == null || element.getKind() != TypeKind.DECLARED && element.getKind() != TypeKind.ARRAY
                    || model.isCollectionLike(element)) {
                throw new MappingException(p.element(), "@ProjectedCollection field " + where(p)
                        + " must have a concrete element type, e.g. Set<RoleDto>");
            }
            String path = path(p);
            EntityPath target = EntityPath.resolve(model, owner, path);
            if (target.isTransient()) {
                throw new MappingException(p.element(), "@ProjectedCollection field " + where(p)
                        + " cannot be loaded from '" + path + "': " + target.problem()
                        + ". Annotate it with @IgnoreMapping instead.");
            }
            if (!target.exists()) {
                warn(p, "@ProjectedCollection field " + where(p) + " is mapped to '" + path + "', but "
                        + target.problem() + ". Queries will fail.");
            }
            String orderBy = p.text(Names.COLLECTION, "orderBy");
            String activeField = p.text(Names.COLLECTION, "activeField");
            if (!model.isComplex(element)) {
                if (!orderBy.isEmpty() || !activeField.isEmpty()) {
                    throw new MappingException(p.element(), (orderBy.isEmpty() ? "activeField" : "orderBy")
                            + " is not supported for the simple element type of " + where(p));
                }
                return new Model.Collection(p, path, set, "", "", element, null, false);
            }
            String name = model.render(model.types.erasure(element));
            boolean recursive = inProgress.contains(name);
            if (recursive) {
                referenced.add(name);
            } else if (!result.elements.containsKey(name)) {
                TypeMirror elementEntity = target.exists() ? model.elementType(target.type()) : null;
                element(element, name, elementEntity, p, depth);
            }
            return new Model.Collection(p, path, set, orderBy, activeField, element, name, recursive);
        }

        private void element(TypeMirror type, String name, TypeMirror elementEntity, Property usage, int depth) {
            if (depth > MAX_ELEMENT_DEPTH) {
                throw new MappingException(usage.element(), "@ProjectedCollection nesting is too deep at " + where(usage)
                        + " (max " + MAX_ELEMENT_DEPTH + " distinct element types; self-references do not count)");
            }
            TypeElement element = model.asElement(type);
            requireInstantiable(element, usage.element());
            inProgress.add(name);
            List<Model.Scalar> scalars = new ArrayList<>();
            List<Model.Collection> nested = new ArrayList<>();
            for (Property p : model.properties(type)) {
                if (p.has(Names.IGNORE) || p.has(Names.HIERARCHY)) {
                    continue;
                }
                if (p.has(Names.COLLECTION)) {
                    nested.add(collection(p, elementEntity, depth + 1));
                } else if (model.isCollectionLike(p.type())) {
                    continue; // not opted in: left unset, as on the DTO itself
                } else if (model.isComplex(p.type())) {
                    throw new MappingException(p.element(), nestedObject(p));
                } else {
                    scalars.add(new Model.Scalar(p, path(p)));
                    checkElementField(p, elementEntity);
                }
            }
            inProgress.remove(name);
            if (scalars.isEmpty() && nested.isEmpty()) {
                throw new MappingException(usage.element(), "Collection element " + simple(type)
                        + " has no mappable fields (" + where(usage) + ")");
            }
            result.elements.put(name, new Model.Element(element, scalars, nested));
        }

        private void checkElementField(Property p, TypeMirror elementEntity) {
            if (elementEntity == null) {
                return;
            }
            EntityPath target = EntityPath.resolve(model, elementEntity, path(p));
            if (target.isTransient()) {
                throw new MappingException(p.element(), "DTO field " + where(p) + " cannot be read from '" + path(p)
                        + "': " + target.problem() + ". Annotate the DTO field with @IgnoreMapping.");
            }
            if (!target.exists()) {
                warn(p, "DTO field " + where(p) + " is mapped to '" + path(p) + "', but " + target.problem()
                        + ". Queries will fail.");
            }
        }

        private String nestedObject(Property p) {
            return "Unsupported nested object " + where(p) + ": a DTO used as collection element may only contain"
                    + " simple fields and @ProjectedCollection fields. Map the attributes individually with @Mapper,"
                    + " or annotate the field with @IgnoreMapping.";
        }

        private String path(Property p) {
            String mapped = p.text(Names.MAPPER, "value");
            return mapped == null || mapped.isEmpty() ? p.name() : mapped;
        }

        // -------------------------------------------------------------- checks

        private void requireInstantiable(TypeElement type, Element reportOn) {
            String problem = null;
            if (type.getKind() == ElementKind.INTERFACE || type.getModifiers().contains(Modifier.ABSTRACT)) {
                problem = "is abstract";
            } else if (type.getEnclosingElement() instanceof TypeElement
                    && !type.getModifiers().contains(Modifier.STATIC)) {
                problem = "is an inner class; declare it static";
            } else if (!model.isAccessible(type, model.packageOf(result.type))) {
                problem = "is not accessible from package " + model.packageOf(result.type);
            }
            if (problem != null) {
                throw new MappingException(reportOn, "DTO " + type.getSimpleName() + " cannot be created: it " + problem);
            }
        }

        private void requireAlone(Property p, String annotation, String... others) {
            for (String other : others) {
                if (p.has(other)) {
                    throw new MappingException(p.element(), "@" + last(annotation) + " cannot be combined with @"
                            + last(other) + " on " + where(p));
                }
            }
        }

        private void warn(Property p, String message) {
            warnings.putIfAbsent(p.element(), message);
        }

        private void add(List<Member> members, Member member) {
            if (members != null) {
                members.add(member);
            }
        }
    }

    private static String join(String prefix, String name) {
        return prefix.isEmpty() ? name : prefix + "." + name;
    }

    private static String where(Property p) {
        return p.owner().getSimpleName() + "." + p.name();
    }

    private static String last(String qualifiedName) {
        return qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
    }

    private String simple(TypeMirror type) {
        return type instanceof DeclaredType declared
                ? declared.asElement().getSimpleName().toString()
                : model.render(type);
    }
}
