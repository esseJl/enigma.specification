package ir.sinqro.enigma.sample;

import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import ir.sinqro.enigma.contract.EnigmaContract;

@QuarkusTest
class QuarkusContractTest extends EnigmaContract {

    @TestHTTPResource
    String url;

    @Override
    protected String baseUrl() {
        return url.replaceAll("/+$", "");
    }
}
