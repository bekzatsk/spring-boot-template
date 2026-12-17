#!/usr/bin/env bash
# Fails unless the release tag matches the version of every pom and CHANGELOG.md has its section.
#
# Usage (from the repository root): scripts/ci/check-release-version.sh v0.X.Y
#
# The tag is v<version>. The version must not be a -SNAPSHOT (Central rejects snapshots) and must
# equal the version of the parent pom and of every module listed in it, as Maven resolves them:
# a module's own <version> or a <parent><version> left behind by a manual bump both fail here.
set -euo pipefail

fail() { echo "::error::$*" >&2; exit 1; }

[ $# -eq 1 ] || fail "usage: $0 v<version>"
tag=$1
case $tag in
  v?*) version=${tag#v} ;;
  *) fail "tag '$tag' does not start with v (expected v<version>, e.g. v0.2.0)" ;;
esac
case $version in
  *SNAPSHOT*) fail "tag '$tag' names a SNAPSHOT version; Maven Central accepts releases only" ;;
esac
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+([.-][0-9A-Za-z.-]+)?$ ]] \
  || fail "tag '$tag' is not v<major>.<minor>.<patch>[-qualifier]"

evaluate() { # <pom> <expression>; JDK 25 warnings about Maven's own libraries dropped from stderr
  ./mvnw -q -B --no-transfer-progress -N -f "$1" help:evaluate -Dexpression="$2" -DforceStdout \
    2> >(grep -Ev '^(WARNING: |$)' >&2)
}

root_version=$(evaluate pom.xml project.version)
[ "$root_version" = "$version" ] \
  || fail "pom.xml has version '$root_version', tag '$tag' expects '$version'"

modules=$(sed -n 's:.*<module>\(.*\)</module>.*:\1:p' pom.xml)
[ -n "$modules" ] || fail "no <module> found in pom.xml"
for module in $modules; do
  for expression in project.parent.version project.version; do
    value=$(evaluate "$module/pom.xml" "$expression")
    [ "$value" = "$version" ] \
      || fail "$module/pom.xml: $expression is '$value', tag '$tag' expects '$version'"
  done
done

# "## 0.X.Y" or "## 0.X.Y — <date>"
escaped=${version//./\\.}
grep -Eq "^## ${escaped}( |\$)" CHANGELOG.md \
  || fail "CHANGELOG.md has no '## $version' section"

echo "Release $version: tag, parent pom, modules ($(echo $modules | tr ' ' ',')) and CHANGELOG.md agree."
