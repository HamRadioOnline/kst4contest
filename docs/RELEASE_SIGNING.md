# Release-Signierung und Maintainer-Schritte für das In-App-Update (#61)

Dieses Dokument beschreibt, was der Maintainer von Hand tun muss, damit die Update-Funktion
in offiziellen Builds arbeitet. Den Entwurf und die Gründe nennt
`docs/superpowers/specs/2026-10-11-auto-update-design.md`; hier stehen nur die Schritte.

**Nie ein Schlüsselmaterial in dieses Dokument, in den Quelltext oder in ein Ticket schreiben.**
Öffentliche Schlüssel (Base64) dürfen ins Repository, private Schlüssel nie. Die Platzhalter
unten (`<…>`) sind keine echten Werte.

## Zustand nach dem Zweig

Die offiziellen öffentlichen Schlüssel sind seit Dezember 2026 in `core/build.gradle.kts`
eingetragen (`updateReleaseKey`, `updateFeedKey`, Schritt 4). Ein Build, der sie mit einem
leeren Wert überschreibt (`-PupdateReleaseKey=` usw.), schaltet die zugehörige Quelle ab, und die
Quelle wird dann nicht einmal abgefragt:

| Release-Schlüssel | Feed-Schlüssel | Verhalten des Clients |
|---|---|---|
| leer | leer | Keine Update-Meldung. Eine manuelle Prüfung meldet „Dieser Build hat keinen Schlüssel für die Update-Prüfung“ (`UpdateError.NOT_CONFIGURED`). |
| leer | gesetzt | Website-Feed wird geprüft; Hinweis auf neue Version, aber kein Download. |
| gesetzt | leer | Nur der Ausweich-Feed am GitHub-Release; Hinweis und Download. |
| gesetzt | gesetzt | Normalbetrieb. |

Offizielle Builds finden erst dann Updates, wenn auch die Schritte 2 und 3 erledigt sind
(Secret im Repository, signierter Feed auf dem Webserver).
Sie müssen vor dem ersten Stable-Tag mit dieser Funktion erledigt sein; ein Stable-Tag ohne das
Secret aus Schritt 2 bricht den Release-Lauf bewusst ab.

## 1. Beide Schlüsselpaare erzeugen

Es gibt zwei getrennte Ed25519-Paare. Das trennt, wer was fälschen kann: Wer den Webserver
übernimmt, kann Texte im Feed fälschen (Feed-Schlüssel), aber keine Pakete, weil die Prüfsummen
nur aus der in CI signierten Datei kommen (Release-Schlüssel).

Auf einem vertrauenswürdigen, nicht geteilten Rechner mit OpenSSL 3 oder neuer. Das Signierskript
braucht `pkeyutl -rawin`; reicht das LibreSSL von macOS dafür nicht, `brew install openssl`
benutzen und dessen `openssl` aufrufen:

```sh
umask 077

# Release-Schlüssel (privater Teil geht in das GitHub-Secret, Schritt 2)
openssl genpkey -algorithm ed25519 -out release-private.pem
openssl pkey -in release-private.pem -pubout -out release-public.pem
openssl pkey -in release-private.pem -pubout -outform DER | openssl base64 -A; echo

# Feed-Schlüssel (privater Teil geht auf den Webserver, Schritt 3)
openssl genpkey -algorithm ed25519 -out feed-private.pem
openssl pkey -in feed-private.pem -pubout -out feed-public.pem
openssl pkey -in feed-private.pem -pubout -outform DER | openssl base64 -A; echo
```

Die beiden `openssl pkey … | openssl base64 -A`-Zeilen geben je **eine Zeile Base64** aus
(`MCowBQYDK2VwAyEA…`, 60 Zeichen): der öffentliche Schlüssel im Format X.509
SubjectPublicKeyInfo, genau das, was `BuildInfo` liest. Diese zwei Zeilen werden in Schritt 4
eingetragen. `release-private.pem` und `feed-private.pem` sind die privaten Schlüssel; die `*-public.pem` brauchen nur die Prüfungen mit `openssl pkeyutl -verify`.

