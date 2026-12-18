# Konzept: In-App-Update für Windows, AppImage und macOS

> Status: Konzept, freigegeben am 2026-10-11. Am 2026-12-18 auf den Stand von `main`
> gebracht (Certum-Signatur aus #177, Organisation `HamRadioOnline` aus #142), von drei
> Modellen gegengelesen und mit den Entscheidungen des Maintainers überarbeitet. Noch
> nicht umgesetzt. Zielrelease **1.50**. Issue: #61.
> Umgesetzt auf `feature/61-auto-update`; die Abschnitte zu Prüfsummen-Wiederverwendung,
> Fork-Variablen, Indikator, `NOT_CONFIGURED`, Beta-Suffix und Aufräumen sind auf den
> gebauten Stand korrigiert. Die Maintainer-Schritte vor dem ersten Release stehen in
> `docs/RELEASE_SIGNING.md`.
> Löste `docs/CONCEPT_IN_APP_UPDATE.md` ab (Datei gelöscht), das noch auf dem JavaFX- und
> Maven-Stand geschrieben war. Die Abweichungen stehen unter „Abweichungen vom Altkonzept“.

## Ziel

Stable-Updates werden nach Zustimmung des Nutzers heruntergeladen, geprüft und
gestartet. KST4Contest beendet sich danach kontrolliert. Das gilt für vier
Installationsarten: Windows-ZIP (portabel), Windows-MSI, Linux-AppImage und macOS-DMG
(arm64 und x86_64). Updates blockieren den Programmstart nie und werden während eines
Contests nicht angeboten.

## Nicht-Ziele

- **Kein Download für Deb, RPM, Arch, AUR und Flatpak.** Diese Installationsarten
  erhalten nur den Hinweis mit Release-Seite beziehungsweise dem Update-Befehl der
  Paketverwaltung. Nichts aus der Anwendung heraus ruft `sudo` oder `pkexec`.
- **Kein eigenes Updater-Programm.** Wo nach dem Programmende noch etwas laufen muss
  (MSI), übernimmt das ein fester, kurzer PowerShell-Aufruf; keine mitgelieferte
  ausführbare Datei.
- **Keine neue Code-Signatur.** Die Windows-Pakete signiert seit #177
  `windows-package.yml` mit dem Certum-Zertifikat (`packaging/windows/sign.sh`), macOS
  ist notarisiert. Neu ist nur die Ed25519-Signatur von Prüfsummen und Feed (1c, 1e).
- **Kein Beta- oder Nightly-Kanal.** Angeboten wird ausschließlich Stable.

## Ausgangslage auf `main`

- `core/src/main/java/kst4contest/controller/UpdateChecker.java` lädt den Feed mit
  `new URL(...).openStream()` und `Files.copy(..., REPLACE_EXISTING)` direkt auf die
  Zieldatei `~/.praktiKST/kst4ContestVersionInfo.xml`: kein Timeout, keine
  Statusprüfung, keine Temp-Datei. Ein Fehlschlag beschädigt die lokale Kopie.
- Der Aufruf steht synchron im Konstruktor von `ChatController` (`ChatController.java`,
  um Zeile 3063). Der Netzwerkaufruf läuft damit beim Start, bevor das Fenster steht.
  Das Ergebnis liegt in `ChatController.updateInformation` (`getUpdateInformation`,
  um Zeile 129) und wird von `Kst4ContestApplication.openUpdateWindowIfAvailable()`
  (um Zeile 3895, aufgerufen um Zeile 2309) gelesen.
- `parseUpdateXMLFile()` liest die Kinder von `<changeLog>` positionsabhängig in ein
  `String[7]`, die von `<bug>` in ein `String[3]`. Ein zusätzliches Kind erzeugt eine
  `ArrayIndexOutOfBoundsException`.
- Die Anzeige ist `UpdateWindow.kt` mit `UpdateWindowState.kt` (Compose),
  `alwaysOnTop = true`. `UpdateWindowState` vergleicht selbst über
  `VersionUtils.compareStableVersions` bei vorhandener `<semanticVersion>`, sonst über
  `<versionNumber>`, und ist ein unveränderlicher Schnappschuss. Das Fenster kennt
  weder Plattform noch Download, es öffnet nur die Release-Seite.
- `ApplicationConstants.APPLICATION_CURRENT_VERSION` ist fest `"1.50.0"`, auch in einem
  Build von `beta-v1.50.0-rc03`; die Anwendung kennt ihr Suffix nicht. Dieselbe
  Konstante steht im ON4KST-Login (`On4KstConnectionManager.java` um Zeile 385), in
  der automatischen Versionsantwort im Chat (`MessageBusManagementThread.java` um
  Zeile 879) und in Standardtexten von `ChatPreferences` (um Zeile 389).
- Der Feed entsteht auf der Website (`website/src/_data/versionInfo.js`, Template
  `website/src/version-info.njk`, Validator `website/scripts/validate-version-info.js`,
  Tests `website/test/version-info.test.js`) aus der GitHub-Releases-API; das Repository
  steht dort fest als `HamRadioOnline/kst4contest`. Der Webserver zieht das Repository
  alle fünf Minuten und baut selbst (`website/ops/analytics/README.md`). Ein Fehler in
  `versionInfo.js` bricht den Website-Build heute bewusst ab, damit der laufende Feed
  stehen bleibt. Die Assets der Release-Antwort werden verworfen. Der Release-Job hängt
  den Feed zusätzlich als `kst4ContestVersionInfo.xml` an das Release.
- Kein Build trägt ein Metadatum zur Installationsart. Der Release-Workflow erzeugt
  keine Prüfsummen. Im Job `release-tag` liegen die Artefakte in Unterordnern
  (`release-assets/windows/`, `linux/`, `macos/` …), die Release-Action veröffentlicht
  eine explizite `artifacts:`-Liste.
- `windows-package.yml` baut seit #177 ZIP und MSI aus **demselben** signierten
  App-Image: `createDistributable`, Signieren des Launchers unter Linux, ZIP aus
  `checked-image/KST4Contest`, dann `packageMsi -PwindowsAppImage=<image>`. Unter
  Windows liegt die Startkonfiguration in `app/KST4Contest.cfg`, unter Linux in
  `lib/app/KST4Contest.cfg`, unter macOS in `Contents/app/KST4Contest.cfg`.
  `packaging/macos/build-signed-dmg.sh` ruft `createDistributable` ohne Properties auf.
- Alle Daten liegen unter `~/.praktiKST` (`ApplicationFileUtils`), nicht neben der
  ausführbaren Datei. Installierte und portable Kopie teilen sich Preferences und
  Datenbank. Pro Profil sind nur Preferences, Datenbank, Stylesheets und Sprache.
- `ApplicationRuntimeLauncher.exitApplication()` ruft `shutdownRuntime()` und direkt
  danach `System.exit(0)`. Ein Profilwechsel baut Runtime und `ChatController` in
  derselben JVM neu auf.
- `ExternalDocuments.open` reicht jede von `URI.create` verstandene Adresse an
  `Desktop.browse` weiter und kann keinen Ordner öffnen.
- `test-publish-version-xml.yml` erzeugt einen konkurrierenden Feed ohne
  `<semanticVersion>` aus einer nicht mehr vorhandenen `.github/version-history.xml` und
  lädt ihn per WebDAV hoch.

## Bestätigte Festlegungen

| Punkt | Entscheidung |
|---|---|
| Contest-Schutz | Hinweis und Indikator sind unsichtbar, solange `On4KstConnectionState.isConnectionAttemptActive()` gilt, also auch während `CONNECTING`, `SYNCING_*` und `RECONNECT_WAIT`. Ein offenes Update-Fenster verliert dann seine Aktionsknöpfe. |
| Kanal | Angeboten wird nur Stable. Eine installierte Vorabversion (`-rc…`, `-beta…`) gilt als älter als dieselbe Stable-Version und bekommt sie angeboten; `-nightly…` und `-dev` bekommen bei gleichem Zahlenteil nichts. |
| Prüfrhythmus | Beim Start, höchstens einmal je 24 Stunden; Zeitstempel in `~/.praktiKST/updates/last-check`, geschrieben nur nach einem erfolgreichen Abruf |
| Opt-out | Neue Einstellung „Beim Start nach Updates suchen“, Standard an, persistiert in der Preferences-XML |
| Feed-Quellen | Zur Buildzeit gesetzt (1b): erst `updateFeedUrl`, bei Fehler der Ausweich-Feed am GitHub-Release, danach die lokale Cache-Kopie. Ein Feed ohne gültige Signatur zählt als Fehler. |
| Vertrauen | Prüfsummen kommen nur aus der signierten `SHA256SUMS.txt` des Release (Release-Schlüssel, CI). Der Feed ist mit einem zweiten Schlüssel signiert (Feed-Schlüssel, Webserver). Ein kompromittierter Webserver kann Texte fälschen, aber keine Pakete. |
| Windows | Vor dem MSI-Start Pflicht: SHA-256 aus der signierten Summendatei **und** gültige Authenticode-Signatur des erwarteten Herausgebers. Ohne beides nur manueller Weg. |
| Alter Prüfdienst | `UpdateChecker.java` wird gelöscht, mit ihm `ChatController.updateInformation` und `openUpdateWindowIfAvailable()` |
| Update-Starter | Kein eigenes Programm; MSI über einen festen PowerShell-Aufruf nach Prozessende, AppImage per Umbenennen vor dem Beenden, DMG über `/usr/bin/open` |
| Windows-ZIP | Bleibt portabel. Die Anwendung verändert ihr eigenes Verzeichnis nie. Das Update lädt das MSI und erklärt den Wechsel. |
| Flatpak | Nur Hinweis; der Befehl `flatpak update de.x08.KST4Contest` steht fest im Code |
| AppImage | Neue Datei ersetzt die alte unter demselben Namen, die alte bleibt als `<name>.old` liegen (4b) |
| Forks | Werden durchgängig unterstützt: Repository und öffentliche Schlüssel kommen aus dem Build, Website-Generator und Validator lesen das Repository aus `GITHUB_REPOSITORY` |
| User-Agent | `KST4Contest/<appVersion>`; Datenschutzerklärung und Metriken werden angepasst |
| Alt-Workflow | `test-publish-version-xml.yml` wird in diesem Zweig gelöscht |
| Zweig | `feature/61-auto-update`, aufgesetzt auf `main` |

## Was unverändert bleibt

1. **Alte Clients am erweiterten Feed.** Der alte Parser sucht per
   `getElementsByTagName` (Descendant-Suche) nach `latestVersion`, `versionNumber`,
   `semanticVersion`, `adminMessage`, `majorChanges`, `latestVersionPathOnWebserver`,
   `changeLog`, `bug`. Der neue Block ist ein Geschwister von `<latestVersion>` und
   benutzt ausschließlich neue Elementnamen. Die Signatur liegt in einer eigenen Datei,
   der Feed selbst bleibt unverändertes XML.
2. **`<changeLog>` behält genau seine sieben Kinder** in unveränderter Reihenfolge
   (`changedVersionNumber, date, description, added, changed, fixed, removed`);
   `<bug>` behält höchstens drei Kinder; `<needUpdateSinceLastVersion>`, `<roadmap>`,
   `<bugsReported>` bleiben.
3. **`~/.praktiKST/`** bekommt nur das Unterverzeichnis `updates/`. Die Cache-Datei
   `kst4ContestVersionInfo.xml` behält Name und Ort, damit ein Downgrade funktioniert.
4. **Legacy-Vergleich.** `APPLICATION_CURRENTVERSIONNUMBER` und `<versionNumber>` bleiben
   für alte Feeds; `VersionUtils.compareStableVersions` wird nicht verändert.
5. **Protokoll.** Login-String und automatische Versionsantwort tragen weiter
   `KST4Contest v<major.minor.patch>` ohne Suffix (1b).
6. **Paketmanager-Kanäle** (Flatpak-Remote, AUR, Deb, RPM, Arch) werden nicht angefasst.
7. **Offlinebetrieb.** Ein fehlgeschlagener automatischer Check ist stumm bis auf
   `java.util.logging`.
8. **Bei unbekannter Installationsart** wird ausschließlich die Release-Seite geöffnet.
9. **Der MSI-Build** aus #111 (feste `upgradeUuid`, pro Nutzer, Asset
   `KST4Contest-<tag>-windows-x64.msi`) und die Signierkette in `windows-package.yml`
   aus #177 werden vorausgesetzt. Geändert werden dort nur die Paketkennzeichnung (1a)
   und die durchgereichten Build-Werte (1b).

