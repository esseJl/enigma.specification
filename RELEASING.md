# Releasing

## Once

1. Register at [central.sonatype.com](https://central.sonatype.com) and verify the namespace
   `ir.sinqro.enigma` or `ir.sinqro`. This needs a DNS TXT record on `sinqro.ir`. Without control over that
   domain, change the group id of all POMs to `io.github.essejl`, which is verified with a GitHub login.
2. Create a user token in the portal.
3. Create a GPG key and send the public key to `keyserver.ubuntu.com`.
4. In the repository settings, create the environment `maven-central`, require your approval for it, and add
   the secrets `CENTRAL_USERNAME`, `CENTRAL_PASSWORD`, `GPG_PRIVATE_KEY` (ASCII-armored) and `GPG_PASSPHRASE`.

## Every release

1. Check that CI is green, including the native jobs.
2. Check that the POMs have the version to release (`./set-version.sh 3.1.0`) and that `CHANGELOG.md` and the
   versions in `docs/spring.md` match it. Rehearse it as described below.
3. Create a GitHub release with a tag such as `v3.1.0`. The workflow *Release* builds and tests that version,
   signs it and uploads two deployments: the Spring modules and the Quarkus extension.
4. Look at both deployments in the [portal](https://central.sonatype.com/publishing/deployments) and publish
   them, the Spring modules first. A published version can never be changed or removed.
5. Set the version for further development with `./set-version.sh`.

To rehearse without signing or uploading:

```sh
mvn install -Prelease -Dgpg.skip
mvn verify -Prelease -Dgpg.skip -f enigma-quarkus/pom.xml
```

The profile `release` stops the build if the project or one of its dependencies has a snapshot version.