Danach:

- Die privaten Schlüssel zusätzlich verschlüsselt sichern (Passwortverwaltung oder
  verschlüsselter Datenträger). Gehen sie verloren, können bereits ausgelieferte Clients nur
  noch mit einem Update aus anderer Quelle weitergeführt werden (siehe „Wechsel“).
- Die lokalen `.pem`-Dateien nach Schritt 2 und 3 löschen (`rm -P` auf macOS, `shred -u` unter
  Linux), sofern die Sicherung steht.
- Mit dem Signierskript eine Probe machen: `ED25519_SIGNING_KEY="$(cat release-private.pem)"
  packaging/release/sign-ed25519.sh <Testdatei>` schreibt `<Testdatei>.sig`, prüft sich selbst
  und gibt den Schlüssel nie aus.

## 2. Das Secret `UPDATE_RELEASE_SIGNING_KEY` setzen

Im offiziellen Repository unter **Settings → Secrets and variables → Actions → New repository
secret**:

- Name: `UPDATE_RELEASE_SIGNING_KEY`
- Wert: der gesamte Inhalt von `release-private.pem`, einschließlich der Zeilen
  `-----BEGIN PRIVATE KEY-----` und `-----END PRIVATE KEY-----`.

Oder über die Befehlszeile, ohne dass der Schlüssel in der Shell-Historie landet:

```sh
gh secret set UPDATE_RELEASE_SIGNING_KEY --repo HamRadioOnline/kst4contest < release-private.pem
```

Was CI damit tut (`tagged-release.yml`): Der Job `release-tag` bildet `SHA256SUMS.txt` aus den
Release-Artefakten, signiert sie mit `packaging/release/sign-ed25519.sh` zu `SHA256SUMS.txt.sig`
und hängt beide ans Release. Danach baut der Job `website-feed` die Website und den Feed
(`npm ci`, `npm test`, `npm run build`, Validierung) – ohne das Secret und nur mit Leserechten –
und lädt `kst4ContestVersionInfo.xml` als Artefakt hoch. Der Job `sign-fallback-feed` lädt diese
Datei als reine Daten herunter, signiert genau diese Bytes zu `kst4ContestVersionInfo.xml.sig`
und hängt erst die `.sig`, dann den Feed ans Release. Kein Job, der das Secret sieht, führt
`npm` oder einen anderen Paketmanager aus: eine kompromittierte npm-Abhängigkeit kommt so nicht
an den Schlüssel oder an das Signierskript. Das Secret wird nur als Umgebungsvariable
`ED25519_SIGNING_KEY` an den Signierschritten übergeben, nie als Argument.

- **Stable-Tag ohne das Secret:** der Lauf bricht früh ab (Job `build-values`).
- **Stable-Tag mit falschen Schlüsseln im Build:** ebenfalls früher Abbruch im Job `build-values`.
  `packaging/release/check-release-keys.sh` leitet aus dem Secret den öffentlichen Schlüssel ab
  und vergleicht ihn mit dem Release-Schlüssel, den der Build tragen wird (Standardwert aus
  `core/build.gradle.kts`, im Fork die Variable `UPDATE_RELEASE_KEY`). Abbruch, wenn dieser leer
  ist, kein öffentlicher Ed25519-Schlüssel ist oder nicht passt, und ebenso, wenn der
  Feed-Schlüssel des Builds leer ist, obwohl der Build einen Website-Feed hat (offiziell immer,
  im Fork nur mit `UPDATE_FEED_URL`), oder wenn ein gesetzter Feed-Schlüssel kein öffentlicher
  Ed25519-Schlüssel ist (Base64 der X.509-Form, wie `BuildInfo` ihn liest). Beide Schlüssel
  müssen genau die 44 Byte dieser Form sein: Angehängte Bytes nimmt `openssl` hin, Java aber
  nicht, deshalb vergleicht das Skript den dekodierten Schlüssel Byte für Byte mit der
  Neukodierung durch `openssl`. Ins Log kommen nur öffentliche Schlüssel.
