#!/usr/bin/env bash
# Local self-test of the release checks (no upload; Maven Central is a stub, only Maven itself
# may download the help plugin).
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

# --- release version -----------------------------------------------------------------------
# The revision and CHANGELOG are fixtures, independent of the repository's own version and
# CHANGELOG. Maven Central is never contacted: a stub curl first on PATH answers with the HTTP
# code in STUB_CURL_CODE, or fails like curl does without network (STUB_CURL_EXIT), and logs the
# URLs it was asked for.
grep -q '<revision>[^<]*</revision>' pom.xml || { echo "cannot find <revision> in pom.xml"; exit 1; }

copy_repo() { # <dir> <revision>: poms and wrapper with the given revision, fixture CHANGELOG
  mkdir -p "$1"
  (cd "$root" && tar -cf - mvnw .mvn pom.xml */pom.xml) | tar -xf - -C "$1"
  sed -i.bak "s:<revision>[^<]*</revision>:<revision>$2</revision>:" "$1/pom.xml" && rm "$1/pom.xml.bak"
  grep -qF "<revision>$2</revision>" "$1/pom.xml" || { echo "cannot set revision $2 in $1/pom.xml"; exit 1; }
  printf '# Changelog\n\n## 7.4.0\n\nNext.\n\n## 7.3.1 — 2026-01-02\n\nFixture.\n' > "$1/CHANGELOG.md"
}
in_dir() { local dir=$1; shift; (cd "$dir" && "$@"); }

# The stub replaces every curl on PATH, including the one mvnw uses to download Maven itself on a
# machine that has never run it (a fresh CI runner): fetch the wrapper's Maven once, with the real
# curl, before any stubbed run.
"$root/mvnw" -q --version > /dev/null 2>&1 || { echo "mvnw cannot start Maven"; exit 1; }

stub=$work/stub-bin
mkdir -p "$stub"
cat > "$stub/curl" <<'STUB'
#!/usr/bin/env bash
for arg; do case $arg in http*://*) echo "$arg" >> "$STUB_CURL_LOG" ;; esac; done
if [ -n "${STUB_CURL_EXIT:-}" ]; then echo "curl: (6) Could not resolve host: repo1.maven.org" >&2; exit "$STUB_CURL_EXIT"; fi
printf '%s' "${STUB_CURL_CODE:-404}"
STUB
chmod +x "$stub/curl"
export STUB_CURL_LOG=$work/curl.log
# check-release-version.sh with the stub curl, Central at <code> (or network down with "exit"),
# RELEASE_VERSION as passed to Run pipeline (empty: not passed), dotenv written to <dir>/release.env.
check_version() { # <dir> <404|200|500|exit> <RELEASE_VERSION or "">
  local dir=$1 code=$2 passed=$3
  : > "$STUB_CURL_LOG"
  if [ "$code" = exit ]; then
    (cd "$dir" && PATH="$stub:$PATH" STUB_CURL_EXIT=6 RELEASE_VERSION=$passed "$ci/check-release-version.sh" release.env)
  else
    (cd "$dir" && PATH="$stub:$PATH" STUB_CURL_CODE=$code RELEASE_VERSION=$passed "$ci/check-release-version.sh" release.env)
  fi
}
dotenv_is() { # <dir> <version>: the dotenv the check left for stage and deploy
  [ "$(cat "$1/release.env")" = "RELEASE_VERSION=$2" ] || { echo "release.env: $(cat "$1/release.env" 2>&1)"; return 1; }
}
asked_central() { # <url fragment>: the stub was asked for it
  grep -qF -- "$1" "$STUB_CURL_LOG" || { echo "curl was asked for: $(cat "$STUB_CURL_LOG")"; return 1; }
}

copy_repo "$work/snapshot" 7.3.1-SNAPSHOT
expect pass "7.3.1-SNAPSHOT releases 7.3.1 (dated CHANGELOG heading, not on Central)" \
  check_version "$work/snapshot" 404 ""
