#!/usr/bin/env bash
set -euo pipefail
nbu_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
mvn -B -ntp -f "$nbu_root/../obs-tls/pom.xml" install -DskipTests
mvn -B -ntp -f "$nbu_root/pom.xml" verify