- **Beta-Tag und manueller Lauf ohne das Secret:** Warnung; die Prüfsummen bleiben unsigniert,
  und das Release ist nicht automatisch ladbar.

## 3. Feed-Schlüssel und Signierzeile auf dem Webserver

Der private Feed-Schlüssel liegt **nur auf dem Webserver**, außerhalb des Repositorys und
außerhalb von `/srv/www`, lesbar nur für den Benutzer, der das Deploy-Skript ausführt:

```sh
sudo install -d -m 0750 -o root -g <deploy-gruppe> /etc/kst4contest-feed
sudo install -m 0400 -o <deploy-benutzer> -g <deploy-gruppe> feed-private.pem \
    /etc/kst4contest-feed/feed-signing.pem
```

**Bau und Signieren getrennt.** `npm ci` und der Website-Bau führen Code aus fremden Paketen
aus. Sie laufen deshalb nicht als der Benutzer, der den Schlüssel lesen kann, sondern als eigener
unprivilegierter Benutzer (hier `kst4c-build`) ohne Lesezugriff auf `/etc/kst4contest-feed` und
ohne Schreibzugriff auf `packaging/` und den übrigen Checkout; schreiben darf er nur
`website/node_modules` und `website/_site`. Signiert wird danach als Deploy-Benutzer, und zwar mit
einer vertrauenswürdigen Kopie des Signierskripts außerhalb des Checkouts, die root einmalig aus
einem geprüften Stand installiert (und bei Änderungen am Skript bewusst erneuert):

```sh
sudo useradd --system --no-create-home --shell /usr/sbin/nologin kst4c-build
sudo install -d -m 0755 -o root -g root /usr/local/lib/kst4contest
sudo install -m 0755 -o root -g root packaging/release/sign-ed25519.sh \
    /usr/local/lib/kst4contest/sign-ed25519.sh
```

Im Deploy-Skript `/srv/scripts/deploy-kst4contest-website.sh` läuft der Bau als `kst4c-build`;
die Signierzeilen folgen **nach dem Website-Bau** und **vor** der Synchronisation nach
`/srv/www/kst4contest/current`, im Checkout-Wurzelverzeichnis `/srv/git/kst4contest`.
Signiert wird nicht in `website/_site`, denn dort darf `kst4c-build` schreiben und könnte
symbolische Links anlegen, über die der Deploy-Benutzer fremde Dateien überschriebe. Die Ausgabe
kommt deshalb in ein Staging-Verzeichnis, das `mktemp -d` allein für den Deploy-Benutzer anlegt;
daher hat er dort Schreibrecht und sonst niemand. Gelesen wird die Ausgabe dabei nicht vom
Deploy-Benutzer, sondern von `kst4c-build` selbst: er packt sie als tar-Archiv in eine zweite
temporäre Datei außerhalb von `$STAGE`. So erreicht ein Link oder ein während des Kopierens
ausgetauschtes Verzeichnis nur, was `kst4c-build` ohnehin lesen darf. Ist `website/_site` selbst
ein symbolischer Link oder enthält das Archiv etwas anderes als reguläre Dateien und
Verzeichnisse (etwa symbolische oder harte Links), bricht das Deploy ab. Der Deploy-Benutzer
entpackt das Archiv ohne Eigentümer und Rechte aus dem Archiv, prüft die Kopie noch einmal auf
symbolische Links und setzt `$STAGE` auf 0755, weil `mktemp -d` 0700 anlegt und `rsync -a` diesen
Modus sonst ins Webverzeichnis trüge. Signiert wird in der Kopie, und synchronisiert wird aus
`$STAGE/` statt aus `website/_site/`. Das Signierskript lehnt
zusätzlich selbst eine Datei oder `.sig` ab, die ein symbolischer Link ist, und ersetzt die `.sig`
per `mv`, statt durch sie hindurchzuschreiben:

