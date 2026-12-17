#!/usr/bin/env bash
# Fails if a published starter jar ships application configuration or key material.
#
# Usage (from the repository root, after package): scripts/ci/check-starter-jars.sh
#
# application*.yaml configure demo-app only. Shipped in a starter jar they load into consumers,
# dev-code overrides included. Checked in both published jars (not -sources, -javadoc or the
# core's -tests jar of shared test utilities). Used by ci.yml and the Flux release pipeline (.flux-ci.yml).
set -euo pipefail

for module in auth-spring-boot-starter notification-spring-boot-starter; do
  jars=$(ls "$module"/target/"$module"-*.jar 2>/dev/null | grep -Ev -- '-(sources|javadoc|tests)\.jar$' || true)
  [ -n "$jars" ] || { echo "::error::no jar built for $module"; exit 1; }
  for jar in $jars; do
    if unzip -l "$jar" | grep -E 'application[^/]*\.(ya?ml|properties)$|\.(p12|jks|pem|key)$'; then
      echo "::error::application configuration or key material found in $jar"
      exit 1
    fi
  done
done
echo "Starter jars carry no application configuration or key material."
