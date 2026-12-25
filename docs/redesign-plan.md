# Redesign der Fahrzeugoberfläche: Plan (Phase 0)

Stand: 24.12.2026 · Ausgangsversion 0.3.35 (95) · Zielgerät: Leapmotor C10, 1920x882
Mockups (privat): https://claude.ai/artifact/CejSknw2xSXJihhh9d72qS

Pfade ohne Angabe liegen in `app/src/main/java/com/headqlink/link/`.

## 1. Entscheidungen

| Thema | Entscheidung | Grund |
|---|---|---|
| Karte | Google Maps aus Android Auto (AA) als feste Hauptfläche | Eigene Google-Karte im Fahrzeugsystem ist laut Google-Bedingungen nicht erlaubt (Abschnitt 3) |
| Navigation | Sechs Symbole in einer Reihe unten in der linken Spalte statt Leiste über die ganze Breite | AA nutzt immer die volle Höhe: `CarUi.Listener.onAaRegion(x, w)` kennt nur x und Breite. Eine Leiste darunter bräuchte Änderungen am Videocode |
| Breite | Spalte 520 px, AA fest 1400 px (73 %) | Jede Änderung der AA-Breite startet AA sichtbar neu (Kommentar in `CarUi.applyLayout`) |
| Panels | Liegen rechts über der Karte (880x834), AA läuft weiter, die Abbiegehinweise links bleiben frei | `onFloatRects` und `GlFrameRelay.drawFloat` zeichnen heute schon Karten über AA |
| Eckenradius der Panels | 24 px | `GlFrameRelay.FLOAT_RADIUS` ist fest 24 |
| Vollbild (Fahranalyse, Web, TV, Spiele) | Eigener Bildschirm über der Kartenfläche, nur im Stand | Bestehender Weg über `CarScreen` |
| Alte Oberfläche | Bleibt per Einstellung wählbar | Rückweg im Auto ohne neue APK |

### Gestaltung

**Entschieden (24.12.2026):** Alle vier Richtungen werden eingebaut und sind umschaltbar (Auto: Einstellungen > Seitenleiste; Handy: Einstellungen für den Bildschirm im Auto). Die klassische Oberfläche bleibt wählbar und ist die Voreinstellung. Namen in der App: Reduziert (A), Kontrast (B), Text (C), Flächen (D). Nach dem Test im Auto bleiben ein bis zwei Favoriten; nur für sie werden Route, Telefon, Assistent und Fahranalyse ausgebaut. Entfernt wird ein Stil erst nach Dominiks Bestätigung.

**Stand Phase 1:** Fahrspalte (520 px) mit Tempo, Limit, Akku, nächstem Ladestopp und sechs Zielen; Panels über Android Auto (880 px, Bereich Fahrzeug 1352 px, bis er eigene schmale Ansichten hat); Apps-Übersicht; Sperre für Web, TV, Videos, Fotos, Spiele, Karaoke und Einstellungen während der Fahrt (unbekannt gilt als Fahrt). Umsetzung: `Look`, `CarColumn`, `DriveInfo`, `DriveState`, `AppsSheet`, `PhoneSheet`. Der folgende Stand beschreibt A.

**Stand Phase 2:** Panel „Route“ (`RouteSheet`, Texte in `RouteInfo`): ohne Ziel Sprache, Zuhause, Arbeit, gespeicherte und letzte Ziele; mit Ziel Ankunft, Akku am Ziel, Strecke, bis drei Ladestopps, Warnung unter 10 % und Übergabe an Google Maps. Gesprochene Namen gespeicherter Ziele starten sofort (`RouteInfo.spoken`). Karte, Höhenprofil, Filter und Reisen bleiben im Reiter Route, aus dem Panel über „Details und Filter“ im Stand. In den neuen Stilen gibt es während der Fahrt keine Tastatur und höchstens drei Treffer, auch im Reiter Route. Live-Verkehr: Abschnitt 3.

**Stand Phase 3:** «Telefon im Auto» (Handy: Einstellungen, Abschnitt Fahrt; ab Werk aus). `CallFeed` liest Anruf-Benachrichtigungen über den vorhandenen Zugriff (`MapsNavListener`), `CallView` zeigt sie als Karte oben rechts über Android Auto oder gross im Panel „Telefon“ (`PhoneSheet`): vier Favoriten, drei letzte Anrufe, Kontakt oder Nummer sagen (`PhoneBook`, höchstens vier Treffer). Gewählt wird erst mit einer Berührung, auch nach der Spracheingabe. Eine Suche mit Tastatur gibt es nicht. Reserve für Telefon-Apps ohne Anruf-Stil ist `TelecomManager`; Notrufe lässt Android Apps nicht wählen. Die klassische Oberfläche zeigt keine eigenen Anrufe. `PhoneAccess` fragt die Berechtigungen, wenn der Nutzer sie dort antippt. Namen und Nummern stehen nie im Protokoll.