---

## Baustein 1: Build, Release und Feed

### 1a. Installationsart zur Buildzeit

Mechanismus: Gradle-Property `packageType`, die `app-desktop/build.gradle.kts` als
JVM-Argument `-Dkst4contest.packageType=<wert>` in die Startkonfiguration des
Compose-Launchers schreibt (`compose.desktop.application { jvmArgs += ... }`). Ohne
Property fehlt das Argument; lokale Builds, `run` und Tests sehen dann `UNKNOWN` und den
sicheren Fallback. Der Wert landet in der `.cfg` des App-Image (Pfade siehe
Ausgangslage) und wird dadurch vom AUR-`-bin`-Repack und vom Flatpak-Build
automatisch mitkopiert.

Werte: `windows-zip`, `windows-msi`, `macos-dmg`, `linux-appimage`, `flatpak`,
`linux-deb`, `linux-rpm`, `linux-arch`.

Aufrufstellen: jeder `createDistributable`-, `packageDeb`- und `packageRpm`-Aufruf in
`tagged-release.yml`, `nightly-artifacts.yml` und `windows-package.yml` bekommt
`-PpackageType=<wert>`; ebenso `packaging/macos/build-signed-dmg.sh` (`macos-dmg`,
über eine Umgebungsvariable oder ein Argument) und die PKGBUILDs
`packaging/aur/kst4contest` und `kst4contest-git` (`linux-arch`). `kst4contest-bin`
erbt den Wert aus dem Asset.

Windows: `createDistributable` läuft mit `-PpackageType=windows-zip`. Nach dem Schritt
„Create Windows ZIP“ und vor `packageMsi` ersetzt ein eigener Workflow-Schritt in
`checked-image/KST4Contest/app/KST4Contest.cfg` genau diese Zeile durch `windows-msi`
und bricht ab, wenn danach nicht genau eine Zeile mit `windows-msi` darin steht. Die
`.cfg` liegt außerhalb der Authenticode-Signatur (signiert sind `KST4Contest.exe` und
das MSI), die Prüfung in Schritt 5 des Workflows bleibt gültig. Der Verify-Job prüft
zusätzlich im entpackten ZIP `windows-zip` und im administrativ entpackten MSI
`windows-msi`.

Auflösung zur Laufzeit, `RuntimePackageTypeResolver`, bewusst konservativ und in dieser
Reihenfolge:

1. `/.flatpak-info` vorhanden oder `FLATPAK_ID` gesetzt ergibt `FLATPAK`, unabhängig
   von der Property. Eine Fehlklassifikation richtet im Flatpak den größten Schaden an.
2. `System.getProperty("kst4contest.packageType")`; unbekannter Wert wird ignoriert.
   `linux-appimage` gilt nur, wenn zusätzlich `APPIMAGE` auf eine existierende Datei
   zeigt; sonst `UNKNOWN` (entpacktes AppImage).
3. `APPIMAGE` auf eine existierende Datei ergibt `LINUX_APPIMAGE`.
4. sonst `UNKNOWN`.

### 1b. Build-Werte im JAR

