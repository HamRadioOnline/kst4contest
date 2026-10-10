# Konzept: In-App-Update für Windows, AppImage und macOS

> Status: Konzept, freigegeben am 2026-10-11, noch nicht umgesetzt. Zielrelease **1.50**.
> Löst `docs/CONCEPT_IN_APP_UPDATE.md` ab, das noch auf dem JavaFX- und Maven-Stand
> geschrieben wurde; die dort getroffenen Festlegungen gelten weiter, die Anker sind auf
> den Compose- und Gradle-Stand von `main` übertragen. Issue: #61.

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
- **Kein eigenes Updater-Programm.** Installer beziehungsweise Dateiaustausch werden
  direkt angestoßen, danach beendet sich KST4Contest.
- **Keine Code-Signatur für Windows.** SignPath oder ein Zertifikat sind ein eigener,
  späterer Schritt; der Feed darf einen Signaturzustand nur melden, wenn der Build ihn
  tatsächlich erzeugt hat.
- **Kein Beta- oder Nightly-Kanal.** Ausschließlich Stable.

## Ausgangslage auf `main`

- `core/src/main/java/kst4contest/controller/UpdateChecker.java` lädt den Feed mit
  `new URL(...).openStream()` und `Files.copy(..., REPLACE_EXISTING)` direkt auf die
  Zieldatei `~/.praktiKST/kst4ContestVersionInfo.xml`: kein Timeout, keine
  Statusprüfung, keine Temp-Datei. Ein Fehlschlag beschädigt die lokale Kopie.
- Der Aufruf steht synchron im Konstruktor von `ChatController`
  (`ChatController.java`, Methode um Zeile 3043). Der Netzwerkaufruf läuft damit beim
  Start, bevor das Fenster steht.
- `parseUpdateXMLFile()` liest die Kinder von `<changeLog>` positionsabhängig in ein
  `String[7]`. Ein achtes Kind erzeugt eine `ArrayIndexOutOfBoundsException`.
- Die Anzeige ist `UpdateWindow.kt` mit `UpdateWindowState.kt` (Compose). Der
  Vergleich nutzt `VersionUtils.compareStableVersions` bei vorhandener
  `<semanticVersion>`, sonst den Double-Vergleich über `<versionNumber>`. Das Fenster
  kennt weder Plattform noch Download, es öffnet nur die Release-Seite.
- Der Feed entsteht auf der Website (`website/src/_data/versionInfo.js`, Template
  `website/src/version-info.njk`, Validator `website/scripts/validate-version-info.js`,
  Tests `website/test/version-info.test.js`) aus der GitHub-Releases-API. Der
  Webserver zieht das Repository alle fünf Minuten und baut selbst. Die Assets der
  Release-Antwort werden heute verworfen.
- Kein Build trägt ein Metadatum zur Installationsart. Der Release-Workflow erzeugt
  keine Prüfsummen.
- Alle Daten liegen unter `~/.praktiKST` (`ApplicationFileUtils`), nicht neben der
  ausführbaren Datei. Installierte und portable Kopie teilen sich Preferences und
  Datenbank.
- Compose setzt `packageVersion` aus `composePackageVersion` für alle Zielformate. Die
  aus der Maven-Zeit bekannte Paketversion `1.0` bei Deb und RPM ist damit voraussichtlich
  erledigt; beim ersten Release mit dieser Funktion einmal am Paket prüfen.

## Bestätigte Festlegungen

