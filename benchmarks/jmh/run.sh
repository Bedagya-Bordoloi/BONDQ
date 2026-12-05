#!/usr/bin/env bash
# Runs the JMH suite and stores raw output under benchmarks/results/. Same as `make benchmark`.
# Optional: pass JMH args, e.g. ./benchmarks/jmh/run.sh -p cache=true -f 2
set -euo pipefail
cd "$(dirname "$0")/../.."
mkdir -p benchmarks/results
./mvnw -B -Pjmh -DskipTests package
./mvnw -B -q -Pjmh dependency:build-classpath -Dmdep.outputFile=target/jmh.cp
java -cp "target/classes:$(cat target/jmh.cp)" org.openjdk.jmh.Main com.yubiquant.bench \
  -rf json -rff benchmarks/results/jmh.json "$@" | tee benchmarks/results/jmh.txt
{ echo "host: $(uname -a)"; java -version 2>&1; nproc 2>/dev/null || sysctl -n hw.ncpu; } > benchmarks/results/environment.txt
