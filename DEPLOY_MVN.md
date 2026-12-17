# Deploy to Maven Central

Quick reference. Full background: `INSTALL_INSTRUCTION.md` §1 Option A.

Releases are built by **Flux CI** (`.flux-ci.yml` in the repository root): a pipeline started by
hand on `master` with the release version. After that nothing waits for a click until Central: the
upload runs by itself once the checks are green, and stops the deployment at VALIDATED; publishing
stays a manual click on Central, and the tag `vX.Y.Z` is pushed by hand after that (Flux has no tag
pipelines). Build and test on every push and PR stay in GitHub Actions (`ci.yml`,
`security-scan.yml`). The manual deploy from the owner's Mac (below, **Manual release**) is the
fallback.

## What is published

Since **0.2.1** one deployment holds **two** components:

| Artifact | Files |
|----------|-------|
| `kz.innlab:auth-spring-boot-starter` | pom, jar, `-sources.jar`, `-javadoc.jar`, `-tests.jar` |
| `kz.innlab:notification-spring-boot-starter` | pom, jar, `-sources.jar`, `-javadoc.jar` |

The parent `kz.innlab:auth-spring-boot-starter-parent` is **not published** any more
(`excludeArtifacts` of `central-publishing-maven-plugin`). Its role in the published poms is taken by
`flatten-maven-plugin` (configured in the parent's `pluginManagement`, declared by both starters): the
pom each starter publishes has no `<parent>`, explicit `groupId`/`artifactId`/`version`, every
dependency with its version, scope and `optional` resolved (Spring Boot's BOM and the parent's
`dependencyManagement` filled in), test dependencies dropped, and the metadata Central requires
(`name`, `description`, `url`, `licenses`, `developers`, `scm`). Consumers change nothing.
`demo-app` is never published. Up to 0.2.0 the parent was published, and those versions keep it on
Central.

## Release from Flux CI

### One-time setup (the owner, in Flux)

1. **CI/CD → Secrets**, **organization** scope (INNLAB), every one marked **protected**. They sit at
   the organization level on purpose, so other projects of the organization can publish with the
   same Central token and signing key. Protected variables reach only pipelines of protected
   branches; `master`, the default branch, is always protected:

   | Variable | Value |
   |----------|-------|
   | `CENTRAL_TOKEN_USERNAME` | user token name from central.sonatype.com → Account → Generate User Token |
   | `CENTRAL_TOKEN_PASSWORD` | user token password from the same page |
   | `GPG_PRIVATE_KEY` | armored private signing key: `gpg --armor --export-secret-keys D613F472A9A59A52` |
   | `GPG_PASSPHRASE` | passphrase of that key |

   Paste the values straight into the Flux form; do not save the exported key to a file.
2. **CI/CD → Config** picks up `.flux-ci.yml` from `master` (first open, *Sync from repo*, or a push
   that touches it). The push trigger is not needed: `workflow:rules` create the pipeline only for a
   manual run (`web` or `api`) of the default branch, so a push never starts a release.
3. The GitHub environment `maven-central` and its secrets are no longer used and can be deleted.

**Who can merge into `master` of any project in the organization holds these variables.** The
variables are organization-scoped, so every project's pipeline on a protected branch receives them.
A merged change to that project's `.flux-ci.yml` can print or send them anywhere; Flux masks values
in logs by exact match, which is a courtesy, not a boundary. Keep the right to merge into `master`
of the organization's repositories with the people who may publish.

### Per release

1. On a branch: set the version in all four poms, the dependency snippets and give the release its
   date in `CHANGELOG.md` (details in **Manual release → 1. Bump version**):
   ```bash
   ./mvnw versions:set -DnewVersion=0.X.Y -DgenerateBackupPoms=false
   ```
   `CHANGELOG.md` needs a heading `## 0.X.Y` (a date after ` — ` is fine).
2. PR into `master`, green CI, merge.
3. Flux → the project → **CI/CD → Run pipeline**: branch `master`, variable **KEY
   `RELEASE_VERSION`, value `0.X.Y`** (without the `v`). The form takes variables, not `spec:inputs`,
   so the file has none. **This is the release:** with the right version, the run goes all the way
   to an upload to Central (stopped at VALIDATED) without another click. Check the version against
   the poms on `master` before pressing Run.
4. The jobs run one after another, each only when the previous ones are green:
   - **check** refuses an empty `RELEASE_VERSION` first (`Run pipeline: KEY RELEASE_VERSION, value
     X.Y.Z`), then fails unless the version is not a `-SNAPSHOT`, the parent and every module
     resolve to it, and `CHANGELOG.md` has its section (`scripts/ci/check-release-version.sh`);
   - **stage** stages the bundle without credentials or signing and fails unless it holds exactly
     the core (with `-tests.jar`) and notification — no parent, no `demo-app` — their poms have no
     `<parent>` and no dependency without `<version>` (`scripts/ci/check-staged-bundle.sh`), and
     the starter jars are free of `application*.yaml` and key material
     (`scripts/ci/check-starter-jars.sh`, the same check as in `ci.yml`);
   - **deploy** starts by itself after both (`needs: [check, stage]`, no Play, no confirmation). It
     checks that the four variables are present, imports the key, writes a `settings.xml` whose
     `central` server reads the token from the environment, and runs `./mvnw clean deploy -P
     release` **with the tests**; the plugin waits until the deployment is VALIDATED. Only one
     deploy runs at a time (`resource_group: maven-central`), and it is never retried
     automatically. Surefire reports of every module are kept as the artifact `surefire-reports`
     (`*/target/surefire-reports/**`), also when the job fails.
5. https://central.sonatype.com/publishing/deployments — check that the deployment lists the two
   components (and no `auth-spring-boot-starter-parent`), then **Publish** (see **4. Manual
   publish** for the status flow), and verify
   (**5. Verify**).
6. Tag the released commit by hand (the deploy log prints the exact command):
   ```bash
   git checkout master && git pull
   git tag v0.X.Y <commit of the pipeline> && git push origin v0.X.Y
   ```

A failed run before the upload can be repeated: fix on `master`, then Run pipeline again (or Retry
the failed job). To stop a run before the upload, cancel the pipeline while **check** or **stage**
is running: there is no gate before **deploy** any more. A run that uploaded leaves a deployment on Central: drop it there before running
again, and if Sonatype rejected it, bump the patch version — a version that reached Central cannot be
reused. The checks run locally too: `scripts/ci/test-release-checks.sh` (self-test, CI runs it on
every PR).

GPG in CI: the key is imported with `gpg --batch --import`; `maven-gpg-plugin` signs with
`--pinentry-mode loopback` and `bestPractices`, reading the passphrase from `MAVEN_GPG_PASSPHRASE`
(set from `GPG_PASSPHRASE`), so no tty and no passphrase in `settings.xml`. The jobs use
`eclipse-temurin:25-jdk` (installing `gnupg` and `unzip` if the image lacks them) and a Maven
repository inside the job's workspace, not a shared `~/.m2`: a release builds from what Central
serves.

## Manual release (fallback)

Use it only when Flux CI cannot run. Same result: one deployment, stopped at VALIDATED.

### One-time setup on the Mac (already done — don't repeat)

- Sonatype Central account, namespace `kz.innlab` verified via DNS TXT on `innlab.kz`
- GPG key `D613F472A9A59A52` published to keyservers
- `~/.m2/settings.xml` has:
  - `<server id="central">` with Sonatype user token
  - `<profile id="gpg">` with `gpg.keyname`, `activeByDefault=true` — **no `gpg.passphrase`**
- macOS Keychain holds the GPG passphrase as a generic password (account `gpg`, service `maven-gpg`):
  ```bash
  security add-generic-password -a gpg -s maven-gpg -w   # prompts for the passphrase
  ```
- `pom.xml` profile `release` configured with `central-publishing-maven-plugin` + `maven-gpg-plugin` (`--pinentry-mode loopback`, `bestPractices=true`)

The signing passphrase is never stored in a file. `bestPractices` makes the GPG plugin refuse one
from `pom.xml` or `settings.xml`; it reads `MAVEN_GPG_PASSPHRASE` from the environment, or uses a
passphrase cached by `gpg-agent`.

### Per-release steps

#### 1. Bump version

The build is a Maven reactor: the parent `pom.xml` at the root and the modules
`auth-spring-boot-starter`, `notification-spring-boot-starter` and `demo-app`. Set the same version
in all four poms (the parent's `<version>` and each module's `<parent><version>`):
```bash
./mvnw versions:set -DnewVersion=0.X.Y -DgenerateBackupPoms=false   # no -SNAPSHOT, Maven Central rejects snapshots
```

One deploy from the repository root publishes everything as a **single Central deployment**:

| Artifact | Files | Why it is published |
|----------|-------|---------------------|
| `kz.innlab:auth-spring-boot-starter` | `.jar`, `-sources.jar`, `-javadoc.jar`, **`-tests.jar`**, `.pom` | The core. The `-tests.jar` is intentional too: it carries the shared test utilities (`ConsumerContext.kt`, the scanning test `AuthStarterApplication`, the H2 `application.yaml` — an explicit include list in the core's pom) that the notification module's tests depend on; it is a separate classifier and never on a consumer's runtime classpath |
| `kz.innlab:notification-spring-boot-starter` | `.jar`, `-sources.jar`, `-javadoc.jar`, `.pom` | Push, topics, preferences, mail API, IMAP |

The parent pom is not in it since 0.2.1 (`excludeArtifacts`; the starters publish flattened poms
without `<parent>`, see **What is published**). `demo-app` is never published (`maven.deploy.skip`
in its pom and `excludeArtifacts` in the `release` profile).

Bump the version refs in `README.md`, `INSTALL_INSTRUCTION.md`, `PACKAGE_USAGE.md` and
`MAIL_API_README.md` (dependency snippets of both artifacts) and give the release its date in
`CHANGELOG.md`:
```bash
grep -rnF '0.2.0' README.md INSTALL_INSTRUCTION.md PACKAGE_USAGE.md MAIL_API_README.md   # the previous version: update the snippets, not the history
```

To see exactly what would be published without sending anything, stage the bundle locally. An
empty settings file leaves the plugin no credentials, so nothing can be uploaded by mistake:
```bash
printf '<settings/>\n' > /tmp/empty-settings.xml
./mvnw -s /tmp/empty-settings.xml -P release clean deploy -DskipTests -Dgpg.skip -DskipUpload=true
find target/central-deferred -name '*.jar' -o -name '*.pom'   # the table above; no parent, no demo-app
```

#### 2. Environment

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 25)"   # Project baseline: Java 25 + Kotlin 2.4.21
export GPG_TTY=$(tty)                                 # needed for gpg pinentry loopback
export MAVEN_GPG_PASSPHRASE="$(security find-generic-password -a gpg -s maven-gpg -w)"
```

Without the Keychain entry, type the passphrase instead: `read -rs MAVEN_GPG_PASSPHRASE && export
MAVEN_GPG_PASSPHRASE`. Or rely on a passphrase cached by `gpg-agent`.

Unset it after the deploy (`unset MAVEN_GPG_PASSPHRASE`). Do not put it in a shell profile.

#### 3. Deploy

From the repository root (not from a module directory — `-pl` would split the bundle):
```bash
./mvnw clean deploy -P release -DskipTests
```

Uploads one signed bundle with both starters to Sonatype staging (no parent pom since 0.2.1).

#### 4. Manual publish

https://central.sonatype.com/publishing/deployments

Find the deployment for `0.X.Y` and check that it lists **both** components —
`auth-spring-boot-starter` and `notification-spring-boot-starter`, and no
`auth-spring-boot-starter-parent` (published only up to 0.2.0) — before publishing. Publishing a
deployment without one of them leaves the version unusable, and the
missing piece cannot be added later under the same version. Status flow:

- `PENDING` — Sonatype validating (POM, sigs, javadoc, sources)
- `VALIDATED` — click **Publish**
- `PUBLISHING` — Sonatype pushing to Central
- `PUBLISHED` — wait propagation
- `FAILED` — fix errors → bump patch → re-deploy (cannot re-use failed version)

#### 5. Verify

```bash
# Available on Central CDN (15-30 min after PUBLISHED); both must answer 200
V=0.X.Y
for a in auth-spring-boot-starter notification-spring-boot-starter; do
  curl -sI "https://repo1.maven.org/maven2/kz/innlab/$a/$V/$a-$V.pom" | head -1
done
# 200 = ready, 404 = wait

# mvnrepository.com indexes 1-24h later (third-party mirror)
open https://mvnrepository.com/artifact/kz.innlab/auth-spring-boot-starter
```

#### 6. Git tag

```bash
git add pom.xml */pom.xml README.md INSTALL_INSTRUCTION.md PACKAGE_USAGE.md MAIL_API_README.md CHANGELOG.md
git commit -m "release: 0.X.Y — <short summary>"
git tag v0.X.Y
git push && git push --tags
```

Pushing the tag starts nothing: Flux has no tag pipelines, and the release pipeline runs only by
hand.

## Common failures

| Error | Cause | Fix |
|-------|-------|-----|
| `repository element was not specified in the POM` | Forgot `-P release` | `./mvnw clean deploy -P release -DskipTests` |
| `gpg: Note: database_open waiting for lock (held by PID)` | Stale gpg keybox lock from dead PID | `rm -f ~/.gnupg/public-keys.d/*.lock && gpgconf --kill all` |
| `Do not store passphrase in any file (disk or SCM repository)…` | `gpg.passphrase` is still in `~/.m2/settings.xml` (or `-Dgpg.passphrase` on the command line) | Remove it; export `MAVEN_GPG_PASSPHRASE` from the Keychain (step 2) |
| `gpg: signing failed: Inappropriate ioctl for device` | Pinentry can't reach TTY | `export GPG_TTY=$(tty)` before deploy |
| `Failed to deploy: version already exists` | Re-publishing same version | Bump patch — Maven Central forbids overwrite |
| `Unsupported class file major version` | Java/Kotlin do not match project baseline | `export JAVA_HOME="$(/usr/libexec/java_home -v 25)"` and use Kotlin 2.4.21 |
| Sonatype validation: `missing javadoc` | Plugin not bound | Verify the `release` profile's `empty-javadoc-jar` execution (`maven-jar-plugin`, classifier `javadoc`, directory `.empty-javadoc`) |
| CI (deploy): `переменная … не задана или ветка не защищена` / `gpg: signing failed: No secret key` | Variable missing in Flux CI/CD → Secrets, or the pipeline ran on a branch that is not protected | Add it as a protected organization variable; run the pipeline on `master` |
| CI: `401` / `Unauthorized` from the central-publishing plugin | `CENTRAL_TOKEN_USERNAME`/`CENTRAL_TOKEN_PASSWORD` wrong or revoked | Generate a new user token on central.sonatype.com, update both variables in Flux |
| CI (check): `RELEASE_VERSION is not set. Run pipeline: KEY RELEASE_VERSION, value X.Y.Z` | Run pipeline started without the variable (or with an empty value) | Run pipeline again with KEY `RELEASE_VERSION`, value `0.X.Y` |
| CI (check): `tag 'v…' expects '…'` / `CHANGELOG.md has no '## …' section` | The version bump is not merged into `master` yet, or `RELEASE_VERSION` is wrong | Merge the bump, Run pipeline again with the version from the poms |
| CI (check): `tag 'v…' is not v<major>.<minor>.<patch>` / `does not start with v` | `RELEASE_VERSION` given with a `v` or not as `X.Y.Z` | Enter `0.X.Y` only |
| CI (stage): `bundle components differ from core + notification` | The parent pom or `demo-app` got into the bundle, or a starter is missing | Check `excludeArtifacts` in the `release` profile and `maven.deploy.skip` of `demo-app` |
| CI (stage): `… .pom has a <parent>` / `has a dependency without <version>` | A starter pom was not flattened (`flatten-maven-plugin` missing from its `<build><plugins>`) | Declare the plugin in the module; the configuration comes from the parent's `pluginManagement` |
| Consumer: `Could not find artifact kz.innlab:auth-spring-boot-starter-parent:pom:0.X.Y` | A pom with `<parent>` was published (only possible if the stage check was bypassed) | The version is unusable: bump the patch and release again |
| Sonatype validation: `signature missing` | GPG sign step skipped | Check `maven-gpg-plugin` bound to `verify` phase in `release` profile |

## TL;DR (manual release)

```bash
# 1. ./mvnw versions:set -DnewVersion=X -DgenerateBackupPoms=false (parent + all modules)
# 2.
export JAVA_HOME="$(/usr/libexec/java_home -v 25)"
export GPG_TTY=$(tty)
export MAVEN_GPG_PASSPHRASE="$(security find-generic-password -a gpg -s maven-gpg -w)"
./mvnw clean deploy -P release -DskipTests
unset MAVEN_GPG_PASSPHRASE
# 3. https://central.sonatype.com/publishing/deployments → both starters listed, no parent → click Publish
# 4. wait 15-30 min, verify with curl
# 5. git tag + push
```