```sh
# Build without access to the key and without write access to packaging/.
runuser -u kst4c-build -- sh -c 'cd website && npm ci && npm run build && npm run validate:version-info'

# Never sign inside website/_site: kst4c-build can write there and could plant links.
# Stage the output in a directory only the deploy user owns, sign there and synchronise from there.
STAGE="$(mktemp -d /var/tmp/kst4c-site.XXXXXX)"
TAR="$(mktemp /var/tmp/kst4c-site.XXXXXX.tar)"   # outside $STAGE, so it is never synchronised
trap 'rm -rf -- "$STAGE" "$TAR"' EXIT
if [ ! -d website/_site ] || [ -L website/_site ]; then
    echo "ERROR: website/_site is missing or a symbolic link; deploy aborted" >&2
    exit 1
fi
# The build user reads its own output: the deploy user never reads a tree kst4c-build can change.
runuser -u kst4c-build -- tar -C website/_site -cf - . > "$TAR"
# Only regular files and directories: refuse symbolic links, hard links and anything else.
# List first with its own status (set -e fails the deploy on a broken archive); grep without -q
# reads all input, so under pipefail no writer is cut off by an early exit.
LISTING="$(tar -tvf "$TAR")"
if printf '%s\n' "$LISTING" | grep '^[^-d]' >/dev/null; then
    echo "ERROR: the website output contains a link or special file; deploy aborted" >&2
    exit 1
fi
tar -xf "$TAR" -C "$STAGE" --no-same-owner --no-same-permissions
chmod 0755 "$STAGE"   # mktemp -d made it 0700; rsync -a would carry that to the docroot
# Second guard on the extracted copy.
if [ -n "$(find "$STAGE" -type l -print -quit)" ]; then
    echo "ERROR: the website output contains a symbolic link; deploy aborted" >&2
    exit 1
fi

KEY=/etc/kst4contest-feed/feed-signing.pem
FEED="$STAGE/kst4ContestVersionInfo.xml"
SIGN=/usr/local/lib/kst4contest/sign-ed25519.sh   # trusted copy, never the checkout's
if [ -r "$KEY" ]; then
    # A failing signing step aborts the deploy (set -e) before the synchronisation.
    ED25519_SIGNING_KEY="$(cat "$KEY")" "$SIGN" "$FEED"
else
    echo "WARNING: $KEY is not readable; the feed stays unsigned" >&2
    rm -f "$FEED.sig"
fi
```

Die Regel ist genau diese:

- **Schlüsseldatei lesbar:** signieren. Schlägt das Signieren fehl, bricht das Deploy-Skript ab
  (`set -e`), und der alte Feed mit seiner passenden Signatur bleibt online.
- **Schlüsseldatei fehlt oder ist nicht lesbar:** Warnung ausgeben, eine alte
  `kst4ContestVersionInfo.xml.sig` im Ausgabeverzeichnis löschen und mit dem Deploy fortfahren.
  Neue Clients lehnen den unsignierten Website-Feed dann ab und lesen den Ausweich-Feed am
  GitHub-Release, den CI mit dem Release-Schlüssel signiert. Alte Clients lesen die `.sig` nie.

Das Signierskript schreibt `$STAGE/kst4ContestVersionInfo.xml.sig`. Danach darf nichts mehr
die XML-Datei verändern, denn die Signatur gilt für ihre genauen Bytes. Mehr dazu und eine Prüfung
mit `curl` und `openssl` steht in `website/ops/analytics/README.md`, Abschnitt „Update feed
signature“.

## 4. Die öffentlichen Schlüssel als Standardwerte in `core/build.gradle.kts`

In `core/build.gradle.kts`, Task `generateBuildInfo`, ersetzt man die beiden leeren Standardwerte
durch die Base64-Zeilen aus Schritt 1 und entfernt den Kommentar, dass die Schlüssel noch nicht
existieren:

```kotlin
property("updateReleaseKey", value("updateReleaseKey", provider { "<öffentlicher Release-Schlüssel, Base64>" }))
property("updateFeedKey", value("updateFeedKey", provider { "<öffentlicher Feed-Schlüssel, Base64>" }))
```

