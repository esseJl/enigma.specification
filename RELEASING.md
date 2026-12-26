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
2. Move the entries of `CHANGELOG.md` from *Unreleased* to the new version, with its date.
3. Create a GitHub release with a tag such as `v3.0.0`. The workflow *Release* builds and tests that version,
   signs it and uploads two deployments: the Spring modules and the Quarkus extension.
4. Look at both deployments in the [portal](https://central.sonatype.com/publishing/deployments) and publish
   them, the Spring modules first. A published version can never be changed or removed.
5. Raise the snapshot version: `./set-version.sh 3.1.0-SNAPSHOT`.

To rehearse without uploading: `mvn verify -Prelease -Dgpg.skip`.