| Punkt | Entscheidung |
|---|---|
| Contest-Schutz | Hinweis und Indikator sind unsichtbar, solange eine ON4KST-Verbindung besteht (`On4KstConnectionState.ONLINE`) |
| Kanal | Ausschließlich Stable; Beta-Versionen sehen Stable-Updates nicht, weil `compareStableVersions` das Suffix abschneidet. Gewollt. |
| Prüfrhythmus | Beim Start, höchstens einmal je 24 Stunden; Zeitstempel in `~/.praktiKST/updates/last-check` |
| Opt-out | Neue Einstellung „Beim Start nach Updates suchen“, Standard an, persistiert in der Preferences-XML |
| Feed-Quellen | Erst `https://kst4contest.hamradioonline.de/kst4ContestVersionInfo.xml`, bei Fehler `https://github.com/praktimarc/kst4contest/releases/latest/download/kst4ContestVersionInfo.xml`, danach die lokale Cache-Kopie |
| Alter Prüfdienst | `UpdateChecker.java` wird gelöscht, es gibt keinen externen Aufrufer |
| Update-Starter | Kein eigenes Programm; `msiexec`, Dateiaustausch oder `open` direkt, danach kontrolliertes Beenden |
| Windows-ZIP | Bleibt portabel. Die Anwendung verändert ihr eigenes Verzeichnis nie. Das Update lädt das MSI und erklärt den Wechsel. |
| Flatpak | Nur Hinweis mit `flatpak update de.x08.KST4Contest` |
| AppImage | Neue Datei neben die laufende legen, kein `AppImageUpdate`, kein In-Place-Austausch |
| Signatur | Nicht Teil dieses Konzepts; `signatureState` im Feed bleibt `unsigned`, außer bei macOS (`apple-notarized`) und Flatpak (`gpg-repo`) |
| Zweig | `feature/61-auto-update`, aufgesetzt auf `feature/61-windows-installer`; vorausgesetzt wird das Aufräumen aus `feature/62-test-coverage`, damit JUnit und Mockito nicht im Produktionsimage liegen, das Binaries lädt und startet |

## Was unverändert bleibt

1. **Alte Clients am erweiterten Feed.** Der alte Parser sucht per
   `getElementsByTagName` (Descendant-Suche) nach `latestVersion`, `versionNumber`,
   `semanticVersion`, `adminMessage`, `majorChanges`, `latestVersionPathOnWebserver`,
   `changeLog`, `bug`. Der neue Block ist ein Geschwister von `<latestVersion>` und
   benutzt ausschließlich neue Elementnamen.
2. **`<changeLog>` behält genau seine sieben Kinder** in unveränderter Reihenfolge
   (`changedVersionNumber, date, description, added, changed, fixed, removed`);
   `<bug>`, `<needUpdateSinceLastVersion>`, `<roadmap>`, `<bugsReported>` bleiben.
3. **`~/.praktiKST/`** bekommt nur das Unterverzeichnis `updates/`. Die Cache-Datei
   `kst4ContestVersionInfo.xml` behält Name und Ort, damit ein Downgrade funktioniert.
4. **Legacy-Vergleich.** `APPLICATION_CURRENTVERSIONNUMBER` und `<versionNumber>` bleiben
   als Fallback; `VersionUtils.compareStableVersions` wird nicht verändert.
5. **Paketmanager-Kanäle** (Flatpak-Remote, AUR, Deb, RPM, Arch) werden nicht angefasst.
6. **Offlinebetrieb.** Ein fehlgeschlagener Check ist stumm bis auf `java.util.logging`.
7. **Bei unbekannter Installationsart** wird ausschließlich die Release-Seite geöffnet.
8. **Der MSI-Build** aus `feature/61-windows-installer` (feste `upgradeUuid`, pro Nutzer,
   Asset `KST4Contest-<tag>-windows-x64.msi`) wird vorausgesetzt und nicht verändert.

---

## Baustein 1: Paketkennzeichnung und Feed

### 1a. Installationsart zur Buildzeit

Mechanismus: Gradle-Property `packageType`, die `app-desktop/build.gradle.kts` als
JVM-Argument `-Dkst4contest.packageType=<wert>` in die Startkonfiguration des
Compose-Launchers schreibt (`compose.desktop.application { jvmArgs += ... }`). Ohne
Property fehlt das Argument; lokale Builds, `run` und Tests sehen dann `UNKNOWN` und den
sicheren Fallback. Der Wert landet in `lib/app/KST4Contest.cfg` des App-Image und wird
dadurch vom AUR-`-bin`-Repack und vom Flatpak-Build automatisch mitkopiert.

