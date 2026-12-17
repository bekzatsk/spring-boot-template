#!/usr/bin/env bash
# Fails unless the Central bundle holds exactly the parent pom, the core and notification.
#
# Usage (from the repository root, after a staging run):
#   ./mvnw -s <empty settings.xml> -P release clean deploy -Dgpg.skip -DskipUpload=true
#   scripts/ci/check-staged-bundle.sh <version> [bundle.zip]
#
# The bundle defaults to target/central-publishing/central-bundle.zip, which the
# central-publishing plugin writes for a release version. demo-app must never be in it, and a
# deployment missing one of the three components leaves the version unusable for good.
set -euo pipefail

fail() { echo "::error::$*" >&2; exit 1; }

[ $# -ge 1 ] && [ $# -le 2 ] || fail "usage: $0 <version> [bundle.zip]"
version=$1
bundle=${2:-target/central-publishing/central-bundle.zip}
[ -f "$bundle" ] || fail "no bundle at $bundle"

entries=$(unzip -Z1 "$bundle")
base=kz/innlab

# Every artifactId in the bundle, from kz/innlab/<artifactId>/<version>/<file>.
found=$(printf '%s\n' "$entries" | grep -v '/$' | awk -F/ '{print $1"/"$2"/"$3}' | sort -u)
expected=$(printf '%s\n' \
  "$base/auth-spring-boot-starter" \
  "$base/auth-spring-boot-starter-parent" \
  "$base/notification-spring-boot-starter" | sort)
if [ "$found" != "$expected" ]; then
  fail "bundle components differ from parent + core + notification. Found:
$found"
fi

others=$(printf '%s\n' "$entries" | grep -v '/$' | grep -v "^$base/[^/]*/$version/" || true)
[ -z "$others" ] || fail "bundle holds files of another version than $version:
$others"

required="
auth-spring-boot-starter-parent/$version/auth-spring-boot-starter-parent-$version.pom
auth-spring-boot-starter/$version/auth-spring-boot-starter-$version.pom
auth-spring-boot-starter/$version/auth-spring-boot-starter-$version.jar
auth-spring-boot-starter/$version/auth-spring-boot-starter-$version-sources.jar
auth-spring-boot-starter/$version/auth-spring-boot-starter-$version-javadoc.jar
auth-spring-boot-starter/$version/auth-spring-boot-starter-$version-tests.jar
notification-spring-boot-starter/$version/notification-spring-boot-starter-$version.pom
notification-spring-boot-starter/$version/notification-spring-boot-starter-$version.jar
notification-spring-boot-starter/$version/notification-spring-boot-starter-$version-sources.jar
notification-spring-boot-starter/$version/notification-spring-boot-starter-$version-javadoc.jar
"
for file in $required; do
  printf '%s\n' "$entries" | grep -qxF "$base/$file" || fail "bundle lacks $base/$file"
done

echo "Bundle $bundle: parent, core and notification $version, no demo-app."
