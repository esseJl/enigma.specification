package ir.sinqro.enigma.engine;

import ir.sinqro.enigma.exception.QueryRuleException;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.metamodel.PluralAttribute;
import jakarta.persistence.metamodel.SingularAttribute;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Joins of one query, so that paths sharing a prefix share the join and therefore refer to the same
 * row. Not thread-safe: one instance per query.
 */
final class JoinContext {

    private final Map<String, From<?, ?>> joins = new HashMap<>();
    private boolean hasCollectionJoin = false;
    private final int maxJoins;
    private final boolean reuseExisting;

    JoinContext(int maxJoins) {
        this(maxJoins, false);
    }

    /**
     * @param reuseExisting whether to use to-one joins that were created outside of this context. A join
     *                      with a condition of its own is never reused, because it may hide rows.
     */
    JoinContext(int maxJoins, boolean reuseExisting) {
        if (maxJoins <= 0) {
            throw new IllegalArgumentException("maxJoins must be > 0");
        }
        this.maxJoins = maxJoins;
        this.reuseExisting = reuseExisting;
    }

    /** Joins everything but the last segment, which is returned as a plain path. */
    Path<?> resolve(From<?, ?> root, String entityPath) {
        Objects.requireNonNull(root, "root must not be null");
        int lastDot = entityPath.lastIndexOf('.');
        String attribute = entityPath.substring(lastDot + 1);
        if (attribute.isBlank()) {
            throw new IllegalArgumentException("Empty path segment in: '" + entityPath + "'");
        }
        From<?, ?> owner = lastDot < 0
                ? root
                : resolveFrom(root, entityPath.substring(0, lastDot), JoinType.LEFT);
        return owner.get(attribute);
    }

    /**
     * Joins <em>every</em> segment of {@code entityPath} (including the last) and returns the
     * resulting {@link From}. Used to reach a to-many association or an element collection.
     * <p>
     * Joins are cached by path regardless of join type, so on overlapping prefixes use
     * {@link JoinType#LEFT} (what {@link #resolve} uses); only then can the two be mixed safely
     * on the same instance.
     */
    From<?, ?> resolveFrom(From<?, ?> root, String entityPath, JoinType joinType) {
        Objects.requireNonNull(root, "root must not be null");
        Objects.requireNonNull(joinType, "joinType must not be null");
        if (entityPath == null || entityPath.isBlank()) {
            throw new IllegalArgumentException("entityPath must not be blank");
        }
        String[] parts = entityPath.split("\\.", -1);
        From<?, ?> current = root;
        StringBuilder pathKey = new StringBuilder();
        for (String part : parts) {
            if (part == null || part.isBlank()) {
                throw new IllegalArgumentException("Empty path segment in: '" + entityPath + "'");
            }
            if (!pathKey.isEmpty()) {
                pathKey.append('.');
            }
            pathKey.append(part);
            String key = pathKey.toString();
            From<?, ?> existing = joins.get(key);
            if (existing == null && reuseExisting) {
                existing = existingJoin(current, part);
            }
            if (existing != null) {
                current = existing;
                continue;
            }
            if (joins.size() >= maxJoins) {
                throw new QueryRuleException(
                        "Query exceeds maximum allowed number of joins per query: " + maxJoins);
            }
            Join<?, ?> join = current.join(part, joinType);
            markIfCollection(join);
            joins.put(key, join);
            current = join;
        }
        return current;
    }

    private static From<?, ?> existingJoin(From<?, ?> from, String attribute) {
        for (Join<?, ?> join : from.getJoins()) {
            if (join.getAttribute() instanceof SingularAttribute<?, ?> joined && joined.getName().equals(attribute)
                    && join.getOn() == null) {
                return join;
            }
        }
        return null;
    }

    private void markIfCollection(Join<?, ?> join) {
        if (join.getAttribute() instanceof PluralAttribute) {
            hasCollectionJoin = true;
        }
    }

    boolean hasCollectionJoin() {
        return hasCollectionJoin;
    }
}
