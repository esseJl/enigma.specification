package ir.sinqro.enigma.quarkus.test;

import io.quarkus.test.QuarkusExtensionTest;
import ir.sinqro.enigma.engine.QuerySettings;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/** The settings of version 3.0.0, which had no {@code quarkus.} in front. */
class LegacyConfigTest {

    @RegisterExtension
    static final QuarkusExtensionTest APP = new QuarkusExtensionTest()
            .withEmptyApplication()
            .overrideConfigKey("quarkus.datasource.db-kind", "h2")
            .overrideConfigKey("quarkus.datasource.jdbc.url", "jdbc:h2:mem:legacy")
            .overrideConfigKey("enigma.timezone", "Europe/Berlin")
            .overrideConfigKey("enigma.spec.max-in-size", "2")
            .overrideConfigKey("enigma.spec.max-joins", "3")
            .overrideConfigKey("quarkus.enigma.spec.max-joins", "4");

    @Inject
    QuerySettings settings;

    @Test
    void areUsedUnlessTheNewOnesAreSet() {
        assertThat(settings.zone()).isEqualTo(ZoneId.of("Europe/Berlin"));
        assertThat(settings.maxInSize()).isEqualTo(2);
        assertThat(settings.maxJoins()).isEqualTo(4);
        assertThat(settings.maxSortFields()).isEqualTo(20);
    }
}