Feed-URL, Repository, öffentliche Schlüssel und volle Version stehen nicht im Quelltext,
sondern kommen aus dem Build. Damit lädt ein Fork aus seinen eigenen Releases, und eine
Umbenennung wie in #142 braucht keine Codeänderung.

Mechanismus: ein eigener, cachefähiger Task `generateBuildInfo` in
`core/build.gradle.kts` nach dem Muster von `generateStrings` in
`app-desktop/build.gradle.kts`. Er schreibt `kst4contest/build-info.properties` nach
`build/generated/build-info`, das als zusätzliches Ressourcenverzeichnis eingehängt
wird; `processResources` und die vorhandenen Binärressourcen (`praktiKST.db`, Töne)
bleiben unberührt. Alle Properties sind Task-Inputs (Build- und Configuration-Cache).

| Property | Bedeutung | Standard ohne Property |
|---|---|---|
| `appVersion` | Volle Version des Builds mit Suffix | `<composePackageVersion>-dev` |
| `updateRepository` | GitHub-Repository `<owner>/<name>` | `HamRadioOnline/kst4contest` |
| `updateFeedUrl` | Primärer Feed; leer bedeutet: keiner, direkt GitHub | `https://kst4contest.hamradioonline.de/kst4ContestVersionInfo.xml` |
| `updateReleaseKey` | Öffentlicher Ed25519-Schlüssel für `SHA256SUMS.txt` (Base64, X.509) | offizieller Release-Schlüssel |
| `updateFeedKey` | Öffentlicher Ed25519-Schlüssel für den Website-Feed | offizieller Feed-Schlüssel |

Die Standardwerte sind die offiziellen (die Schlüssel-Standards bleiben leer, bis der
Maintainer sie nach `docs/RELEASE_SIGNING.md` einträgt), damit lokale Builds, `run` und Tests ohne
Zusatz funktionieren. Die Workflows setzen `appVersion` und
`updateRepository=${{ github.repository }}` an jedem `createDistributable`-,
`packageDeb`- und `packageRpm`-Lauf. Im offiziellen Repository bleiben Feed-URL und
Schlüssel auf dem Standard; in einem Fork liest der Workflow `updateFeedUrl` aus der
Repository-Variable `UPDATE_FEED_URL` (Standard leer, also nur die GitHub-Quelle) und die
Schlüssel aus `UPDATE_RELEASE_KEY` und `UPDATE_FEED_KEY`, fehlen diese, leer. Die Regel
steht einmal in `packaging/release/gradle-build-values.sh`. Am `packageMsi`-Lauf sind
Properties wirkungslos, weil das MSI die JAR aus dem bereits gebauten Image enthält;
sie werden dort nicht gesetzt.

`windows-package.yml` bekommt dafür die `workflow_call`-Eingaben `app_version` und
`update_repository`, die `tagged-release.yml` und `nightly-artifacts.yml` übergeben;
`build-signed-dmg.sh` nimmt die Werte über Umgebungsvariablen. Der Verify-Job unter
Windows und das DMG-Skript prüfen, dass `build-info.properties` im ausgelieferten JAR
den erwarteten `appVersion` trägt.

`appVersion` leitet die CI aus dem Ref ab:

| Ref | `appVersion` |
|---|---|
| Tag `v1.50.0` | `1.50.0` |
| Tag `beta-v1.50.0-rc03` | `1.50.0-rc03` |
| Tag `beta-v1.50.0-beta-001` | `1.50.0-beta.001` (jeder weitere Bindestrich im Suffix wird zum Punkt, weil die Regel unten nur einen erlaubt) |
| Nightly | `<composePackageVersion>-nightly.<JJJJMMTT>.<sha7>` |
| `workflow_dispatch` auf einem Zweig | `<composePackageVersion>-dev` |
| `kst4contest-git` | `<composePackageVersion>-git.<sha7>` |

Der Zahlenteil muss `composePackageVersion` entsprechen; die vorhandene Tag-Prüfung in
`tagged-release.yml` deckt Tags ab.

Leser: `BuildInfo` in `kst4contest.service.update`. Validierung, bei Fehler Standard
plus Log:

- `appVersion` gegen `^[0-9]+\.[0-9]+\.[0-9]+(-[A-Za-z0-9.]+)?$`. Das schließt `|`,
  Zeilenumbrüche und Leerzeichen aus, die sonst ON4KST-Login und HTTP-Header brechen.
- `updateRepository` gegen `^[A-Za-z0-9-]+/[A-Za-z0-9._-]+$`.
- `updateFeedUrl` leer oder `https` ohne Userinfo.
- Schlüssel als gültiger Ed25519-Public-Key; ein fehlender Schlüssel schaltet den
  jeweiligen Pfad ab (kein Feed von der Website bzw. kein automatischer Download, nur
  Hinweis). Eine Quelle ohne Schlüssel wird ohne Anfrage übersprungen; sind alle Quellen
  so übersprungen, meldet der Dienst `UpdateError.NOT_CONFIGURED` statt eines
  Signaturfehlers.

`BuildInfo` liefert zwei Versionen:

- `appVersion()`: die volle Version, für Anzeige, User-Agent und Versionsvergleich.
- `protocolVersion()`: nur `major.minor.patch`. `ApplicationConstants.APPLICATION_CURRENT_VERSION`
  liest diesen Wert; Login, automatische Versionsantwort und `ChatPreferences`-Standards
  bleiben damit unverändert. Ein Test hält das fest.

`APPLICATION_CURRENTVERSIONNUMBER` bleibt handgepflegt; ein Test prüft sie gegen
`protocolVersion()` in der Kodierung von `versionInfo.js` (`1.50.1` ergibt `1.501`).

Abgeleitet, nicht einzeln konfigurierbar:

- Ausweich-Feed `https://github.com/<updateRepository>/releases/latest/download/kst4ContestVersionInfo.xml`
  samt `.sig`.
- Release-Seite `https://github.com/<updateRepository>/releases/tag/v<version>`.
- Download-URL `https://github.com/<updateRepository>/releases/download/v<version>/<fileName>`
  (Baustein 3).

User-Agent: Jede Anfrage des Update-Dienstes sendet
`User-Agent: KST4Contest/<appVersion>`, etwa `KST4Contest/1.50.0-rc03`, in der
Produkt/Version-Form aus RFC 9110, gebildet in `BuildInfo.userAgent()`. Andere
HTTP-Clients (`TileFetcher`, `OpenMeteoTerrainProfileProvider`) senden eigene Kennungen
und können später darauf umgestellt werden; nicht Teil dieses Konzepts.

Nicht aus dem Build kommen die Host-Allowlist (Baustein 3) und der erwartete
Authenticode-Herausgeber (4b). Sie bleiben fest im Code.

### 1c. Signierte Prüfsummen im Release

Im Job `release-tag` entsteht nach dem Download aller Artefakte und vor dem Release
`SHA256SUMS.txt`: eine Zeile `<sha256>  <dateiname>` je Datei, **nur der Dateiname**,
nicht der Pfad unter `release-assets/`, sortiert. Danach signiert der Job die Datei mit
dem privaten Release-Schlüssel (Ed25519, Repository-Secret `UPDATE_RELEASE_SIGNING_KEY`)
zu `SHA256SUMS.txt.sig` (rohe 64-Byte-Signatur, Base64). Das Signieren läuft in einem
kleinen Skript unter `packaging/release/` mit `openssl pkeyutl -sign -rawin`; Java 21
prüft Ed25519 ohne Zusatzbibliothek. Beide Dateien stehen ausdrücklich in der
`artifacts:`-Liste der Release-Action. Bei Stable-Tags bricht der Job ab, wenn das
Secret fehlt; Betas und Nightlies dürfen ohne Signatur erscheinen und sind dann nicht
automatisch ladbar.

