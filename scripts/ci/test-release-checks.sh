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
# Versions and CHANGELOG are fixtures, independent of the repository's own version (SNAPSHOT
# between releases, a release version on the tagged commit) and of its CHANGELOG.
current=$(sed -n 's:^\t<version>\(.*\)</version>:\1:p' pom.xml | head -1)
[ -n "$current" ] || { echo "cannot read the parent version from pom.xml"; exit 1; }
current_re=$(printf '%s' "$current" | sed 's/[.]/\\./g')

copy_repo() { # <dir> <version>: poms and wrapper with every pom at <version>, fixture CHANGELOG
  mkdir -p "$1"
  (cd "$root" && tar -cf - mvnw .mvn pom.xml */pom.xml) | tar -xf - -C "$1"
  for pom in "$1"/pom.xml "$1"/*/pom.xml; do
    sed -i.bak "s:<version>$current_re</version>:<version>$2</version>:" "$pom" && rm "$pom.bak"
    grep -qF "<version>$2</version>" "$pom" || { echo "cannot set version $2 in $pom"; exit 1; }
  done
  printf '# Changelog\n\n## 7.4.0\n\nNext.\n\n## 7.3.1 — 2026-01-02\n\nFixture.\n' > "$1/CHANGELOG.md"
}
in_dir() { local dir=$1; shift; (cd "$dir" && "$@"); }

copy_repo "$work/snapshot" 7.3.1-SNAPSHOT
expect "SNAPSHOT version" "fails on a -SNAPSHOT tag" \
  in_dir "$work/snapshot" "$ci/check-release-version.sh" v7.3.1-SNAPSHOT
expect "tag 'v7.3.1' expects '7.3.1'" "fails when the poms are still -SNAPSHOT" \
  in_dir "$work/snapshot" "$ci/check-release-version.sh" v7.3.1

copy_repo "$work/release" 7.3.1
expect pass "passes when tag, poms and CHANGELOG agree (dated heading)" \
  in_dir "$work/release" "$ci/check-release-version.sh" v7.3.1
expect "tag 'v7.3.2' expects '7.3.2'" "fails when the tag differs from the poms" \
  in_dir "$work/release" "$ci/check-release-version.sh" v7.3.2
expect "does not start with v" "fails on a tag without v" \
  in_dir "$work/release" "$ci/check-release-version.sh" 7.3.1

copy_repo "$work/undated" 7.4.0
expect pass "passes with an undated CHANGELOG heading" \
  in_dir "$work/undated" "$ci/check-release-version.sh" v7.4.0

copy_repo "$work/nochangelog" 7.5.0
expect "CHANGELOG.md has no '## 7.5.0' section" "fails without a CHANGELOG section" \
  in_dir "$work/nochangelog" "$ci/check-release-version.sh" v7.5.0

# A module that carries its own <version> next to the parent's.
copy_repo "$work/module" 7.3.1
sed -i.bak 's:<artifactId>demo-app</artifactId>:&<version>7.3.1-local</version>:' "$work/module/demo-app/pom.xml"
rm "$work/module/demo-app/pom.xml.bak"
expect "demo-app/pom.xml: project.version is '7.3.1-local'" "fails when a module's version differs" \
  in_dir "$work/module" "$ci/check-release-version.sh" v7.3.1

# --- staged bundle ---------------------------------------------------------------------------
# A published pom as flatten-maven-plugin writes it: no <parent>, every dependency with a version.
flat_pom() { # <artifactId>
  printf '%s\n' '<?xml version="1.0" encoding="UTF-8"?>' '<project>' '  <modelVersion>4.0.0</modelVersion>' \
    '  <groupId>kz.innlab</groupId>' "  <artifactId>$1</artifactId>" "  <version>$v</version>" \
    '  <!-- <parent> and a <dependency> without <version> in a comment do not count -->' \
    '  <dependencies>' '    <dependency>' '      <groupId>org.springframework.boot</groupId>' \
    '      <artifactId>spring-boot-starter-mail</artifactId>' '      <version>4.2.0</version>' \
    '      <scope>compile</scope>' '      <optional>true</optional>' '    </dependency>' \
    '  </dependencies>' '</project>'
}
bundle() { # <name> <files...>: zip under kz/innlab; poms get flat_pom, other files are empty
  local dir=$work/bundle-$1; shift
  mkdir -p "$dir"
  for f in "$@"; do
    mkdir -p "$dir/kz/innlab/$(dirname "$f")"
    case $f in
      *.pom) flat_pom "${f%%/*}" > "$dir/kz/innlab/$f" ;;
      *) : > "$dir/kz/innlab/$f" ;;
    esac
  done
  echo "$dir"
}
zipped() { (cd "$1" && zip -qr ../"$(basename "$1")".zip kz); echo "$1.zip"; }
v=0.2.1
full=(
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
parent=(
  "auth-spring-boot-starter-parent/$v/auth-spring-boot-starter-parent-$v.pom"
  "auth-spring-boot-starter-parent/$v/auth-spring-boot-starter-parent-$v-javadoc.jar"
)
core_pom="kz/innlab/auth-spring-boot-starter/$v/auth-spring-boot-starter-$v.pom"
notification_pom="kz/innlab/notification-spring-boot-starter/$v/notification-spring-boot-starter-$v.pom"

expect pass "bundle with core and notification passes" \
  "$ci/check-staged-bundle.sh" $v "$(zipped "$(bundle full "${full[@]}")")"
expect "bundle components differ" "bundle with the parent pom fails" \
  "$ci/check-staged-bundle.sh" $v "$(zipped "$(bundle parent "${full[@]}" "${parent[@]}")")"
expect "bundle components differ" "bundle with demo-app fails" \
  "$ci/check-staged-bundle.sh" $v "$(zipped "$(bundle demo "${full[@]}" "demo-app/$v/demo-app-$v.jar")")"
expect "bundle components differ" "bundle without notification fails" \
  "$ci/check-staged-bundle.sh" $v "$(zipped "$(bundle nonotif "${full[@]:0:5}")")"
expect "lacks kz/innlab/auth-spring-boot-starter/$v/auth-spring-boot-starter-$v-tests.jar" \
  "bundle without the core's tests jar fails" \
  "$ci/check-staged-bundle.sh" $v "$(zipped "$(bundle notests "${full[@]:0:4}" "${full[@]:5}")")"
expect "another version" "bundle of another version fails" \
  "$ci/check-staged-bundle.sh" 0.2.2 "$(zipped "$(bundle full2 "${full[@]}")")"

dir=$(bundle withparent "${full[@]}")
sed -i.bak 's:<modelVersion>4.0.0</modelVersion>:&<parent><groupId>kz.innlab</groupId><artifactId>auth-spring-boot-starter-parent</artifactId><version>'$v'</version></parent>:' \
  "$dir/$notification_pom" && rm "$dir/$notification_pom.bak"
expect "$notification_pom has a <parent>" "bundle pom with a <parent> fails" \
  "$ci/check-staged-bundle.sh" $v "$(zipped "$dir")"

dir=$(bundle noversion "${full[@]}")
sed -i.bak 's:</dependencies>:<dependency><groupId>org.jsoup</groupId><artifactId>jsoup</artifactId></dependency>&:' \
  "$dir/$core_pom" && rm "$dir/$core_pom.bak"
expect "$core_pom has a dependency without <version>: org.jsoup:jsoup" \
  "bundle pom with a dependency without a version fails" \
  "$ci/check-staged-bundle.sh" $v "$(zipped "$dir")"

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