Werte: `windows-zip`, `windows-msi`, `macos-dmg`, `linux-appimage`, `flatpak`,
`linux-deb`, `linux-rpm`, `linux-arch`.

Aufrufstellen: jeder `createDistributable`-, `packageMsi`-, `packageDeb`- und
`packageRpm`-Aufruf in `.github/workflows/tagged-release.yml` und
`nightly-artifacts.yml` bekommt `-PpackageType=<wert>`; ebenso
`packaging/macos/build-signed-dmg.sh` (`macos-dmg`) und die PKGBUILDs
`packaging/aur/kst4contest` und `kst4contest-git` (`linux-arch`).
`kst4contest-bin` erbt den Wert aus dem Asset. Der Windows-Job baut ZIP und MSI aus
zwei Gradle-Läufen mit unterschiedlichem Wert, damit das MSI `windows-msi` trägt.

Auflösung zur Laufzeit, `RuntimePackageTypeResolver`, bewusst konservativ:

1. `System.getProperty("kst4contest.packageType")`; unbekannter Wert wird ignoriert.
2. `/.flatpak-info` vorhanden oder `FLATPAK_ID` gesetzt ergibt `FLATPAK` und
   überschreibt die Property. Eine Fehlklassifikation richtet im Flatpak den größten
   Schaden an.
3. `APPIMAGE` gesetzt ergibt `LINUX_APPIMAGE`.
4. sonst `UNKNOWN`.

### 1b. Prüfsummen im Release

Im Job `release-tag` liegen alle Artefakte unter `release-assets/*`, bevor das Release
entsteht. Dort entsteht `SHA256SUMS.txt` über alle Dateien und wird als Asset angehängt.
Der Website-Build läuft nach dem Release, die Summen sind also da, wenn der Feed gebaut
wird.

### 1c. Feed erweitern

Neues Top-Level-Element als Geschwister von `<latestVersion>`:

```xml
<updatePackages formatVersion="1" semanticVersion="1.50.0">
    <updatePackage>
        <packageType>windows-msi</packageType>
        <operatingSystem>windows</operatingSystem>
        <architecture>x86_64</architecture>
        <fileName>KST4Contest-v1.50.0-windows-x64.msi</fileName>
        <downloadUrl>https://github.com/praktimarc/kst4contest/releases/download/v1.50.0/KST4Contest-v1.50.0-windows-x64.msi</downloadUrl>
        <fileSizeBytes>142335488</fileSizeBytes>
        <sha256>9f2c…</sha256>
        <signatureState>unsigned</signatureState>
        <releaseNotesUrl>https://github.com/praktimarc/kst4contest/releases/tag/v1.50.0</releaseNotesUrl>
        <installHint>run</installHint>
    </updatePackage>
    <updatePackage>
        <packageType>flatpak</packageType>
        <operatingSystem>linux</operatingSystem>
        <architecture>x86_64</architecture>
        <signatureState>gpg-repo</signatureState>
        <releaseNotesUrl>…</releaseNotesUrl>
        <installHint>hint-only</installHint>
        <hintCommand>flatpak update de.x08.KST4Contest</hintCommand>
    </updatePackage>
</updatePackages>
```

`installHint`: `run` (MSI, DMG, AppImage), `portable` (Windows-ZIP: Verweis auf das
MSI-Paket), `package-manager` (Deb, RPM, Arch), `hint-only` (Flatpak). `signatureState`:
`unsigned`, `apple-notarized`, `gpg-repo`; `authenticode` ist reserviert und wird erst
gesetzt, wenn ein Build es erzeugt.

