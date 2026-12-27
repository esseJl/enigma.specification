package ir.sinqro.enigma.contract;

import ir.sinqro.enigma.external.ExternalAttribute;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** State of the books that is not in the database. */
public final class Desk {

    public enum Demand {LOW, HIGH}

    private static final Map<Long, String> READERS = new ConcurrentHashMap<>(Map.of(2L, "Ada", 4L, "Bob"));
    private static final Map<Long, Demand> DEMAND = new ConcurrentHashMap<>(
            Map.of(1L, Demand.LOW, 2L, Demand.HIGH, 5L, Demand.HIGH));

    private Desk() {
    }

    public static Collection<ExternalAttribute<?>> attributes() {
        return List.of(ExternalAttribute.flag("lent", READERS::keySet),
                ExternalAttribute.of("demand", Demand.class, () -> DEMAND));
    }
}
