#!/bin/sh
# Sets the version of all modules, e.g. ./set-version.sh 3.0.0
set -eu
[ $# -eq 1 ] || { echo "usage: $0 <version>" >&2; exit 1; }
cd "$(dirname "$0")"
for project in . enigma-quarkus; do
    mvn -B -ntp -q -f "$project/pom.xml" org.codehaus.mojo:versions-maven-plugin:2.19.1:set \
        -DnewVersion="$1" -DgenerateBackupPoms=false -DprocessAllModules
done