Datenherkunft in `versionInfo.js`: `fileName`, `downloadUrl`, `fileSizeBytes` stehen in
`release.assets[]` der vorhandenen Releases-Antwort. `packageType`, `operatingSystem`
und `architecture` liefert ein deterministischer Klassifikator über die festen
Asset-Namensmuster (`-windows-x64.zip`, `-windows-x64.msi`, `-linux-x86_64.AppImage`,
`-debian-amd64.deb`, `-fedora-x86_64.rpm`, `-archlinux-*.pkg.tar.zst`,
`-macos-arm64.dmg`, `-macos-x86_64.dmg`). `.flatpakref` erzeugt den synthetischen
Hint-Eintrag. Handbücher, `SHA256SUMS.txt` und der Feed selbst werden übersprungen.
`sha256` kommt aus `SHA256SUMS.txt` des neuesten Stable-Release. Fehlt die Datei oder
ein Eintrag, wird `<sha256>` weggelassen; ein Paket ohne Prüfsumme ist nie automatisch
ladbar. Probleme in der neuen Sektion brechen den Website-Build nicht, der Block wird
dann weggelassen.

Validator: bekannter `packageType`; `sha256` matcht `^[0-9a-f]{64}$`; `downloadUrl`
beginnt mit `https://github.com/praktimarc/kst4contest/releases/download/`;
`fileSizeBytes` numerisch und größer null; `<changeLog>` hat weiterhin genau sieben
Kinder in der Altreihenfolge.

---

## Baustein 2: Prüfdienst in `core`

Neues Paket `kst4contest.service.update`, nach dem Muster von
`kst4contest.service.path` und `OpenMeteoTerrainProfileProvider` (injizierbarer
`HttpClient`, Timeouts) sowie `TerrainPackageDownloader` (Temp-Datei, Statusprüfung,
`Files.move`).

| Klasse | Verantwortung |
|---|---|
| `model/PackageType` | Enum mit `feedId()`, `fromFeedId()` (unbekannt ergibt `UNKNOWN`, wirft nie), `updateStrategy()` |
| `model/UpdatePackageInfo` | Transport-DTO, explizite Klasse |
| `model/UpdateCheckResult` | Ergebnis mit `resultSource` (`NETWORK`, `CACHE`, `NONE`), gewähltem Paket, Changelog-Einträgen |
| `UpdateFeedParser` | Reiner Parser, kein IO; namensbasiertes Lesen, XXE deaktiviert |
| `UpdateFeedClient` | Nur HTTP: Timeouts, Temp-Datei, Statusprüfung, dann `Files.move` auf die Cache-Datei |
| `UpdateCheckService` | Orchestrierung: Rhythmus, Quellenreihenfolge, Vergleich, Paketauswahl; injizierbare `Clock` |
| `RuntimePackageTypeResolver` | Installationsart; Test-Konstruktor für Property, Umgebung und Pfade |

Verhalten:

- Der Check läuft in einem Daemon-Thread, gestartet erst nach dem ersten Fenster, nie im
  Konstruktor von `ChatController`. Der heutige Aufruf dort entfällt.
- Das Ergebnis liegt als `ObservableValue<UpdateCheckResult>` aus
  `kst4contest.observe` im `ChatController`; die Oberfläche beobachtet es, die
  Übergabe an den UI-Faden läuft über `UiDispatcher`. Der Worker fasst keinen
  UI-Zustand an.
- Rhythmus: Zeitstempel in `~/.praktiKST/updates/last-check`; jünger als 24 Stunden
  ergibt keinen Netzabruf, nur die Cache-Auswertung. Der manuelle Menüpunkt ignoriert
  den Rhythmus.
- Opt-out: `ChatPreferences` erhält `notify_checkForUpdatesOnStart` (Standard `true`),
  XML-Element in der Preferences-Datei, Schalter im Benachrichtigungs-Tab mit
  i18n-Texten. Steht er aus, läuft beim Start nichts; der Menüpunkt bleibt nutzbar.