Als Gradle-Standard erreichen die Schlüssel jeden offiziellen Build (alle Workflows, die PKGBUILDs,
das DMG-Skript) und lokale Builds, ohne dass ein Workflow sie setzen muss. `BuildInfo` verwirft
einen ungültigen Schlüssel mit einer Logzeile und behandelt ihn dann wie einen leeren.
Anschließend `./gradlew :core:test` laufen lassen und als Zweig/PR mergen; der erste Stable-Tag
trägt die Schlüssel dann im JAR.

## 5. Forks

Ein Fork baut seine eigenen Releases und braucht seine eigenen Schlüssel. Er setzt unter
**Settings → Secrets and variables → Actions → Variables**:

| Variable | Bedeutung |
|---|---|
| `UPDATE_FEED_URL` | https-Feed des Forks; leer oder nicht gesetzt: nur der Ausweich-Feed am Release des Forks |
| `UPDATE_RELEASE_KEY` | öffentlicher Release-Schlüssel des Forks (Base64, X.509) |
| `UPDATE_FEED_KEY` | öffentlicher Feed-Schlüssel des Forks (Base64, X.509) |

und als **Secret** `UPDATE_RELEASE_SIGNING_KEY` den privaten Release-Schlüssel des Forks.
Fehlen die Variablen, sind sie leer; der Fork-Build enthält dann keine Schlüssel und findet nach
der Tabelle oben keine Updates. Im offiziellen Repository werden die drei Variablen ignoriert.
Die Regel steht einmal in `packaging/release/gradle-build-values.sh`.

## 6. Wechsel der Schlüssel

Jeder Client trägt genau **einen** öffentlichen Schlüssel je Pfad im JAR und kennt keinen
zweiten. Deshalb gilt:

**Feed-Schlüssel (planmäßiger Wechsel oder Verdacht auf Verlust des Webservers).**

1. Neues Paar erzeugen (Schritt 1) und den neuen privaten Schlüssel auf den Webserver legen.
2. Den neuen öffentlichen Schlüssel als Standard `updateFeedKey` eintragen und mit dem
   nächsten Release ausliefern.
3. Den Server erst auf den neuen Schlüssel umstellen, wenn dieses Release erschienen ist.
   Clients mit dem alten Schlüssel lehnen den Website-Feed dann als ungültig ab und lesen den
   Ausweich-Feed am GitHub-Release (mit dem Release-Schlüssel signiert); sie verlieren also
   nichts, nur den Weg über die Website.
4. Den alten privaten Schlüssel auf dem Server vernichten.

**Release-Schlüssel (planmäßiger Wechsel).**

1. Neues Paar erzeugen. Das Release **N**, das den neuen öffentlichen Schlüssel als
   `updateReleaseKey` trägt, wird noch mit dem **alten** privaten Schlüssel signiert, damit die
   installierten Clients (alter Schlüssel) es laden können. Für genau diesen Lauf die
   Repository-Variable `UPDATE_PREVIOUS_RELEASE_KEY` auf den **alten öffentlichen** Schlüssel
   setzen; sonst bricht die Schlüsselprüfung im Job `build-values` ab, weil Secret und
   `updateReleaseKey` nicht zusammenpassen. Nach Release N die Variable wieder löschen.
2. Erst ab Release **N+1** im Secret `UPDATE_RELEASE_SIGNING_KEY` den neuen privaten Schlüssel
   verwenden. Clients, die noch auf einem Stand vor N stehen und N+1 erreichen wollen, müssen
   erst N installieren.
3. Den alten privaten Schlüssel vernichten, sobald N+1 erschienen ist.

**Release-Schlüssel kompromittiert oder verloren.** Das Secret sofort löschen, ein neues Paar
erzeugen und das nächste Release mit dem neuen öffentlichen Schlüssel bauen. Installierte Clients
vertrauen weiter dem alten Schlüssel und können dieses Release **nicht** automatisch laden. Es
muss über die Release-Seite von Hand installiert werden, und die Ankündigung (Website, Gruppe)
muss das sagen. Solange der alte Schlüssel in Umlauf sein könnte, ist ein In-App-Update auf
Altclients nicht vertrauenswürdig.

