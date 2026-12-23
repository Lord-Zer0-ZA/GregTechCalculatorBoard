#!/bin/sh
set -eu
cd "$(dirname "$0")"
if [ -x .gradle/jdk17/bin/java ]; then
    export JAVA_HOME="$PWD/.gradle/jdk17"
fi
exec ./gradlew -PdevWorld runClient "$@"
