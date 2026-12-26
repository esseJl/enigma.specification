#!/bin/sh
# Builds, tests and installs everything. Arguments are passed to both Maven builds.
# Requires a JDK 21 or later (the Spring modules are compiled for Java 17).
set -eu
cd "$(dirname "$0")"
mvn -B -ntp install "$@"
mvn -B -ntp -f enigma-quarkus/pom.xml install "$@"
