#!/bin/sh
# Builds, tests and installs everything. Arguments are passed to both Maven builds.
# Requires a JDK 17 or later.
set -eu
cd "$(dirname "$0")"
mvn -B -ntp install "$@"
mvn -B -ntp -f enigma-quarkus/pom.xml install "$@"
