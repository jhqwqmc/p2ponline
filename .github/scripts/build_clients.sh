#!/usr/bin/env bash
set -euo pipefail

mirror=https://maven-central.storage-download.googleapis.com/maven2/
log=$(mktemp)
trap 'rm -f -- "$log"' EXIT
build=(bash ./gradlew buildAll --warning-mode=fail --console=plain "$@")

# Shared GitHub runners can hit Maven Central's rate limit on a cold cache
if P2PONLINE_MAVEN_CENTRAL="$mirror" "${build[@]}" 2>&1 | tee "$log"; then
  exit 0
else
  status=$?
fi

# Gradle can disable a repository for the rest of a build after an HTTP error
if ! grep -E 'Could not (GET|HEAD|get resource)|Failed to get resource|^[[:space:]]*- https://' "$log" | grep -F "$mirror" >/dev/null; then
  exit "$status"
fi

echo "::warning::Maven mirror unavailable, retrying the build with Maven Central"
unset P2PONLINE_MAVEN_CENTRAL
"${build[@]}"