**Stand Phase 4:** Panel „Assistent“ (`AssistantSheet`) in den vier neuen Stilen; die klassische Oberfläche behält den reinen Gesprächsbegleiter. `ClaudeCompanion` führt die Werkzeug-Schleife auf der vorhandenen Messages API mit dem eigenen Schlüssel, `AssistantTools` enthält die Werkzeuge: Fahrzeugstand, Route, Ziel setzen, Anruf vorbereiten, Fahrzeugbefehl vorbereiten (verriegeln, Klima an/aus, Entfrosten, Auto suchen nur im Stand). `AssistantGate` gibt Anrufe und Befehle erst nach Antippen oder einem gesprochenen «Ja» frei, einmalig und höchstens 45 Sekunden lang; diese Antwort prüft das Handy, nicht Claude. Entriegeln, Kofferraum, Fenster und Ladekabel sind gesperrt. Fahrzeugbefehle brauchen zusätzlich die vorhandene Einstellung für Befehle samt PIN im Leapmotor-Konto. Kontakte und Suchtreffer bleiben auf dem Handy; Ortsnamen und der auf etwa 1 km gerundete Standort gehen nur mit dem Schalter in der Einrichtung des Begleiters an Anthropic (ab Werk aus).

**Stand Phase 5:** Panel „Fahranalyse“ (`DriveSheet`) in den vier neuen Stilen; die klassische Oberfläche behält `EfficiencyScreen`, das in den neuen Stilen unter Auto › Effizienz („Alle Werte“) bleibt. Während der Fahrt ein kurzer Tipp, der mindestens 30 Sekunden stehen bleibt, und drei Zahlen (Verbrauch, zurückgewonnener Anteil, Fahrstil). Im Stand drei Seiten: Energieverteilung, Vergleich mit den früheren eigenen Fahrten (Schnitt nach Kilometern) und höchstens drei Tipps mit Ersparnis in kWh und Geld. `DriveReview` rechnet sie mit dem vorhandenen `EnergyModel`: 10 km/h langsamer auf Stücken ab 100 km/h, ein Drittel weniger Beschleunigungsenergie, Klima 2 Grad näher an der Aussentemperatur. Das sind Modellwerte und keine Messungen; sie tragen ein ≈. `TripLog` speichert neu je Fahrt Energieverteilung, Fahrstil und Aussentemperatur, nur auf dem Handy; ältere Fahrten haben diese Angaben nicht.

**Stand Phase 6, Schritt 1 (Handy-App):** Farben und Schrift wie im Auto, hell und dunkel nach der Systemeinstellung (`hql_colors.xml`, `hql_type.xml`). Vier Reiter: Auto (Startseite), Route, Fahrten, Mehr. „Mehr“ (`PhoneMore`) ersetzt das Zahnrad-Menü und nimmt Home Assistant und die Verbindung auf; die Verbindung ist auch oben auf „Auto“ mit einem Tipp erreichbar. Das Widget und der Monatsbericht bleiben dunkel. Es folgen Startseite, Fahrten und Route, Assistent.

**Stand Phase 6, Schritt 2 (Startseite):** „Auto“ (`PhoneCar`) zeigt Reichweite, Schloss, das Bild des C10, den Akku, vier Befehle, die Verbindung, die letzte Fahrt, Verbrauch und Zustand als Zeilen; unten das Feld „Mit dem Auto sprechen“ mit den bisherigen Sprachbefehlen. Laden, Verbrauch und Zustand sind Unterseiten mit Zurück. Kofferraum, Foto, eigenes Foto und 3D liegen unter „Zustand“.

