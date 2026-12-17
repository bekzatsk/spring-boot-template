# Deploy to Maven Central

Quick reference. Full background: `INSTALL_INSTRUCTION.md` §1 Option A.

Releases are built by **Flux CI** (`.flux-ci.yml` in the repository root): a pipeline started by
hand on `master`, **without variables and without a version-bump PR**. The version comes from the
pom: `master` always holds the next release as `X.Y.Z-SNAPSHOT` in the `revision` property of the
parent `pom.xml`, and the pipeline releases `X.Y.Z`. After the start nothing waits for a click until
Central: the upload runs by itself once the checks are green, and stops the deployment at VALIDATED;
publishing stays a manual click on Central, and the tag `vX.Y.Z` and the bump of `revision` to the
next `-SNAPSHOT` are done by hand after that (Flux has no tag pipelines; the pipeline pushes nothing
to git). Build and test on every push and PR stay in GitHub Actions (`ci.yml`,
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

### The version

The version is written in one place: the `revision` property of the parent `pom.xml`
(CI-friendly versions). The parent's `<version>` and every module's `<parent><version>` are
`${revision}`; `flatten-maven-plugin` writes the resolved version into every pom that leaves the
build — `ossrh` mode for the two starters, `resolveCiFriendliesOnly` for the parent and `demo-app`
(installed by `./mvnw install`, never published) — so no installed or published pom carries
`${revision}`.

Between releases `master` holds the **next** release as `X.Y.Z-SNAPSHOT` and `CHANGELOG.md` collects
its changes under `## X.Y.Z` (no date yet). A plain build gives `X.Y.Z-SNAPSHOT`; the release
pipeline builds the same commit with `-Drevision=X.Y.Z`. Never change the version with
`versions:set`: edit `<revision>` in the parent `pom.xml` only.

### Per release

1. Make sure `master` is what should be released: `<revision>` is `0.X.Y-SNAPSHOT` and
   `CHANGELOG.md` has `## 0.X.Y` with the release's changes (a date after ` — ` is optional; adding it
   needs a PR, so it is usually added in step 6). No version-bump PR.
2. Flux → the project → **CI/CD → Run pipeline**: branch `master`, **no variables**. **This is the
   release:** the run goes all the way to an upload of `0.X.Y` to Central (stopped at VALIDATED)
   without another click.
3. The jobs run one after another, each only when the previous ones are green:
   - **check** (`scripts/ci/check-release-version.sh`) takes `project.version` from the pom and cuts
     a trailing `-SNAPSHOT` (`0.X.Y-SNAPSHOT` → `0.X.Y`; a version without it is taken as is), then
     fails unless the version is `X.Y.Z`, the parent and every module resolve to it with
     `-Drevision=0.X.Y` (no module has a version of its own), `CHANGELOG.md` has `## 0.X.Y`, and
     Maven Central does not have `0.X.Y` yet (`repo1.maven.org/maven2/kz/innlab/auth-spring-boot-starter/0.X.Y/`
     answers 404; a network error fails the check rather than skipping it). A `RELEASE_VERSION`
     passed to Run pipeline anyway must equal the computed version, or check fails: the pom is the
     only source. The version goes to the next jobs as a dotenv report (`RELEASE_VERSION=0.X.Y`,
     artifact of check, taken through `needs`) — computed once, so stage and deploy cannot work out
     another one;
   - **stage** stages the bundle with `-Drevision=$RELEASE_VERSION`, without credentials or signing,
     and fails unless it holds exactly the core (with `-tests.jar`) and notification of that
     version — no parent, no `demo-app` — their poms have no `<parent>`, no dependency without
     `<version>`, no `${revision}` and no `-SNAPSHOT` (`scripts/ci/check-staged-bundle.sh`), and the
     starter jars are free of `application*.yaml` and key material
     (`scripts/ci/check-starter-jars.sh`, the same check as in `ci.yml`);
   - **deploy** starts by itself after both (`needs: [check, stage]`, no Play, no confirmation). It
     checks that the four variables are present, imports the key, writes a `settings.xml` whose
     `central` server reads the token from the environment, and runs `./mvnw clean deploy -P
     release -Drevision=$RELEASE_VERSION` **with the tests**; the plugin waits until the deployment
     is VALIDATED. Only one deploy runs at a time (`resource_group: maven-central`), and it is never
     retried automatically. Surefire reports of every module are kept as the artifact
     `surefire-reports` (`*/target/surefire-reports/**`), also when the job fails. Its log ends with
     the next steps.
