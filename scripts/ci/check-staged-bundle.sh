#!/usr/bin/env bash
# Fails unless the Central bundle holds exactly the core and notification, with poms a consumer
# can resolve on their own: no <parent>, a <version> on every dependency, no ${revision} and no
# -SNAPSHOT.
#
# Usage (from the repository root, after a staging run):
#   ./mvnw -s <empty settings.xml> -P release clean deploy -Drevision=<version> -DskipTests -Dgpg.skip -DskipUpload=true
#   scripts/ci/check-staged-bundle.sh <version> [bundle.zip]
#
# The bundle defaults to target/central-publishing/central-bundle.zip, which the
# central-publishing plugin writes for a release version. Since 0.2.1 the parent pom is not
# published: a starter pom that still names it, or leaves a dependency's version to its
# dependencyManagement, cannot be resolved by a consumer (flatten-maven-plugin writes them).
# demo-app must never be in the bundle, and a deployment missing a component leaves the version
# unusable for good.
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
  "$base/notification-spring-boot-starter" | sort)
if [ "$found" != "$expected" ]; then
  fail "bundle components differ from core + notification (no parent, no demo-app). Found:
$found"
fi

others=$(printf '%s\n' "$entries" | grep -v '/$' | grep -v "^$base/[^/]*/$version/" || true)
[ -z "$others" ] || fail "bundle holds files of another version than $version:
$others"

required="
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

# The published poms, comments dropped: no <parent>, and every <dependency> carries a <version>.
# perl is part of every Debian/Ubuntu image (perl-base), the CI image included.
for pom in $(printf '%s\n' "$entries" | grep '\.pom$'); do
  content=$(unzip -p "$bundle" "$pom" | perl -0777 -pe 's/<!--.*?-->//gs')
  # The version is the revision property, set with -Drevision=<version> by the release build.
  if printf '%s' "$content" | grep -qF '${revision}'; then
    fail "$pom still holds \${revision}; build with -Drevision=$version"
  fi
  if printf '%s' "$content" | grep -q -- '-SNAPSHOT'; then
    fail "$pom refers to a -SNAPSHOT version; build with -Drevision=$version"
  fi
  if printf '%s' "$content" | grep -q '<parent>'; then
    fail "$pom has a <parent>; the parent pom is not published, so a consumer cannot resolve it"
  fi
  unversioned=$(printf '%s' "$content" | perl -0777 -ne '
    while (/<dependency>(.*?)<\/dependency>/gs) {
      my $d = $1;
      next if $d =~ /<version>/;
      my ($g) = $d =~ /<groupId>\s*(.*?)\s*<\/groupId>/s;
      my ($a) = $d =~ /<artifactId>\s*(.*?)\s*<\/artifactId>/s;
      print "$g:$a\n";
    }')
  [ -z "$unversioned" ] || fail "$pom has a dependency without <version>: $unversioned"
done

echo "Bundle $bundle: core and notification $version, no parent, no demo-app; poms without <parent>, every dependency versioned, no \${revision} or -SNAPSHOT."
