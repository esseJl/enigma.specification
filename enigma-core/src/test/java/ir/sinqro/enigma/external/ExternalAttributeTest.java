package ir.sinqro.enigma.external;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalAttributeTest {

    enum Health {GOOD, POOR, UNKNOWN}

    @Test
    void aSnapshotDoesNotFollowItsSource() {
        Map<Long, String> sessions = new ConcurrentHashMap<>(Map.of(1L, "a"));
        ExternalAttribute<Boolean> online = ExternalAttribute.flag("online", sessions::keySet);
        ExternalAttribute.Snapshot<Boolean> before = online.snapshot();
        sessions.put(2L, "b");
        sessions.remove(1L);
        assertThat(before.valueOf(1L)).isTrue();
        assertThat(before.valueOf(2L)).isFalse();
        assertThat(before.valueOf(null)).isFalse();
        assertThat(before.snapshot()).isSameAs(before);
        assertThat(online.snapshot().values()).containsOnlyKeys(2L);
        assertThatThrownBy(() -> before.values().put(3L, true)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void missingKeysAndValuesHaveTheDefault() {
        Map<Long, Health> source = new HashMap<>();
        source.put(1L, Health.POOR);
        source.put(2L, null);
        source.put(null, Health.GOOD);
        ExternalAttribute<Health> health = ExternalAttribute.of("health", Health.class, () -> source);
        assertThat(health.snapshot().valueOf(2L)).isNull();
        assertThat(health.otherwise(Health.UNKNOWN).snapshot().valueOf(2L)).isEqualTo(Health.UNKNOWN);
        assertThat(health.snapshot().values()).containsOnlyKeys(1L);
        assertThat(ExternalAttribute.flag("x", () -> Arrays.asList(1L, null, 1L)).snapshot().values())
                .containsOnlyKeys(1L);
    }

    @Test
    void theSourceIsReadWhenASnapshotIsTaken() {
        AtomicInteger reads = new AtomicInteger();
        ExternalAttribute<Boolean> flag = ExternalAttribute.flag("x", () -> {
            reads.incrementAndGet();
            return Set.of();
        }).keyedBy("owner.id").otherwise(true);
        assertThat(reads).hasValue(0);
        assertThat(flag.snapshot().keyPath()).isEqualTo("owner.id");
        assertThat(reads).hasValue(1);
    }

    @Test
    void valuesCanBeOrderedByPriority() {
        ExternalAttribute<Health> health = ExternalAttribute.of("health", Health.class, Map::of);
        List<Health> values = Arrays.asList(Health.values());
        values.sort(health.priority(Health.UNKNOWN, Health.POOR).order());
        assertThat(values).containsExactly(Health.UNKNOWN, Health.POOR, Health.GOOD);
        values.sort(health.order());
        assertThat(values).containsExactly(Health.values());
        assertThat(ExternalAttribute.of("n", int.class, Map::of).order()).isNotNull();
        assertThat(ExternalAttribute.of("o", Object.class, Map::of).order()).isNull();
    }

    @Test
    void mistakesOfTheApplicationAreExplained() {
        assertThatThrownBy(() -> ExternalAttribute.flag(" ", Set::of)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExternalAttribute.flag("x", Set::of).keyedBy(""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExternalAttribute.flag("x", () -> null).snapshot())
                .isInstanceOf(NullPointerException.class).hasMessageContaining("'x' returned null");
    }

    @Test
    void snapshotsCanBeTakenWhileTheSourceChanges() throws Exception {
        ConcurrentHashMap<Integer, Boolean> sessions = new ConcurrentHashMap<>();
        for (int i = 0; i < 1_000; i++) {
            sessions.put(i, true); // these stay
        }
        AtomicBoolean stop = new AtomicBoolean();
        Thread writer = new Thread(() -> {
            for (int i = 1_000; !stop.get(); i = i == 50_000 ? 1_000 : i + 1) {
                sessions.put(i, true);
                sessions.remove(i - 500 < 1_000 ? 1_000 : i - 500);
            }
        });
        writer.start();
        try {
            ExternalAttribute<Boolean> online = ExternalAttribute.flag("online", sessions::keySet);
            for (int round = 0; round < 500; round++) {
                ExternalAttribute.Snapshot<Boolean> snapshot = online.snapshot();
                for (int i = 0; i < 1_000; i++) {
                    assertThat(snapshot.valueOf(i)).isTrue();
                }
            }
        } finally {
            stop.set(true);
            writer.join();
        }
    }
}