4. https://central.sonatype.com/publishing/deployments — check that the deployment lists the two
   components (and no `auth-spring-boot-starter-parent`), then **Publish** (see **4. Manual
   publish** for the status flow), and verify (**5. Verify**).
5. Tag the released commit by hand (the deploy log prints the exact command):
   ```bash
   git fetch origin
   git tag v0.X.Y <commit of the pipeline> && git push origin v0.X.Y
   ```
6. A PR into `master` that opens the next version: `<revision>` in the parent `pom.xml` to the next
   `-SNAPSHOT` (e.g. `0.X.(Y+1)-SNAPSHOT`), the date on the released heading (`## 0.X.Y — <date>`), a
   new `## 0.X.(Y+1)` section above it, and the dependency snippets in `README.md`,
   `INSTALL_INSTRUCTION.md`, `PACKAGE_USAGE.md`, `MAIL_API_README.md` moved to the released `0.X.Y`
   (they show the latest version on Central). Until it is merged, check refuses to run again:
   `0.X.Y` is on Central.

A failed run before the upload can be repeated: fix on `master`, then Run pipeline again (or Retry
the failed job). To stop a run before the upload, cancel the pipeline while **check** or **stage**
is running: there is no gate before **deploy** any more. A run that uploaded leaves a deployment on
Central that check does not see (repo1 lists a version only once it is published): drop it there
before running again, or the second run uploads a second deployment of the same version. If
Sonatype rejected it, raise `revision` to the next `-SNAPSHOT` — a version that reached Central
cannot be reused. The checks run locally too: `scripts/ci/test-release-checks.sh` (self-test, CI runs it on
every PR).

GPG in CI: the key is imported with `gpg --batch --import`; `maven-gpg-plugin` signs with
`--pinentry-mode loopback` and `bestPractices`, reading the passphrase from `MAVEN_GPG_PASSPHRASE`
(set from `GPG_PASSPHRASE`), so no tty and no passphrase in `settings.xml`. The jobs use
`eclipse-temurin:25-jdk` (installing `curl`, `gnupg` and `unzip` if the image lacks them) and a Maven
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

#### 1. Version

The build is a Maven reactor: the parent `pom.xml` at the root and the modules
`auth-spring-boot-starter`, `notification-spring-boot-starter` and `demo-app`, all at the version
in the parent's `revision` property (**The version** above). Nothing is edited for the release:
`master` holds `0.X.Y-SNAPSHOT`, and every command below passes `-Drevision=0.X.Y` (no
`-SNAPSHOT`, Maven Central rejects snapshots). The same checks as the pipeline, from the root:
```bash
scripts/ci/check-release-version.sh   # prints the version; fails if it is already on Central
```

One deploy from the repository root publishes everything as a **single Central deployment**:

