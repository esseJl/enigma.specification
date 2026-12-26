package ir.sinqro.enigma.sample;

import ir.sinqro.enigma.contract.EnigmaContract;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Runs the contract against an executable that was started separately: {@code -Denigma.url=http://localhost:8080}. */
@EnabledIfSystemProperty(named = "enigma.url", matches = "http.+")
class NativeExecutableTest extends EnigmaContract {

    @Override
    protected String baseUrl() {
        return System.getProperty("enigma.url");
    }
}
