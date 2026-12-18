# In-App-Update (#61) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Verified stable updates for Windows ZIP/MSI, Linux AppImage and macOS DMG, hints for package-manager installs, as specified in the spec below.

**Architecture:** A new package `kst4contest.service.update` in `core` checks a signed feed, downloads against a signed `SHA256SUMS.txt` and prepares a platform launch plan; `app-desktop` shows indicator, menu entry and window and runs the exit-and-launch sequence. Build values (version, repository, keys) are generated into the JAR; CI marks the package type, signs checksums, and the website feed gains an `<updatePackages>` block.

**Tech Stack:** Java 21 (`java.net.http`, `java.security` Ed25519), Kotlin + Compose Desktop, Gradle (Kotlin DSL), JUnit 5, Node.js (Eleventy website), GitHub Actions, bash/PowerShell.

**Spec:** `docs/superpowers/specs/2026-10-11-auto-update-design.md` — read it in full before any task. Section names below (1a–1e, Baustein 2–4b) refer to it.

## Global Constraints

- Comments and Javadoc in English only; user-facing texts only in `app-desktop/src/main/i18n/strings_{de,en}.properties`, never built in `core` (core returns enums).
- DTOs as explicit classes, not records (AGENTS.md).
- Nothing in `core` touches a UI toolkit; UI hand-over through `UiDispatcher` only. Never block on the AWT event thread.
- No `sudo`, no `pkexec`, no `Runtime.halt`.
- `VersionUtils.compareStableVersions` unchanged. ON4KST login and auto-answer keep `KST4Contest v<major.minor.patch>`.
- Feed backward compatibility: `<changeLog>` exactly seven children in the old order, `<bug>` at most three, new block only with new element names.
- Host allowlist: `github.com`, `release-assets.githubusercontent.com` (constant with date 2026-12-18 in a comment).
- Limits: feed 2 MiB, `.sig` 1 KiB, `SHA256SUMS.txt` 64 KiB, package < 1 GiB; connect 15 s, stall 30 s, total 30 min; at most 5 redirects.
- `fileName` regex `^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$`; `appVersion` regex `^[0-9]+\.[0-9]+\.[0-9]+(-[A-Za-z0-9.]+)?$`; repository regex `^[A-Za-z0-9-]+/[A-Za-z0-9._-]+$`.
- Signatures: Ed25519, public key Base64 of X.509 SubjectPublicKeyInfo DER, signature Base64 of the raw 64 bytes over the exact file bytes.
- Official public keys do not exist yet. Their Gradle defaults stay **empty** in this plan; an empty key disables the matching path (hint only). The maintainer creates the keys (Task 15).
- Tests under `src/test` only. Read `*/build/test-results/**/*.xml`, not the exit code.
- Commits: concise English, signed. Before every `git commit`/`git push`: `export SSH_AUTH_SOCK=~/Library/Containers/com.bitwarden.desktop/Data/.bitwarden-ssh-agent.sock`. Never commit unsigned.

## Review Focus

1. **A feed served with status 200 but HTML or truncated XML** must leave the last good cache untouched — Task 7 `htmlBodyKeepsCache`.
2. **A downloaded file swapped between "Später" and "Jetzt aktualisieren"** must not be started — Task 10 `swappedFileIsNotLaunched`.
3. **Reconnect during a contest (`RECONNECT_WAIT`)** must not show the indicator — Task 12 `indicatorHiddenWhileReconnecting`.
4. **A profile switch while a check runs** must not publish into the new runtime — Task 8 `resultAfterCloseIsDropped`.
5. **AppImage in a read-only directory or started unpacked (no `$APPIMAGE`)** must fall back without breaking the running app — Task 10 `readOnlyAppImageDirFallsBack`, Task 4 `appImagePropertyWithoutEnvIsUnknown`.

---

### Task 1: Build values in the JAR (`BuildInfo`)

**Files:**
- Modify: `core/build.gradle.kts` (new task `generateBuildInfo`, resource dir)
- Create: `core/src/main/java/kst4contest/service/update/BuildInfo.java`
- Modify: `core/src/main/java/kst4contest/ApplicationConstants.java:23` (`APPLICATION_CURRENT_VERSION`)
- Test: `core/src/test/java/kst4contest/service/update/BuildInfoTest.java`, `core/src/test/java/kst4contest/ApplicationConstantsTest.java`

**Interfaces:**
- Produces: `final class BuildInfo` with `static BuildInfo current()`, package-private `static BuildInfo fromProperties(Properties p)`; `String appVersion()`, `String protocolVersion()`, `String userAgent()`, `String repository()`, `Optional<URI> feedUrl()`, `URI fallbackFeedUrl()`, `URI releasePageUrl(String version)`, `URI downloadUrl(String version, String fileName)`, `URI releaseAssetUrl(String version, String fileName)`, `Optional<PublicKey> releaseKey()`, `Optional<PublicKey> feedKey()`.
- Resource `kst4contest/build-info.properties` keys: `appVersion`, `updateRepository`, `updateFeedUrl`, `updateReleaseKey`, `updateFeedKey`.

- [ ] **Step 1: Write failing tests**

`BuildInfoTest`: `missingResourceGivesDefaults` (`fromProperties(new Properties())` → `appVersion()` = `"<composePackageVersion>-dev"` read from the generated default, repository `HamRadioOnline/kst4contest`, feed `https://kst4contest.hamradioonline.de/kst4ContestVersionInfo.xml`, keys empty); `userAgentCarriesFullVersion` (`1.50.0-rc03` → `"KST4Contest/1.50.0-rc03"`); `protocolVersionDropsSuffix` (`1.50.0-rc03` → `"1.50.0"`); `invalidAppVersionFallsBack` for `"1.50.0|x"`, `"1.50.0 rc"`, `"1.50.0\nx"`; `invalidRepositoryFallsBack` (`"evil"`, `"a/b/c"`); `httpFeedFallsBack` (`http://…`) and `userInfoFeedFallsBack` (`https://u@h/`); `emptyFeedUrlMeansNone` → `feedUrl()` empty; `forkRepositoryDerivesUrls` (`DL1ABC/kst4contest`: fallback `https://github.com/DL1ABC/kst4contest/releases/latest/download/kst4ContestVersionInfo.xml`, `downloadUrl("1.50.0","X.msi")` = `https://github.com/DL1ABC/kst4contest/releases/download/v1.50.0/X.msi`, `releasePageUrl("1.50.0")` = `…/releases/tag/v1.50.0`); `brokenKeyIsEmpty`.
`ApplicationConstantsTest`: `currentVersionHasNoSuffix` (matches `^\d+\.\d+\.\d+$`); `numericVersionMatchesProtocolVersion` (`1.50.1` encodes as `1.501`, i.e. `major + minor/100 + patch/1000`, compare with `APPLICATION_CURRENTVERSIONNUMBER` within `1e-9`).

