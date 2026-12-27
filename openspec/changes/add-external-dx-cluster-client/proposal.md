# AP1 – External DXCluster Integration

## Anlass

G1YBB möchte aus KST4Contest heraus selbst DX-Spots, einschließlich Self-Spots, an einen regulären DXCluster übermitteln. Die bisherige lokale Spot-Erzeugung aus ON4KST soll nicht öffentlich weitergeleitet werden. Zusätzlich sollen die vom externen Cluster empfangenen Spots direkt an die bereits mit KST4Contest verbundenen Logger gelangen.

## Umfang

- Ein optionaler, bidirektionaler TCP/Telnet-Cluster-Client im Core; genau eine aktive externe Verbindung mit mehreren profilbezogenen, frei konfigurierbaren Zielen.
- Separate, optional gespeicherte Cluster-Zugangsdaten. Identische vom Operator eingegebene ON4KST- und Cluster-Passwörter sind zulässig; keine automatische Übernahme.
- Manuelles öffentliches Spotting und Self-Spotting über einen eigenen Dialog; reguläre Echtzeit-Spots an den lokalen Cluster-Server weitergeben.
- Ein begrenzter, lesender Telnet-Monitor mit originalen Serverhinweisen, TX/RX, Zeitstempeln und maskierten Zugangsdaten.
- Reconnect ausschließlich bei laufender, erfolgreich angemeldeter ON4KST-Sitzung; keine Störung des Chats oder vorhandener lokaler Integrationen.
- Kuratierte, bearbeitbare Zielserver; Erreichbarkeit vor Auslieferung prüfen. Authentifizierung und Spot-Berechtigung dürfen nicht aus Erreichbarkeit abgeleitet werden.

## Nicht im Umfang

Automatische öffentliche Spots, parallele externe Verbindungen, Node-Peering, HRO-Konten, HRO-DXSpider, beliebige Telnet-Kommandos, Sammlung von Client-Telemetrie und der geplante Headless-Collector sind getrennte Arbeitspakete. Der Collector wird später aus dem Core als zentrale lesende Event-Quelle entwickelt, nicht aus an HRO weitergeleiteten Desktop-Events.

Ausgangsstand: `f6c651ace8099a4703b6f3c9932a221c3821d882` (`main`, #187). Freigabe am 27.12.2026.