Den Ausweich-Feed baut nach dem Release ein eigener Job `website-feed` (`npm ci`,
Website-Bau, Validierung) ohne das Secret und nur mit Leserechten; er gibt den Feed als
Artefakt weiter. Der Job `sign-fallback-feed` lädt ihn als reine Daten, signiert ihn mit dem
Release-Schlüssel zu `kst4ContestVersionInfo.xml.sig` und hängt erst die `.sig`, dann den
Feed ans Release. Kein Job mit dem Secret führt einen Paketmanager aus. Der Client akzeptiert den
Ausweich-Feed mit dem Release-Schlüssel und den Website-Feed mit dem Feed-Schlüssel.

### 1d. Feed erweitern

Neues Top-Level-Element als Geschwister von `<latestVersion>`, nur Artefaktdaten:

```xml
<updatePackages formatVersion="1" semanticVersion="1.50.0">
    <updatePackage>
        <packageType>windows-msi</packageType>
        <architecture>x86_64</architecture>
        <fileName>KST4Contest-v1.50.0-windows-x64.msi</fileName>
        <fileSizeBytes>142335488</fileSizeBytes>
    </updatePackage>
    <updatePackage>
        <packageType>macos-dmg</packageType>
        <architecture>arm64</architecture>
        <fileName>KST4Contest-v1.50.0-macos-arm64.dmg</fileName>
        <fileSizeBytes>151000000</fileSizeBytes>
    </updatePackage>
</updatePackages>
```

Bewusst nicht im Feed: Download-URL, Release-Seite, Prüfsumme, Hinweistexte und Befehle.
URL und Release-Seite bildet der Client aus Repository und Version (1b), die Prüfsumme
kommt aus der signierten `SHA256SUMS.txt` (1c), die Aktion je Installationsart steht
im Client (4b). Ein manipulierter Feed kann damit weder eine fremde Adresse noch einen
Befehl unterschieben.

Datenherkunft in `versionInfo.js`: `fileName` und `fileSizeBytes` aus `release.assets[]`
der vorhandenen Releases-Antwort. `packageType` und `architecture` liefert ein
deterministischer Klassifikator über die festen Asset-Namensmuster
(`-windows-x64.zip`, `-windows-x64.msi`, `-linux-x86_64.AppImage`, `-debian-amd64.deb`,
`-fedora-x86_64.rpm`, `-archlinux-*.pkg.tar.zst`, `-macos-arm64.dmg`,
`-macos-x86_64.dmg`); übersprungen werden Handbücher, `.flatpakref`,
`SHA256SUMS.txt`, alle `.sig` und der Feed selbst. Das Repository liest `versionInfo.js`
aus `process.env.GITHUB_REPOSITORY`, Standard `HamRadioOnline/kst4contest`.

Die neue Sektion steht in einem eigenen `try/catch`: Ein Fehler dort lässt den Block weg
und bricht den Website-Build **nicht** ab, anders als der Rest von `versionInfo.js`.

Validator: bekannter `packageType`; `fileName` gegen die Regel aus Baustein 3;
`fileSizeBytes` numerisch, größer null, kleiner 1 GiB; `semanticVersion` des Blocks
gleich `<latestVersion>/<semanticVersion>`; `<changeLog>` hat genau sieben direkte
Kinder in der Altreihenfolge, `<bug>` höchstens drei. Der Validator liest das Repository
wie `versionInfo.js`; die vorhandene Ausnahme für Release-Seiten unter `praktimarc`
bleibt nur für das offizielle Repository. `extractTag` muss Tags mit Attributen lesen.

### 1e. Feed-Signatur auf dem Webserver

Der Website-Feed wird nach jedem Bau mit einem eigenen Feed-Schlüssel (Ed25519) zu
`kst4ContestVersionInfo.xml.sig` signiert. Der private Schlüssel liegt nur auf dem
Webserver, außerhalb des Repositorys, lesbar nur für den Deploy-Benutzer; signiert wird
im Deploy-Skript (`/srv/scripts/deploy-kst4contest-website.sh`) nach dem Build, mit
demselben Signierskript wie in 1c, aber aus einer vertrauenswürdigen Kopie außerhalb des
Checkouts. `npm ci` und der Bau laufen als eigener unprivilegierter Benutzer ohne Zugriff auf
den Schlüssel und ohne Schreibrecht auf `packaging/`. Signiert wird nicht in der Bauausgabe,
sondern in einer Kopie in einem Staging-Verzeichnis, das nur dem Deploy-Benutzer gehört. Die
Bauausgabe liest dabei der Bau-Benutzer selbst (als tar-Archiv außerhalb des Staging-Verzeichnisses),
nie der Deploy-Benutzer; enthält das Archiv Links oder Sonderdateien oder ist die Bauausgabe selbst
ein Link, bricht das Deploy ab. Das Staging-Verzeichnis bekommt Modus 0755, und synchronisiert wird
aus der Kopie. Fehlt der Schlüssel, wird keine `.sig` erzeugt und
neue Clients fallen auf den Ausweich-Feed am Release. Alte Clients lesen die `.sig`
nie. Die Einrichtung wird in `website/ops/` dokumentiert.

---

## Baustein 2: Prüfdienst in `core`

Neues Paket `kst4contest.service.update`, nach dem Muster von
`kst4contest.view.map.OpenMeteoTerrainProfileProvider` (injizierbarer `HttpClient`,
Timeouts) und `kst4contest.view.map.TerrainPackageDownloader` (Temp-Datei,
Statusprüfung, `Files.move`). `core` erzeugt keine Anzeigetexte: Fehler und Zustände
sind Enums, die `app-desktop` über `strings_<code>.properties` übersetzt.

| Klasse | Verantwortung |
|---|---|
| `BuildInfo` | Build-Werte (1b) |
| `model/PackageType` | Enum mit `feedId()`, `fromFeedId()` (unbekannt ergibt `UNKNOWN`, wirft nie), `updateStrategy()` |
| `model/UpdatePackageInfo` | Transport-DTO, explizite Klasse |
| `model/UpdateCheckResult` | Ergebnis mit `resultSource` (`NETWORK`, `CACHE`, `NONE`), Fehler-Enum, gewähltem Paket, Changelog-Einträgen |
| `UpdateSignatureVerifier` | Ed25519-Prüfung mit `java.security.Signature`, reine Funktion |
| `UpdateFeedParser` | Reiner Parser, kein IO; namensbasiertes Lesen, XXE deaktiviert |
| `UpdateFeedClient` | HTTP für Feed und Signatur: Größenlimit, Timeouts, Weiterleitungsregel aus Baustein 3 |
| `UpdateCheckService` | Orchestrierung: Rhythmus, Quellenreihenfolge, Signatur, Vergleich, Paketauswahl; injizierbare `Clock` |
| `RuntimePackageTypeResolver` | Installationsart; Test-Konstruktor für Property, Umgebung und Pfade |
| `UpdateVersionComparator` | Vergleich nach der Kanalregel, ohne `VersionUtils` zu ändern |

Verhalten:

- **Thread.** Check und manueller Check laufen auf einem eigenen Daemon-Executor des
  Dienstes, gestartet erst nach dem ersten Fenster, nie im Konstruktor von
  `ChatController` und nie auf dem AWT-Ereignisfaden. Es läuft höchstens ein Check
  gleichzeitig; ein zweiter Aufruf hängt sich an den laufenden. Der Dienst hängt an der
  Runtime: `shutdownRuntime()` (auch beim Profilwechsel) bricht ihn ab, entfernt die
  Listener und verwirft verspätete Ergebnisse.
- **Ergebnis.** `ObservableValue<UpdateCheckResult>` aus `kst4contest.observe` im
  `ChatController`. `SimpleValue` ruft Listener auf dem setzenden Faden auf; die
  Oberfläche übernimmt jeden Wert über `UiDispatcher`. Der Worker fasst keinen
  UI-Zustand an.