expect pass "  … and leaves RELEASE_VERSION=7.3.1 for stage and deploy" dotenv_is "$work/snapshot" 7.3.1
expect pass "  … after asking Central for the core's 7.3.1 directory" \
  asked_central "https://repo1.maven.org/maven2/kz/innlab/auth-spring-boot-starter/7.3.1/"
expect pass "passes when RELEASE_VERSION is passed and equals the computed version" \
  check_version "$work/snapshot" 404 7.3.1
expect "RELEASE_VERSION '7.3.2' was passed to Run pipeline, but the pom gives 7.3.1" \
  "fails when RELEASE_VERSION is passed and differs" \
  check_version "$work/snapshot" 404 7.3.2
expect "7.3.1 is already on Maven Central" "fails when the version is already on Central" \
  check_version "$work/snapshot" 200 ""
expect "Raise revision in pom.xml on master to the next -SNAPSHOT" "  … and says how to fix it" \
  check_version "$work/snapshot" 200 ""
expect "cannot check Maven Central" "fails, not skips, when Central cannot be reached" \
  check_version "$work/snapshot" exit ""
expect "cannot check Maven Central" "fails on an unexpected answer from Central" \
  check_version "$work/snapshot" 500 ""

copy_repo "$work/undated" 7.4.0
expect pass "a revision without -SNAPSHOT is released as is (undated CHANGELOG heading)" \
  check_version "$work/undated" 404 ""
expect pass "  … as 7.4.0" dotenv_is "$work/undated" 7.4.0

copy_repo "$work/nochangelog" 7.5.0-SNAPSHOT
expect "CHANGELOG.md has no '## 7.5.0' section" "fails without a CHANGELOG section" \
  check_version "$work/nochangelog" 404 ""

copy_repo "$work/format" 7.3-SNAPSHOT
expect "release version '7.3' is not X.Y.Z" "fails on a version that is not X.Y.Z" \
  check_version "$work/format" 404 ""

# A module that carries its own <version> next to the parent's.
copy_repo "$work/module" 7.3.1-SNAPSHOT
sed -i.bak 's:<artifactId>demo-app</artifactId>:&<version>7.3.1-local</version>:' "$work/module/demo-app/pom.xml"
rm "$work/module/demo-app/pom.xml.bak"
expect "demo-app/pom.xml: project.version is '7.3.1-local'" "fails when a module has its own version" \
  check_version "$work/module" 404 ""

# A module whose <parent><version> is written out instead of taken from the revision property:
# with -Drevision=7.3.1 the reactor would build it against another parent.
copy_repo "$work/literal" 7.3.1-SNAPSHOT
sed -i.bak 's:<version>${revision}</version>:<version>7.3.1-SNAPSHOT</version>:' \
  "$work/literal/notification-spring-boot-starter/pom.xml"
rm "$work/literal/notification-spring-boot-starter/pom.xml.bak"
expect "notification-spring-boot-starter/pom.xml: Maven cannot read project.parent.version with -Drevision=7.3.1" \
  "fails when a module's parent version is not the revision property" \
  check_version "$work/literal" 404 ""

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

# A pom built without -Drevision, or flattened without resolving the revision property.
dir=$(bundle placeholder "${full[@]}")
sed -i.bak 's:</dependencies>:<dependency><groupId>kz.innlab</groupId><artifactId>auth-spring-boot-starter</artifactId><version>${revision}</version></dependency>&:' \
  "$dir/$notification_pom" && rm "$dir/$notification_pom.bak"
expect "$notification_pom still holds \${revision}" "bundle pom with an unresolved revision fails" \
  "$ci/check-staged-bundle.sh" $v "$(zipped "$dir")"

dir=$(bundle snapshot "${full[@]}")
sed -i.bak 's:<version>4.2.0</version>:<version>0.2.1-SNAPSHOT</version>:' \
  "$dir/$core_pom" && rm "$dir/$core_pom.bak"
expect "$core_pom refers to a -SNAPSHOT version" "bundle pom with a -SNAPSHOT version fails" \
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
