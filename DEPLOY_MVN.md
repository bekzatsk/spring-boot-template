# Deploy to Maven Central

Quick reference. Full background: `INSTALL_INSTRUCTION.md` §1 Option A.

Releases are built by GitHub Actions (`.github/workflows/release.yml`) when a `v*` tag is pushed.
The workflow stops the deployment at VALIDATED; publishing stays a manual click on Central. The
manual deploy from the owner's Mac (below, **Manual release**) is the fallback.

## Release from GitHub Actions

### One-time setup (the owner, in the GitHub repository settings)

1. **Settings → Environments → New environment `maven-central`.**
   - *Required reviewers*: yourself — every release run waits for an approval before it gets the
     secrets.
   - *Deployment branches and tags*: **Selected branches and tags**, add the tag rule `v*`, so the
     secrets are never handed to a run from another ref.
2. **Environment secrets** of `maven-central` (not repository secrets, so no other workflow sees them):

   | Secret | Value |
   |--------|-------|
   | `CENTRAL_TOKEN_USERNAME` | user token name from central.sonatype.com → Account → Generate User Token |
   | `CENTRAL_TOKEN_PASSWORD` | user token password from the same page |
   | `GPG_PRIVATE_KEY` | armored private signing key: `gpg --armor --export-secret-keys D613F472A9A59A52` |
   | `GPG_PASSPHRASE` | passphrase of that key |

   Paste the values straight into the GitHub form; do not save the exported key to a file.
3. Optional: **Settings → Rules → Rulesets**, a tag ruleset on `v*` restricting who may create tags.

### Per release

1. On a branch: set the version in all four poms, the dependency snippets and `CHANGELOG.md`
   (details in **Manual release → 1. Bump version**):
   ```bash
   ./mvnw versions:set -DnewVersion=0.X.Y -DgenerateBackupPoms=false
   ```
   `CHANGELOG.md` needs a heading `## 0.X.Y` (a date after ` — ` is fine).
2. PR into `master`, green CI, merge.
3. Tag the merge commit and push the tag:
   ```bash
   git checkout master && git pull
   git tag v0.X.Y && git push origin v0.X.Y
   ```
4. Actions → **Release** → approve the `maven-central` deployment. The job:
   - fails before building unless the tag is `v<version>`, the version is not a `-SNAPSHOT`, the parent
     and every module resolve to it, and `CHANGELOG.md` has its section
     (`scripts/ci/check-release-version.sh`);
   - stages the bundle without credentials or signing and fails unless it holds exactly the parent,
     the core (with `-tests.jar`) and notification, no `demo-app` (`scripts/ci/check-staged-bundle.sh`),
     and unless the starter jars are free of `application*.yaml` and key material
     (`scripts/ci/check-starter-jars.sh`, the same check as in `ci.yml`);
   - runs `./mvnw clean deploy -P release` **with the tests**, signs and uploads; the plugin waits
     until the deployment is VALIDATED.
5. https://central.sonatype.com/publishing/deployments — check that the deployment lists all three
   components, then **Publish** (see **4. Manual publish** for the status flow), and verify
   (**5. Verify**).

A failed run before the upload can be repeated: Actions → **Release** → *Run workflow* with the tag
(e.g. `v0.2.0`), or fix on `master`, delete and re-push the tag. A run that uploaded leaves a
deployment on Central: drop it there before re-running, and if Sonatype rejected it, bump the patch
version — a version that reached Central cannot be reused. Two runs for the same tag never overlap
(`concurrency`). The checks run locally too: `scripts/ci/test-release-checks.sh` (self-test, CI runs
it on every PR).

GPG in CI: the key is imported with `gpg --batch --import`; `maven-gpg-plugin` signs with
`--pinentry-mode loopback` and `bestPractices`, reading the passphrase from `MAVEN_GPG_PASSPHRASE`,
so no tty and no passphrase in `settings.xml`.

## Manual release (fallback)

Use it only when Actions cannot run. Same result: one deployment, stopped at VALIDATED.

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
| `kz.innlab:auth-spring-boot-starter-parent` | `.pom` (+ empty javadoc jar) | Intentionally: both starters' poms name it as `<parent>` and take dependency versions from its `dependencyManagement`; without it on Central a consumer cannot resolve them |
| `kz.innlab:auth-spring-boot-starter` | `.jar`, `-sources.jar`, `-javadoc.jar`, **`-tests.jar`**, `.pom` | The core. The `-tests.jar` is intentional too: it carries the shared test utilities (`ConsumerContext.kt`, the scanning test `AuthStarterApplication`, the H2 `application.yaml` — an explicit include list in the core's pom) that the notification module's tests depend on; it is a separate classifier and never on a consumer's runtime classpath |
| `kz.innlab:notification-spring-boot-starter` | `.jar`, `-sources.jar`, `-javadoc.jar`, `.pom` | Push, topics, preferences, mail API, IMAP |

`demo-app` is never published (`maven.deploy.skip` in its pom and `excludeArtifacts` in the
`release` profile).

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
find target/central-deferred -name '*.jar' -o -name '*.pom'   # the table above; no demo-app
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

Uploads one signed bundle with all three artifacts to Sonatype staging.

#### 4. Manual publish

https://central.sonatype.com/publishing/deployments

Find the deployment for `0.X.Y` and check that it lists **all three** components —
`auth-spring-boot-starter-parent`, `auth-spring-boot-starter`, `notification-spring-boot-starter` —
before publishing. Publishing a deployment without one of them leaves the version unusable, and the
missing piece cannot be added later under the same version. Status flow:

- `PENDING` — Sonatype validating (POM, sigs, javadoc, sources)
- `VALIDATED` — click **Publish**
- `PUBLISHING` — Sonatype pushing to Central
- `PUBLISHED` — wait propagation
- `FAILED` — fix errors → bump patch → re-deploy (cannot re-use failed version)

#### 5. Verify

```bash
# Available on Central CDN (15-30 min after PUBLISHED); all three must answer 200
V=0.X.Y
for a in auth-spring-boot-starter-parent auth-spring-boot-starter notification-spring-boot-starter; do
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

The pushed tag starts the **Release** workflow. The version is already on Central, so **reject** the
`maven-central` deployment approval in Actions (unapproved, the run gets no secrets and uploads
nothing).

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
| CI: `secret GPG_PRIVATE_KEY is not set` / `gpg: signing failed: No secret key` | Secret missing, or set as a repository secret instead of in the `maven-central` environment | Add it under Settings → Environments → `maven-central` |
| CI: `401` / `Unauthorized` from the central-publishing plugin | `CENTRAL_TOKEN_USERNAME`/`CENTRAL_TOKEN_PASSWORD` wrong or revoked | Generate a new user token on central.sonatype.com, update both secrets |
| CI: `tag 'v…' expects '…'` / `CHANGELOG.md has no '## …' section` | Tag pushed before the version bump was merged, or for the wrong commit | Delete the tag (`git push origin :refs/tags/vX.Y.Z`), merge the bump, tag again |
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
# 3. https://central.sonatype.com/publishing/deployments → all three components listed → click Publish
# 4. wait 15-30 min, verify with curl
# 5. git tag + push
```