| Artifact | Files | Why it is published |
|----------|-------|---------------------|
| `kz.innlab:auth-spring-boot-starter` | `.jar`, `-sources.jar`, `-javadoc.jar`, **`-tests.jar`**, `.pom` | The core. The `-tests.jar` is intentional too: it carries the shared test utilities (`ConsumerContext.kt`, the scanning test `AuthStarterApplication`, the H2 `application.yaml` — an explicit include list in the core's pom) that the notification module's tests depend on; it is a separate classifier and never on a consumer's runtime classpath |
| `kz.innlab:notification-spring-boot-starter` | `.jar`, `-sources.jar`, `-javadoc.jar`, `.pom` | Push, topics, preferences, mail API, IMAP |

The parent pom is not in it since 0.2.1 (`excludeArtifacts`; the starters publish flattened poms
without `<parent>`, see **What is published**). `demo-app` is never published (`maven.deploy.skip`
in its pom and `excludeArtifacts` in the `release` profile).

After the release (step 6), the PR that raises `revision` moves the version refs in `README.md`,
`INSTALL_INSTRUCTION.md`, `PACKAGE_USAGE.md` and `MAIL_API_README.md` (dependency snippets of both
artifacts) to the released version and dates its `CHANGELOG.md` heading:
```bash
grep -rnF '0.2.0' README.md INSTALL_INSTRUCTION.md PACKAGE_USAGE.md MAIL_API_README.md   # the previous version: update the snippets, not the history
```

To see exactly what would be published without sending anything, stage the bundle locally. An
empty settings file leaves the plugin no credentials, so nothing can be uploaded by mistake:
```bash
printf '<settings/>\n' > /tmp/empty-settings.xml
./mvnw -s /tmp/empty-settings.xml -P release clean deploy -Drevision=0.X.Y -DskipTests -Dgpg.skip -DskipUpload=true
scripts/ci/check-staged-bundle.sh 0.X.Y   # target/central-publishing/central-bundle.zip: the table above; no parent, no demo-app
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
./mvnw clean deploy -P release -Drevision=0.X.Y -DskipTests
```

Without `-Drevision` the build is `0.X.Y-SNAPSHOT`, which Central rejects. Uploads one signed bundle with both starters to Sonatype staging (no parent pom since 0.2.1).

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
- `FAILED` — fix errors → raise `revision` to the next patch → re-deploy (cannot re-use failed version)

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

#### 6. Git tag and the next version

```bash
git tag v0.X.Y <the commit that was deployed> && git push origin v0.X.Y
```

Then the same PR as in the Flux flow (**Per release**, step 6): `revision` to the next
`-SNAPSHOT`, the dated heading and a new `CHANGELOG.md` section, the dependency snippets at `0.X.Y`.

Pushing the tag starts nothing: Flux has no tag pipelines, and the release pipeline runs only by
hand.

## Common failures

| Error | Cause | Fix |
|-------|-------|-----|
| `repository element was not specified in the POM` | Forgot `-P release` | `./mvnw clean deploy -P release -DskipTests` |
| `gpg: Note: database_open waiting for lock (held by PID)` | Stale gpg keybox lock from dead PID | `rm -f ~/.gnupg/public-keys.d/*.lock && gpgconf --kill all` |
| `Do not store passphrase in any file (disk or SCM repository)…` | `gpg.passphrase` is still in `~/.m2/settings.xml` (or `-Dgpg.passphrase` on the command line) | Remove it; export `MAVEN_GPG_PASSPHRASE` from the Keychain (step 2) |
| `gpg: signing failed: Inappropriate ioctl for device` | Pinentry can't reach TTY | `export GPG_TTY=$(tty)` before deploy |
| `Failed to deploy: version already exists` | Re-publishing same version | Raise `revision` to the next patch `-SNAPSHOT` — Maven Central forbids overwrite |
| `Unsupported class file major version` | Java/Kotlin do not match project baseline | `export JAVA_HOME="$(/usr/libexec/java_home -v 25)"` and use Kotlin 2.4.21 |
| Sonatype validation: `missing javadoc` | Plugin not bound | Verify the `release` profile's `empty-javadoc-jar` execution (`maven-jar-plugin`, classifier `javadoc`, directory `.empty-javadoc`) |
| CI (deploy): `переменная … не задана или ветка не защищена` / `gpg: signing failed: No secret key` | Variable missing in Flux CI/CD → Secrets, or the pipeline ran on a branch that is not protected | Add it as a protected organization variable; run the pipeline on `master` |
| CI: `401` / `Unauthorized` from the central-publishing plugin | `CENTRAL_TOKEN_USERNAME`/`CENTRAL_TOKEN_PASSWORD` wrong or revoked | Generate a new user token on central.sonatype.com, update both variables in Flux |
| CI (check): `… is already on Maven Central … Raise revision in pom.xml on master to the next -SNAPSHOT` | The release was published, but the PR opening the next version is not merged yet (**Per release**, step 6) | Merge a PR with `revision` at the next `-SNAPSHOT` and its `CHANGELOG.md` section, Run pipeline again |
| CI (check): `cannot check Maven Central for …` | repo1.maven.org did not answer (network, timeout, 5xx): the check fails rather than releasing blind | Run pipeline again (or Retry check) once Central answers |
| CI (check): `RELEASE_VERSION '…' was passed to Run pipeline, but the pom gives …` | The variable was given in the Run pipeline form (or set as a CI/CD variable) | Run pipeline without variables; to release another version, change `revision` on `master` |
| CI (check): `CHANGELOG.md has no '## …' section` | `master` has no section for the version being released | PR the section into `master`, Run pipeline again |
| CI (check): `release version '…' is not X.Y.Z` | `revision` is not `X.Y.Z-SNAPSHOT` (e.g. `0.3-SNAPSHOT` or a qualifier) | Set `<revision>` to `X.Y.Z-SNAPSHOT` |
| CI (check): `…/pom.xml: … with -Drevision=…` | The parent's `<version>` or a module's `<parent><version>` is written out instead of `${revision}`, or a module has a `<version>` of its own | `<version>${revision}</version>` in the parent and every module's `<parent>`, no module `<version>` |
| CI (stage/deploy): `RELEASE_VERSION did not come from check (reports:dotenv)` | The job ran without check's dotenv artifact (e.g. `needs` edited, or check's artifacts expired before a retry) | Run pipeline again |
| CI (stage): `… .pom still holds ${revision}` / `refers to a -SNAPSHOT version` | The bundle was built without `-Drevision`, or a starter's flatten is missing | Build with `-Drevision=$RELEASE_VERSION`; declare `flatten-maven-plugin` in the module |
| CI (stage): `bundle components differ from core + notification` | The parent pom or `demo-app` got into the bundle, or a starter is missing | Check `excludeArtifacts` in the `release` profile and `maven.deploy.skip` of `demo-app` |
| CI (stage): `… .pom has a <parent>` / `has a dependency without <version>` | A starter pom was not flattened (`flatten-maven-plugin` missing from its `<build><plugins>`) | Declare the plugin in the module; the configuration comes from the parent's `pluginManagement` |
| Consumer: `Could not find artifact kz.innlab:auth-spring-boot-starter-parent:pom:0.X.Y` | A pom with `<parent>` was published (only possible if the stage check was bypassed) | The version is unusable: bump the patch and release again |
| Sonatype validation: `signature missing` | GPG sign step skipped | Check `maven-gpg-plugin` bound to `verify` phase in `release` profile |

## TL;DR (manual release)

```bash
# 1. master holds revision X-SNAPSHOT and "## X" in CHANGELOG.md; scripts/ci/check-release-version.sh
# 2.
export JAVA_HOME="$(/usr/libexec/java_home -v 25)"
export GPG_TTY=$(tty)
export MAVEN_GPG_PASSPHRASE="$(security find-generic-password -a gpg -s maven-gpg -w)"
./mvnw clean deploy -P release -Drevision=X -DskipTests
unset MAVEN_GPG_PASSPHRASE
# 3. https://central.sonatype.com/publishing/deployments → both starters listed, no parent → click Publish
# 4. wait 15-30 min, verify with curl
# 5. git tag vX <commit> + push; PR: revision → next -SNAPSHOT, dated CHANGELOG heading, snippets at X
```