## 7. `EXPECTED_WINDOWS_PUBLISHER` nach dem ersten signierten Release füllen

Die Konstante `UpdateLauncher.EXPECTED_WINDOWS_PUBLISHER`
(`core/src/main/java/kst4contest/service/update/UpdateLauncher.java`) ist seit Dezember 2026
gefüllt, mit dem Subject aus dem signierten `windows-package.yml`-Lauf auf `main`
(`S=Th\u00fcringen` im Quelltext, damit die Datei ASCII bleibt). Ist sie leer, besteht keine
Authenticode-Prüfung, und Windows-Nutzer bekommen nur den manuellen Weg (Ordner öffnen, Installer
selbst starten). Bei einem neuen Zertifikat oder zum Nachprüfen:

1. Im Lauf von `windows-package.yml` (oder des Release-Laufs, der sie aufruft) im Verify-Schritt
   die Zeile `…: signed by <Subject>` für das MSI suchen. `<Subject>` ist der gesuchte Text,
   zeichengenau, einschließlich Leerzeichen, Kommas und Groß-/Kleinschreibung.
2. Alternativ unter Windows: `(Get-AuthenticodeSignature .\KST4Contest-v1.50.0-windows-x64.msi)
   .SignerCertificate.Subject`.
3. Den Wert unverändert als Wert der Konstante eintragen. Ein Zertifikatswechsel mit neuem
   Subject braucht ein App-Update, das den neuen Wert enthält; bis dahin fällt die Prüfung auf
   den manuellen Weg zurück.
4. `UpdateLauncherTest` laufen lassen und mit dem nächsten Release ausliefern.

## 8. `windows-package.yml` einmal von Hand starten

Vor dem Merge, ohne Veröffentlichung (Spec „Verifikation“ Punkt 6): unter **Actions →
windows-package → Run workflow** den Zweig `feature/61-auto-update` wählen und die Voreinstellungen
lassen (`app_version` leer ergibt `<composePackageVersion>-dev`). Prüfen:

- Job `build-values` ist grün und gibt die Gradle-Argumente aus.
- Der Schritt „Mark the MSI image as windows-msi“ ist grün (er bricht ab, wenn nicht genau eine
  `windows-zip`-Zeile da war).
- Der Verify-Job meldet `windows-zip` in der `.cfg` des ZIP, `windows-msi` in der `.cfg` des
  administrativ entpackten MSI und in beiden genau eine JAR mit `build-info.properties`, die
  `appVersion=<erwartet>` trägt.
- Die Signaturzeilen nennen das Certum-Subject (Quelle für Schritt 7).

## Manuelle Prüfungen vor Merge und Release

Diese Punkte können CI und die Tests nicht ersetzen. Sie sind der Grund, warum der Zweig erst
nach ihnen gemergt beziehungsweise veröffentlicht wird. Das Ergebnis jeweils im PR notieren.

### Vor dem Merge

1. **PowerShell-Schritte in CI.** Schritt 8 oben: die neuen `pwsh`-Schritte (Umschreiben der
   `.cfg`, Verify-Funktionen) sind lokal nie gelaufen, weil `pwsh` fehlte. Der erste echte Lauf
   ist die einzige Prüfung.
