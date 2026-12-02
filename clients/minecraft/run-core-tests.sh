#!/usr/bin/env bash
# Compiles the Minecraft-independent core and runs its tests with plain javac (no Gradle/Maven needed).
# Usage: ./run-core-tests.sh [path to the fallout-forecast-clients repo root, default ../..]
set -euo pipefail
CLIENTS="${1:-../..}"
OUT=build/core-test
rm -rf "$OUT" && mkdir -p "$OUT"
find src/main/java/dev/falloutforecast/mc/core src/test/java -name '*.java' > "$OUT/sources.txt"
javac -d "$OUT" -encoding UTF-8 --release 21 -Xlint:-options @"$OUT/sources.txt"
for t in ${TESTS:-CodecTest}; do
  java -cp "$OUT" dev.falloutforecast.mc.test.$t "$CLIENTS/docs/open-protocol" "$CLIENTS/assets"
done
