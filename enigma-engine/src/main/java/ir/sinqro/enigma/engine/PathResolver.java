package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.ManagedType;
import jakarta.persistence.metamodel.SingularAttribute;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Answers questions about entity paths from the JPA metamodel. Thread-safe. */
final class PathResolver {

    private final EntityManager entityManager;
    private final ConcurrentMap<Class<?>, Optional<String>> idAttributes = new ConcurrentHashMap<>();

    PathResolver(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Path usable in a predicate or an order; a collection is joined, so the path stands for its elements. */
    Path<?> resolve(From<?, ?> from, String entityPath, JoinContext joins) {
        if (entityPath == null || entityPath.isBlank()) {
            throw new QueryRuleException("Path must not be blank");
        }
        try {
            int lastDot = entityPath.lastIndexOf('.');
            // The same LEFT joins JoinContext#resolve would create for the leading segments.
            From<?, ?> owner = lastDot < 0
                    ? from
                    : joins.resolveFrom(from, entityPath.substring(0, lastDot), JoinType.LEFT);
            Attribute<?, ?> attribute = attributeOrNull(owner.getJavaType(), entityPath.substring(lastDot + 1));
            if (attribute != null && attribute.isCollection()) {
                return joins.resolveFrom(from, entityPath, JoinType.LEFT);
            }
            return joins.resolve(from, entityPath);
        } catch (QueryRuleException ex) {
            throw ex;
        } catch (IllegalArgumentException ex) {
            throw new QueryRuleException(
                    "Unknown path segment in field '" + entityPath + "': " + ex.getMessage(), ex);
        }
    }

    /**
     * Whether a query on {@code entityPath} has to join a to-many association or element collection,
     * and would therefore repeat its root. {@code false} for paths that do not exist; building the
     * query reports those.
     */
    boolean crossesCollection(Class<?> entityClass, String entityPath) {
        Class<?> current = entityClass;
        for (String segment : entityPath.split("\\.")) {
            Attribute<?, ?> attribute = attributeOrNull(current, segment);
            if (attribute == null) {
                return false;
            }
            if (attribute.isCollection()) {
                return true;
            }
            current = attribute.getJavaType();
        }
        return false;
    }

    /** Name of the only id attribute; empty if {@code type} is no entity or has a composite id class. */
    Optional<String> idAttribute(Class<?> type) {
        Optional<String> cached = idAttributes.get(type);
        if (cached == null) {
            cached = findIdAttribute(type);
            idAttributes.putIfAbsent(type, cached);
        }
        return cached;
    }

    /** Names of all id attributes, in alphabetical order; empty if {@code type} is no entity. */
    List<String> idAttributes(Class<?> type) {
        Optional<String> single = idAttribute(type);
        if (single.isPresent()) {
            return List.of(single.get());
        }
        EntityType<?> entity = entityOrNull(type);
        if (entity == null) {
            return List.of();
        }
        return entity.getSingularAttributes().stream().filter(SingularAttribute::isId)
                .<String>map(Attribute::getName).sorted().toList();
    }

    /** Path of the key that an external attribute is looked up by. A wrong one is an error of the application. */
    String keyPath(ExternalValues values, Class<?> entityClass) {
        String path = values.keyPath();
        if (path == null) {
            return idAttribute(entityClass).orElseThrow(() -> new IllegalStateException("External attribute '"
                    + values.name() + "' needs keyedBy(...), because " + (entityClass == null ? "the query"
                    : entityClass.getSimpleName()) + " has no single id attribute"));
        }
        requireSingle(values, crossesCollection(entityClass, path));
        return path;
    }

    static void requireSingle(ExternalValues values, boolean crossesCollection) {
        if (crossesCollection) {
            throw new IllegalStateException("The key '" + values.keyPath() + "' of external attribute '"
                    + values.name() + "' leads through a to-many association");
        }
    }

    Class<?> idType(Class<?> entityClass) {
        return Types.wrap(entityManager.getMetamodel().entity(entityClass).getIdType().getJavaType());
    }

    Attribute<?, ?> attribute(Class<?> type, String name) {
        Attribute<?, ?> attribute = attributeOrNull(type, name);
        if (attribute == null) {
            throw new QueryRuleException("Unknown attribute '" + name + "' on " + type.getSimpleName());
        }
        return attribute;
    }

    private Optional<String> findIdAttribute(Class<?> type) {
        EntityType<?> entity = entityOrNull(type);
        if (entity == null || !entity.hasSingleIdAttribute()) {
            return Optional.empty();
        }
        for (SingularAttribute<?, ?> attribute : entity.getSingularAttributes()) {
            if (attribute.isId()) {
                return Optional.of(attribute.getName());
            }
        }
        return Optional.empty();
    }

    private EntityType<?> entityOrNull(Class<?> type) {
        if (type == null) {
            return null;
        }
        try {
            return entityManager.getMetamodel().entity(type);
        } catch (IllegalArgumentException notAnEntity) {
            return null;
        }
    }

    /** {@code type} is {@code null} for a derived table. */
    private Attribute<?, ?> attributeOrNull(Class<?> type, String name) {
        if (type == null) {
            return null;
        }
        try {
            ManagedType<?> managed = entityManager.getMetamodel().managedType(type);
            return managed.getAttribute(name);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }
}
