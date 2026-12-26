package ir.sinqro.enigma.engine;

import java.time.ZoneId;
import java.util.Objects;

/**
 * Limits that keep a client-supplied request from producing an arbitrarily expensive query.
 * Immutable.
 *
 * @param zone                  zone of date-time strings without an offset
 * @param maxFilterDepth        nesting depth of the filter tree
 * @param maxSortFields         sort fields of a client request
 * @param maxFilterNodes        nodes of the filter tree
 * @param maxJoins              joins per query
 * @param maxInSize             values of an {@code IN} list
 * @param collectionBatchSize   owner ids per query when loading projected collections (Oracle
 *                              accepts at most 1000)
 * @param maxCollectionRows     child rows read per request
 * @param maxCollectionDepth    nested collection levels that may hold elements
 * @param maxCollectionElements element DTOs created per request
 */
public record QuerySettings(ZoneId zone,
                            int maxFilterDepth,
                            int maxSortFields,
                            int maxFilterNodes,
                            int maxJoins,
                            int maxInSize,
                            int collectionBatchSize,
                            int maxCollectionRows,
                            int maxCollectionDepth,
                            int maxCollectionElements) {

    public QuerySettings {
        Objects.requireNonNull(zone, "zone must not be null");
        inRange(maxFilterDepth, 1_000, "maxFilterDepth");
        inRange(maxSortFields, 1_000, "maxSortFields");
        inRange(maxFilterNodes, 1_000_000, "maxFilterNodes");
        inRange(maxJoins, 1_000, "maxJoins");
        inRange(maxInSize, 1_000_000, "maxInSize");
        inRange(collectionBatchSize, 1_000_000, "collectionBatchSize");
        inRange(maxCollectionRows, 1_000_000, "maxCollectionRows");
        inRange(maxCollectionDepth, 1_000, "maxCollectionDepth");
        inRange(maxCollectionElements, 10_000_000, "maxCollectionElements");
    }

    public static QuerySettings defaults() {
        return new QuerySettings(ZoneId.of("UTC"), 32, 20, 1000, 30, 500, 500, 10_000, 32, 50_000);
    }

    private static void inRange(int value, int max, String name) {
        if (value < 1 || value > max) {
            throw new IllegalArgumentException(name + " must be in 1.." + max + " (was " + value + ")");
        }
    }
}
