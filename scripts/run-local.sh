#!/bin/sh
# Optional convenience wrapper. Normal Gradle/IDE launch needs no helper script.
set -eu
cd "$(dirname "$0")/.."
exec ./gradlew bootRun