- Vergleich über `VersionUtils.compareStableVersions`; `parseVersion` wirft bei
  nicht-numerischem Input, der Dienst fängt das und fällt auf den Double-Pfad zurück.
- Changelog: Primärpfad namensbasiert (`readChildText(element, "date")` usw.),
  Ergebnis weiterhin in der Reihenfolge, die `UpdateWindowState` erwartet. Präfixe
  bleiben erhalten. Bei `<bug>` ist das dritte Feld explizit leer statt `null`.
- Paketauswahl: zur erkannten Installationsart das passende `<updatePackage>`; bei
  macOS zusätzlich nach `os.arch` (`aarch64` ergibt `arm64`, sonst `x86_64`).
  `WINDOWS_ZIP` wählt das MSI-Paket mit Hinweis `portable`.

---

## Baustein 3: Gesicherter Download in `core`

| Klasse | Verantwortung |
|---|---|
| `UpdateDownloadPolicy` | Reine Validierung, kein IO |
| `UpdateDownloadService` | Download, Fortschritt, Verifikation |
| `UpdateStorage` | `~/.praktiKST/updates/`, Aufräumen verwaister `.download`-Dateien |
| `model/UpdateDownloadResult` | Ergebnis-DTO |

Ablauf: Download nach `<fileName>.download` mit `BodyHandlers.ofInputStream()` und
`DigestInputStream` in einem Durchlauf, Fortschritt als beobachtbarer Wert; Prüfung von
Größe und SHA-256; `Files.move` erst nach erfolgreicher Prüfung; bei Abbruch oder
Abweichung Temp-Datei löschen und verständliche Meldung. Existiert die Zieldatei bereits
mit passender Prüfsumme, kein HTTP-Aufruf. Ein ungeprüftes Artefakt wird nie gestartet.