Vorlage ist die Tesla-Beschreibung aus [awesome-design-md](https://github.com/VoltAgent/awesome-design-md/tree/main/design-md/tesla). Sie beschreibt die Website, nicht das Fahrzeug. Übernommen sind die Prinzipien; Grössen und Abstände sind für das Auto neu festgelegt. Keine Logos, Schriften, Symbole oder Bilder von Tesla.

- Das eigene C10 ist das einzige Bild in der Spalte. Quelle ist das vorhandene Modell `assets/c10.glb` (CC BY 4.0, Nachweis in `NOTICE`), als fertig gerendertes Bild in Wagenfarbe mit Studiolicht. Das vom Nutzer genannte [Sketchfab-Modell](https://sketchfab.com/3d-models/leapmotors-c10-6206d1ddcc1b4c1288ba75d521b29b83) ist dessen Original mit Texturen und Innenraum; der Download verlangt ein Sketchfab-Konto. Keine erfundene Umgebungserkennung.
- Keine Kacheln, Schatten, Verläufe, Pillen und farbigen Symbolkästen. Gliederung durch Abstand und Haarlinien.
- Zwei Schriftstärken (400, 500). Schrift Hanken Grotesk (SIL OFL) statt Roboto, als Datei in der App.
- Eine Akzentfarbe: `#2B63D9` am Tag; nachts `#3A6BE0` für Flächen und `#8FB3FF` für Symbole. Grün und Rot nur für Annehmen und Ablehnen, Bernstein nur für Warnungen.
- Tasten 8 px Radius, mindestens 80 px hoch. Kein Ripple; gedrückt wird die Fläche dunkler.
- Symbole: Phosphor Icons (MIT) als Vektorgrafiken.

| | Tag | Nacht |
|---|---|---|
| Spalte | `#FFFFFF` | `#131517` |
| Panel | `#FFFFFF` | `#282C31` |
| Taste | `#EFF1F3` | `#3A4047` |
| Text | `#16191D` | `#F2F3F5` |
| Nebentext | `#5A5F66` | `#B0B6BE` |
| Linie | `#E4E6E9` | `#40464E` |

## 2. Wo jede heutige Funktion hinkommt

| Heute | Neu | Während der Fahrt |
|---|---|---|
| Android Auto | Karte | ja |
| Auto › Route (Ziel, Ladeplan, Filter, Ladestationen in der Nähe, Stopp ändern/hinzufügen, Ad-hoc-Preise, Höhenprofil, Wetter, Laden live) | Ladestopp-Karte in der Spalte und Panel „Route“; Filter und Profil als Unterseiten | Übersicht und Sprache; Filter nur im Stand |
| Auto › Fahren (Manöver, Fahrspuren, Tempo, Limit, Steigung) | Tempo und Limit in der Spalte, Manöver in Google Maps; Detailansicht unter Apps › Instrumente | ja |
| Auto › Fahrten (Verlauf, Karte, Geist, Rekorde) | Apps › Fahrten, auch über Fahranalyse › Alle Fahrten | laufende Fahrt ja, Verlauf im Stand |
| Auto › Instrumente (Tacho, G-Kräfte, Sanftheit, Stoppuhr) | Apps › Instrumente | ja |
| Auto › Effizienz | Leistungsbalken in der Spalte und Auto › Fahranalyse | nur ein kurzer Tipp |
| Auto › Status (Reifen, Türen, 3D-Modell, km) | Auto | ja, 3D-Modell im Stand |
| Auto › Bedienung (Leapmotor Mate) und `CarCommand` | Auto, Tasten unten | ja, Entriegeln mit Bestätigung |
| Radio, Meine Musik, Mini-Radio | Medien | ja |
| Reiseführer | Apps | ja |
| Home Assistant, angeheftete Tasten | Apps, angeheftete Tasten zuoberst | ja, Schlösser mit Bestätigung |
| Begleiter (Claude) | Assistent | ja |
| Fotos, Videos, Web, TV, Karaoke, Spiele samt Konsolen und Aquarium | Apps | nein |
| Einstellungen im Auto | Apps | nein |
| Bildschirm teilen, Seiten tauschen | Entfallen als Tasten: Panels über der Karte ersetzen sie. In der alten Oberfläche weiter vorhanden | – |
| Seitenleiste: Farbe, Seite, Reihenfolge, automatisch ausblenden | Seite wählbar (links/rechts); Farbe folgt Tag/Nacht; Reihenfolge gilt für Apps | nein |
| Wetter, Handy-Akku in der Leiste | Panel „Auto“ | ja |
| Warnkarten (Ladeplan, Akku vorheizen, Laden fertig), Sprachansagen | Karte über der Karte, wie der Anruf | ja |
| Bild-Marker (VideoHud), Kabelhinweis, Nachladen der Verbindung | Unverändert | – |
| Handy-App, Widget, Monatsbericht, günstiges Laden | Unverändert, nicht Teil des Umbaus | – |

**Zu bestätigen:** Mit „Bildschirm teilen“ fallen Web, Video und TV neben der Karte in der neuen Oberfläche weg.

## 3. Karte: geprüfte Optionen

**A – Google Maps in Android Auto (gewählt).** Verkehr, Sprache, Offline-Karten und Konto sind schon da, ohne Zusatzkosten. Unsere App liest Restweg und Ankunft weiter über `MapsNavListener`.
Grenze: Aussehen und Bedienung der Karte bestimmt Google.

**B – Google Maps SDK in eigener Fläche (verworfen).**
- Die [Google-Bedingungen](https://cloud.google.com/maps-platform/terms) verbieten in 3.2.3(f) die Nutzung „in connection with any Customer Application or device embedded in a vehicle“. Es gibt Ausnahmen in den Service Specific Terms, aber keine gefundene, die diesen Fall klar abdeckt. Die [EWR-Fassung](https://cloud.google.com/terms/maps-platform/eea) weicht ab, nennt die Schweiz aber nicht als erfasst. Das ist keine Rechtsberatung.
- 3.2.3(e) verbietet die Nutzung zusammen mit einer Nicht-Google-Karte. Die App zeigt OSM-Karten.
- Ein SurfaceView bleibt bei ausgeschaltetem Handy schwarz (`PhoneOffRenderer`). Ob das SDK hier betroffen ist, sagen die gelesenen Google-Seiten nicht; es wurde nicht getestet.
- Dazu kämen API-Kosten und eine offene Lizenzfrage mit der AGPL-3.0.

### Live-Verkehr: geprüfte Quellen

| Quelle | Ergebnis |
|---|---|
| Google Maps über `MapsNavListener` | **Genutzt.** Ankunft mit Verkehr, sobald Google Maps führt. Bis dahin rechnet der Plan mit OSRM ohne Verkehr, und das Panel sagt es |
| TomTom Routing API | **Nicht eingebaut.** Die [Bedingungen](https://docs.tomtom.com/legal/terms-and-conditions) (Stand 1.12.2026) schliessen in 2.1 „Automotive Usage“ ohne separaten Vertrag aus. Die Definition nennt ausdrücklich Techniken, die das Handy auf den Bildschirm des Autos bringen. Die kostenlose Nutzung nach 2.2 gilt nur für interne Tests |
| HERE | Nicht zu Ende geprüft; Suchtreffer deuten auf eine Einschränkung für Anwendungen in Fahrzeugsystemen |
| Autobahn GmbH (`verkehr.autobahn.de`) | Antwortet ohne Schlüssel mit Verkehrsmeldungen der deutschen Autobahnen. Meldungen, keine Routenzeiten; Nutzungsbedingungen noch zu prüfen |
| ASTRA über opentransportdata.swiss | **Eingebaut** (`AstraTraffic`, `AstraSetup`). [Verkehrsmeldungen](https://opentransportdata.swiss/en/cookbook/road-traffic-cookbook/traffic-situations/) der Schweiz (Unfälle, Stau, Baustellen, DATEX II). Ohne Koordinaten, nur mit TMC-Ortscodes: das Handy lädt die [Ortstabelle](https://data.opentransportdata.swiss/en/dataset/rds-tmc) selbst, weil Rohdaten nicht weitergegeben werden dürfen. Eigener Schlüssel des Nutzers, verschlüsselt gespeichert. Die [Bedingungen](https://opentransportdata.swiss/en/tac-fedro/) begrenzen den Zugang auf sechs Monate; Verlängerung auf begründeten Antrag. Meldungen ändern die Ankunftszeit nicht |

## 4. Telefon: geprüfte Wege

| Weg | Was er bringt | Nachteil |
|---|---|---|
| **1. Benachrichtigungszugriff (empfohlen)** | Name des Anrufers sowie Annehmen, Ablehnen und Auflegen über die Tasten der Anruf-Benachrichtigung. Der Zugriff ist für Google Maps schon vorgesehen | Hängt von der Telefon-App ab; Stumm nur, wenn sie die Taste anbietet |
| 2. `TelecomManager` | `acceptRingingCall`/`endCall` mit `ANSWER_PHONE_CALLS`; Anrufen mit `CALL_PHONE` | Annehmen und Auflegen sind seit API 29 veraltet; als Reserve für Weg 1 |
| 3. Standard-Telefon-App | Volle Kontrolle samt Stumm | Qonecta+ müsste die Telefon-App des Handys ganz ersetzen |
| 4. Companion mit `MANAGE_ONGOING_CALLS` | `InCallService` ohne Standard-App | Berechtigung ist `signature|appop` und für Wearables beschrieben; mit einem Auto unbelegt |

Quellen: [InCallService](https://developer.android.com/reference/android/telecom/InCallService), [TelecomManager](https://developer.android.com/reference/android/telecom/TelecomManager), [Berechtigungen](https://developer.android.com/reference/android/Manifest.permission).

Neue Berechtigungen für Weg 1 mit Reserve 2: `ANSWER_PHONE_CALLS`, `CALL_PHONE`, `READ_CONTACTS` (Favoriten), `READ_CALL_LOG` (letzte Anrufe). Jede wird erst beim ersten Gebrauch erfragt; ohne sie fehlt nur der jeweilige Teil.

**Risiko:** Android Auto kann selbst eine Anrufkarte zeigen. Unsere darf nicht doppelt erscheinen. Das lässt sich nur am Gerät klären.

## 5. Regeln für die Umsetzung

- Fahrzustand: `CarSensors.movingWithin()` reicht allein nicht, denn ohne GPS darf die App nicht „steht“ annehmen. Neue reine Funktion mit Test: steht nur bei frischem Tempo unter 1 km/h, sonst „fährt“.
- Farben nur über `CarTheme`; Werte aus Abschnitt 1. Keine Verläufe (`CarStyle.accent` entfällt in der neuen Oberfläche).
- Texte in allen 9 von `TranslationsTest` geprüften Verzeichnissen.
- Andere Bildschirmgrössen (T03, 1024 px): bleiben bei der alten Oberfläche.
- Handynamen, Nummern, Orte und Gesprächstexte nie ins Log.

**Stand Phase 6, Schritt 3 (Fahrten und Route):** „Fahrten“ (`PhoneInsights`) hat die Reiter Fahrt, Vergleich und Monat. „Fahrt“ zeigt für die letzte Fahrt ab 2 km eine Schlagzeile, drei Zahlen, die Energieverteilung und den grössten Tipp (Rechnung aus `DriveReview`, wie im Auto). Alle Fahrten, Ladungen, geparktes Auto und Handy-Akku sind Unterseiten; der Monatsbericht folgt den Farben der App. „Route“ (`PhoneRoute`) hat zwei Seiten: planen und die fertige Route mit der Karte oben und einem Blatt darunter. Die Karten auf dem Handy folgen hell und dunkel (`RouteMap.Look`), die im Auto sind unverändert. Es folgt der Assistent.

**Stand Phase 6, Schritt 4 (Assistent auf dem Handy):** Das Feld unten auf „Auto“ öffnet mit hinterlegtem API-Schlüssel den Assistenten (`PhoneAssistant`, Unterseite von „Auto“): Frage als Überschrift, woher die Zahlen kommen, Antwort, eine Hauptaktion. Gespräch, Werkzeuge und Sperre sind dieselben wie im Auto (`ClaudeCompanion`, `AssistantTools`, `AssistantGate`); Anrufe und Befehle laufen nur nach Antippen oder „Ja“. Neu und nur auf dem Handy ist das Werkzeug `check_trip`: Es rechnet eine Route zur Probe, geöffnet wird sie erst auf Antippen. Der gefundene Ort geht nur mit Standort-Einwilligung an Claude. Während der Fahrt gibt es keine Tastatur; mit dem Auto verbunden gilt ein unbekannter Fahrzustand als „fährt“. Ohne Schlüssel bleibt der bisherige Sprachbefehl (`CarControlActivity`). Damit ist die Handy-App nach Entwurf E umgebaut.

## 6. Phasen

1. Designsystem, Spalte, Panels, Apps, Fahrzustand, Umschalter alt/neu
2. Route
3. Telefon
4. Assistent mit Aktionen (Tool-Use), Bestätigung vor Anruf und Fahrzeugbefehl
5. Fahranalyse

## 7. Ausgangsstand (24.12.2026)

`:qdcore:test :qdsim:test :app:testGithubDebugUnitTest :app:assembleGithubDebug`: BUILD SUCCESSFUL.

| Modul | Tests | Fehler | Übersprungen |
|---|---|---|---|
| qdcore | 169 | 0 | 0 |
| qdsim | 9 | 0 | 0 |
| app | 4233 | 0 | 18 |

## 8. Nur im Auto oder am Handy prüfbar

- Bleibt AA bei 1400 px Breite in der normalen Kartenansicht (Mindestbreite laut Code rund 1014 px)?
- Reagieren Panels über AA auf Berührungen, und bleibt AA darunter flüssig?
- Erscheinen Anrufkarten doppelt?
- Lesbarkeit bei Sonne und Nacht