2. **MSI-Helfer auf echtem Windows.** Mit einem Test-MSI aus einem Lauf nach Schritt 8, einer
   installierten Vorversion und einer Build-Variante mit passendem `EXPECTED_WINDOWS_PUBLISHER`
   beziehungsweise einem Test-Zertifikat:
   - **UAC mit `/qb`.** Das MSI ist pro Benutzer; es darf **keine** UAC-Abfrage kommen. Kommt eine,
     ist die Installation etwa für alle Benutzer eingerichtet worden oder der Aufruf stimmt nicht.
     Die Fortschrittsanzeige des Windows Installers (`/qb`) ist dagegen erwartet.
   - **Authenticode offline.** Netzwerk trennen und den Ablauf starten. Die Prüfung
     (`Get-AuthenticodeSignature`) kann ohne Netz auf Sperrlisten warten; die feste Grenze im
     Client ist 30 s (`VERIFY_TIMEOUT_SECONDS`). Messen, wie lange die Prüfung ohne Netz braucht.
     Liegt sie dauerhaft über 30 s, bekommen Offline-Nutzer immer den manuellen Weg, und das
     Zeitlimit muss neu beurteilt werden.
   - **Kein Konsolenfenster.** Weder beim Prüfaufruf noch beim abgelösten Helfer darf ein
     PowerShell-Fenster aufblitzen. Der Code setzt dafür kein eigenes Flag; er verlässt sich darauf,
     dass Java Kindprozesse einer Anwendung ohne Konsole ohne Fenster startet. Das ist hier zu bestätigen.
   - Der Helfer wartet auf das Prozessende, installiert danach und schreibt
     `kst4contest-update-helper.log` und `kst4contest-msi-install.log` unter
     `%USERPROFILE%\.praktiKST\updates\`. Läuft der Prozess nach der Wartezeit noch, muss er
     mit Exit-Code 4 abbrechen, ohne zu installieren.
3. **Echter Netz-Timeout beim Feed.** Eine Build-Variante mit unerreichbarer Feed-URL starten,
   etwa mit `-PupdateFeedUrl=https://10.255.255.1/kst4ContestVersionInfo.xml` und den
   öffentlichen **Test**-Schlüsseln aus `core/src/test/resources/update/keys/` für
   `-PupdateReleaseKey` und `-PupdateFeedKey` (leere Schlüssel würden die Abfrage überspringen und
   nichts prüfen). Erwartet: die Oberfläche erscheint ohne Verzögerung und ohne Meldung, im Log
   steht der Fehlschlag (Zeitüberschreitung nach höchstens 15 s je Quelle), die zwischengespeicherte
   Feed-Datei bleibt unverändert.
4. **Contest-Regel live.** Mit einem Build, der ein Update findet (eigener https-Feed mit
   Test-Schlüsseln, oder nach den Schritten 1 bis 4 und dem ersten Release ein Build mit
   `-PappVersion=1.49.0`): Der Hinweis in der Statusleiste erscheint bei getrennter Verbindung. Beim
   Verbinden, Online und Wiederverbinden verschwindet er, und in einem offenen Update-Fenster sind
   **Herunterladen** und **Jetzt beenden und aktualisieren** gesperrt. Nach dem Trennen kehrt der
   Hinweis zurück. Ein bereits laufender Download wird beim Verbinden abgebrochen; das Fenster
   meldet den Abbruch, und nach dem Trennen lässt sich der Download neu starten.

### Erst nach dem ersten Tag möglich (Spec „Verifikation“ Punkt 7)

- `SHA256SUMS.txt` und `SHA256SUMS.txt.sig` am Release; `kst4ContestVersionInfo.xml.sig` daneben.
- Signierter Feed auf der Website (Prüfung mit `curl` und `openssl`, siehe
  `website/ops/analytics/README.md`) und `<updatePackages>` im Feed.
- `EXPECTED_WINDOWS_PUBLISHER` gegen das echte Zertifikat (Schritt 7).
- MSI-Upgrade über eine installierte Vorversion.
- AppImage-Austausch mit `<name>.old`.
- DMG unter Rosetta (`arm64`-Paket auf einem Apple-Silicon-Mac, der als `x86_64` startet, und
  umgekehrt).
- Absichtlich falsche Prüfsumme beziehungsweise Signatur: keine Zieldatei im Ordner `updates`,
  kein Start (Spec Punkt 5; die Tests decken das ab, ein Lauf am echten Release schließt die Lücke).

`packaging/release/test-release-scripts.sh` prüft die Release-Skripte lokal (mit
`RUN_JAVA_TEST=1` auch gegen den Java-Verifizierer); es läuft nicht in CI.