- [ ] **Step 2: Run, expect FAIL** — `./gradlew :core:test --tests 'kst4contest.service.update.BuildInfoTest' --tests 'kst4contest.ApplicationConstantsTest'` → compilation failure.

- [ ] **Step 3: Implement**

`generateBuildInfo`: `tasks.registering(WriteProperties::class)` (or a small `DefaultTask`) writing to `layout.buildDirectory.dir("generated/build-info/kst4contest/build-info.properties")`; values from `providers.gradleProperty(...)` with defaults: `appVersion` → `"${composePackageVersion}-dev"`, `updateRepository` → `HamRadioOnline/kst4contest`, `updateFeedUrl` → official URL, keys → `""`. Declare every value as input; do not capture script-level vals in providers (configuration cache, see `generateStrings`). `sourceSets["main"].resources.srcDir(layout.buildDirectory.dir("generated/build-info"))`, `processResources` depends on it. `BuildInfo.current()` loads the resource once (lazy holder). Validation per Global Constraints; invalid → default + `java.util.logging` warning. `APPLICATION_CURRENT_VERSION = BuildInfo.current().protocolVersion()`.

- [ ] **Step 4: Run, expect PASS**; then `./gradlew :core:test` and check no existing test broke (`On4KstProtocolTest`, `MessageBusManagementThreadAutoAnswerTest` keep `KST4Contest v1.50.0`).
- [ ] **Step 5: Commit** — `feat(update): generate build values into the core JAR (#61)`

### Task 2: Version comparison by channel rule

**Files:**
- Create: `core/src/main/java/kst4contest/service/update/UpdateVersionComparator.java`
- Test: `core/src/test/java/kst4contest/service/update/UpdateVersionComparatorTest.java`

**Interfaces:**
- Produces: `static boolean isNewer(String remoteStable, String installed)`; throws nothing; returns false for unparsable input.

- [ ] **Step 1: Failing test** `UpdateVersionComparatorTest` with cases (remote, installed, expected): (`1.50.0`,`1.50.0`,false), (`1.50.1`,`1.50.0`,true), (`1.49.9`,`1.50.0`,false), (`1.50.10`,`1.50.9`,true), (`1.50.0`,`1.50.0-rc03`,true), (`1.50.0`,`1.50.0-beta-001`,true), (`1.50.0`,`1.50.0-alpha.1`,true), (`1.50.0`,`1.50.0-nightly.20261218.abc1234`,false), (`1.50.0`,`1.50.0-git.abc1234`,false), (`1.50.0`,`1.50.0-dev`,false), (`1.50.1`,`1.50.0-nightly.20261218.abc1234`,true), (`x`,`1.50.0`,false), (`1.50.0`,`garbage`,false). `beta-001` has a hyphen: the suffix is everything after the first `-`.
- [ ] **Step 2: Run, expect FAIL**.
- [ ] **Step 3: Implement** — numeric part via `VersionUtils.compareStableVersions` (catch `RuntimeException` → false); on equality: suffix starting with `rc`, `beta` or `alpha` (case-insensitive) → true, else false.
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** — `feat(update): compare versions by stable channel rule (#61)`

### Task 3: Ed25519 verification and test keys

**Files:**
- Create: `core/src/main/java/kst4contest/service/update/UpdateSignatureVerifier.java`
- Create: `core/src/test/resources/update/keys/test-release.pub.b64`, `test-feed.pub.b64`, `test-release.key.pem`, `test-feed.key.pem` (test-only key pairs; header comment file `README` saying "test keys, never used for releases")
- Create: `core/src/test/java/kst4contest/service/update/TestSigning.java` (helper: sign bytes with a PEM private key via `java.security`)
- Test: `core/src/test/java/kst4contest/service/update/UpdateSignatureVerifierTest.java`

**Interfaces:**
- Produces: `static Optional<PublicKey> parsePublicKey(String base64)`; `static boolean verify(PublicKey key, byte[] data, String base64Signature)` (false on any problem, never throws). Test helper `TestSigning.sign(byte[] data, String keyResource) -> String base64`, `TestSigning.releaseKey()`, `TestSigning.feedKey()`.

- [ ] **Step 1: Generate key pairs** — `openssl genpkey -algorithm ed25519 -out test-release.key.pem`; public: `openssl pkey -in … -pubout -outform DER | base64`. Same for feed.
- [ ] **Step 2: Failing tests** — `validSignatureVerifies`; `flippedByteFails`; `wrongKeyFails` (release sig, feed key); `emptySignatureFails`; `tooLongSignatureFails` (65 bytes); `garbageBase64Fails`; `buildInfoParsesValidKey` (`BuildInfo.fromProperties` with `updateReleaseKey` = test public key → `releaseKey()` present); `opensslSignatureVerifies` (signature produced with `openssl pkeyutl -sign -rawin` checked in as fixture `update/keys/sample.txt` + `sample.txt.sig`).
- [ ] **Step 3: Run, expect FAIL.**
- [ ] **Step 4: Implement** with `KeyFactory.getInstance("Ed25519")`, `X509EncodedKeySpec`, `Signature.getInstance("Ed25519")`; signature must decode to exactly 64 bytes.
- [ ] **Step 5: Run, expect PASS.**
- [ ] **Step 6: Commit** — `feat(update): verify Ed25519 signatures (#61)`

### Task 4: Package type and runtime resolver

