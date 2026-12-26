# Contributing

Bug reports, questions and pull requests are welcome.

## Before you start

- For a bug, open an issue with the entity, the DTO and the request that show it. A failing test is best.
- For a new feature or a change of the public API, open an issue first, so we can agree on it before you
  spend time on code.
- Do not report vulnerabilities in public; see [SECURITY.md](SECURITY.md).

## Building

You need a JDK 21 or later and Maven 3.9.

```sh
./build.sh                                   # everything, with all tests
mvn verify -pl enigma-core,enigma-engine -am # a part of it
mvn verify -Pcoverage                        # coverage reports in target/site/jacoco
```

The tests use H2. To run the query tests on another database, set `ENIGMA_TEST_DB_URL`,
`ENIGMA_TEST_DB_USER` and `ENIGMA_TEST_DB_PASSWORD`. Native builds are described in the guides for
[Spring](docs/spring.md#native-images) and [Quarkus](docs/quarkus.md#native-executables).

[docs/architecture.md](docs/architecture.md) explains the modules.

## Pull requests

- Add a test that fails without your change. Behaviour that both integrations share belongs in
  `integration-tests/contract`, which runs on both.
- Do not use reflection on DTOs or entities at runtime. Extend the annotation processor instead.
- Do not add dependencies to `enigma-core` and `enigma-processor`.
- Add a line to `CHANGELOG.md` if users will notice the change.
- Sign off your commits (`git commit -s`) to certify the
  [Developer Certificate of Origin](https://developercertificate.org/).
- You may use AI tools, but you must have read, understood and tested what you submit.

Contributions are licensed under the [Apache License 2.0](LICENSE).
