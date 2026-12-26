package ir.sinqro.enigma.autoconfigure;

import ir.sinqro.enigma.engine.QuerySettings;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;

/** Settings of Enigma: limits that bound the cost of client-supplied queries. */
@ConfigurationProperties(prefix = EnigmaProperties.PREFIX)
public class EnigmaProperties {

    static final String PREFIX = "enigma";

    /** IANA zone id used to interpret date/time strings without an explicit offset. */
    private String timezone = "UTC";

    private final Spec spec = new Spec();

    public String getTimezone() { return timezone; }
    public void setTimezone(String timezone) { this.timezone = timezone; }

    public Spec getSpec() { return spec; }

    QuerySettings toSettings() {
        return new QuerySettings(ZoneId.of(timezone), spec.maxFilterDepth, spec.maxSortFields, spec.maxFilterNodes,
                spec.maxJoins, spec.maxInSize, spec.collectionBatchSize, spec.maxCollectionRows,
                spec.maxCollectionDepth, spec.maxCollectionElements);
    }

    public static class Spec {
        /** Nesting depth of a filter tree. */
        private int maxFilterDepth = 32;
        /** Sort fields of a request. */
        private int maxSortFields = 20;
        /** Nodes of a filter tree. */
        private int maxFilterNodes = 1000;
        /** Joins per query. */
        private int maxJoins = 30;
        /** Values of an IN list. */
        private int maxInSize = 500;
        /** Max parent ids per IN-list when loading @ProjectedCollection fields (Oracle caps IN at 1000). */
        private int collectionBatchSize = 500;
        /** Max child rows read for @ProjectedCollection fields per request; exceeding it fails the request. */
        private int maxCollectionRows = 10_000;
        /**
         * Max nested @ProjectedCollection levels that may hold elements (top-level collection = 1).
         * Bounds the depth of self-referencing DTOs (trees); deeper data fails the request.
         */
        private int maxCollectionDepth = 32;
        /**
         * Max element DTOs produced for @ProjectedCollection fields per request (an element reached
         * through several paths counts each time); exceeding it fails the request.
         */
        private int maxCollectionElements = 50_000;

        public int getMaxFilterDepth() { return maxFilterDepth; }
        public void setMaxFilterDepth(int maxFilterDepth) { this.maxFilterDepth = maxFilterDepth; }

        public int getMaxSortFields() { return maxSortFields; }
        public void setMaxSortFields(int maxSortFields) { this.maxSortFields = maxSortFields; }

        public int getMaxFilterNodes() { return maxFilterNodes; }
        public void setMaxFilterNodes(int maxFilterNodes) { this.maxFilterNodes = maxFilterNodes; }

        public int getMaxJoins() { return maxJoins; }
        public void setMaxJoins(int maxJoins) { this.maxJoins = maxJoins; }

        public int getCollectionBatchSize() { return collectionBatchSize; }
        public void setCollectionBatchSize(int collectionBatchSize) { this.collectionBatchSize = collectionBatchSize; }

        public int getMaxCollectionRows() { return maxCollectionRows; }
        public void setMaxCollectionRows(int maxCollectionRows) { this.maxCollectionRows = maxCollectionRows; }

        public int getMaxCollectionDepth() { return maxCollectionDepth; }
        public void setMaxCollectionDepth(int maxCollectionDepth) { this.maxCollectionDepth = maxCollectionDepth; }

        public int getMaxCollectionElements() { return maxCollectionElements; }
        public void setMaxCollectionElements(int maxCollectionElements) { this.maxCollectionElements = maxCollectionElements; }

        public int getMaxInSize() { return maxInSize; }
        public void setMaxInSize(int maxInSize) { this.maxInSize = maxInSize; }
    }
}