**Files:**
- Create: `core/src/main/java/kst4contest/service/update/model/PackageType.java`, `UpdateStrategy.java`
- Create: `core/src/main/java/kst4contest/service/update/RuntimePackageTypeResolver.java`
- Test: `core/src/test/java/kst4contest/service/update/RuntimePackageTypeResolverTest.java`, `model/PackageTypeTest.java`

**Interfaces:**
- Produces: `enum PackageType { WINDOWS_ZIP, WINDOWS_MSI, MACOS_DMG, LINUX_APPIMAGE, FLATPAK, LINUX_DEB, LINUX_RPM, LINUX_ARCH, UNKNOWN }` with `String feedId()` (`windows-zip` …), `static PackageType fromFeedId(String)` (unknown/null → `UNKNOWN`), `UpdateStrategy updateStrategy()`, `boolean allowsDownload()`, `String fileExtension()` (`.msi` for `WINDOWS_ZIP` and `WINDOWS_MSI`, `.dmg`, `.AppImage`, else null), `PackageType feedPackage()` (`WINDOWS_ZIP` → `WINDOWS_MSI`, else itself).
- `enum UpdateStrategy { MSI_INSTALL, MSI_MANUAL, DMG_OPEN, APPIMAGE_REPLACE, FLATPAK_HINT, PACKAGE_MANAGER_HINT, RELEASE_PAGE }`.
- `RuntimePackageTypeResolver(Function<String,String> property, Function<String,String> env, Predicate<Path> exists)`; no-arg constructor uses `System::getProperty`, `System::getenv`, `Files::exists`; `PackageType resolve()`; `Optional<Path> appImagePath()`.

- [ ] **Step 1: Failing tests** — `flatpakInfoBeatsProperty` (`/.flatpak-info` exists, property `windows-msi` → `FLATPAK`); `flatpakIdEnv`; `propertyWins`; `unknownPropertyIsUnknown`; `appImagePropertyWithoutEnvIsUnknown`; `appImagePropertyWithMissingFileIsUnknown`; `appImageEnvGivesAppImage`; `allNullNoNpe`; `PackageTypeTest`: round trip of every `feedId`, `fromFeedId(null)` → `UNKNOWN`, `allowsDownload` false for `FLATPAK, UNKNOWN, LINUX_DEB, LINUX_RPM, LINUX_ARCH`.
- [ ] **Step 2: FAIL → Step 3: implement per spec 1a order → Step 4: PASS.**
- [ ] **Step 5: Commit** — `feat(update): resolve the installation type at runtime (#61)`

### Task 5: Feed parser and legacy compatibility

**Files:**
- Create: `core/src/main/java/kst4contest/service/update/UpdateFeedParser.java`, `model/UpdatePackageInfo.java`, `model/ParsedUpdateFeed.java`
- Test: `core/src/test/java/kst4contest/service/update/UpdateFeedParserTest.java`, `LegacyFeedCompatibilityTest.java`
- Fixtures: `core/src/test/resources/update/feed-1.44-legacy.xml` (copy of the currently published feed shape), `feed-extended.xml`, `feed-extended-reordered.xml`, `feed-xxe.xml`, `feed-broken.xml`

**Interfaces:**
- Consumes: `PackageType` (Task 4), existing `kst4contest.model.UpdateInformation`.
- Produces: `static ParsedUpdateFeed parse(byte[] xml)` (never throws; broken → `ParsedUpdateFeed.empty()`). `ParsedUpdateFeed`: `UpdateInformation information()` (filled as the old parser did: semantic and numeric version, adminMessage, majorChanges, release page, change log rows `[version, date, description, added, changed, fixed, removed]` with prefixes as today, bug rows of three fields, third `""` not null), `List<UpdatePackageInfo> packages()` (empty when block missing or rejected), `boolean isEmpty()`. `UpdatePackageInfo`: `PackageType packageType()`, `String architecture()`, `String fileName()`, `long fileSizeBytes()`.

- [ ] **Step 1: Failing tests** — `legacyFeedParses` (no block, change log and bugs equal to what `UpdateChecker.parseUpdateXMLFile()` gives for the same fixture today: capture expected arrays from the old class **before** Task 8 deletes it); `extendedFeedAnyOrder`; `changeLogWithEightChildrenDoesNotThrow`; `brokenXmlIsEmpty`; `xxeNotExpanded`; `unknownFormatVersionDropsBlock`; `blockVersionMismatchDropsBlock` (`semanticVersion="1.50.1"` vs latest `1.50.0`); `duplicatePackageDropsBlock` (two `windows-msi`/`x86_64`); `invalidPackageEntryIgnored` (bad `fileName`, size 0, size ≥ 1 GiB, unknown `packageType`). `LegacyFeedCompatibilityTest`: in `feed-extended.xml`, `getElementsByTagName` for each of `latestVersion, versionNumber, semanticVersion, adminMessage, majorChanges, latestVersionPathOnWebserver, changeLog, bug` returns the same count and text as in `feed-1.44-legacy.xml`, and none of them occurs inside `<updatePackages>`.
- [ ] **Step 2: FAIL → Step 3: implement** — `DocumentBuilderFactory` with `disallow-doctype-decl`, no external entities, `setXIncludeAware(false)`, `setExpandEntityReferences(false)`; read by name (`readChildText(element, name)`). `fileName` check uses `UpdateDownloadPolicy.isValidFileName` from Task 6 — implement Task 6's static method first or inline the same regex constant from a shared `UpdateLimits` class (create `core/src/main/java/kst4contest/service/update/UpdateLimits.java` holding all numeric limits and regexes from Global Constraints; Tasks 1, 6, 9 use it). **Step 4: PASS.**
- [ ] **Step 5: Commit** — `feat(update): parse the update feed by element name (#61)`

### Task 6: HTTP rules and download policy

**Files:**
- Create: `core/src/main/java/kst4contest/service/update/UpdateHttp.java`, `UpdateDownloadPolicy.java`
- Test: `core/src/test/java/kst4contest/service/update/UpdateHttpTest.java`, `UpdateDownloadPolicyTest.java`

