# Design

## Datenfluss und Grenzen

Der externe Client besitzt die Verbindung, Anmeldung, Reconnect-Logik, das Lesen und die Übermittlung explizit ausgelöster DX-Befehle. Er kennt keine UI und keine ON4KST-Richtungsbedingungen. Der ChatController verwaltet seine Laufzeit anhand von `On4KstConnectionState.ONLINE`; ein Fehler des Cluster-Clients beeinflusst den Chat nicht. `app-desktop` stellt Einstellungen, Spot-Dialog, Status und Monitor bereit.

Externe, technisch valide Echtzeit-Zeilen (`DX de ...`) werden ohne fachliche Filter oder Rekonstruktion an den lokalen Server weitergegeben. Spotter, DX-Rufzeichen, Frequenz, Kommentar, UTC-Zeit und gegebenenfalls zusätzliche Nutzdaten bleiben erhalten. Nur die Framing-/Telnet-Steuerzeichen werden für den lokalen Logger-Transport normalisiert. Der vorhandene 75-Zeichen-Formatter bleibt ausschließlich für lokal generierte Spots. Es gibt keinen Rückkanal von lokalen oder empfangenen Spots in das öffentliche Netz. Eine zur eigenen Sendung zurückgelieferte Spot-Zeile geht über denselben Empfangspfad zum Logger, nicht zusätzlich als künstlich erzeugter Spot.

## Desktop-Oberfläche

Der kompakte DXC-Statuschip steht bei aktivierter externer Verbindung neben den bestehenden Statuschips. Er zeigt den Verbindungszustand farblich und öffnet per Klick den breiten, skalierbaren Telnet-Monitor mit ungebrochenen, horizontal scrollbar dargestellten Zeilen. Die Anzeige verwendet kompakte UTC-Zeitstempel; der kopierte Verlauf behält die vollständigen Zeitstempel und die bereits im Core redigierten Daten.

Normale Spots und Self-Spots werden über den Monitor aufgerufen; für die ausgewählte Gegenstation führt `DXC spot` im Bereich `Look up and show` zum selben Editor. Rufzeichen, Frequenz in MHz und Kommentar bleiben editierbar. Der Self-Spot bietet die eigenen expliziten QRGs an, bei zwei verschiedenen SO2R-QRGs ohne Vorauswahl. Gegenstations-Spots bevorzugen die aktuelle explizite QRG und bieten die zuletzt bekannte QRG je Band in Aktualitätsreihenfolge an. Es wird keine QRG anhand von Bandangaben erraten. Die Aktionen zum Spotten sind nur bei möglicher Übermittlung aktiv; der Core prüft die Sendeberechtigung erneut bei der ausdrücklichen Übermittlung.

## Verbindung und Fehlerfälle

Die Verbindung startet nur, wenn die Funktion aktiviert, ein gültiges Profil ausgewählt und ON4KST ONLINE ist. ON4KST-Verlust, explizite Abmeldung, Profilwechsel oder Shutdown stoppen sie einschließlich Socket, Retry und ausstehender Aktionen. Bei Änderung der aktiven Einstellungen wird neu verbunden. Netzwerkfehler lösen bei aktiviertem Reconnect einen begrenzten, verzögerten Retry aus. Ein explizit verweigertes Login oder fehlendes Passwort verlangt eine Benutzeraktion; keine Anmelde-Schleife. TCP-Erreichbarkeit, Login und Erlaubnis zum Posten sind unabhängige Zustände. Unbekannte Servertexte bleiben sichtbar. Ein Post wird nicht automatisch wiederholt; ohne eindeutiges Echo bleibt er unbestätigt. Es gibt kein Queueing von Spots während eines Ausfalls.

Anmelde- und Spot-Berechtigung sind unabhängig. Bei unbekannter Berechtigung bleibt die explizite Spot-Übermittlung möglich; ein passendes Echo bestätigt die Übermittlung auf der aktuellen Verbindung. Eine ausdrücklich erkannte Einschränkung führt zu `RECEIVE_ONLY`. Ein erneuter Verbindungsaufbau setzt die Berechtigung wieder auf unbekannt. DX-Spot-Zeilen und erkennbare Chat-/Announcement-Daten werden vor der Auswertung von Serverantworten abgegrenzt. Passwörter werden nur auf eine passende Aufforderung während des Logins nach Übermittlung des Login-Rufzeichens gesendet, niemals als Reaktion auf laufenden Cluster-Verkehr.

## Datenhaltung und Personalisierung

Profile gehören zum KST4Contest-Operator-Profil und werden über die bestehenden atomaren Settings-Schreibpfade persistiert. Alte Dateien bleiben gültig; externe Integration ist standardmäßig aus. Name, Host, Port, Login, aktive Profil-ID, Weiterleitung und Reconnect sind unabhängig vom lokalen Cluster. Ein gespeichertes Cluster-Passwort liegt wie bisher im Klartext in `preferences.xml`, nur nach bewusst aktivierter Speicherung; eine nicht gespeicherte Eingabe gilt für die laufende Anwendung. Gleichheit mit anderen Passwörtern wird nicht geprüft. Telnet selbst ist unverschlüsselt, daher entsprechender Hinweis. Keine Secrets im Monitor, Status, kopierbaren Verlauf oder Log. Der Verlauf ist begrenzt und nur im Speicher; RX- und TX-Diagnosen bleiben von UI- und Logger-Threads entkoppelt.

## Zielserver

Die Datenbasis sind die von AD1C am 26.12.2026 auf Erreichbarkeit geprüften Nodes und die vom Operator bereitgestellte Minos-Liste. Kandidaten werden als editierbare Vorschläge ausgeliefert; der Nutzer entscheidet, wohin er sich verbindet. Kein automatischer Kontakt zu allen Hosts. `shandx.ath.cx:5000` (`EI7SDX`) wurde vom Operator als möglicherweise direkt beschreibbar genannt; nicht bestätigt. Nur nach dokumentierter Erreichbarkeit als getestete Option ausweisen. Die TCP-Prüfung beim Operator am 27.12.2026 bestätigte die Erreichbarkeit aller 13 Ziele einschließlich EI7SDX. Anmeldung und Spot-Berechtigung wurden dabei nicht geprüft. Keine Test-Spots ins öffentliche Netz.

## Spätere Architektur

Der Core bleibt UI-unabhängig, damit Transport-/Spot-Datentypen später in HRO-poLogger wiederverwendbar werden. HRO verwendet für die zentrale ON4KST-Auswertung einen lesenden Headless-Collector mit strukturierten Events. Kein Desktop-Upload als Zwischenlösung. Personalisierte Spots bleiben vom internationalen Peering getrennt; der Logger filtert gearbeitete Rufzeichen selbst. HRO-Kontopasswörter und HRO-DXCluster-Dienstpasswörter werden erst in der zentralen Nutzerverwaltung getrennt verwaltet.
