package ir.sinqro.enigma.processor;

import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Result of analysing one class; input of {@link MetadataWriter}. */
final class Model {

    final TypeElement type;
    final TypeElement entity;
    final boolean projection;

    /** Field table in declaration order, keyed by client-visible name. */
    final Map<String, Field> fields = new LinkedHashMap<>();
    /** Unambiguous short name to full name. */
    final Map<String, String> aliases = new LinkedHashMap<>();

    /** Select list; the position is the tuple index. */
    final List<Column> columns = new ArrayList<>();
    final List<String> hierarchyFields = new ArrayList<>();
    DtoObject root;

    /** Element DTOs in definition order: an element only refers to earlier ones or to itself. */
    final Map<String, Element> elements = new LinkedHashMap<>();
    final List<Collection> collections = new ArrayList<>();
    /** Element types that are referred to from within their own definition. */
    final Map<String, Element> recursive = new LinkedHashMap<>();

    Model(TypeElement type, TypeElement entity, boolean projection) {
        this.type = type;
        this.entity = entity;
        this.projection = projection;
    }

    int column(String path, boolean association) {
        for (int i = 0; i < columns.size(); i++) {
            if (columns.get(i).path().equals(path)) {
                return i;
            }
        }
        columns.add(new Column(path, association));
        return columns.size() - 1;
    }

    record Field(String name, String path, String disabledReason, boolean throughCollection) {
    }

    record Column(String path, boolean association) {
    }

    /** A DTO instance to create: the root or a nested object. */
    record DtoObject(TypeElement type, List<Member> members) {
    }

    /** One field of a {@link DtoObject}. */
    record Member(Property property, Source source, int column, DtoObject nested) {
        static Member column(Property p, int column) {
            return new Member(p, Source.COLUMN, column, null);
        }

        static Member nested(Property p, DtoObject nested) {
            return new Member(p, Source.NESTED, -1, nested);
        }

        static Member of(Property p, Source source) {
            return new Member(p, source, -1, null);
        }
    }

    enum Source {
        /** A selected column. */
        COLUMN,
        /** An object assembled from further columns. */
        NESTED,
        /** A collection loaded separately. */
        COLLECTION,
        /** The path of the hierarchy grouping. */
        HIERARCHY,
        /** Not populated. */
        UNSET
    }

    /** One {@code @ProjectedCollection}; {@code elementType} is a simple type if {@code dto} is null. */
    record Collection(Property property, String path, boolean set, String orderBy, String activeField,
                      TypeMirror elementType, String dto, boolean recursive) {
    }

    /** DTO used as collection element. */
    record Element(TypeElement type, List<Scalar> scalars, List<Collection> nested) {
    }

    record Scalar(Property property, String path) {
    }
}
