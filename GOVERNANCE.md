# Governance

Enigma is maintained by its owner, [@esseJl](https://github.com/esseJl), who reviews pull requests, decides
on the direction and publishes releases.

- **Decisions** are made in public issues and pull requests. If there is no agreement, the maintainer decides
  and explains why.
- **New maintainers** are invited by the existing ones after a series of good contributions and reviews.
- **Versions** follow [Semantic Versioning](https://semver.org/). The public API consists of the packages
  `annotation`, `exception`, `grouping`, `model`, `query`, `repository`, `service`, `quarkus` and
  `utils.response` below `ir.sinqro.enigma`, the configuration keys and the JSON format of requests. The
  packages `engine`, `metadata`, `processor` and everything named `runtime` or `deployment` are internal,
  although they are visible.
- **Deprecated** API stays for at least one minor version.

If the project moves to another organization, this document will be replaced by the rules of that organization.