Richtlinie, nicht optional: Schema `https`; Host in der Allowlist `github.com`,
`objects.githubusercontent.com`; `sha256` matcht `^[0-9a-fA-F]{64}$`; `fileName` ohne
`/`, `\`, `..`; `fileSizeBytes` größer null und kleiner 1 GiB; ausreichend Plattenplatz;
`packageType` erlaubt Download (`FLATPAK`, `UNKNOWN`, `LINUX_DEB`, `LINUX_RPM`,
`LINUX_ARCH` nicht). Die Allowlist ist die eigentliche Schutzschicht: Ein manipulierter
Feed kann keine fremde URL unterschieben.

---

## Baustein 4: Oberfläche und Start in `app-desktop`

### 4a. Indikator und Menü

- Indikator in der Statusleiste nach dem Muster der vorhandenen Indikatoren
  (`StatusBar.kt`, `StatusIndicatorState.kt`): Text „KST4Contest 1.x.y verfügbar“,
  klickbar, öffnet ein Menü mit „Änderungen anzeigen“, „Update herunterladen“, „Für
  diese Sitzung ausblenden“.
- Sichtbarkeit: `updateAvailable && !dismissedForSession && Verbindung != ONLINE`. Der
  Indikator verschwindet beim Login in den Chat und kommt beim Trennen zurück.
- Zwei neue Einträge im Info-Menü (`MainMenuModel.kt`): „Nach Updates suchen…“ und
  „Update-Details anzeigen…“. Alle Texte in `strings_<code>.properties`.
- `UpdateWindow` öffnet nicht mehr automatisch beim Start und ist nicht mehr
  „Always on top“. Das Fenster bekommt den Download-Bereich: Paketname, Größe,
  Fortschritt, Prüfstatus, danach „Jetzt beenden und aktualisieren“ oder „Später“.

### 4b. Ausführung je Installationsart

| Installation | Verhalten nach erfolgreichem Download |
|---|---|
| `windows-msi` | `msiexec /i "<datei>" /qb` losgelöst starten, dann beenden |
| `windows-zip` | Das MSI wurde geladen. Ordner `~/.praktiKST/updates/` öffnen, Hinweis anzeigen: Installer ausführen, danach den neuen Startmenü-Eintrag benutzen, der alte ZIP-Ordner bleibt bestehen und kann gelöscht werden. Keine Ausführung. |
| `macos-dmg` | `open "<dmg>"`, dann beenden; der Nutzer zieht die App selbst |
| `linux-appimage` | Neue Datei neben `$APPIMAGE` ablegen, `chmod +x`, Ordner öffnen, beenden; die alte Datei bleibt |
| `flatpak` | Nur Hinweis mit `<hintCommand>` |
| `linux-deb`, `linux-rpm`, `linux-arch` | Nur Hinweis mit Release-Seite |
| `UNKNOWN` | Nur Release-Seite |

Starter: `UpdateLauncher` mit injizierbarem `ProcessStarter`, damit Tests die
Kommandozeile abfangen. Kontrollierter Ausstieg über den vorhandenen Weg
(`Kst4ContestApplication.shutdownRuntime()` und das reguläre Beenden): bei bestehender
Verbindung nachfragen, ON4KST trennen, Layout und Preferences schreiben, Datenbank
schließen, dann Prozess starten, dann beenden. Kein `Runtime.halt`.

---

## Tests

Alle unter `src/test`, Fixtures unter `core/src/test/resources/update/`.

| Testklasse | Assertions |
|---|---|
| `UpdateFeedParserTest` | Alt-Feed 1.44 ohne `<updatePackages>` parst; erweiterter Feed in beliebiger Reihenfolge; `<changeLog>` mit acht Kindern wirft nicht; kaputtes XML ergibt leeres Ergebnis; XXE-Payload wird nicht expandiert; `sha256` in Großbuchstaben wird normalisiert |
| `UpdateFeedClientTest` | 200 ersetzt die Cache-Datei; 404 und 500 lassen die vorhandene Cache-Datei unverändert und löschen die Temp-Datei; Timeout ergibt Fehlschlag ohne Exception; leerer Body wird verworfen |
| `UpdateCheckServiceTest` | 1.50.0 gegen 1.50.0 kein Update; 1.50.1 Update; 1.5.0 kein Update; kaputte `semanticVersion` fällt auf Double zurück; Netz aus mit Cache ergibt `CACHE`, ohne Cache `NONE`; Rhythmus mit injizierter `Clock`; Opt-out verhindert den Netzabruf; Quellenreihenfolge Website, GitHub, Cache; Paketauswahl je Typ und macOS-Architektur; `UNKNOWN` ohne Paket |
| `RuntimePackageTypeResolverTest` | Property gewinnt; unbekannter Wert ergibt `UNKNOWN`; `/.flatpak-info` schlägt eine widersprechende Property; `APPIMAGE` ergibt AppImage; alles `null` ohne NPE |
| `UpdateDownloadPolicyTest` | `http` abgelehnt; fremder Host abgelehnt; fehlende, zu kurze, nicht-hex `sha256` abgelehnt; `fileName` mit `../` abgelehnt; Größe null abgelehnt; `FLATPAK`, `UNKNOWN`, Deb, RPM, Arch abgelehnt |
| `UpdateDownloadServiceTest` | Über `com.sun.net.httpserver.HttpServer` auf Port 0: Hash-Abweichung löscht die Temp-Datei und legt kein Ziel an; Treffer liefert identische Bytes; Non-2xx löscht die Temp-Datei; vorhandene gültige Datei erzeugt keinen HTTP-Aufruf; Fortschritt monoton bis zur Gesamtgröße; Abbruch löscht die Temp-Datei |
| `UpdateLauncherTest` | MSI ergibt `[msiexec, /i, <abs>, /qb]`; DMG `[open, <abs>]`; AppImage kopiert neben `$APPIMAGE` und setzt ausführbar; kein Kommando enthält `sudo` oder `pkexec`; `FLATPAK`, `UNKNOWN`, `WINDOWS_ZIP`, Deb, RPM, Arch rufen den `ProcessStarter` nie |
| `ChatPreferences`-Roundtrip | Das neue Feld überlebt Schreiben und Lesen; eine alte Datei ohne das Element ergibt den Standard `true` |
| Compose | `StatusBar`: Indikator unsichtbar bei `ONLINE`, sichtbar nach Trennen, unsichtbar nach Ausblenden; `MainMenuModel`: beide Einträge vorhanden und übersetzt; `UpdateWindowState`: Download-Zustände |
| `website/test/version-info.test.js` | Klassifikator für alle Namensmuster; `SHA256SUMS`-Parsing; Release ohne Assets ergibt gültigen Feed ohne `<updatePackages>`; der Feed hat weiterhin genau sieben `<changeLog>`-Kinder |

---

## Dokumentation

- `github_docs/de-Installation.md`, `en-Installation.md`: Abschnitt „Aktualisieren“ je
  Installationsart; der Wechsel von ZIP zu MSI; Flatpak-Hinweis.
- Neuer Abschnitt „Update-Funktion“ in `de-Funktionen.md` und `en-Features.md`:
  Indikator, Zustimmung, Contest-Regel, Opt-out, Verhalten je Installationsart,
  Ablageort unter `~/.praktiKST/updates/`.
- `de-Konfiguration.md`, `en-Configuration.md`: die neue Einstellung.
- `docs/PROJECT_CONTEXT.md`: Feed-Format, Paketkennzeichnung, Host-Allowlist,
  Entscheidung gegen ein Updater-Programm. `docs/CONCEPT_IN_APP_UPDATE.md` wird
  gelöscht, dieses Dokument ersetzt es.
- Changelog de und en unter v1.50 mit Verweis auf #61.

## Verifikation

1. `./gradlew clean build`; Testzahlen aus den XML-Dateien lesen.
2. `cd website && npm test && npm run build && npm run validate:version-info` gegen einen
   Beispiel-Feed mit `<updatePackages>`.
3. Abwärtskompatibilität: erweiterten Feed gegen den alten Parser aus `git show
   main:core/.../UpdateChecker.java` laufen lassen; `<latestVersion>` und `<changeLog>`
   werden unverändert gelesen.
4. Startverhalten: Anwendung mit nicht erreichbarer Feed-URL starten; die Oberfläche
   kommt ohne Verzögerung und ohne Meldung.
5. Contest-Regel: verbunden kein Indikator, nach dem Trennen Indikator.
6. Download mit absichtlich falscher Prüfsumme: keine Zieldatei, kein Start.
7. Erst nach dem Merge und dem ersten Tag prüfbar: Paketkennzeichnung je Artefakt,
   `SHA256SUMS.txt` am Release, `<updatePackages>` im Feed, MSI-Upgrade über eine
   installierte Vorversion.

## Reihenfolge und Abhängigkeiten

1. `feature/61-windows-installer` und das Aufräumen aus `feature/62-test-coverage` sind
   die Basis; dieser Zweig wird darauf aufgesetzt.
2. Baustein 1 und 2 sind unabhängig voneinander umsetzbar; 3 setzt 2 voraus, 4 setzt
   2 und 3 voraus.
3. Der Feed-Teil (Website) ist nach dem Merge sofort wirksam, weil der Webserver das
   Repository selbst baut; `SHA256SUMS.txt` erscheint erst mit dem nächsten Tag.

## Offene Punkte

1. Code-Signatur für Windows (SignPath Foundation oder Zertifikat): eigener Schritt,
   erst dann `authenticode` im Feed.
2. Signierter Feed (Detached-Signatur, eingebauter öffentlicher Schlüssel): mittelfristig.
3. `test-publish-version-xml.yml` erzeugt einen konkurrierenden Feed ohne
   `<semanticVersion>`; bleibt unangetastet, sollte bei Gelegenheit entfernt werden.
4. Darstellung der Update-Funktion auf der Website unter `website/src/features/`.