- **Quellen.** Für jede Quelle: begrenzt laden (Feed höchstens 2 MiB, `.sig` höchstens
  1 KiB), Signatur mit dem passenden Schlüssel prüfen, vollständig parsen, Pflichtfelder
  prüfen; erst dann ersetzt eine Temp-Datei per `Files.move` (`ATOMIC_MOVE`, Fallback
  ohne) den Cache samt `.sig`. Jeder Fehler einer Stufe (Netz, Status, Größe, Signatur,
  XML) führt zur nächsten Quelle. Eine HTML-Seite mit Status 200 ersetzt den Cache also
  nie. Der Cache wird beim Lesen erneut gegen seine `.sig` geprüft.
- **Rhythmus.** Zeitstempel in `~/.praktiKST/updates/last-check` (global, nicht pro
  Profil), geschrieben nur nach erfolgreichem Netzabruf. Jünger als 24 Stunden ergibt
  keinen Netzabruf, nur die Cache-Auswertung. Ein Cache älter als 14 Tage erzeugt keinen
  Indikator. Der manuelle Menüpunkt ignoriert den Rhythmus und zeigt immer ein Ergebnis
  („aktuell“, „Update verfügbar“, „Prüfung fehlgeschlagen“).
- **Opt-out.** `ChatPreferences` erhält `notify_checkForUpdatesOnStart` (Standard
  `true`), XML-Element in der Preferences-Datei, Schalter im Benachrichtigungs-Tab über
  `draft.setting(...)` in `NotificationTabState`. Steht er aus, läuft beim Start nichts;
  der Menüpunkt bleibt nutzbar. Der Setter wird in
  `app-desktop/src/test/resources/wizard-other-setters.txt` eingetragen, die
  Einstellung in `DraftedSettingsTableTest`.
- **Vergleich.** `UpdateVersionComparator` vergleicht die Stable-Version des Feeds mit
  `BuildInfo.appVersion()`: zuerst der Zahlenteil über
  `VersionUtils.compareStableVersions`; bei Gleichstand gilt eine installierte Version
  mit Suffix `rc…`, `beta…` oder `alpha…` als älter, `nightly…`, `git…` und `dev` als
  gleich. `parseVersion` wirft bei nicht-numerischem Input; dann gibt es kein
  Download-Angebot, nur bei altem Feed ohne `<semanticVersion>` den Double-Pfad für den
  reinen Hinweis.
- **Feed-Konsistenz.** Der Block `<updatePackages>` wird verworfen (nur Hinweis), wenn
  `formatVersion` unbekannt ist, sein `semanticVersion` von
  `<latestVersion>/<semanticVersion>` abweicht oder zu einer Installationsart mehr als
  ein Paket passt.
- **Version im Feed.** Eine `<semanticVersion>`, die nicht der Versionsregel
  `UpdateLimits.APP_VERSION` folgt (`major.minor.patch`, optional mit Suffix), gilt als
  fehlend; damit gibt es auch keine Pakete. Ein signierter Feed ohne gültige semantische und
  ohne positive numerische Version ist `FEED_INVALID`: Der Cache bleibt, der Ausweich-Feed
  wird versucht. Release-Seite und Download-URL entstehen nur aus einer gültigen Version
  (`BuildInfo` wirft sonst `IllegalArgumentException`); ohne sie öffnet „Release-Seite“
  `https://github.com/<updateRepository>/releases`, nie eine Adresse aus dem Feed
  (`latestVersionPathOnWebserver` bleibt nur für alte Clients).
- **Changelog.** Namensbasiert (`readChildText(element, "date")` usw.), Ergebnis in der
  Reihenfolge, die das Fenster erwartet. Präfixe bleiben erhalten. Bei `<bug>` ist das
  dritte Feld explizit leer statt `null`.
- **Paketauswahl.** Zur erkannten Installationsart das passende `<updatePackage>`; bei
  macOS nach der echten Architektur: `os.arch`, unter Rosetta (`sysctl.proc_translated`
  gleich 1) `arm64`. Ein `macos-dmg`-Paket muss die Architektur zusätzlich im Dateinamen
  tragen (`-macos-arm64.dmg` bzw. `-macos-x86_64.dmg`, wie `classifyAsset` in
  `versionInfo.js`), damit ein Feed die Abbilder nicht vertauschen kann. `WINDOWS_ZIP` wählt das `windows-msi`-Paket. Ohne
  `updateReleaseKey` wird kein Paket gewählt (nur Hinweis): `SHA256SUMS.txt` wäre nicht
  prüfbar, und jeder Download endete in `CHECKSUM_MISSING`.

---

## Baustein 3: Gesicherter Download in `core`

| Klasse | Verantwortung |
|---|---|
| `UpdateDownloadPolicy` | Reine Validierung, kein IO |
| `UpdateDownloadService` | Download, Fortschritt, Verifikation, Abbruch |
| `UpdateStorage` | `~/.praktiKST/updates/`, Sperre, Aufräumen |
| `model/UpdateDownloadResult` | Ergebnis-DTO mit Fehler-Enum |

**Download-URL.** Der Client bildet sie selbst:
`https://github.com/<updateRepository>/releases/download/v<semanticVersion>/<fileName>`.
Damit ist das Tag an die angebotene Version gebunden; ein manipulierter Feed kann weder
auf ein fremdes Repository noch auf ein älteres Release zeigen.

**Prüfsumme.** Vor dem Download lädt der Dienst `SHA256SUMS.txt` und
`SHA256SUMS.txt.sig` desselben Tags (je höchstens 64 KiB bzw. 1 KiB), prüft die
Signatur mit `updateReleaseKey` und nimmt die Zeile zu `fileName`. Fehlt der Schlüssel,
die Signatur, die Datei oder die Zeile, gibt es keinen Download, nur den Hinweis. Die Datei
wird streng gelesen: Jede nicht leere Zeile muss die Form `<sha256>  <dateiname>` haben
(64 Hex-Zeichen, optional `*` als Binärmarke), sonst gilt die ganze Liste als fehlend
(`CHECKSUM_MISSING`).

**Ablauf.**

1. Sperre auf `~/.praktiKST/updates/.lock` (`FileChannel.tryLock`); läuft bereits ein
   Download (andere Instanz, Doppelklick), wird kein zweiter gestartet. Innerhalb einer JVM
   schützt zusätzlich ein Merker je Sperrdatei, der vor dem Öffnen eines Kanals genommen wird:
   POSIX-Sperren gehören dem Prozess, und ein unterlegener zweiter Aufrufer, der einen eigenen
   Kanal öffnete und wieder schlösse, gäbe die Sperre des ersten frei.
2. Liegt `<fileName>` bereits als reguläre Datei (kein symbolischer Link) mit passender
   Größe und Prüfsumme vor, entfällt nur die Paketanfrage. `SHA256SUMS.txt` und
   `SHA256SUMS.txt.sig` werden trotzdem geladen und geprüft, denn die erwartete
   Prüfsumme steht nur dort; eine Datei auf der Platte beweist nichts über sich selbst.
3. Temp-Datei per `Files.createTempFile` im Update-Ordner (`CREATE_NEW`, eindeutiger
   Name).
4. Download mit `BodyHandlers.ofInputStream()` und `DigestInputStream` in einem
   Durchlauf. Die empfangenen Bytes werden gezählt; über `fileSizeBytes` wird sofort
   abgebrochen. Grenzen: Verbindungsaufbau 15 s, Stillstand 30 s ohne Byte, gesamt
   30 Minuten. Abbruch durch den Nutzer über ein `AtomicBoolean`, das den Stream
   schließt.
5. Fortschritt als beobachtbarer Wert, höchstens einmal je Prozent gesetzt.
6. Prüfung von Größe und SHA-256; nur bei Erfolg `Files.move` auf `<fileName>`.
7. In jedem anderen Fall Temp-Datei im `finally` löschen, Ergebnis als Fehler-Enum.

Der Download läuft auf dem Executor des Dienstes, nie auf dem AWT-Ereignisfaden.