**Interfaces:**
- Consumes: `BuildInfo`, `UpdateLimits`, `PackageType`.
- Produces: `UpdateDownloadPolicy` with `static UpdateDownloadPolicy production(String repository)`, test factory `static UpdateDownloadPolicy forTestHost(String repository, String host, int port)` (allows `http` to that host only); `Optional<PolicyViolation> checkDownloadUrl(URI uri, String version, String fileName)`, `Optional<PolicyViolation> checkRedirect(URI from, URI to)`, `static boolean isValidFileName(String name, PackageType type)`, `Optional<PolicyViolation> checkPackage(UpdatePackageInfo p, PackageType installed)`. `enum PolicyViolation { SCHEME, USER_INFO, PORT, HOST, PATH, REPOSITORY, TAG, FILE_NAME, EXTENSION, SIZE, PACKAGE_TYPE, TOO_MANY_REDIRECTS }`.
- `UpdateHttp(HttpClient client, UpdateDownloadPolicy policy, String userAgent)`: `HttpResponse<InputStream> get(URI uri, Duration connectTimeout)` follows redirects itself (`Redirect.NEVER`, max 5, relative `Location` resolved, `checkRedirect` per hop), sets `User-Agent`; throws `UpdateHttpException(UpdateError)` on violation or non-2xx; `static byte[] readLimited(InputStream in, long maxBytes)` throws on overflow.
- `enum UpdateError` (create in `model/`): `NETWORK, HTTP_STATUS, TOO_LARGE, STALLED, TIMEOUT, POLICY, SIGNATURE, CHECKSUM_MISSING, CHECKSUM_MISMATCH, FEED_INVALID, DISK_SPACE, BUSY, CANCELLED, AUTHENTICODE, IO`.

- [ ] **Step 1: Failing tests** — `UpdateDownloadPolicyTest` with the URL cases from the spec test table (`http`, user info, port 8443, host `evil.com`, `..`, `%2e`, `%2f`, `%5c`, other repository, other tag than `v<version>`, other file name than requested), file names `C:evil.msi`, `..\x`, `.hidden`, `CON` (rejected only by extension mismatch — assert rejection), `KST4Contest-v1.50.0-windows-x64.zip` for `WINDOWS_MSI` (extension), sizes 0 and `1L<<30`, package types not allowing download; redirect cases: `github.com/<repo>/releases/…` → `release-assets.githubusercontent.com/…` allowed, → `github.com/other/repo/releases/…` rejected, → `objects.githubusercontent.com` rejected, → `http://release-assets…` rejected. `UpdateHttpTest` against `com.sun.net.httpserver.HttpServer` on port 0 with `forTestHost`: user agent header present; six redirects → `TOO_MANY_REDIRECTS`; relative `Location` resolved; `readLimited` overflow throws `TOO_LARGE`.
- [ ] **Step 2: FAIL → Step 3: implement → Step 4: PASS.**
- [ ] **Step 5: Commit** — `feat(update): enforce download URL, redirect and size rules (#61)`

### Task 7: Feed client with signature and cache

**Files:**
- Create: `core/src/main/java/kst4contest/service/update/UpdateFeedClient.java`, `model/FeedFetchResult.java`
- Test: `core/src/test/java/kst4contest/service/update/UpdateFeedClientTest.java`

**Interfaces:**
- Consumes: `BuildInfo`, `UpdateHttp`, `UpdateSignatureVerifier`, `UpdateFeedParser`.
- Produces: `UpdateFeedClient(UpdateHttp http, BuildInfo info, Path cacheFile)` where `cacheFile` is `~/.praktiKST/kst4ContestVersionInfo.xml` (via `ApplicationFileUtils`) and its signature `cacheFile + ".sig"`; `FeedFetchResult fetch()` tries website (feed key) then fallback (release key); `FeedFetchResult readCache()` (re-verifies `.sig` with either key). `FeedFetchResult`: `ResultSource source()` (`NETWORK, CACHE, NONE`), `ParsedUpdateFeed feed()`, `Optional<UpdateError> error()`, `Instant cacheTime()`.

- [ ] **Step 1: Failing tests** (test server serves both URLs; `BuildInfo.fromProperties` pointing at it; keys from Task 3): `validFeedReplacesCache`; `htmlBodyKeepsCache` (200, `<html>`); `truncatedXmlKeepsCache`; `badSignatureKeepsCacheAndTriesFallback`; `missingSignatureTriesFallback`; `status500TriesFallback`; `oversizeFeedRejected` (2 MiB + 1); `websiteFeedSignedWithReleaseKeyRejected` (wrong key per source); `fallbackFeedSignedWithReleaseKeyAccepted`; `noFeedUrlUsesFallbackOnly`; `timeoutIsFailureWithoutException`; `cacheReadVerifiesSignature` (tampered cache → `NONE`); `tempFilesRemovedOnFailure`.
- [ ] **Step 2: FAIL → Step 3: implement** — download feed and `.sig` into memory with limits, verify, parse, require `!feed.isEmpty()` and a `<latestVersion>`; then write both to temp files in the cache directory and `Files.move(..., ATOMIC_MOVE)` (fallback `REPLACE_EXISTING`). **Step 4: PASS.**
- [ ] **Step 5: Commit** — `feat(update): fetch the signed feed without risking the cache (#61)`

### Task 8: Check service, preference and controller wiring

