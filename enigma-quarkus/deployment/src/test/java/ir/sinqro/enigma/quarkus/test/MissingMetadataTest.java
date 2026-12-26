package ir.sinqro.enigma.quarkus.test;

import io.quarkus.test.QuarkusExtensionTest;
import ir.sinqro.enigma.metadata.TypeMetadata;
import ir.sinqro.enigma.quarkus.test.Model.Site;
import ir.sinqro.enigma.quarkus.test.Model.SiteDto;
import org.jboss.shrinkwrap.api.asset.EmptyAsset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

/** A DTO that was compiled without the annotation processor stops the build. */
class MissingMetadataTest {

    @RegisterExtension
    static final QuarkusExtensionTest APP = new QuarkusExtensionTest()
            .withApplicationRoot(jar -> jar.addClasses(Site.class, SiteDto.class)
                    .addAsResource(EmptyAsset.INSTANCE, "META-INF/services/" + TypeMetadata.class.getName()))
            .overrideConfigKey("quarkus.datasource.db-kind", "h2")
            .overrideConfigKey("quarkus.datasource.jdbc.url", "jdbc:h2:mem:missing")
            .assertException(e -> assertThat(e).hasStackTraceContaining("No Enigma metadata for " + SiteDto.class.getName())
                    .hasStackTraceContaining("enigma-processor"));

    @Test
    void neverStarts() {
        fail("the build should have failed");
    }
}