**Richtlinie, nicht optional.**

- Die gebildete URL wird als `URI` zerlegt geprüft: Schema `https`, keine Userinfo,
  kein Port außer 443, Host `github.com`, Pfad genau
  `/<owner>/<repo>/releases/download/v<version>/<fileName>`, kein `..`, kein `%2e`,
  `%2f`, `%5c` im rohen Pfad.
- Weiterleitungen folgt der Dienst selbst (`HttpClient.Redirect.NEVER`, höchstens fünf
  Sprünge, relative `Location` gegen die aktuelle URI aufgelöst). Ein Sprung innerhalb
  von `github.com` muss im Pfad `/<owner>/<repo>/releases/` bleiben; ein Sprung zu einem
  anderen Host ist nur zu `release-assets.githubusercontent.com` erlaubt (am 2026-12-18
  am Release v1.44.0 geprüft: GitHub leitet mit 302 dorthin; die Allowlist steht als
  benannte Konstante mit diesem Datum im Code). Das Repository-Präfix gilt nur für
  `github.com`, nicht für den CDN-Host. Dieselbe Regel gilt für den Ausweich-Feed.
- `fileName` gegen `^[A-Za-z0-9][A-Za-z0-9._-]{0,119}$`, Endung passend zum
  `packageType` (`.msi`, `.dmg`, `.AppImage`); zusätzlich muss
  `updates.resolve(fileName).normalize().getParent()` der Update-Ordner sein. Damit
  scheitern `C:evil.msi`, `..\x`, `.hidden` und Gerätenamen (`CON`, `PRN`, `AUX`, `NUL`,
  `COM1`–`COM9`, `LPT1`–`LPT9` als Namensstamm, gleich welche Schreibweise und Endung).
- `fileSizeBytes` größer null und kleiner 1 GiB; ausreichend Plattenplatz.
- `packageType` erlaubt Download (`FLATPAK`, `UNKNOWN`, `LINUX_DEB`, `LINUX_RPM`,
  `LINUX_ARCH` nicht).

**Aufräumen.** Beim Start löscht `UpdateStorage` nur Temp-Dateien älter als einen Tag
(`cleanUpTempFiles()`); ein Paket des aktuellen Angebots darf dabei nicht verschwinden,
weil beim Start noch kein Angebot bekannt ist. Heruntergeladene Pakete räumt der Dienst
nach einem Check weg (`cleanUpIfIdle(keep)`), und zwar jedes außer der angebotenen Datei und
außer Paketen, deren Änderungszeit weniger als eine Stunde zurückliegt: `UpdateLauncher.prepare`
setzt sie nach der Nachprüfung auf jetzt, damit auch eine zweite Instanz (andere Version, anderer
Pakettyp, derselbe Ordner) das Paket nicht löscht, bevor der Installer es geöffnet hat. Ein
späteres Aufräumen entfernt es.
Das geschieht nur unter der Sperre auf `.lock`; hält sie jemand (Download, Vorbereitung des
Starts, andere Instanz), entfällt das Aufräumen bis zum nächsten Check. Auch
`UpdateLauncher.prepare` hält die Sperre für seine ganze Dauer und meldet sonst `BUSY`; so
tauschen auch zwei AppImage-Instanzen die Datei nie gleichzeitig. Gewartet wird auf die
Sperre nie. Vom Beginn der Vorbereitung bis zum Beenden (oder bis die Anwendung weiterläuft)
entfällt das Aufräumen nach einem Check ganz, denn nach der Vorbereitung ist die Sperre wieder
frei, das Paket aber noch zu starten. Das Beenden ist an das Angebot beim Klick gebunden: hat ein
neuerer Check es inzwischen ersetzt (andere Version oder anderer Dateiname), läuft die Anwendung
weiter.

---

## Baustein 4: Oberfläche und Start in `app-desktop`

### 4a. Indikator und Menü

- Indikator in der Statusleiste nach dem Muster der vorhandenen Indikatoren
  (`StatusBar.kt`, `StatusIndicatorState.kt`): Text „KST4Contest 1.x.y verfügbar“. Ein
  Klick öffnet direkt `UpdateWindow`; kein eigenes Popup-Menü (vermeidet auf macOS die
  Positionierung am oberen Fensterrand und den Konflikt mit dem Escape-Handler in
  `MainWindow`).
- Sichtbarkeit: `updateAvailable && !dismissedForSession &&
  !connectionState.isConnectionAttemptActive()`. `updateAvailable` gilt auch für Ergebnisse
  ohne Paket (`HINT_ONLY`): Flatpak-, Deb-, RPM-, Arch- und `UNKNOWN`-Nutzer sehen so
  ebenfalls, dass es ein neueres Release gibt; das Fenster zeigt dann nur den Hinweis.
- Ein neuer Eintrag im Info-Menü (`MainMenuModel.kt`): „Nach Updates suchen…“. Er
  startet einen manuellen Check und öffnet `UpdateWindow` mit dessen Ergebnis. Alle
  Texte in `strings_<code>.properties`.
- `UpdateWindow` öffnet nicht mehr automatisch beim Start und ist nicht mehr
  „Always on top“. `UpdateWindowState` wird reaktiv (Compose-State, aktualisiert über
  `UiDispatcher`), vergleicht nicht mehr selbst und liest nur `UpdateCheckResult` und
  den Download-Zustand. Ist das Fenster schon offen, aktualisiert ein neuer Check den
  Inhalt statt es nur nach vorn zu holen. Ein laufender oder gescheiterter Check ersetzt dabei
  nur die Statuszeile: Das letzte gültige Angebot samt Download bleibt sichtbar und nutzbar,
  und ein fertiger Download wird gegen dieses Angebot (Version und Dateiname) geprüft.
- Inhalt: Änderungen, Paketname, Größe, „Herunterladen“, Fortschritt mit „Abbrechen“,
  Prüfstatus, danach „Jetzt beenden und aktualisieren“ oder „Später“, außerdem „Für
  diese Sitzung ausblenden“. Während `isConnectionAttemptActive()` sind Herunterladen
  und Aktualisieren gesperrt; ein laufender Download wird abgebrochen, und das Fenster meldet den Abbruch.

### 4b. Ausführung je Installationsart

Ablauf von „Jetzt beenden und aktualisieren“, neue Methode
`ApplicationRuntimeLauncher.exitApplicationForUpdate(UpdateLaunchPlan plan)`:

1. `SettingsWindow.settleThen(...)`, damit offene Einstellungen gespeichert werden.
2. Rückfrage bei bestehender Verbindung.
3. Auf dem Executor, solange die Oberfläche Fehler noch zeigen kann: Prüfsumme der
   Datei erneut prüfen (reguläre Datei, kein Link) und die plattformspezifische
   Vorbereitung ausführen (Tabelle). Davor verlangt `UpdateLauncher.prepare`, dass die
   Datei direkt im Update-Ordner liegt und ihr Name der Dateinamensregel und der Endung
   der Installationsart genügt; sonst `POLICY`. Jeder Fehler bricht hier ab, KST4Contest läuft
   weiter und zeigt die Meldung.
4. `shutdownRuntime()`: ON4KST trennen, Layout und Preferences schreiben, Update-Dienst
   und Downloads abbrechen, Datenbank schließen.
5. Nachlaufenden Prozess starten, falls vorgesehen. Scheitert der Start, Meldung über
   `stderr` und Log, Exit-Code ungleich null.
6. `System.exit(0)`. Kein `Runtime.halt`.

Die Aktion je Installationsart steht im Client, nicht im Feed:

