# Installation

> 🇬🇧 [English version](en-Installation) | 🇩🇪 Du liest gerade die deutsche Version

KST4Contest wird für Windows, Linux und macOS als fertiges Programmpaket bereitgestellt. Für die offiziellen Release-Pakete muss Java nicht separat installiert werden: Die benötigte Java-Laufzeitumgebung ist bereits enthalten.

Benötigt werden damit im Wesentlichen ein unterstütztes Betriebssystem, eine Internetverbindung und ein ON4KST-Account. Das klingt zunächst überschaubar – und ist es normalerweise auch.

## Voraussetzungen

### ON4KST-Account

KST4Contest ist ein eigenständiger Client für den ON4KST-Chat, ersetzt aber nicht den dazugehörigen Benutzeraccount.

Falls noch kein Account vorhanden ist, kann er über die offizielle ON4KST-Seite angelegt werden:

- [ON4KST-Anmeldung und Registrierung](https://www.on4kst.org/chat/login.php)

ON4KST gibt Englisch als gemeinsame Sprache im Chat vor. Das gilt auch dann, wenn beide beteiligten Stationen dieselbe Muttersprache sprechen. Im Contestbetrieb werden häufig die üblichen Amateurfunk-Abkürzungen wie `pse`, `agn`, `qrg`, `dir`, `rrr`, `tnx` oder `73` verwendet.

Die eigentliche Bedienung des Chats und das Senden persönlicher Nachrichten werden im Kapitel zur Benutzeroberfläche beschrieben. Für die Installation ist zunächst nur wichtig, dass der Account funktioniert.

### Bildschirmgröße

Eine nutzbare Bildschirmfläche von ungefähr **1200 × 720 Pixeln** oder mehr wird empfohlen.

KST4Contest passt das Hauptfenster automatisch an die verfügbare Fläche des primären Bildschirms an. Das Programm kann deshalb auch auf kleineren Bildschirmen gestartet werden. Weniger Platz bleibt allerdings weniger Platz: In diesem Fall können nicht alle Tabellen, Filter und Zusatzinformationen gleichzeitig in sinnvoller Größe dargestellt werden.

### Java

Für die fertigen Pakete aus den [GitHub Releases](https://github.com/HamRadioOnline/kst4contest/releases/latest) ist keine separate Java-Installation erforderlich. Die benötigte Laufzeitumgebung wird zusammen mit KST4Contest ausgeliefert.

Eine Java-Entwicklungsumgebung wird nur benötigt, wenn KST4Contest selbst aus dem Quellcode gebaut werden soll. Bei den AUR-Paketen `kst4contest` und `kst4contest-git` werden Java 21 und Maven als Build-Abhängigkeiten durch den Paketmanager berücksichtigt.

---

## Stable, Beta oder Nightly?

KST4Contest wird in drei Entwicklungsständen bereitgestellt:

| Kanal | Geeignet für | Einordnung |
|---|---|---|
| **Stable** | Normaler Contestbetrieb | Veröffentlichte und für den regulären Einsatz vorgesehene Version |
| **Beta** | Gezielte Tests vor einem Stable-Release | Vorabversion mit weitgehend festgelegtem Funktionsumfang |
| **Nightly** | Frühe Tests neuer Funktionen | Aktueller Entwicklungsstand aus dem `main`-Branch |

Für den normalen Einsatz wird die **Stable-Version** empfohlen.

Beta- und Nightly-Versionen können Funktionen enthalten, die im Stable-Release noch nicht verfügbar sind. Sie können aber ebenso unfertige Bedienabläufe, geänderte Einstellungen oder neue Fehler enthalten. Das ist kein ungewöhnlicher Defekt im Veröffentlichungsverfahren, sondern der Zweck eines Entwicklungskanals.

Wenn in diesem Manual eine Funktion ausdrücklich mit **Nightly** gekennzeichnet ist, gehört sie noch nicht zwingend zum aktuellen Stable-Release.

---

## Download

Die aktuelle Stable-Version ist hier verfügbar:

- [Aktuelles KST4Contest-Release](https://github.com/HamRadioOnline/kst4contest/releases/latest)
- [Alle veröffentlichten Versionen](https://github.com/HamRadioOnline/kst4contest/releases)

Die Release-Seite enthält die Programmpakete sowie die deutschen und englischen PDF-Handbücher.

### Welches Paket wird benötigt?

| Betriebssystem | Paket | Typischer Dateiname |
|---|---|---|
| Windows x64 | MSI-Installer | `KST4Contest-v<Version>-windows-x64.msi` |
| Windows x64 | ZIP-Paket (portabel) | `praktiKST-v<Version>-windows-x64.zip` |
| Linux x86_64 | AppImage | `KST4Contest-v<Version>-linux-x86_64.AppImage` |
| Debian/Ubuntu amd64 | DEB-Paket | `KST4Contest-v<Version>-debian-amd64.deb` |
| Fedora/RPM x86_64 | RPM-Paket | `KST4Contest-v<Version>-fedora-x86_64.rpm` |
| Arch Linux x86_64 | Arch-Paket | `KST4Contest-v<Version>-archlinux-x86_64.pkg.tar.zst` |
| Linux mit Flatpak | Flatpak-Referenz | `de.x08.KST4Contest.flatpakref` |
| macOS Apple Silicon | DMG für ARM64 | `KST4Contest-v<Version>-macos-arm64.dmg` |
| macOS Intel | DMG für x86_64 | `KST4Contest-v<Version>-macos-x86_64.dmg` |

Lade Programmpakete nur aus den offiziellen GitHub Releases, dem KST4Contest-Flatpak-Repository oder den verlinkten AUR-Paketen herunter. Dateien aus anderen Quellen können anders gebaut, veraltet oder verändert worden sein.

---

## Installation unter Windows

KST4Contest wird unter Windows in zwei Formen bereitgestellt: als MSI-Installer und als portables ZIP-Paket. Beide enthalten dasselbe Programm mit derselben Laufzeitumgebung; sie unterscheiden sich nur darin, wie das Programm auf den Rechner kommt. Der MSI-Installer wird nur für Stable-Releases gebaut: Ein Beta-Installer trüge dieselbe Versionsnummer wie das folgende Stable-Release, und Windows Installer verweigert die Installation einer gleichen Version über eine vorhandene. Beta- und Nightly-Versionen gibt es für Windows deshalb nur als ZIP-Paket.

| Form | Sinnvoll, wenn … |
|---|---|
| **MSI-Installer** | KST4Contest wie ein gewöhnliches Windows-Programm mit Startmenü-Eintrag installiert und aktualisiert werden soll |
| **ZIP-Paket** | KST4Contest ohne Installation aus einem beliebigen Ordner gestartet werden soll, etwa von einem USB-Stick |

### MSI-Installer

1. Lade `KST4Contest-v<Version>-windows-x64.msi` aus dem aktuellen Release herunter.
2. Starte die heruntergeladene Datei.
3. Behalte den vorgeschlagenen Installationsordner oder wähle einen anderen und schließe den Installer ab.
4. Starte KST4Contest über den Startmenü-Eintrag in der Gruppe **KST4Contest** oder über die Desktop-Verknüpfung.

Der Installer richtet KST4Contest nur für das aktuelle Windows-Benutzerkonto ein. Administratorrechte sind nicht erforderlich, und die Benutzerkontensteuerung fragt nicht nach. Eine neuere Version wird einfach über die vorhandene installiert: Der Installer ersetzt die bisherige Installation, eine vorherige Deinstallation ist nicht nötig. Entfernt wird KST4Contest wie jedes andere Programm über die Windows-Einstellungen unter **Apps → Installierte Apps**.

Die offiziellen Installer aus der CI sind Authenticode-signiert; die Signatur lässt sich in den Dateieigenschaften unter **Digitale Signaturen** prüfen. Selbst gebaute oder von Dritten stammende Pakete sind es nicht. Zeigt Windows beim Start eine Warnung, gelten die Hinweise unter [Windows meldet eine unbekannte Anwendung](#windows-meldet-eine-unbekannte-anwendung).

### ZIP-Paket

1. Lade `praktiKST-v<Version>-windows-x64.zip` aus dem aktuellen Release herunter.
2. Entpacke die ZIP-Datei vollständig in einen eigenen Ordner.
3. Öffne den entpackten Ordner.
4. Starte `praktiKST.exe`.

Starte das Programm nicht direkt aus der noch komprimierten ZIP-Datei. KST4Contest besteht aus mehreren Dateien und einer mitgelieferten Laufzeitumgebung. Windows kann diese Struktur nur zuverlässig verwenden, wenn das Archiv vorher vollständig entpackt wurde.

### Einstellungen und Daten

Die Programmeinstellungen und die Datenbank der gearbeiteten Stationen befinden sich bei beiden Formen nicht im Programmordner, sondern im Benutzerverzeichnis:

```text
%USERPROFILE%\.praktiKST\
```

Dadurch können neue Programmversionen installiert oder in einen anderen Ordner entpackt werden, ohne dass die vorhandenen Einstellungen verloren gehen. Eine installierte und eine portable Kopie auf demselben Rechner verwenden dieselben Einstellungen und dieselbe Datenbank.

---

## Installation unter Linux

Unter Linux stehen mehrere Paketformate zur Verfügung. Welches davon sinnvoll ist, hängt weniger von KST4Contest als von der verwendeten Distribution und der gewünschten Update-Methode ab.

| Installationsart | Sinnvoll, wenn … |
|---|---|
| **Flatpak** | Updates zentral verwaltet werden sollen und Flatpak bereits verwendet wird |
| **AppImage** | KST4Contest ohne Installation als einzelne portable Datei gestartet werden soll |
| **DEB/RPM** | die Paketverwaltung der Distribution verwendet werden soll |
| **Arch-Paket/AUR** | Arch Linux, Manjaro oder EndeavourOS eingesetzt wird |

### Flatpak

Flatpak ist für die meisten Linux-Anwender der einfachste Weg, KST4Contest installiert und aktualisierbar zu halten. Das KST4Contest-Repository ist GPG-signiert und enthält die Kanäle Stable, Beta und Nightly.

#### Stable über die Release-Datei installieren

Lade `de.x08.KST4Contest.flatpakref` aus dem aktuellen Release herunter und öffne die Datei mit der Softwareverwaltung der verwendeten Desktop-Umgebung.

Alternativ kann sie im Terminal installiert werden:

```bash
flatpak install ./de.x08.KST4Contest.flatpakref
```

#### KST4Contest-Repository hinzufügen

Das Repository muss nur einmal hinzugefügt werden:

```bash
flatpak remote-add --if-not-exists kst4contest \
https://hamradioonline.github.io/kst4contest/kst4contest.flatpakrepo
```

Anschließend kann die Stable-Version installiert werden:

```bash
flatpak install kst4contest de.x08.KST4Contest//stable
```

#### Beta installieren

```bash
flatpak install kst4contest de.x08.KST4Contest//beta
```

#### Nightly installieren

```bash
flatpak install kst4contest de.x08.KST4Contest//nightly
```

KST4Contest verwendet für alle drei Kanäle dieselbe App-ID. Eine parallele Installation mehrerer KST4Contest-Kanäle ist deshalb nicht vorgesehen.

Zum Wechsel von Stable auf Nightly beispielsweise:

```bash
flatpak uninstall de.x08.KST4Contest//stable
flatpak install kst4contest de.x08.KST4Contest//nightly
```

Die persönlichen Einstellungen im Verzeichnis `~/.praktiKST` werden dabei nicht automatisch gelöscht.

Installierte Flatpak-Anwendungen können mit folgendem Befehl aktualisiert werden:

```bash
flatpak update de.x08.KST4Contest
```

Je nach Desktop-Umgebung kann die grafische Softwareverwaltung verfügbare Flatpak-Updates ebenfalls anzeigen oder automatisch installieren. Der Befehl `flatpak update` selbst führt das Update aus; er verspricht nicht, irgendwann von allein vorbeizukommen.

### AppImage

Das AppImage benötigt keine klassische Installation.

1. Lade `KST4Contest-v<Version>-linux-x86_64.AppImage` herunter.
2. Öffne ein Terminal im Download-Verzeichnis.
3. Mache die Datei ausführbar:

```bash
chmod +x KST4Contest-v<Version>-linux-x86_64.AppImage
```

4. Starte KST4Contest:

```bash
./KST4Contest-v<Version>-linux-x86_64.AppImage
```

Das AppImage kann anschließend an einen anderen Ort verschoben werden, beispielsweise nach `~/Applications`.

### Debian und Ubuntu

Installiere das DEB-Paket mit:

```bash
sudo apt install ./KST4Contest-v<Version>-debian-amd64.deb
```

Alternativ kann die Datei in einer grafischen Paketverwaltung geöffnet werden.

Beta-Pakete tragen hinter der Version eine Vorab-Release-Nummer (`1.50.0-0.beta.001`), die unter der des stabilen Pakets (`1.50.0-1`) liegt; das stabile Paket installiert sich daher als Aktualisierung über eine Beta.

### Fedora und kompatible RPM-Systeme

Installiere das RPM-Paket mit:

```bash
sudo dnf install ./KST4Contest-v<Version>-fedora-x86_64.rpm
```

Beta-Pakete tragen hinter der Version eine Vorab-Release-Nummer (`1.50.0-0.beta.001`), die unter der des stabilen Pakets (`1.50.0-1`) liegt; das stabile Paket installiert sich daher als Aktualisierung über eine Beta.

### Arch Linux: fertiges Release-Paket

Das aus dem GitHub Release heruntergeladene Arch-Paket kann direkt installiert werden:

```bash
sudo pacman -U KST4Contest-v<Version>-archlinux-x86_64.pkg.tar.zst
```

### Arch Linux: Installation über den AUR

Im AUR stehen drei Varianten bereit:

| Paket | Inhalt |
|---|---|
| [`kst4contest-bin`](https://aur.archlinux.org/packages/kst4contest-bin) | Vorgefertigtes Paket des aktuellen Stable-Releases |
| [`kst4contest`](https://aur.archlinux.org/packages/kst4contest) | Stable-Release, das lokal aus dem Quellcode gebaut wird |
| [`kst4contest-git`](https://aur.archlinux.org/packages/kst4contest-git) | Aktueller Entwicklungsstand aus dem `main`-Branch |

Für die meisten Anwender ist `kst4contest-bin` die naheliegende Variante:

```bash
yay -S kst4contest-bin
```

Stable aus dem Quellcode bauen:

```bash
yay -S kst4contest
```

Aktuellen Entwicklungsstand bauen:

```bash
yay -S kst4contest-git
```

Die drei Pakete stellen dieselbe Anwendung bereit und sind deshalb als gegenseitige Konflikte definiert. Installiere nur eine Variante gleichzeitig.

AUR-Updates werden berücksichtigt, wenn der verwendete AUR-Helper nach Paketaktualisierungen sucht, beispielsweise mit:

```bash
yay -Syu
```

Sie erfolgen nicht allein deshalb automatisch, weil das Paket aus dem AUR stammt.

---

## Installation unter macOS

> **Best-Effort-Support:** Die macOS-Pakete werden zusammen mit den übrigen Releases gebaut, aber nicht in demselben Umfang getestet wie die Windows- und Linux-Versionen. Rückmeldungen sind willkommen; eine vollständig geprüfte Unterstützung aller macOS-Versionen und Hardwarevarianten kann derzeit jedoch nicht zugesagt werden.

Für Apple-Silicon-Macs wird das Paket mit `arm64` benötigt. Für Intel-Macs ist das Paket mit `x86_64` vorgesehen.

1. Lade die passende DMG-Datei herunter.
2. Öffne die DMG-Datei.
3. Ziehe `KST4Contest.app` in den Ordner **Programme**.
4. Starte KST4Contest aus dem Programme-Ordner oder über das Launchpad.

Ab Version 1.42 sind die macOS-Pakete mit einer Apple Developer ID signiert und von Apple notarisiert. Der erste Start funktioniert damit per Doppelklick, ohne Umweg über das Kontextmenü und ohne Sicherheitsabfrage. Das Notarisierungsticket liegt in der DMG-Datei selbst, sodass die Prüfung auch ohne Internetverbindung gelingt.

Wer nachsehen möchte, ob ein heruntergeladenes Paket wirklich signiert ist, kann das im Terminal prüfen:

```bash
spctl --assess --type open --context context:primary-signature -v KST4Contest-v<Version>-macos-arm64.dmg
```

Erwartet wird `accepted` zusammen mit `source=Notarized Developer ID`.

### Versionen bis einschließlich 1.41.1

Ältere Pakete sind nicht notarisiert. macOS blockiert den ersten Start deshalb.

Falls die Anwendung aus dem offiziellen GitHub Release stammt:

1. Öffne den Programme-Ordner im Finder.
2. Klicke mit der rechten Maustaste oder mit gedrückter Ctrl-Taste auf `KST4Contest.app`.
3. Wähle **Öffnen**.
4. Bestätige den Start im angezeigten Dialog.

Alternativ kann macOS unter **Systemeinstellungen → Datenschutz & Sicherheit** die Schaltfläche **Trotzdem öffnen** anbieten.

---

## Wo werden die Einstellungen gespeichert?

KST4Contest speichert seine Einstellungen und weitere lokale Arbeitsdateien im Benutzerverzeichnis. Der Programmordner und das Datenverzeichnis sind voneinander getrennt.

| Betriebssystem | Datenverzeichnis | Einstellungsdatei |
|---|---|---|
| Windows | `%USERPROFILE%\.praktiKST\` | `%USERPROFILE%\.praktiKST\preferences.xml` |
| Linux | `~/.praktiKST/` | `~/.praktiKST/preferences.xml` |
| macOS | `~/.praktiKST/` | `~/.praktiKST/preferences.xml` |

Beachte die Schreibweise `.praktiKST` mit großem `KST`. Unter Linux und macOS wird zwischen Groß- und Kleinschreibung unterschieden. `.praktikst` wäre dort schlicht ein anderes Verzeichnis.

![Einrichtungsassistent beim ersten Start: Standort, Bänder und Chat-Kategorien](setup_wizard_site.png)

![Einrichtungsassistent: Zusammenfassung und direkter Start mit „Save and connect“](setup_wizard_summary.png)

Ein Programmupdate entfernt dieses Verzeichnis nicht. Trotzdem ist es sinnvoll, vor größeren Versionswechseln oder umfangreichen Änderungen an der Konfiguration eine Sicherung davon anzulegen.

---

## Updates

KST4Contest prüft beim Start, ob ein neueres Stable-Release verfügbar ist, höchstens einmal in 24 Stunden. Die Prüfung blockiert den Programmstart nie; ist das Netz nicht erreichbar, bleibt sie stumm. Wer sie nicht möchte, schaltet **Beim Start nach Updates suchen** im Reiter **Notification** aus (siehe [Konfiguration](de-Konfiguration)). Unabhängig davon sucht **Info → Nach Updates suchen...** sofort und zeigt immer ein Ergebnis an: aktuell, Update verfügbar oder Prüfung fehlgeschlagen.

Ist eine neuere Version da, erscheint in der Statusleiste der Hinweis „KST4Contest 1.x.y verfügbar“. Ein Klick öffnet das Update-Fenster mit

- der installierten Version,
- der aktuellen Stable-Version,
- einer kurzen Übersicht wesentlicher Änderungen,
- dem Änderungsprotokoll,
- bekannten Problemen,
- dem Paket, das zur eigenen Installationsart passt, mit seiner Größe, und den Knöpfen **Herunterladen**, **Jetzt beenden und aktualisieren**, **Später** und **Für diese Sitzung ausblenden**.

<!-- update_window.png zeigt noch das Fenster vor der Update-Funktion und ist voraussichtlich veraltet. -->
![Update-Hinweis von KST4Contest](update_window.png)

Nichts davon geschieht ohne Zustimmung: Heruntergeladen wird erst nach einem Klick auf **Herunterladen**, beendet wird KST4Contest erst nach **Jetzt beenden und aktualisieren**. Das Update-Fenster ist kein „Immer im Vordergrund“-Fenster und öffnet sich nicht von selbst.

**Contest-Regel.** Solange KST4Contest eine Verbindung zu ON4KST aufbaut, hält oder wiederherstellt, ist der Hinweis in der Statusleiste unsichtbar, und **Herunterladen** sowie **Jetzt beenden und aktualisieren** sind gesperrt. Ein bereits laufender Download wird dabei nicht abgebrochen. Erst nach dem Trennen der Verbindung geht es weiter.

**Sicherheit.** Das Programm lädt nur von `github.com` (und dem dazugehörigen Auslieferungsserver `release-assets.githubusercontent.com`). Die Prüfsumme kommt aus der signierten Datei `SHA256SUMS.txt` des Releases; passt sie nicht oder fehlt die Signatur, wird nichts gestartet. Unter Windows muss das Paket außerdem eine gültige Authenticode-Signatur des erwarteten Herausgebers tragen. Schlägt eine Prüfung fehl, wird nichts gestartet, das Fenster nennt den Grund, und es bleibt der manuelle Weg über die Release-Seite. KST4Contest ruft nie `sudo` oder `pkexec` auf.

Heruntergeladene Pakete liegen unter `~/.praktiKST/updates/` (unter Windows `%USERPROFILE%\.praktiKST\updates\`); ältere Pakete und unvollständige Downloads räumt KST4Contest selbst weg.

Was beim Klick auf **Jetzt beenden und aktualisieren** geschieht, hängt von der Installationsart ab:

| Installationsart | Was KST4Contest tut |
|---|---|
| Windows, MSI-Installer | Beendet sich, wartet auf das Prozessende, prüft Prüfsumme und Signatur noch einmal und startet dann den MSI-Installer |
| Windows, ZIP-Paket | Bleibt portabel und verändert den eigenen Ordner nie. Lädt das MSI, prüft es, öffnet den Ordner `updates` und erklärt den Wechsel (siehe unten); beendet sich nicht |
| Linux, AppImage | Ersetzt die AppImage-Datei unter demselben Namen und beendet sich; die bisherige Datei bleibt als `<Name>.old` daneben liegen |
| macOS, DMG | Öffnet die heruntergeladene DMG-Datei und beendet sich; die App wird wie bei der Erstinstallation selbst in den Programme-Ordner gezogen |
| Flatpak, Debian/Ubuntu, Fedora, Arch, AUR | Nur ein Hinweis auf die Paketverwaltung beziehungsweise die Release-Seite, kein Download |
| Unbekannte Installationsart (etwa selbst gebaut oder entpacktes AppImage) | Nur die Release-Seite |

### Windows aktualisieren

**MSI-Installer**

Im Update-Fenster auf **Herunterladen** und danach auf **Jetzt beenden und aktualisieren** klicken. KST4Contest beendet sich und der Windows Installer ersetzt die vorhandene Installation; Startmenü-Eintrag und Desktop-Verknüpfung bleiben erhalten. Starte danach die neue Version und prüfe, ob die bisherigen Einstellungen geladen wurden. Das Protokoll der Installation liegt unter `%USERPROFILE%\.praktiKST\updates\`.

Von Hand geht es wie bisher: KST4Contest beenden, die neue MSI-Datei herunterladen und starten.

**ZIP-Paket und Wechsel zum MSI**

Das ZIP-Paket bleibt portabel; KST4Contest ersetzt dort nichts im eigenen Ordner. Das Update-Fenster lädt stattdessen das MSI des neuen Releases und prüft es. Nach **Jetzt beenden und aktualisieren** öffnet sich der Ordner `%USERPROFILE%\.praktiKST\updates\`, und KST4Contest läuft weiter.

1. Beende KST4Contest.
2. Führe den MSI-Installer aus dem geöffneten Ordner aus.
3. Starte KST4Contest künftig über den neuen Eintrag im Startmenü.
4. Der alte ZIP-Ordner bleibt liegen und kann gelöscht werden, sobald die neue Version funktioniert.

Wer beim ZIP-Paket bleiben will, lädt wie bisher das neue Windows-ZIP herunter, entpackt es in einen neuen oder leeren Ordner und entfernt den alten Programmordner erst, nachdem die neue Version funktioniert.

Die Einstellungen bleiben in allen Fällen erhalten, weil sie unter `%USERPROFILE%\.praktiKST` und nicht im Programmordner gespeichert werden. Eine installierte und eine portable Kopie teilen sich dieselben Einstellungen.

Kann Windows die Signatur des Installers nicht bestätigen, startet KST4Contest ihn nicht selbst. Das Fenster nennt dann den Grund; installiere das MSI in diesem Fall von Hand.

### AppImage aktualisieren

Im Update-Fenster auf **Herunterladen** und danach auf **Jetzt beenden und aktualisieren** klicken. KST4Contest legt die neue Datei unter dem Namen des laufenden AppImage ab und beendet sich. Die bisherige Datei bleibt daneben als `<Name>.old` liegen, genau eine Generation; Desktop-Einträge und Verknüpfungen zeigen damit auf die neue Version. Schlägt etwas fehl, bleibt der alte Stand erhalten.

Ist der Ordner des AppImage nicht beschreibbar, bleibt die neue Datei in `~/.praktiKST/updates/`; das Fenster öffnet den Ordner und nennt den Dateinamen. Ein entpacktes oder anderweitig gestartetes AppImage, das KST4Contest nicht als Datei erkennt, gilt als unbekannte Installationsart: Dort gibt es nur den Hinweis auf die Release-Seite.

Von Hand geht es wie bisher:

1. Lade das neue AppImage herunter.
2. Mache es ausführbar.
3. Starte die neue Datei.
4. Entferne das bisherige AppImage erst, wenn die neue Version funktioniert.

### Debian und Ubuntu aktualisieren

```bash
sudo apt install ./KST4Contest-v<Version>-debian-amd64.deb
```

### Fedora aktualisieren

```bash
sudo dnf upgrade ./KST4Contest-v<Version>-fedora-x86_64.rpm
```

### Arch-Paket aktualisieren

```bash
sudo pacman -U KST4Contest-v<Version>-archlinux-x86_64.pkg.tar.zst
```

### AUR-Paket aktualisieren

Aktualisiere das installierte Paket über den verwendeten AUR-Helper, beispielsweise:

```bash
yay -Syu
```

### Flatpak aktualisieren

KST4Contest zeigt in der Statusleiste an, dass ein neueres Release existiert, und nennt im Update-Fenster den Befehl; es lädt und startet in Flatpak nichts selbst.

```bash
flatpak update de.x08.KST4Contest
```

### macOS aktualisieren

Im Update-Fenster auf **Herunterladen** und danach auf **Jetzt beenden und aktualisieren** klicken. KST4Contest wählt die DMG-Datei für die echte Architektur des Macs (auch unter Rosetta), öffnet sie und beendet sich. Ersetze danach selbst `KST4Contest.app` im Programme-Ordner.

Von Hand geht es wie bisher:

1. Lade die neue DMG-Datei für die vorhandene Architektur herunter.
2. Beende KST4Contest.
3. Öffne die DMG-Datei.
4. Ersetze `KST4Contest.app` im Programme-Ordner.
5. Starte die neue Version und prüfe die vorhandenen Einstellungen.

Die Konfiguration unter `~/.praktiKST` bleibt davon unberührt.

---

## Probleme beim ersten Start

### Windows meldet eine unbekannte Anwendung

Die offiziellen Windows-Pakete aus der CI sind Authenticode-signiert, sofern die Signierung dort eingerichtet ist; die Signatur lässt sich in den Dateieigenschaften prüfen. Trotzdem können Windows oder ein zusätzlich installiertes Sicherheitsprodukt vor einer unbekannten oder selten heruntergeladenen Anwendung warnen, etwa bei einem neuen Release.

Prüfe in diesem Fall zuerst:

- Stammt die Datei aus dem [offiziellen KST4Contest-Release](https://github.com/HamRadioOnline/kst4contest/releases/latest)?
- Passt der Dateiname zum veröffentlichten Release?
- Wurde die Datei vollständig heruntergeladen?
- Nennt das Sicherheitsprogramm einen konkreten Erkennungsnamen oder nur eine allgemeine Reputationswarnung?

Ein Warnhinweis ist allein weder ein sicherer Beweis für Schadsoftware noch automatisch ein Fehlalarm. Wenn die Herkunft der Datei unklar ist, sollte sie nicht gestartet oder aus der Quarantäne wiederhergestellt werden.

Einige Anwender haben insbesondere Quarantäne-Meldungen von Norton 360 gemeldet. Wenn sich eine Meldung reproduzieren lässt, erstelle bitte einen [GitHub-Issue](https://github.com/HamRadioOnline/kst4contest/issues) und nenne:

- die KST4Contest-Version,
- den vollständigen Dateinamen,
- das verwendete Sicherheitsprodukt und dessen Version,
- den angezeigten Erkennungsnamen,
- möglichst einen Screenshot der Meldung.

### Das AppImage startet nicht

Prüfe zuerst das Ausführungsrecht:

```bash
chmod +x KST4Contest-v<Version>-linux-x86_64.AppImage
```

Starte die Datei anschließend aus einem Terminal. Fehlermeldungen sind dort meist aussagekräftiger als ein Doppelklick, der lediglich nichts Sichtbares tut.

### macOS blockiert die Anwendung

Ab Version 1.42 sollte das nicht mehr vorkommen, da die Pakete signiert und notarisiert sind. Tritt die Blockade trotzdem auf, ist die DMG-Datei meist unvollständig heruntergeladen oder nachträglich verändert worden. Lade sie in dem Fall erneut aus dem offiziellen GitHub Release.

Bei älteren Versionen ist die Blockade zu erwarten. Verwende dort die unter [Installation unter macOS](#installation-unter-macos) beschriebene Funktion **Öffnen** im Kontextmenü.

### Das Problem bleibt bestehen

Prüfe zunächst, ob das Problem bereits unter [GitHub Issues](https://github.com/HamRadioOnline/kst4contest/issues) beschrieben wurde. Falls nicht, erstelle einen neuen Issue mit:

- Betriebssystem und Version,
- verwendeter KST4Contest-Version,
- Installationsart,
- genauer Fehlermeldung,
- den Schritten, mit denen sich das Problem reproduzieren lässt.

„Geht nicht“ beschreibt den Zustand meistens korrekt, hilft bei der Fehlersuche aber nur begrenzt.