#!/usr/bin/env bash
# Local self-test of the release checks (no network for the bundle and jar cases, no upload).
#
# Usage (from the repository root): scripts/ci/test-release-checks.sh
#
# Each case runs a check against a temporary copy of the poms or a fabricated bundle/jar and
# expects it to pass, or to fail with a given message, so a check that fails for the wrong
# reason does not count.
set -euo pipefail

root=$(pwd)
ci=$root/scripts/ci
work=$(mktemp -d "${TMPDIR:-/tmp}/release-checks.XXXXXX")
trap 'rm -rf "$work"' EXIT
failures=0

expect() { # <pass|message to expect> <description> <command...>
  local want=$1 what=$2; shift 2
  local out status=0
  out=$("$@" 2>&1) || status=$?
  if [ "$want" = pass ]; then
    if [ $status -eq 0 ]; then echo "ok   $what"; return; fi
  elif [ $status -ne 0 ] && printf '%s' "$out" | grep -qF -- "$want"; then
    echo "ok   $what"; return
  fi
  echo "FAIL $what (exit $status, expected: $want)"; printf '%s\n' "$out" | tail -5 | sed 's/^/     /'
  failures=$((failures + 1))
}

# --- version / tag -------------------------------------------------------------------------
current=$(sed -n 's:^\t<version>\(.*\)</version>:\1:p' pom.xml | head -1)
[ -n "$current" ] || { echo "cannot read the parent version from pom.xml"; exit 1; }

copy_repo() { # <dir> <version>: poms, wrapper and CHANGELOG with every pom at <version>
  mkdir -p "$1"
  (cd "$root" && tar -cf - mvnw .mvn pom.xml CHANGELOG.md */pom.xml) | tar -xf - -C "$1"
  for pom in "$1"/pom.xml "$1"/*/pom.xml; do
    sed -i.bak "s:<version>$current</version>:<version>$2</version>:" "$pom" && rm "$pom.bak"
  done
}
in_dir() { local dir=$1; shift; (cd "$dir" && "$@"); }

copy_repo "$work/snapshot" "$current"
expect "SNAPSHOT version" "fails on a -SNAPSHOT tag" \
  in_dir "$work/snapshot" "$ci/check-release-version.sh" "v$current"
expect "tag 'v0.2.0' expects '0.2.0'" "fails when the poms are still -SNAPSHOT" \
  in_dir "$work/snapshot" "$ci/check-release-version.sh" v0.2.0

copy_repo "$work/release" 0.2.0
expect pass "passes when tag, poms and CHANGELOG agree" \
  in_dir "$work/release" "$ci/check-release-version.sh" v0.2.0
expect "tag 'v0.2.1' expects '0.2.1'" "fails when the tag differs from the poms" \
  in_dir "$work/release" "$ci/check-release-version.sh" v0.2.1
expect "does not start with v" "fails on a tag without v" \
  in_dir "$work/release" "$ci/check-release-version.sh" 0.2.0

copy_repo "$work/nochangelog" 0.3.0
expect "CHANGELOG.md has no '## 0.3.0' section" "fails without a CHANGELOG section" \
  in_dir "$work/nochangelog" "$ci/check-release-version.sh" v0.3.0

# A module that carries its own <version> next to the parent's.
copy_repo "$work/module" 0.2.0
sed -i.bak 's:<artifactId>demo-app</artifactId>:&<version>0.2.0-local</version>:' "$work/module/demo-app/pom.xml"
rm "$work/module/demo-app/pom.xml.bak"
expect "demo-app/pom.xml: project.version is '0.2.0-local'" "fails when a module's version differs" \
  in_dir "$work/module" "$ci/check-release-version.sh" v0.2.0

# --- staged bundle ---------------------------------------------------------------------------
bundle() { # <name> <files...>: zip of empty files under kz/innlab
  local dir=$work/bundle-$1; shift
  mkdir -p "$dir"
  for f in "$@"; do mkdir -p "$dir/kz/innlab/$(dirname "$f")"; : > "$dir/kz/innlab/$f"; done
  (cd "$dir" && zip -qr ../"$(basename "$dir")".zip kz)
  echo "$dir.zip"
}
v=0.2.0
full=(
  "auth-spring-boot-starter-parent/$v/auth-spring-boot-starter-parent-$v.pom"
  "auth-spring-boot-starter-parent/$v/auth-spring-boot-starter-parent-$v-javadoc.jar"
  "auth-spring-boot-starter/$v/auth-spring-boot-starter-$v.pom"
  "auth-spring-boot-starter/$v/auth-spring-boot-starter-$v.jar"
  "auth-spring-boot-starter/$v/auth-spring-boot-starter-$v-sources.jar"
  "auth-spring-boot-starter/$v/auth-spring-boot-starter-$v-javadoc.jar"
  "auth-spring-boot-starter/$v/auth-spring-boot-starter-$v-tests.jar"
  "notification-spring-boot-starter/$v/notification-spring-boot-starter-$v.pom"
  "notification-spring-boot-starter/$v/notification-spring-boot-starter-$v.jar"
  "notification-spring-boot-starter/$v/notification-spring-boot-starter-$v-sources.jar"
  "notification-spring-boot-starter/$v/notification-spring-boot-starter-$v-javadoc.jar"
)
expect pass "bundle with parent, core and notification passes" \
  "$ci/check-staged-bundle.sh" $v "$(bundle full "${full[@]}")"
expect "bundle components differ" "bundle with demo-app fails" \
  "$ci/check-staged-bundle.sh" $v "$(bundle demo "${full[@]}" "demo-app/$v/demo-app-$v.jar")"
expect "bundle components differ" "bundle without notification fails" \
  "$ci/check-staged-bundle.sh" $v "$(bundle nonotif "${full[@]:0:7}")"
expect "lacks kz/innlab/auth-spring-boot-starter/$v/auth-spring-boot-starter-$v-tests.jar" \
  "bundle without the core's tests jar fails" \
  "$ci/check-staged-bundle.sh" $v "$(bundle notests "${full[@]:0:6}" "${full[@]:7}")"
expect "another version" "bundle of another version fails" \
  "$ci/check-staged-bundle.sh" 0.2.1 "$(bundle full2 "${full[@]}")"

# --- starter jars ------------------------------------------------------------------------------
jars() { # <name> <file to put in the core jar or ->
  local dir=$work/jars-$1
  for m in auth-spring-boot-starter notification-spring-boot-starter; do
    mkdir -p "$dir/$m/target/content/META-INF"; : > "$dir/$m/target/content/META-INF/MANIFEST.MF"
    [ "$2" != - ] && [ $m = auth-spring-boot-starter ] && : > "$dir/$m/target/content/$2"
    (cd "$dir/$m/target/content" && zip -qr "../$m-$v.jar" .)
  done
  echo "$dir"
}
expect pass "clean starter jars pass" in_dir "$(jars clean -)" "$ci/check-starter-jars.sh"
expect "found in auth-spring-boot-starter/target/auth-spring-boot-starter-$v.jar" \
  "jar with application.yaml fails" in_dir "$(jars yaml application.yaml)" "$ci/check-starter-jars.sh"

if [ $failures -ne 0 ]; then echo "$failures case(s) failed"; exit 1; fi
echo "All release checks behave as expected."