| Installation | Vorbereitung (Schritt 3) | Nach dem Beenden |
|---|---|---|
| `windows-msi` | Authenticode prüfen (siehe unten) | PowerShell-Helfer: auf Prozessende warten, Hash und Signatur erneut prüfen, MSI installieren |
| `windows-zip` | Authenticode prüfen | Kein Beenden. Ordner `~/.praktiKST/updates/` öffnen, Hinweis: Installer ausführen, danach den neuen Startmenü-Eintrag benutzen; der alte ZIP-Ordner bleibt und kann gelöscht werden. |
| `macos-dmg` | keine | `/usr/bin/open <dmg>`; der Nutzer zieht die App selbst |
| `linux-appimage` | Umbenennen (siehe unten) | nichts; der nächste Start benutzt die neue Datei |
| `flatpak` | – | Nur Hinweis `flatpak update de.x08.KST4Contest` (fest im Code) |
| `linux-deb`, `linux-rpm`, `linux-arch` | – | Nur Hinweis mit Release-Seite |
| `UNKNOWN` | – | Nur Release-Seite |

**Windows, Authenticode.** Die Prüfung ruft
`%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe -NoProfile
-NonInteractive -EncodedCommand <festes Skript>` auf; der Dateipfad geht über eine
Umgebungsvariable hinein, nie in die Kommandozeile. Verlangt sind
`Get-AuthenticodeSignature` mit `Status = Valid` und ein `SignerCertificate.Subject`
gleich der Konstante `EXPECTED_WINDOWS_PUBLISHER` im Code. Der Wert wird beim ersten
signierten Release aus dem Verify-Schritt von `windows-package.yml` übernommen; ein
Zertifikatswechsel mit neuem Subject braucht ein App-Update. Ein Build ohne die
Konstante oder ein Paket, das die Prüfung nicht besteht, bekommt nur den manuellen Weg
(Ordner öffnen, Hinweis).

**Windows, MSI-Start.** Derselbe feste PowerShell-Aufruf, losgelöst gestartet, mit
Pfad, erwarteter Prüfsumme und Prozess-ID als Umgebungsvariablen:
`Wait-Process -Id <pid> -Timeout 60`; danach `Get-FileHash` und
`Get-AuthenticodeSignature` erneut; erst dann
`%SystemRoot%\System32\msiexec.exe /i <msi> /qb /norestart /l*v <log>` mit Protokoll
unter `~/.praktiKST/updates/`. Der Helfer schließt die Lücke zwischen Prüfung und
Ausführung, weil die letzte Prüfung unmittelbar vor `msiexec` liegt.

**AppImage, Umbenennen.** Unter Linux darf eine laufende AppImage-Datei umbenannt
werden; der laufende Prozess hält sie über den offenen Deskriptor. Deshalb vor dem
Beenden:

1. Neue Datei in eine Temp-Datei im Ordner von `$APPIMAGE` kopieren (`CREATE_NEW`),
   `chmod +x`, Prüfsumme der Kopie prüfen.
2. Vorhandenes `<name>.old` löschen, `$APPIMAGE` in `<name>.old` umbenennen.
3. Temp-Datei per `ATOMIC_MOVE` auf den alten Namen von `$APPIMAGE` umbenennen.

Desktop-Einträge und Verknüpfungen zeigen damit auf die neue Version. `<name>.old` bleibt
als Rückweg liegen, genau eine Generation. Schlägt ein Schritt fehl, wird der vorige
Zustand wiederhergestellt; ist der Ordner nicht beschreibbar, bleibt die Datei in
`~/.praktiKST/updates/`, der Ordner wird geöffnet und der Hinweis nennt den neuen
Dateinamen.

Ordner öffnen: neue Methode in `ExternalDocuments` mit `Desktop.open(File)`; schlägt
sie fehl (Linux ohne Desktop-Umgebung), nennt die Meldung den Pfad als Text.
`ExternalDocuments.open` lässt künftig nur `https`, `http` und `mailto` zu.

Starter: `UpdateLauncher` mit injizierbarem `ProcessStarter` und injizierbaren
Dateioperationen, damit Tests Kommandozeile und Umbenennungen abfangen.

---

## Abweichungen vom Altkonzept

`docs/CONCEPT_IN_APP_UPDATE.md` sah vor:

- `xdg-open` für Deb, RPM und Arch; jetzt nur Hinweis mit Release-Seite.
- einen positionalen Kompatibilitätspfad für `<changeLog>`; jetzt rein namensbasiert.
  Alle Einträge in `version-history.xml` haben die sieben Kinder in kanonischer
  Reihenfolge.
- einen Versionsdrift-Wächter; er wird zum Test aus 1b
  (`APPLICATION_CURRENTVERSIONNUMBER` gegen `protocolVersion()`).
- einen unsignierten Feed mit Prüfsummen im Feed; jetzt signierte Summen und Feed.

---

## Tests

Alle unter `src/test`, Fixtures unter `core/src/test/resources/update/`, mit einem
Test-Schlüsselpaar nur für Tests.

