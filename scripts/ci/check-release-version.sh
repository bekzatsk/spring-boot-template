#!/usr/bin/env bash
# Works out the release version from the poms and fails unless it can be released.
#
# Usage (from the repository root): scripts/ci/check-release-version.sh [dotenv-file]
#
# The version is the parent's project.version (the revision property) with a trailing -SNAPSHOT
# cut off: 0.2.1-SNAPSHOT on master releases 0.2.1; a version without -SNAPSHOT is taken as is.
# Then:
#   - it is X.Y.Z;
#   - RELEASE_VERSION, if set in the environment (passed to Run pipeline), equals it: the pom is
#     the only source of the version;
#   - built with -Drevision=<version>, the parent and every module listed in it have that version,
#     as Maven resolves them: a module's own <version>, or a <parent><version> written out instead
#     of taken from the revision property, fails here;
#   - CHANGELOG.md has a "## <version>" section (a date after it is optional);
#   - Maven Central has no such version yet (it is immutable). A network error fails the check
#     rather than skipping it. MAVEN_CENTRAL_URL overrides https://repo1.maven.org/maven2.
# On success it prints the version and writes RELEASE_VERSION=<version> to dotenv-file, if given
# (the check job's reports:dotenv, which stage and deploy take).
set -euo pipefail

fail() { echo "::error::$*" >&2; exit 1; }

[ $# -le 1 ] || fail "usage: $0 [dotenv-file]"
dotenv=${1:-}
passed=${RELEASE_VERSION:-}
central=${MAVEN_CENTRAL_URL:-https://repo1.maven.org/maven2}

evaluate() { # <pom> <expression> [maven args...]; JDK 25 warnings about Maven's libraries dropped
  local pom=$1 expression=$2 out status=0; shift 2
  out=$(./mvnw -q -B --no-transfer-progress -N -f "$pom" "$@" help:evaluate -Dexpression="$expression" \
    -DforceStdout 2> >(grep -Ev '^(WARNING: |$)' >&2)) || status=$?
  # -q prints Maven's errors on stdout: show them instead of taking them for the value.
  if [ $status -ne 0 ]; then printf '%s\n' "$out" | grep -F '[ERROR]' | head -5 >&2; return $status; fi
  printf '%s' "$out"
}

pom_version=$(evaluate pom.xml project.version) || fail "pom.xml: Maven cannot read project.version (output above)"
version=${pom_version%-SNAPSHOT}
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] \
  || fail "release version '$version' is not X.Y.Z (pom.xml has '$pom_version'; set revision to X.Y.Z-SNAPSHOT)"

if [ -n "$passed" ] && [ "$passed" != "$version" ]; then
  fail "RELEASE_VERSION '$passed' was passed to Run pipeline, but the pom gives $version ($pom_version).
The version comes from the revision property in pom.xml only: run the pipeline without RELEASE_VERSION."
fi

root_version=$(evaluate pom.xml project.version -Drevision="$version") \
  || fail "pom.xml: Maven cannot read project.version with -Drevision=$version (output above)"
[ "$root_version" = "$version" ] \
  || fail "pom.xml: project.version is '$root_version' with -Drevision=$version; its <version> must be \${revision}"

modules=$(sed -n 's:.*<module>\(.*\)</module>.*:\1:p' pom.xml)
[ -n "$modules" ] || fail "no <module> found in pom.xml"
for module in $modules; do
  for expression in project.parent.version project.version; do
    # Maven itself fails when the parent it names is neither ../pom.xml nor in a repository.
    value=$(evaluate "$module/pom.xml" "$expression" -Drevision="$version") \
      || fail "$module/pom.xml: Maven cannot read $expression with -Drevision=$version (output above); a module inherits the version: <parent><version>\${revision}</version>"
    [ "$value" = "$version" ] \
      || fail "$module/pom.xml: $expression is '$value' with -Drevision=$version, expected '$version'; a module inherits the version: <parent><version>\${revision}</version>, no <version> of its own"
  done
done

# "## X.Y.Z" or "## X.Y.Z — <date>"
escaped=${version//./\\.}
grep -Eq "^## ${escaped}( |\$)" CHANGELOG.md \
  || fail "CHANGELOG.md has no '## $version' section; add it on master before the release"

# The version directory of the core exists on Central only once that version is published.
url="$central/kz/innlab/auth-spring-boot-starter/$version/"
status=0
code=$(curl -sS -o /dev/null -w '%{http_code}' --max-time 30 --retry 2 "$url") || status=$?
case "$status:$code" in
  0:404) ;;
  0:200) fail "$version is already on Maven Central ($url): a published version can never be replaced.
Raise revision in pom.xml on master to the next -SNAPSHOT (and add its CHANGELOG.md section), then run the pipeline again." ;;
  *) fail "cannot check Maven Central for $version: curl exit $status, HTTP '$code' from $url. Run the pipeline again once Central answers." ;;
esac

if [ -n "$dotenv" ]; then
  printf 'RELEASE_VERSION=%s\n' "$version" > "$dotenv"
fi
echo "Release $version (pom $pom_version): parent, modules ($(echo $modules | tr ' ' ',')) and CHANGELOG.md agree; not on Maven Central yet."