**Files:**
- Create: `core/src/main/java/kst4contest/service/update/UpdateCheckService.java`, `model/UpdateCheckResult.java`, `model/UpdateCheckState.java`
- Modify: `core/src/main/java/kst4contest/model/ChatPreferences.java` (field `notify_checkForUpdatesOnStart = true`, getter/setter, XML element `notify_checkForUpdatesOnStart` in the notifications block next to `notify_SimpleAudioNotificationsEnabled`)
- Modify: `core/src/main/java/kst4contest/controller/ChatController.java` (remove `UpdateChecker` call ~3063, `updateInformation` field and accessors ~96/129-134; add `ObservableValue<UpdateCheckResult> updateCheckResult()` and `UpdateCheckService updateCheckService()`; close the service in the controller's shutdown path)
- Delete: `core/src/main/java/kst4contest/controller/UpdateChecker.java` (after capturing fixtures for Task 5's `legacyFeedParses`)
- Modify: `app-desktop/src/test/resources/wizard-other-setters.txt`, `settings-fields.txt` (add `setNotify_checkForUpdatesOnStart`)
- Test: `core/src/test/java/kst4contest/service/update/UpdateCheckServiceTest.java`, extend `core/src/test/java/kst4contest/model/ChatPreferencesRoundTripTest.java`

**Interfaces:**
- Consumes: Tasks 1, 2, 4, 5, 7.
- Produces: `UpdateCheckService(UpdateFeedClient client, BuildInfo info, RuntimePackageTypeResolver resolver, Clock clock, Path lastCheckFile, ExecutorService executor, Supplier<String> osArch, BooleanSupplier rosetta)`; `void checkOnStartup(boolean enabledByPreference)`; `CompletableFuture<UpdateCheckResult> checkNow()` (manual, ignores rhythm; concurrent calls share one future); `ObservableValue<UpdateCheckResult> result()` (backed by `SimpleValue`, set on the executor thread); `void close()` (cancels, drops later results). `UpdateCheckResult`: `UpdateCheckState state()` (`CHECKING, UP_TO_DATE, UPDATE_AVAILABLE, HINT_ONLY, FAILED`), `ResultSource source()`, `UpdateInformation information()`, `Optional<UpdatePackageInfo> selectedPackage()`, `PackageType installedType()`, `String latestVersion()`, `Optional<UpdateError> error()`, `boolean fromManualCheck()`.

- [ ] **Step 1: Failing tests** — every case in the spec's `UpdateCheckServiceTest` row, plus `resultAfterCloseIsDropped`, `concurrentManualChecksShareOneFetch`, `startupCheckDisabledMakesNoRequest`, `manualCheckIgnoresRhythm`, `lastCheckWrittenOnlyOnSuccess`, `staleCacheOlderThan14DaysGivesNoIndicator`, `rosettaSelectsArm64`, `windowsZipSelectsMsiPackage`, `packageWithoutSemanticVersionIsHintOnly`. Use a fake `UpdateFeedClient` (subclass or interface `FeedSource` — introduce `interface FeedSource { FeedFetchResult fetch(); FeedFetchResult readCache(); }` implemented by `UpdateFeedClient`) and `ManualScheduler`/direct executor from `core/src/test/java/kst4contest/testing/`. `ChatPreferencesRoundTripTest`: field survives write/read; old file without element → `true`.
- [ ] **Step 2: FAIL → Step 3: implement**; rhythm 24 h via `last-check` (ISO instant text), cache age limit 14 days; rosetta supplier default runs `sysctl -n sysctl.proc_translated` only on macOS, any failure → false. Controller creates the service with a single daemon thread executor named `update-check`, starts nothing itself.
- [ ] **Step 4: PASS**; run `./gradlew :core:test :app-desktop:test --tests '*WizardStationCopyTest*'`.
- [ ] **Step 5: Commit** — `feat(update): check for updates off the UI thread (#61)`

### Task 9: Storage and verified download

**Files:**
- Create: `core/src/main/java/kst4contest/service/update/UpdateStorage.java`, `UpdateDownloadService.java`, `model/UpdateDownloadResult.java`, `model/DownloadProgress.java`
- Test: `core/src/test/java/kst4contest/service/update/UpdateDownloadServiceTest.java`, `UpdateStorageTest.java`

**Interfaces:**
- Consumes: Tasks 1, 3, 6.
- Produces: `UpdateStorage(Path updatesDir, Clock clock)`: `Optional<FileLock> tryLock()`, `Path target(String fileName)`, `Path newTempFile()`, `void cleanUp(Optional<String> keepFileName)`, `static boolean isRegularNonLink(Path)`. `UpdateDownloadService(UpdateHttp http, BuildInfo info, UpdateStorage storage, ExecutorService executor, Clock clock)`: `CompletableFuture<UpdateDownloadResult> download(UpdatePackageInfo pkg, String version)`; `void cancel()`; `ObservableValue<DownloadProgress> progress()`; `Optional<String> expectedSha256(String version, String fileName)` (fetches and verifies `SHA256SUMS.txt` + `.sig` with the release key, parses `<hex>  <name>` lines); `static String sha256(Path file)`. `UpdateDownloadResult`: `boolean ok()`, `Optional<Path> file()`, `Optional<String> sha256()`, `Optional<UpdateError> error()`. `DownloadProgress`: `long received()`, `long total()`.

- [ ] **Step 1: Failing tests** — every case in the spec's `UpdateDownloadServiceTest` row (`HttpServer`, `UpdateDownloadPolicy.forTestHost`), plus `progressSetAtMostOncePerPercent`, `missingReleaseKeyGivesChecksumMissing`, `sumsLineForOtherFileIgnored`. `UpdateStorageTest`: `secondLockFails`, `cleanUpKeepsCurrentRemovesOthers`, `oldTempFilesRemoved` (older than 1 day via injected clock), `symlinkIsNotRegular`.
- [ ] **Step 2: FAIL → Step 3: implement** per spec Baustein 3 steps 1–7; stall detection with a watchdog on the executor that closes the stream when no byte arrives for 30 s; total 30 min; disk space check `Files.getFileStore(dir).getUsableSpace() > size + 50 MiB`. **Step 4: PASS.**
- [ ] **Step 5: Commit** — `feat(update): download against the signed checksum list (#61)`

### Task 10: Launch plans per installation type

**Files:**
- Create: `core/src/main/java/kst4contest/service/update/UpdateLauncher.java`, `UpdateLaunchPlan.java`, `ProcessStarter.java`, `WindowsScripts.java`
- Create: `core/src/main/resources/kst4contest/update/verify-authenticode.ps1`, `install-msi-after-exit.ps1`
- Test: `core/src/test/java/kst4contest/service/update/UpdateLauncherTest.java`

**Interfaces:**
- Consumes: `PackageType`, `UpdateStorage`, `UpdateDownloadService.sha256`.
- Produces: `interface ProcessStarter { Process start(List<String> command, Map<String,String> env) throws IOException; }`; `UpdateLauncher(ProcessStarter starter, RuntimePackageTypeResolver resolver, Path updatesDir, Function<String,String> env, long ownPid)`; `UpdateLaunchPlan prepare(PackageType type, Path file, String expectedSha256)` — runs on the caller's (worker) thread, before shutdown: re-checks hash and regular file, Authenticode for `WINDOWS_MSI`/`WINDOWS_ZIP`, AppImage replace; returns a plan or a failed plan with `UpdateError`. `UpdateLaunchPlan`: `boolean ok()`, `boolean exitsApplication()`, `Optional<UpdateError> error()`, `Optional<Path> folderToOpen()`, `Optional<String> newFileName()`, `void launchAfterShutdown() throws IOException`.
- Constant `UpdateLauncher.EXPECTED_WINDOWS_PUBLISHER = ""` (empty until the first signed release, spec open point 1); empty → Authenticode always fails → manual path.

- [ ] **Step 1: Failing tests** — spec `UpdateLauncherTest` row, concretely: `msiPlanUsesAbsolutePowerShellAndEnv` (command starts with `%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe` resolved from env `SystemRoot`, args `-NoProfile -NonInteractive -EncodedCommand <base64 UTF-16LE of install-msi-after-exit.ps1>`, env contains `KST4C_UPDATE_FILE`, `KST4C_UPDATE_SHA256`, `KST4C_UPDATE_PID`, `KST4C_UPDATE_PUBLISHER`, `KST4C_UPDATE_LOG`; no path inside the command list); `dmgPlanUsesUsrBinOpen`; `appImageReplacesUnderOldName` (temp dir with fake `$APPIMAGE`: afterwards `<name>` has new bytes and is executable, `<name>.old` has old bytes); `existingOldIsReplaced`; `renameFailureRestoresOldState` (inject a failing move); `readOnlyAppImageDirFallsBack` (plan ok, `folderToOpen` = updates dir, `newFileName` set, original untouched); `swappedFileIsNotLaunched` (file changed after download → `CHECKSUM_MISMATCH`, starter never called); `authenticodeFailureGivesManualPath` (fake starter returns exit 1 for the verify script → plan for `WINDOWS_MSI` not ok with `AUTHENTICODE`, `folderToOpen` set); `noCommandContainsSudoOrPkexec`; `hintTypesNeverStartProcess` for `FLATPAK, UNKNOWN, WINDOWS_ZIP, LINUX_DEB, LINUX_RPM, LINUX_ARCH`.
- [ ] **Step 2: FAIL → Step 3: implement.** Scripts read only environment variables. `verify-authenticode.ps1`: exit 0 iff `Get-AuthenticodeSignature -LiteralPath $env:KST4C_UPDATE_FILE` has `Status -eq 'Valid'` and `SignerCertificate.Subject -eq $env:KST4C_UPDATE_PUBLISHER`. `install-msi-after-exit.ps1`: `Wait-Process -Id $env:KST4C_UPDATE_PID -Timeout 60 -ErrorAction SilentlyContinue`; `Get-FileHash -Algorithm SHA256` equals `$env:KST4C_UPDATE_SHA256` (case-insensitive); repeat the Authenticode check; then `Start-Process -FilePath "$env:SystemRoot\System32\msiexec.exe" -ArgumentList '/i',"`"$env:KST4C_UPDATE_FILE`"",'/qb','/norestart','/l*v',"`"$env:KST4C_UPDATE_LOG`"" -Wait`. AppImage per spec 4b steps 1–3 with `ATOMIC_MOVE`. **Step 4: PASS.**
- [ ] **Step 5: Commit** — `feat(update): prepare the launch for each installation type (#61)`

### Task 11: Exit flow and external documents (`app-desktop`)

**Files:**
- Modify: `app-desktop/src/main/java/kst4contest/view/ApplicationRuntimeLauncher.java` (new `exitApplicationForUpdate`)
- Modify: `app-desktop/src/main/java/kst4contest/view/Kst4ContestApplication.java` (`shutdownRuntime()` closes `UpdateCheckService` and cancels downloads; remove `openUpdateWindowIfAvailable()` and its call ~2309)
- Modify: `app-desktop/src/main/java/kst4contest/view/ExternalDocuments.java` (`open` allows `https`, `http`, `mailto` only; new `openFolder(Path)` returning boolean)
- Test: `app-desktop/src/test/kotlin/kst4contest/view/ApplicationRuntimeLauncherUpdateTest.kt`, `ExternalDocumentsSchemeTest.kt`

**Interfaces:**
- Consumes: `UpdateLauncher`, `UpdateLaunchPlan` (Task 10).
- Produces: `static void exitApplicationForUpdate(Supplier<UpdateLaunchPlan> prepare, Consumer<UpdateLaunchPlan> onFailure)` — steps 1–6 of spec 4b: settle settings (`SettingsWindow.settleThen`), confirm when connected (existing confirmation used by the normal exit), run `prepare` on a worker thread, on failure call `onFailure` via `UiDispatcher` and return; otherwise `shutdownRuntime()`, `plan.launchAfterShutdown()`, `System.exit(0)`; launch failure → log + `System.exit(2)`. For testability split into package-private `static int runUpdateExit(…, Runnable shutdown, IntConsumer exit)`.

- [ ] **Step 1: Failing tests** — `failureInPrepareDoesNotExit`; `orderIsPrepareShutdownLaunchExit`; `launchFailureExitsNonZero`; `ExternalDocumentsSchemeTest`: `file:`, `smb:`, `ms-msdt:`, `javascript:` refused, `https:` and `mailto:` accepted (test the pure `isAllowed(URI)` helper).
- [ ] **Step 2: FAIL → Step 3: implement → Step 4: PASS** (`./gradlew :app-desktop:test --tests '*ApplicationRuntimeLauncherUpdateTest*' --tests '*ExternalDocumentsSchemeTest*'`).
- [ ] **Step 5: Commit** — `feat(update): exit and hand over to the installer safely (#61)`

### Task 12: Window, indicator, menu entry and setting (`app-desktop`)

**Files:**
- Modify: `app-desktop/src/main/kotlin/kst4contest/view/compose/UpdateWindowState.kt` (reactive holder), `UpdateWindow.kt` (no `alwaysOnTop`, download area, re-show updates content)
- Modify: `app-desktop/src/main/kotlin/kst4contest/view/compose/StatusBar.kt` (new parameter `updateNotice: UpdateNotice?`), `StatusIndicatorState.kt` (visibility rule), `MainMenuModel.kt` (Info menu entry `menuCheckForUpdates` before the separator above About), the menu actions interface
- Modify: `app-desktop/src/main/kotlin/kst4contest/view/compose/tabs/NotificationTabState.kt`, `NotificationTab.kt` (switch)
- Modify: `app-desktop/src/main/i18n/strings_de.properties`, `strings_en.properties`
- Modify: `app-desktop/src/main/java/kst4contest/view/Kst4ContestApplication.java` (start `checkOnStartup` after the first window, bridge `UpdateCheckService.result()` and download progress into the window state via `UiDispatcher`, menu action, indicator click)
- Test: `app-desktop/src/test/kotlin/kst4contest/view/compose/UpdateWindowStateTest.kt` (rewrite), `StatusBarUpdateIndicatorTest.kt`, extend `MainMenuModelTest.kt`, `tabs/DraftedSettingsTableTest.kt`

**Interfaces:**
- Consumes: `UpdateCheckResult`, `UpdateCheckState`, `DownloadProgress`, `UpdateDownloadResult`, `UpdateError` (core).
- Produces: `class UpdateWindowState` with Compose state `var check: UpdateCheckResult?`, `var download: DownloadUiState` (`IDLE, DOWNLOADING, CANCELLED, FAILED, READY`), `var progress: DownloadProgress?`, `var error: UpdateError?`, `var connectionBusy: Boolean`; derived `val actionsEnabled get() = !connectionBusy`; `fun updateIndicatorVisible(result: UpdateCheckResult?, dismissed: Boolean, state: On4KstConnectionState?): Boolean` (top-level, pure). `data class UpdateNotice(val label: String, val onClick: () -> Unit)`.
- i18n keys (de/en both): `menuCheckForUpdates`, `updateIndicator` (`KST4Contest {0} verfügbar` / `KST4Contest {0} available`), `updateUpToDate`, `updateCheckFailed`, `updateDownloadButton`, `updateCancel`, `updateVerifying`, `updateExitAndUpdate`, `updateLater`, `updateHideForSession`, `updateManualHintMsi`, `updateHintFlatpak`, `updateHintPackageManager`, `updateAppImageReplaced`, `updateAppImageManual`, `updateFolderPath`, `updateBlockedWhileConnected`, one `updateError_<NAME>` per `UpdateError`, `settingsNotifyCheckForUpdates`. Follow the generator's rules (it validates at build time).

- [ ] **Step 1: Failing tests** — `StatusBarUpdateIndicatorTest`: `indicatorHiddenWhileConnecting`, `indicatorHiddenWhileOnline`, `indicatorHiddenWhileReconnecting`, `indicatorVisibleWhenDisconnected`, `indicatorVisibleWithNullState`, `indicatorHiddenWhenDismissed`, `indicatorHiddenWithoutUpdate`. `UpdateWindowStateTest`: state transitions CHECKING → UP_TO_DATE / UPDATE_AVAILABLE / FAILED; download IDLE → DOWNLOADING → READY, → CANCELLED, → FAILED; `actionsDisabledWhileConnectionBusy`; `newResultReplacesOld`. `MainMenuModelTest`: Info menu contains `menuCheckForUpdates`, translated in de and en. `DraftedSettingsTableTest`: `flag("check updates", { it.notification.notify_checkForUpdatesOnStart }) { f, v -> f.notification.notify_checkForUpdatesOnStart = v }`.
- [ ] **Step 2: FAIL → Step 3: implement.** Indicator click and menu entry both open `UpdateWindow`; the menu entry additionally calls `checkNow()`. `UpdateWindow.show` on an open window replaces the state instead of only raising (adjust `ComposeWindowHost` usage). Download and launch actions call into core on the service executor; results come back through `UiDispatcher`. At startup, before the check, call `UpdateStorage.cleanUp(Optional.empty())` on the executor; after a check, `cleanUp` with the offered file name.
- [ ] **Step 4: PASS** — `./gradlew :app-desktop:test`; then run the app (`./gradlew :app-desktop:run`) with the feed URL unreachable: window comes up without delay or dialog (spec Verifikation 3).
- [ ] **Step 5: Commit** — `feat(update): show the update indicator, menu entry and window (#61)`

### Task 13: Website feed block, repository from environment

**Files:**
- Modify: `website/src/_data/versionInfo.js` (`REPO` from `process.env.GITHUB_REPOSITORY || "HamRadioOnline/kst4contest"`; keep `assets` in the release map; new `buildUpdatePackages(stable)` in its own `try/catch`)
- Modify: `website/scripts/validate-version-info.js` (repository from env; `extractTag` with attributes; block rules from spec 1d; exactly seven `<changeLog>` children in order; `<bug>` ≤ 3)
- Test: `website/test/version-info.test.js`

**Interfaces:**
- Produces: exported for tests `classifyAsset(name) -> {packageType, architecture} | null`, `buildUpdatePackages(release) -> string` (XML lines or `""`).

- [ ] **Step 1: Failing tests** — classifier for every name pattern in spec 1d incl. `praktiKST-v1.50.0-windows-x64.zip` (current ZIP prefix) and skipped files (`*-manual-de.pdf`, `de.x08.KST4Contest.flatpakref`, `SHA256SUMS.txt`, `*.sig`, `kst4ContestVersionInfo.xml`); repository from `GITHUB_REPOSITORY`; release without assets → feed valid, no `<updatePackages>`; thrown error inside `buildUpdatePackages` → feed still generated without block; block `semanticVersion` equals `<latestVersion><semanticVersion>`; seven `<changeLog>` children in order; `<bug>` ≤ 3.
- [ ] **Step 2: FAIL** — `cd website && npm test`.
- [ ] **Step 3: Implement → Step 4: PASS** — `npm test && npm run build && npm run validate:version-info`.
- [ ] **Step 5: Commit** — `feat(website): publish update packages in the feed (#61)`

### Task 14: CI — package type, build values, checksums, signatures

**Files:**
- Create: `packaging/release/sign-ed25519.sh` (usage `sign-ed25519.sh <file>`; key from env `ED25519_SIGNING_KEY` (PEM); writes `<file>.sig`, Base64 of raw signature via `openssl pkeyutl -sign -rawin`; refuses when the env var is empty)
- Create: `packaging/release/write-sha256sums.sh` (usage `write-sha256sums.sh <dir> <out>`; basenames only, sorted; fails on duplicate basenames)
- Modify: `.github/workflows/windows-package.yml` (inputs `app_version`, `update_repository`; `createDistributable -PpackageType=windows-zip -PappVersion=… -PupdateRepository=…`; new step after "Create Windows ZIP": rewrite `checked-image/KST4Contest/app/KST4Contest.cfg` line `-Dkst4contest.packageType=windows-zip` → `windows-msi`, assert exactly one match; verify job checks ZIP `.cfg` = `windows-zip`, MSI (`msiexec /a` admin extract) `.cfg` = `windows-msi`, and `build-info.properties` inside the app JAR has the expected `appVersion`)
- Modify: `.github/workflows/tagged-release.yml` (derive `APP_VERSION` from the tag per spec 1b table, `workflow_dispatch` → `-dev`; pass inputs to `windows-package.yml`; `-PpackageType` / `-PappVersion` / `-PupdateRepository` on every `createDistributable`, `packageDeb`, `packageRpm`; env for `build-signed-dmg.sh`; fork rule: `updateFeedUrl=` and keys from repository variables when `github.repository != 'HamRadioOnline/kst4contest'`; in `release-tag` before the release action: `write-sha256sums.sh release-assets SHA256SUMS.txt`, sign with `UPDATE_RELEASE_SIGNING_KEY` (fail for stable tags if missing, skip with warning for `beta-`), add both files to `artifacts:`; after "Attach verified version info": sign `website/_site/kst4ContestVersionInfo.xml` and upload `.sig` too; pass `GITHUB_REPOSITORY` to the website build)
- Modify: `.github/workflows/nightly-artifacts.yml` (`APP_VERSION=<composePackageVersion>-nightly.<YYYYMMDD>.<sha7>`, same wiring, no signing)
- Modify: `packaging/macos/build-signed-dmg.sh` (pass `-PpackageType=macos-dmg -PappVersion="$APP_VERSION" -PupdateRepository="$UPDATE_REPOSITORY"` when set; verify `build-info.properties` in the bundle JAR)
- Modify: `packaging/aur/kst4contest/PKGBUILD`, `packaging/aur/kst4contest-git/PKGBUILD` (`-PpackageType=linux-arch`, `-PappVersion`: release `pkgver`, git `<composePackageVersion>-git.<sha7>`)
- Modify: Flatpak build (`packageType` is overridden at runtime anyway; pass `-PpackageType=flatpak` where the Flatpak manifest calls Gradle, if it does)
- Delete: `.github/workflows/test-publish-version-xml.yml`
- Test: `packaging/release/test-release-scripts.sh` (bash: creates two files in nested dirs, runs both scripts with the test key from Task 3, verifies the signature with `openssl pkeyutl -verify -rawin`; also run the Java `opensslSignatureVerifies` test against the produced files)

- [ ] **Step 1: Write `test-release-scripts.sh`, run it, expect FAIL** (scripts missing).
- [ ] **Step 2: Implement both scripts → run test, expect PASS.**
- [ ] **Step 3: Workflow edits**; validate with `actionlint` if available (`actionlint .github/workflows/*.yml`), else `python3 -c 'import yaml,sys;[yaml.safe_load(open(f)) for f in sys.argv[1:]]' .github/workflows/*.yml`.
- [ ] **Step 4: Local Gradle check** — `./gradlew :app-desktop:createDistributable -PpackageType=linux-appimage -PappVersion=1.50.0-rc99 -PupdateRepository=HamRadioOnline/kst4contest` (on macOS the image path differs; check the `.cfg` contains `-Dkst4contest.packageType=linux-appimage` and the core JAR's `kst4contest/build-info.properties` has `appVersion=1.50.0-rc99`).
- [ ] **Step 5: Commit** — `ci(update): mark package types, pass build values, sign checksums (#61)`

### Task 15: Documentation and maintainer hand-over

**Files:**
- Modify: `github_docs/de-Installation.md`, `en-Installation.md`, `de-Funktionen.md`, `en-Features.md`, `de-Konfiguration.md`, `en-Configuration.md` (sections per spec "Dokumentation"; mark `update_window.png` and `client_settings_window_notification.png` as likely stale)
- Modify: `website/src/privacy/index.njk`, `website/ops/analytics/private-metrics.js` (client classification text), `website/ops/analytics/README.md` (feed key setup and the signing line for the deploy script, since the deploy script lives on the server)
- Modify: `docs/PROJECT_CONTEXT.md` (feed format, two-key chain, package marking, build values, allowlist, no updater program, user agent)
- Delete: `docs/CONCEPT_IN_APP_UPDATE.md`
- Modify: changelog de/en under v1.50 (find the current changelog location with `grep -rl "1.50" github_docs/*Changelog*`)
- Create: `docs/RELEASE_SIGNING.md` or extend the existing release doc: generating both Ed25519 key pairs, storing `UPDATE_RELEASE_SIGNING_KEY` as secret, the feed key on the web server, putting the public keys as defaults into `core/build.gradle.kts`, rotating keys, filling `EXPECTED_WINDOWS_PUBLISHER`
- Delete: `docs/superpowers/plans/2026-12-18-auto-update.md` (this plan, per CLAUDE.md, in the final commit)

- [ ] **Step 1: Write docs** (writing style per AGENTS.md; DE/EN aligned).
- [ ] **Step 2: Full verification** — `./gradlew clean build`; read test counts and failures from `core/build/test-results/test/*.xml` and `app-desktop/build/test-results/test/*.xml`; count PMD/SpotBugs findings from `*/build/reports/{pmd,spotbugs}/main.xml` and report new ones; `cd website && npm test && npm run build && npm run validate:version-info`.
- [ ] **Step 3: Commit** — `docs(update): document the in-app update and the signing keys (#61)`

---

**Maintainer actions after the branch (not automatable here):** generate both key pairs, set the secret and the web-server key, enter the public keys as Gradle defaults, fill `EXPECTED_WINDOWS_PUBLISHER` after the first signed release, run `windows-package.yml` manually once (spec Verifikation 6).