| Testklasse | Assertions |
|---|---|
| `BuildInfoTest` | Fehlende Ressource ergibt die Standards und `-dev`; `userAgent()` ergibt `KST4Contest/<appVersion>`; `protocolVersion()` schneidet das Suffix ab; ungültige `appVersion` (`\|`, Leerzeichen, Zeilenumbruch), ungültiges Repository, `http`-Feed und kaputter Schlüssel fallen auf den Standard; Fork-Repository ergibt passende abgeleitete URLs; leere `updateFeedUrl` ergibt nur die GitHub-Quelle |
| `ApplicationConstantsTest` | `APPLICATION_CURRENT_VERSION` hat kein Suffix; `APPLICATION_CURRENTVERSIONNUMBER` passt zu `protocolVersion()` |
| `UpdateSignatureVerifierTest` | Gültige Signatur passt; ein geändertes Byte, falscher Schlüssel, leere und zu lange Signatur werden abgelehnt |
| `UpdateFeedParserTest` | Alt-Feed 1.44 ohne `<updatePackages>` parst; erweiterter Feed in beliebiger Reihenfolge; `<changeLog>` mit acht Kindern wirft nicht; kaputtes XML ergibt leeres Ergebnis; XXE-Payload wird nicht expandiert; unbekannte `formatVersion`, abweichende `semanticVersion` und doppelte Pakete verwerfen den Block |
| `LegacyFeedCompatibilityTest` | Der erweiterte Fixture-Feed enthält die acht Elementnamen des Altparsers genau an ihren alten Stellen und keinen davon im neuen Block |
| `UpdateFeedClientTest` | User-Agent gesetzt; 200 mit gültigem XML und Signatur ersetzt den Cache; 200 mit HTML, abgeschnittenem XML oder falscher Signatur lässt den Cache unverändert und versucht die nächste Quelle; 404/500 ebenso; Antwort über 2 MiB bricht ab; Timeout ergibt Fehlschlag ohne Exception |
| `UpdateCheckServiceTest` | 1.50.0 gegen 1.50.0 kein Update; 1.50.1 Update; 1.49.9 kein Update; 1.50.10 gegen 1.50.9 Update; `1.50.0-rc03` und `-beta.001` bekommen 1.50.0; `-nightly…`, `-git…`, `-dev` bekommen 1.50.0 nicht, aber 1.50.1; Feed ohne `<semanticVersion>` ergibt nur Hinweis; Netz aus mit gültigem Cache ergibt `CACHE`, ohne Cache `NONE`; Cache älter als 14 Tage ohne Indikator; Rhythmus mit injizierter `Clock`; Zeitstempel nur nach Erfolg; Opt-out verhindert den Netzabruf; Quellenreihenfolge Website, GitHub, Cache; Paketauswahl je Typ, macOS-Architektur und Rosetta; `UNKNOWN` ohne Paket; Abbruch nach `shutdownRuntime()` veröffentlicht nichts mehr |
| `RuntimePackageTypeResolverTest` | `/.flatpak-info` schlägt eine widersprechende Property; Property gewinnt sonst; unbekannter Wert ergibt `UNKNOWN`; `linux-appimage` ohne `APPIMAGE` ergibt `UNKNOWN`; `APPIMAGE` ergibt AppImage; alles `null` ohne NPE |
| `UpdateDownloadPolicyTest` | URL mit `http`, Userinfo, fremdem Port, fremdem Host, `..`, `%2e`, `%2f`, fremdem Repository, anderem Tag abgelehnt; `fileName` `C:evil.msi`, `..\x`, `.hidden`, `CON`, falsche Endung abgelehnt; Größe null und über 1 GiB abgelehnt; `FLATPAK`, `UNKNOWN`, Deb, RPM, Arch abgelehnt |
| `UpdateDownloadServiceTest` | Über `com.sun.net.httpserver.HttpServer` auf Port 0, mit Test-Richtlinie für `localhost`: Hash-Abweichung löscht die Temp-Datei und legt kein Ziel an; Treffer liefert identische Bytes; Non-2xx löscht die Temp-Datei; mehr Bytes als angekündigt brechen ab; Stillstand bricht ab; Nutzerabbruch löscht die Temp-Datei; vorhandene gültige Datei erzeugt keine Paketanfrage (Summendatei und Signatur werden trotzdem geladen); vorhandener symbolischer Link wird nicht benutzt; zweiter gleichzeitiger Download startet nicht; fehlende oder falsch signierte `SHA256SUMS.txt` verhindert den Download; Weiterleitung auf fremden Host oder fremdes Repository bricht ab; mehr als fünf Sprünge brechen ab; Fortschritt monoton bis zur Gesamtgröße |
| `UpdateLauncherTest` | MSI ergibt den festen PowerShell-Aufruf mit absolutem `powershell.exe`, Pfad und Hash nur in Umgebungsvariablen; DMG `[/usr/bin/open, <abs>]`; AppImage: neue Datei unter altem Namen, alte als `.old`, vorhandenes `.old` ersetzt, Fehler beim Umbenennen stellt den alten Zustand her, schreibgeschützter Ordner fällt auf `~/.praktiKST/updates/`; erneute Hash-Prüfung vor dem Start, ausgetauschte Datei startet nicht; fehlgeschlagene Authenticode-Prüfung ergibt den manuellen Weg; kein Kommando enthält `sudo` oder `pkexec`; `FLATPAK`, `UNKNOWN`, `WINDOWS_ZIP`, Deb, RPM, Arch rufen den `ProcessStarter` nie |
| `ApplicationRuntimeLauncher` | Fehler in Schritt 3 beendet nicht; Reihenfolge Vorbereitung, `shutdownRuntime()`, Start, Exit |
| `ChatPreferences`-Roundtrip | Das neue Feld überlebt Schreiben und Lesen; eine alte Datei ohne das Element ergibt `true` |
| `WizardStationCopyTest`, `DraftedSettingsTableTest` | Neuer Setter eingetragen, Schalter im Benachrichtigungs-Tab |
| Compose | `StatusBar`: Indikator unsichtbar bei `CONNECTING`, `ONLINE`, `RECONNECT_WAIT`, sichtbar bei `DISCONNECTED`, unsichtbar nach Ausblenden; Klick öffnet `UpdateWindow`; `MainMenuModel`: Eintrag vorhanden und übersetzt; `UpdateWindowState`: Zustände Prüfen, aktuell, verfügbar, Download, Abbruch, Fehler, bereit; offenes Fenster übernimmt neues Ergebnis |
| `website/test/version-info.test.js` | Klassifikator für alle Namensmuster und übersprungene Dateien; Repository aus `GITHUB_REPOSITORY`; Release ohne Assets ergibt gültigen Feed ohne `<updatePackages>` gegen die echte Generierung; Fehler in der neuen Sektion bricht den Build nicht; genau sieben `<changeLog>`-Kinder in Reihenfolge; `<bug>` höchstens drei |
| Release-Skript | `SHA256SUMS.txt` enthält nur Dateinamen; Signatur mit dem Testschlüssel ist mit Java prüfbar |

---

## Dokumentation

- `github_docs/de-Installation.md`, `en-Installation.md`: Abschnitt „Aktualisieren“ je
  Installationsart; der Wechsel von ZIP zu MSI; AppImage mit `.old`; Flatpak-Hinweis.
- Neuer Abschnitt „Update-Funktion“ in `de-Funktionen.md` und `en-Features.md`:
  Indikator, Zustimmung, Contest-Regel, Opt-out, Verhalten je Installationsart,
  Ablageort unter `~/.praktiKST/updates/`.
- `de-Konfiguration.md`, `en-Configuration.md`: die neue Einstellung.
- `github_docs/update_window.png` und `client_settings_window_notification.png` als
  voraussichtlich veraltet vermerken.
- Datenschutzerklärung (`website/src/privacy/index.njk`), Hinweis im privaten
  Statistikbericht (`website/ops/analytics/private-metrics.js`) und
  `docs/PROJECT_CONTEXT.md` zum User-Agent mit Version.
- `docs/PROJECT_CONTEXT.md`: Feed-Format, Signaturkette mit zwei Schlüsseln,
  Paketkennzeichnung, Build-Werte, Host-Allowlist, Entscheidung gegen ein
  Updater-Programm. `docs/CONCEPT_IN_APP_UPDATE.md` wird gelöscht.
- `website/ops/`: Einrichtung des Feed-Schlüssels auf dem Webserver; `RELEASE`-Doku:
  Release-Schlüssel als Secret, Erzeugung und Wechsel beider Schlüssel.
- Changelog de und en unter v1.50 mit Verweis auf #61.

## Verifikation

1. `./gradlew clean build`; Testzahlen aus den XML-Dateien lesen.
2. `cd website && npm test && npm run build && npm run validate:version-info` gegen einen
   Beispiel-Feed mit `<updatePackages>`.
3. Startverhalten: Anwendung mit nicht erreichbarer Feed-URL starten; die Oberfläche
   kommt ohne Verzögerung und ohne Meldung.
4. Contest-Regel: verbunden und beim Wiederverbinden kein Indikator, nach dem Trennen
   Indikator.
5. Download mit absichtlich falscher Prüfsumme bzw. falscher Signatur: keine Zieldatei,
   kein Start.
6. Vor dem Merge: `windows-package.yml` von Hand ohne Veröffentlichung starten und
   `packageType` in ZIP und MSI sowie `appVersion` im JAR prüfen.
7. Erst nach dem Merge und dem ersten Tag prüfbar: `SHA256SUMS.txt` mit `.sig` am
   Release, signierter Feed auf der Website, `<updatePackages>` im Feed,
   `EXPECTED_WINDOWS_PUBLISHER` gegen das echte Zertifikat, MSI-Upgrade über eine
   installierte Vorversion, AppImage-Austausch mit `.old`, DMG unter Rosetta.

## Reihenfolge und Abhängigkeiten

1. Basis ist `main` mit MSI (#111) und Certum-Signatur (#177).
2. Vor dem ersten Stable-Tag mit dieser Funktion: beide Ed25519-Schlüsselpaare erzeugen,
   Release-Schlüssel als Secret, Feed-Schlüssel auf dem Webserver, öffentliche Schlüssel
   als Standardwerte in `core/build.gradle.kts`.
3. Baustein 1 und 2 sind unabhängig voneinander umsetzbar; 3 setzt 1c und 2 voraus,
   4 setzt 2 und 3 voraus.
4. `test-publish-version-xml.yml` wird in diesem Zweig gelöscht.
5. Der Feed-Teil (Website) ist nach dem Merge sofort wirksam, weil der Webserver das
   Repository selbst baut; `SHA256SUMS.txt` erscheint erst mit dem nächsten Tag. Bis
   dahin zeigen neue Clients nur den Hinweis.

## Offene Punkte

1. `EXPECTED_WINDOWS_PUBLISHER`: das genaue Subject des Certum-Zertifikats aus dem
   ersten signierten Release übernehmen.
2. Darstellung der Update-Funktion auf der Website unter `website/src/features/`: nach
   der Umsetzung.
