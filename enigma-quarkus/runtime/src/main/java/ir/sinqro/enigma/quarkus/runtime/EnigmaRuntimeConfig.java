package ir.sinqro.enigma.quarkus.runtime;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import ir.sinqro.enigma.engine.QuerySettings;

import java.time.ZoneId;

/** Settings of Enigma: limits that bound the cost of client-supplied queries. */
@ConfigMapping(prefix = "quarkus.enigma")
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
public interface EnigmaRuntimeConfig {

    /** IANA zone id used to interpret date/time strings without an explicit offset. */
    @WithDefault("UTC")
    String timezone();

    /** Limits. */
    Spec spec();

    /** Limits. */
    interface Spec {

        /** Nesting depth of a filter tree. */
        @WithDefault("32")
        int maxFilterDepth();

        /** Sort fields of a request. */
        @WithDefault("20")
        int maxSortFields();

        /** Nodes of a filter tree. */
        @WithDefault("1000")
        int maxFilterNodes();

        /** Joins per query. */
        @WithDefault("30")
        int maxJoins();

        /** Values of an IN list. */
        @WithDefault("500")
        int maxInSize();

        /** Max parent ids per IN-list when loading {@code @ProjectedCollection} fields. */
        @WithDefault("500")
        int collectionBatchSize();

        /** Max child rows read for {@code @ProjectedCollection} fields per request. */
        @WithDefault("10000")
        int maxCollectionRows();

        /** Max nested {@code @ProjectedCollection} levels that may hold elements. */
        @WithDefault("32")
        int maxCollectionDepth();

        /** Max element DTOs produced for {@code @ProjectedCollection} fields per request. */
        @WithDefault("50000")
        int maxCollectionElements();
    }

    default QuerySettings toSettings() {
        Spec s = spec();
        return new QuerySettings(ZoneId.of(timezone()), s.maxFilterDepth(), s.maxSortFields(), s.maxFilterNodes(),
                s.maxJoins(), s.maxInSize(), s.collectionBatchSize(), s.maxCollectionRows(), s.maxCollectionDepth(),
                s.maxCollectionElements());
    }
}
